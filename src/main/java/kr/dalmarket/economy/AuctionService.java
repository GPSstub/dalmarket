package kr.dalmarket.economy;

import kr.dalmarket.db.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Unified Auction House & Player User-Shop service with safe mail_box delivery
 * to eliminate item duplication and item loss.
 */
public final class AuctionService {
	public static final long DEFAULT_AUCTION_DURATION_MS = 24L * 60 * 60 * 1000; // 24h
	public static final long DEFAULT_USERSHOP_DURATION_MS = 7L * 24 * 60 * 60 * 1000; // 7d
	public static final double MARKET_FEE_RATE = 0.03; // 3% anti-inflation sink

	private final DatabaseManager db;
	private final EconomyService economy;

	public enum ListingType {
		AUCTION, USER_SHOP
	}

	public record Listing(
		long id,
		ListingType type,
		UUID sellerUuid,
		String sellerName,
		String itemId,
		String itemName,
		int itemCount,
		String itemSnbt,
		long price,
		long highestBid,
		UUID highestBidderUuid,
		String highestBidderName,
		long createdAt,
		long expiresAt,
		String status
	) {}

	public record MailItem(
		long id,
		UUID ownerUuid,
		String itemId,
		String itemName,
		int itemCount,
		String itemSnbt,
		String reason,
		long createdAt
	) {}

	public record ActionResult(boolean success, String message, Listing listing) {}

	public AuctionService(DatabaseManager db, EconomyService economy) {
		this.db = db;
		this.economy = economy;
	}

	public long createListing(ListingType type, UUID sellerUuid, String sellerName,
	                          String itemId, String itemName, int itemCount, String itemSnbt, long price) {
		if (price <= 0 || itemCount <= 0) {
			throw new IllegalArgumentException("가격과 수량은 1 이상이어야 합니다.");
		}
		long now = System.currentTimeMillis();
		long expires = now + (type == ListingType.AUCTION ? DEFAULT_AUCTION_DURATION_MS : DEFAULT_USERSHOP_DURATION_MS);
		return db.inTransaction(conn -> {
			economy.ensureAccountInternal(conn, sellerUuid, sellerName);
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO listings (listing_type, seller_uuid, seller_name, item_id, item_name, item_count, item_snbt, price, created_at, expires_at, status)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE')
			""", Statement.RETURN_GENERATED_KEYS)) {
				ps.setString(1, type.name());
				ps.setString(2, sellerUuid.toString());
				ps.setString(3, sellerName);
				ps.setString(4, itemId);
				ps.setString(5, itemName);
				ps.setInt(6, itemCount);
				ps.setString(7, itemSnbt);
				ps.setLong(8, price);
				ps.setLong(9, now);
				ps.setLong(10, expires);
				ps.executeUpdate();
				try (ResultSet keys = ps.getGeneratedKeys()) {
					return keys.next() ? keys.getLong(1) : -1L;
				}
			}
		});
	}

	public List<Listing> listActive(ListingType type, int page, int pageSize) {
		int offset = Math.max(0, page) * pageSize;
		return db.inTransaction(conn -> {
			List<Listing> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT * FROM listings
				WHERE status = 'ACTIVE' AND listing_type = ? AND expires_at > ?
				ORDER BY created_at DESC LIMIT ? OFFSET ?
			""")) {
				ps.setString(1, type.name());
				ps.setLong(2, System.currentTimeMillis());
				ps.setInt(3, pageSize);
				ps.setInt(4, offset);
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) out.add(mapListing(rs));
				}
			}
			return out;
		});
	}

	public List<Listing> listBySeller(UUID sellerUuid) {
		return db.inTransaction(conn -> {
			List<Listing> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT * FROM listings
				WHERE status = 'ACTIVE' AND seller_uuid = ?
				ORDER BY created_at DESC
			""")) {
				ps.setString(1, sellerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) out.add(mapListing(rs));
				}
			}
			return out;
		});
	}

	/**
	 * Atomic buyout of an auction or user-shop listing.
	 * Item is placed into buyer's mail_box or returned directly by caller via claimMail.
	 */
	public ActionResult buyout(long listingId, UUID buyerUuid, String buyerName) {
		return db.inTransaction(conn -> {
			Listing listing = findByIdInternal(conn, listingId);
			if (listing == null || !"ACTIVE".equals(listing.status())) {
				return new ActionResult(false, "이미 판매되었거나 취소된 매물입니다.", null);
			}
			if (listing.expiresAt() <= System.currentTimeMillis()) {
				return new ActionResult(false, "만료된 매물입니다.", null);
			}
			if (listing.sellerUuid().equals(buyerUuid)) {
				return new ActionResult(false, "본인의 매물은 구매할 수 없습니다. (우클릭으로 취소 가능)", listing);
			}
			economy.ensureAccountInternal(conn, buyerUuid, buyerName);
			economy.ensureAccountInternal(conn, listing.sellerUuid(), listing.sellerName());

			long buyerBal = economy.getBalanceInternal(conn, buyerUuid);
			if (buyerBal < listing.price()) {
				return new ActionResult(false, "잔액이 부족합니다. (필요: " + EconomyService.formatMoney(listing.price()) + ")", listing);
			}

			// Mark sold first inside transaction to prevent double-buy
			try (PreparedStatement ps = conn.prepareStatement("UPDATE listings SET status = 'SOLD' WHERE id = ? AND status = 'ACTIVE'")) {
				ps.setLong(1, listingId);
				if (ps.executeUpdate() == 0) {
					return new ActionResult(false, "이미 다른 유저가 구매한 매물입니다.", null);
				}
			}

			// Refund any previous bidder if auction
			if (listing.highestBidderUuid() != null && listing.highestBid() > 0) {
				long prevBal = economy.getBalanceInternal(conn, listing.highestBidderUuid());
				economy.updateBalanceInternal(conn, listing.highestBidderUuid(), prevBal + listing.highestBid());
			}

			long fee = Math.round(listing.price() * MARKET_FEE_RATE);
			long sellerPayout = Math.max(0L, listing.price() - fee);

			economy.updateBalanceInternal(conn, buyerUuid, buyerBal - listing.price());
			long sellerBal = economy.getBalanceInternal(conn, listing.sellerUuid());
			economy.updateBalanceInternal(conn, listing.sellerUuid(), sellerBal + sellerPayout);

			economy.auditInternal(conn, buyerUuid.toString(), listing.sellerUuid().toString(),
				"LISTING_BUY", listing.price(), listing.itemName() + " x" + listing.itemCount() + " (fee=" + fee + ")");

			// Deliver item safely into buyer's mail_box (caller can immediately pop to inventory)
			insertMailInternal(conn, buyerUuid, listing.itemId(), listing.itemName(), listing.itemCount(),
				listing.itemSnbt(), "거래소 구매: " + listing.itemName());

			return new ActionResult(true, listing.itemName() + " x" + listing.itemCount() + "을(를) " + EconomyService.formatMoney(listing.price()) + "에 구매했습니다!", listing);
		});
	}

	public ActionResult cancelListing(long listingId, UUID requesterUuid, boolean isAdmin) {
		return db.inTransaction(conn -> {
			Listing listing = findByIdInternal(conn, listingId);
			if (listing == null || !"ACTIVE".equals(listing.status())) {
				return new ActionResult(false, "취소할 수 있는 매물이 아닙니다.", null);
			}
			if (!isAdmin && !listing.sellerUuid().equals(requesterUuid)) {
				return new ActionResult(false, "본인의 매물만 취소할 수 있습니다.", listing);
			}
			try (PreparedStatement ps = conn.prepareStatement("UPDATE listings SET status = 'CANCELLED' WHERE id = ? AND status = 'ACTIVE'")) {
				ps.setLong(1, listingId);
				if (ps.executeUpdate() == 0) {
					return new ActionResult(false, "이미 처리된 매물입니다.", null);
				}
			}
			if (listing.highestBidderUuid() != null && listing.highestBid() > 0) {
				long prevBal = economy.getBalanceInternal(conn, listing.highestBidderUuid());
				economy.updateBalanceInternal(conn, listing.highestBidderUuid(), prevBal + listing.highestBid());
			}
			insertMailInternal(conn, listing.sellerUuid(), listing.itemId(), listing.itemName(), listing.itemCount(),
				listing.itemSnbt(), "매물 취소 반환: " + listing.itemName());
			return new ActionResult(true, "매물이 취소되어 우편함으로 반환되었습니다.", listing);
		});
	}

	public int expireOldListings() {
		long now = System.currentTimeMillis();
		return db.inTransaction(conn -> {
			List<Listing> expired = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM listings WHERE status = 'ACTIVE' AND expires_at <= ?")) {
				ps.setLong(1, now);
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) expired.add(mapListing(rs));
				}
			}
			for (Listing l : expired) {
				try (PreparedStatement ps = conn.prepareStatement("UPDATE listings SET status = 'EXPIRED' WHERE id = ? AND status = 'ACTIVE'")) {
					ps.setLong(1, l.id());
					if (ps.executeUpdate() == 0) continue;
				}
				if (l.highestBidderUuid() != null && l.highestBid() > 0) {
					long fee = Math.round(l.highestBid() * MARKET_FEE_RATE);
					long sellerBal = economy.getBalanceInternal(conn, l.sellerUuid());
					economy.updateBalanceInternal(conn, l.sellerUuid(), sellerBal + Math.max(0L, l.highestBid() - fee));
					insertMailInternal(conn, l.highestBidderUuid(), l.itemId(), l.itemName(), l.itemCount(), l.itemSnbt(), "경매 낙찰: " + l.itemName());
				} else {
					insertMailInternal(conn, l.sellerUuid(), l.itemId(), l.itemName(), l.itemCount(), l.itemSnbt(), "매물 만료 반환: " + l.itemName());
				}
			}
			return expired.size();
		});
	}

	public List<MailItem> getUnclaimedMail(UUID ownerUuid) {
		return db.inTransaction(conn -> {
			List<MailItem> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT id, owner_uuid, item_id, item_name, item_count, item_snbt, reason, created_at FROM mail_box WHERE owner_uuid = ? AND claimed = 0 ORDER BY created_at ASC")) {
				ps.setString(1, ownerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new MailItem(
							rs.getLong(1),
							UUID.fromString(rs.getString(2)),
							rs.getString(3),
							rs.getString(4),
							rs.getInt(5),
							rs.getString(6),
							rs.getString(7),
							rs.getLong(8)
						));
					}
				}
			}
			return out;
		});
	}

	public MailItem claimMail(long mailId, UUID ownerUuid) {
		return db.inTransaction(conn -> {
			MailItem item = null;
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT id, owner_uuid, item_id, item_name, item_count, item_snbt, reason, created_at FROM mail_box WHERE id = ? AND owner_uuid = ? AND claimed = 0")) {
				ps.setLong(1, mailId);
				ps.setString(2, ownerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						item = new MailItem(
							rs.getLong(1), UUID.fromString(rs.getString(2)),
							rs.getString(3), rs.getString(4), rs.getInt(5),
							rs.getString(6), rs.getString(7), rs.getLong(8)
						);
					}
				}
			}
			if (item == null) return null;
			try (PreparedStatement ps = conn.prepareStatement("UPDATE mail_box SET claimed = 1 WHERE id = ? AND claimed = 0")) {
				ps.setLong(1, mailId);
				if (ps.executeUpdate() == 0) return null;
			}
			return item;
		});
	}

	public void depositToMail(UUID ownerUuid, String itemId, String itemName, int count, String snbt, String reason) {
		db.inTransactionVoid(conn -> insertMailInternal(conn, ownerUuid, itemId, itemName, count, snbt, reason));
	}

	public long insertMailInternal(Connection conn, UUID ownerUuid, String itemId, String itemName, int count, String snbt, String reason) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("""
			INSERT INTO mail_box (owner_uuid, item_id, item_name, item_count, item_snbt, reason, created_at, claimed)
			VALUES (?, ?, ?, ?, ?, ?, ?, 0)
		""", Statement.RETURN_GENERATED_KEYS)) {
			ps.setString(1, ownerUuid.toString());
			ps.setString(2, itemId);
			ps.setString(3, itemName);
			ps.setInt(4, count);
			ps.setString(5, snbt);
			ps.setString(6, reason);
			ps.setLong(7, System.currentTimeMillis());
			ps.executeUpdate();
			try (ResultSet keys = ps.getGeneratedKeys()) {
				return keys.next() ? keys.getLong(1) : -1L;
			}
		}
	}

	private Listing findByIdInternal(Connection conn, long id) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM listings WHERE id = ?")) {
			ps.setLong(1, id);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? mapListing(rs) : null;
			}
		}
	}

	private Listing mapListing(ResultSet rs) throws SQLException {
		String bidderStr = rs.getString("highest_bidder_uuid");
		return new Listing(
			rs.getLong("id"),
			ListingType.valueOf(rs.getString("listing_type")),
			UUID.fromString(rs.getString("seller_uuid")),
			rs.getString("seller_name"),
			rs.getString("item_id"),
			rs.getString("item_name"),
			rs.getInt("item_count"),
			rs.getString("item_snbt"),
			rs.getLong("price"),
			rs.getLong("highest_bid"),
			bidderStr == null ? null : UUID.fromString(bidderStr),
			rs.getString("highest_bidder_name"),
			rs.getLong("created_at"),
			rs.getLong("expires_at"),
			rs.getString("status")
		);
	}
}

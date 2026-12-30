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
		return createListing(type,sellerUuid,sellerName,itemId,itemName,itemCount,itemSnbt,price,24);
	}

	public long createListing(ListingType type, UUID sellerUuid, String sellerName,
	                          String itemId, String itemName, int itemCount, String itemSnbt, long price, int hours) {
		if (type == ListingType.AUCTION && hours != 1 && hours != 6 && hours != 24 && hours != 48) throw new IllegalArgumentException("경매 기간: 1, 6, 24, 48시간");
		if (price <= 0 || itemCount <= 0) {
			throw new IllegalArgumentException("가격과 수량은 1 이상이어야 합니다.");
		}
		long now = System.currentTimeMillis();
		long expires = now + (type == ListingType.AUCTION ? hours * 3_600_000L : DEFAULT_USERSHOP_DURATION_MS);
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
			if (listing.type() == ListingType.AUCTION) return new ActionResult(false, "경매는 입찰만 가능합니다.", listing);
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

	public enum Sort { NEWEST, PRICE_ASC, PRICE_DESC }
	public List<Listing> searchActive(ListingType type, String query, Sort sort, int page, int size) {
		return search(type,query,sort,page,size,size,null);
	}

	/** Fetch one extra result without shifting the next page offset. */
	public List<Listing> searchPage(ListingType type,String query,Sort sort,int page,int size,UUID seller) {
		return search(type,query,sort,page,size,size+1,seller);
	}

	private List<Listing> search(ListingType type,String query,Sort sort,int page,int size,int limit,UUID seller) {
		String order = switch(sort) {
			case NEWEST -> "created_at DESC";
			case PRICE_ASC -> "(CAST(CASE WHEN highest_bid > 0 THEN highest_bid ELSE price END AS REAL)/item_count) ASC";
			case PRICE_DESC -> "(CAST(CASE WHEN highest_bid > 0 THEN highest_bid ELSE price END AS REAL)/item_count) DESC";
		};
		String q = query == null ? "" : query.strip().toLowerCase(java.util.Locale.ROOT);
		return db.inTransaction(conn -> {
			List<Listing> out = new ArrayList<>();
			try (PreparedStatement ps=conn.prepareStatement("SELECT * FROM listings WHERE status='ACTIVE' AND " + (seller==null ? "listing_type=?" : "seller_uuid=?") + " AND expires_at>? AND (instr(lower(item_name),?)>0 OR instr(lower(item_id),?)>0) ORDER BY "+order+", id DESC LIMIT ? OFFSET ?")) {
				ps.setString(1,seller==null?type.name():seller.toString()); ps.setLong(2,System.currentTimeMillis()); ps.setString(3,q); ps.setString(4,q);
				ps.setInt(5,limit); ps.setInt(6,Math.max(0,page)*size);
				try(ResultSet rs=ps.executeQuery()){while(rs.next())out.add(mapListing(rs));}
			}
			return out;
		});
	}

	public List<Listing> listByBidder(UUID uuid) {
		return db.inTransaction(conn -> {
			List<Listing> out = new ArrayList<>();
			try(PreparedStatement ps=conn.prepareStatement("SELECT * FROM listings WHERE status='ACTIVE' AND expires_at>? AND highest_bidder_uuid=? ORDER BY expires_at")) {
				ps.setLong(1,System.currentTimeMillis()); ps.setString(2,uuid.toString());
				try(ResultSet rs=ps.executeQuery()){while(rs.next())out.add(mapListing(rs));}
			}
			return out;
		});
	}

	public ActionResult bid(long id, UUID bidder, String name, long amount) {
		return db.inTransaction(conn -> {
			Listing l=findByIdInternal(conn,id);
			if(l==null || l.type()!=ListingType.AUCTION || !"ACTIVE".equals(l.status()) || l.expiresAt()<=System.currentTimeMillis())
				return new ActionResult(false,"경매가 종료되었거나 존재하지 않습니다.",l);
			if(l.sellerUuid().equals(bidder)) return new ActionResult(false,"자신의 경매에는 입찰할 수 없습니다.",l);
			if(amount<l.price() || amount<=l.highestBid()) return new ActionResult(false,"시작가 이상, 최고 입찰가보다 높은 금액이어야 합니다.",l);
			economy.ensureAccountInternal(conn,bidder,name);
			long bal=economy.getBalanceInternal(conn,bidder);
			boolean same=bidder.equals(l.highestBidderUuid());
			long needed=same ? amount-l.highestBid() : amount;
			if(bal<needed) return new ActionResult(false,"입찰금 잔액이 부족합니다.",l);
			if(!same && l.highestBidderUuid()!=null) {
				long previous=economy.getBalanceInternal(conn,l.highestBidderUuid());
				economy.updateBalanceInternal(conn,l.highestBidderUuid(),Math.addExact(previous,l.highestBid()));
				economy.auditInternal(conn,l.highestBidderUuid().toString(),null,"BID_REFUND",l.highestBid(),"listing="+id);
			}
			economy.updateBalanceInternal(conn,bidder,bal-needed);
			try(PreparedStatement ps=conn.prepareStatement("UPDATE listings SET highest_bid=?,highest_bidder_uuid=?,highest_bidder_name=? WHERE id=? AND status='ACTIVE'")){
				ps.setLong(1,amount);ps.setString(2,bidder.toString());ps.setString(3,name);ps.setLong(4,id);ps.executeUpdate();
			}
			economy.auditInternal(conn,bidder.toString(),l.sellerUuid().toString(),"AUCTION_BID",-needed,"listing="+id);
			return new ActionResult(true,"입찰 완료: "+EconomyService.formatMoney(amount),findByIdInternal(conn,id));
		});
	}

	public ActionResult cancelListing(long listingId, UUID requesterUuid, boolean isAdmin) {
		return db.inTransaction(conn -> {
			Listing listing = findByIdInternal(conn, listingId);
			if (listing == null || !"ACTIVE".equals(listing.status())) {
				return new ActionResult(false, "취소할 수 있는 매물이 아닙니다.", null);
			}
			if (!isAdmin && listing.highestBidderUuid() != null) return new ActionResult(false, "입찰자가 있는 경매는 취소할 수 없습니다.", listing);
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
				try (PreparedStatement ps = conn.prepareStatement("UPDATE listings SET status = CASE WHEN highest_bidder_uuid IS NOT NULL THEN 'SOLD' ELSE 'EXPIRED' END WHERE id = ? AND status = 'ACTIVE'")) {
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


package kr.dalmarket.economy;

import kr.dalmarket.db.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Atomic economy service with starting balance, safe transfers, wealth ranking, and audit logging.
 */
public final class EconomyService {
	public static final long STARTING_BALANCE = 1000L;
	private final DatabaseManager db;

	public record BalanceEntry(UUID uuid, String name, long balance) {}

	public record AuditEntry(long id, String actorUuid, String targetUuid, String txType, long amount, String detail, long createdAt) {}

	public record TransferResult(boolean success, String message, long senderBalance, long receiverBalance) {}

	public EconomyService(DatabaseManager db) {
		this.db = db;
	}

	public void ensureAccount(UUID uuid, String name) {
		db.inTransactionVoid(conn -> ensureAccountInternal(conn, uuid, name));
	}

	public void ensureAccountInternal(Connection conn, UUID uuid, String name) throws SQLException {
		long now = System.currentTimeMillis();
		try (PreparedStatement ps = conn.prepareStatement("""
			INSERT INTO accounts (uuid, name, balance, updated_at)
			VALUES (?, ?, ?, ?)
			ON CONFLICT(uuid) DO UPDATE SET name = excluded.name, updated_at = excluded.updated_at
		""")) {
			ps.setString(1, uuid.toString());
			ps.setString(2, name);
			ps.setLong(3, STARTING_BALANCE);
			ps.setLong(4, now);
			ps.executeUpdate();
		}
	}

	public long getBalance(UUID uuid) {
		return db.inTransaction(conn -> getBalanceInternal(conn, uuid));
	}

	public long getBalanceInternal(Connection conn, UUID uuid) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT balance FROM accounts WHERE uuid = ?")) {
			ps.setString(1, uuid.toString());
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getLong(1) : STARTING_BALANCE;
			}
		}
	}

	public boolean deposit(UUID uuid, String name, long amount, String txType, String detail) {
		if (amount <= 0) return false;
		return db.inTransaction(conn -> {
			ensureAccountInternal(conn, uuid, name);
			long current = getBalanceInternal(conn, uuid);
			if (Long.MAX_VALUE - current < amount) return false;
			updateBalanceInternal(conn, uuid, current + amount);
			auditInternal(conn, uuid.toString(), null, txType, amount, detail);
			return true;
		});
	}

	public boolean withdraw(UUID uuid, String name, long amount, String txType, String detail) {
		if (amount <= 0) return false;
		return db.inTransaction(conn -> {
			ensureAccountInternal(conn, uuid, name);
			long current = getBalanceInternal(conn, uuid);
			if (current < amount) return false;
			updateBalanceInternal(conn, uuid, current - amount);
			auditInternal(conn, uuid.toString(), null, txType, -amount, detail);
			return true;
		});
	}

	public boolean setBalance(UUID uuid, String name, long newBalance, String actorUuid, String detail) {
		if (newBalance < 0) return false;
		return db.inTransaction(conn -> {
			ensureAccountInternal(conn, uuid, name);
			long prev = getBalanceInternal(conn, uuid);
			updateBalanceInternal(conn, uuid, newBalance);
			auditInternal(conn, actorUuid, uuid.toString(), "ADMIN_SET", newBalance - prev, detail);
			return true;
		});
	}

	public List<AuditEntry> getRecentAuditLogs(int limit) {
		return db.inTransaction(conn -> {
			List<AuditEntry> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT id, actor_uuid, target_uuid, tx_type, amount, detail, created_at
				FROM tx_audit_log ORDER BY id DESC LIMIT ?
			""")) {
				ps.setInt(1, Math.max(1, Math.min(50, limit)));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new AuditEntry(
							rs.getLong(1), rs.getString(2), rs.getString(3),
							rs.getString(4), rs.getLong(5), rs.getString(6), rs.getLong(7)
						));
					}
				}
			}
			return out;
		});
	}

	public TransferResult transfer(UUID fromUuid, String fromName, UUID toUuid, String toName, long amount) {
		if (amount <= 0) {
			return new TransferResult(false, "송금 금액은 1달빛 이상이어야 합니다.", 0, 0);
		}
		if (fromUuid.equals(toUuid)) {
			return new TransferResult(false, "자기 자신에게는 송금할 수 없습니다.", 0, 0);
		}
		return db.inTransaction(conn -> {
			ensureAccountInternal(conn, fromUuid, fromName);
			ensureAccountInternal(conn, toUuid, toName);
			long fromBal = getBalanceInternal(conn, fromUuid);
			long toBal = getBalanceInternal(conn, toUuid);
			if (fromBal < amount) {
				return new TransferResult(false, "잔액이 부족합니다. (보유: " + formatMoney(fromBal) + ")", fromBal, toBal);
			}
			if (Long.MAX_VALUE - toBal < amount) {
				return new TransferResult(false, "상대방의 보유 한도를 초과합니다.", fromBal, toBal);
			}
			long newFrom = fromBal - amount;
			long newTo = toBal + amount;
			updateBalanceInternal(conn, fromUuid, newFrom);
			updateBalanceInternal(conn, toUuid, newTo);
			auditInternal(conn, fromUuid.toString(), toUuid.toString(), "TRANSFER", amount, fromName + " -> " + toName);
			return new TransferResult(true, toName + "님에게 " + formatMoney(amount) + "을(를) 송금했습니다.", newFrom, newTo);
		});
	}

	public List<BalanceEntry> getTopBalances(int limit) {
		return db.inTransaction(conn -> {
			List<BalanceEntry> list = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT uuid, name, balance FROM accounts ORDER BY balance DESC, name ASC LIMIT ?")) {
				ps.setInt(1, Math.max(1, limit));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						list.add(new BalanceEntry(
							UUID.fromString(rs.getString(1)),
							rs.getString(2),
							rs.getLong(3)
						));
					}
				}
			}
			return list;
		});
	}

	public void updateBalanceInternal(Connection conn, UUID uuid, long newBalance) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("UPDATE accounts SET balance = ?, updated_at = ? WHERE uuid = ?")) {
			ps.setLong(1, newBalance);
			ps.setLong(2, System.currentTimeMillis());
			ps.setString(3, uuid.toString());
			ps.executeUpdate();
		}
	}

	public void auditInternal(Connection conn, String actor, String target, String type, long amount, String detail) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("""
			INSERT INTO tx_audit_log (actor_uuid, target_uuid, tx_type, amount, detail, created_at)
			VALUES (?, ?, ?, ?, ?, ?)
		""")) {
			ps.setString(1, actor);
			ps.setString(2, target);
			ps.setString(3, type);
			ps.setLong(4, amount);
			ps.setString(5, detail);
			ps.setLong(6, System.currentTimeMillis());
			ps.executeUpdate();
		}
	}

	public static String formatMoney(long amount) {
		return String.format("%,d 달빛", amount);
	}
}

package kr.dalmarket.social;

import kr.dalmarket.db.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Persistent SQLite friend system (max 50 friends, incoming requests, join/quit notifications).
 */
public final class FriendService {
	public static final int MAX_FRIENDS = 50;

	public record FriendEntry(UUID friendUuid, String friendName, long since) {}

	public record FriendRequest(UUID senderUuid, String senderName, UUID targetUuid, long createdAt) {}

	public record Result(boolean success, String message) {}

	private final DatabaseManager db;

	public FriendService(DatabaseManager db) {
		this.db = db;
	}

	public Result sendRequest(UUID senderUuid, String senderName, UUID targetUuid, String targetName) {
		if (senderUuid.equals(targetUuid)) {
			return new Result(false, "자기 자신에게는 친구 요청을 보낼 수 없습니다.");
		}
		return db.inTransaction(conn -> {
			if (areFriendsInternal(conn, senderUuid, targetUuid)) {
				return new Result(false, targetName + "님과는 이미 친구입니다.");
			}
			if (countFriendsInternal(conn, senderUuid) >= MAX_FRIENDS) {
				return new Result(false, "최대 친구 수(" + MAX_FRIENDS + "명)에 도달했습니다.");
			}
			// If target already requested sender, auto-accept!
			if (hasRequestInternal(conn, targetUuid, senderUuid)) {
				deleteRequestInternal(conn, targetUuid, senderUuid);
				addMutualFriendInternal(conn, senderUuid, senderName, targetUuid, targetName);
				return new Result(true, targetName + "님과 서로 친구가 되었습니다!");
			}
			if (hasRequestInternal(conn, senderUuid, targetUuid)) {
				return new Result(false, "이미 " + targetName + "님에게 친구 요청을 보냈습니다.");
			}
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO friend_requests (sender_uuid, sender_name, target_uuid, created_at)
				VALUES (?, ?, ?, ?)
			""")) {
				ps.setString(1, senderUuid.toString());
				ps.setString(2, senderName);
				ps.setString(3, targetUuid.toString());
				ps.setLong(4, System.currentTimeMillis());
				ps.executeUpdate();
			}
			return new Result(true, targetName + "님에게 친구 요청을 보냈습니다!");
		});
	}

	public Result acceptRequest(UUID targetUuid, String targetName, UUID senderUuid) {
		return db.inTransaction(conn -> {
			String senderName = getRequestSenderNameInternal(conn, senderUuid, targetUuid);
			if (senderName == null) {
				return new Result(false, "해당 플레이어의 친구 요청이 없습니다.");
			}
			if (countFriendsInternal(conn, targetUuid) >= MAX_FRIENDS) {
				return new Result(false, "최대 친구 수(" + MAX_FRIENDS + "명)에 도달했습니다.");
			}
			if (countFriendsInternal(conn, senderUuid) >= MAX_FRIENDS) {
				return new Result(false, "상대방의 친구 목록이 가득 찼습니다.");
			}
			deleteRequestInternal(conn, senderUuid, targetUuid);
			deleteRequestInternal(conn, targetUuid, senderUuid);
			addMutualFriendInternal(conn, targetUuid, targetName, senderUuid, senderName);
			return new Result(true, senderName + "님과 친구가 되었습니다!");
		});
	}

	public Result declineRequest(UUID targetUuid, UUID senderUuid) {
		return db.inTransaction(conn -> {
			int deleted = deleteRequestInternal(conn, senderUuid, targetUuid);
			if (deleted == 0) {
				return new Result(false, "거절할 친구 요청이 없습니다.");
			}
			return new Result(true, "친구 요청을 거절했습니다.");
		});
	}

	public Result removeFriend(UUID playerUuid, UUID friendUuid) {
		return db.inTransaction(conn -> {
			if (!areFriendsInternal(conn, playerUuid, friendUuid)) {
				return new Result(false, "친구 목록에 없는 플레이어입니다.");
			}
			try (PreparedStatement ps = conn.prepareStatement(
				"DELETE FROM friends WHERE (player_uuid = ? AND friend_uuid = ?) OR (player_uuid = ? AND friend_uuid = ?)")) {
				ps.setString(1, playerUuid.toString());
				ps.setString(2, friendUuid.toString());
				ps.setString(3, friendUuid.toString());
				ps.setString(4, playerUuid.toString());
				ps.executeUpdate();
			}
			return new Result(true, "친구 목록에서 삭제했습니다.");
		});
	}

	public List<FriendEntry> getFriends(UUID playerUuid) {
		return db.inTransaction(conn -> {
			List<FriendEntry> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT friend_uuid, friend_name, created_at FROM friends WHERE player_uuid = ? ORDER BY friend_name ASC")) {
				ps.setString(1, playerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new FriendEntry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3)));
					}
				}
			}
			return out;
		});
	}

	public List<FriendRequest> getIncomingRequests(UUID targetUuid) {
		return db.inTransaction(conn -> {
			List<FriendRequest> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT sender_uuid, sender_name, target_uuid, created_at FROM friend_requests WHERE target_uuid = ? ORDER BY created_at DESC")) {
				ps.setString(1, targetUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new FriendRequest(
							UUID.fromString(rs.getString(1)),
							rs.getString(2),
							UUID.fromString(rs.getString(3)),
							rs.getLong(4)
						));
					}
				}
			}
			return out;
		});
	}

	public boolean areFriends(UUID a, UUID b) {
		return db.inTransaction(conn -> areFriendsInternal(conn, a, b));
	}

	public void updateCachedName(UUID uuid, String name) {
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("UPDATE friends SET friend_name = ? WHERE friend_uuid = ?")) {
				ps.setString(1, name);
				ps.setString(2, uuid.toString());
				ps.executeUpdate();
			}
		});
	}

	private boolean areFriendsInternal(Connection conn, UUID a, UUID b) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM friends WHERE player_uuid = ? AND friend_uuid = ?")) {
			ps.setString(1, a.toString());
			ps.setString(2, b.toString());
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next();
			}
		}
	}

	private int countFriendsInternal(Connection conn, UUID uuid) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM friends WHERE player_uuid = ?")) {
			ps.setString(1, uuid.toString());
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getInt(1) : 0;
			}
		}
	}

	private boolean hasRequestInternal(Connection conn, UUID sender, UUID target) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM friend_requests WHERE sender_uuid = ? AND target_uuid = ?")) {
			ps.setString(1, sender.toString());
			ps.setString(2, target.toString());
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next();
			}
		}
	}

	private String getRequestSenderNameInternal(Connection conn, UUID sender, UUID target) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT sender_name FROM friend_requests WHERE sender_uuid = ? AND target_uuid = ?")) {
			ps.setString(1, sender.toString());
			ps.setString(2, target.toString());
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getString(1) : null;
			}
		}
	}

	private int deleteRequestInternal(Connection conn, UUID sender, UUID target) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("DELETE FROM friend_requests WHERE sender_uuid = ? AND target_uuid = ?")) {
			ps.setString(1, sender.toString());
			ps.setString(2, target.toString());
			return ps.executeUpdate();
		}
	}

	private void addMutualFriendInternal(Connection conn, UUID a, String aName, UUID b, String bName) throws SQLException {
		long now = System.currentTimeMillis();
		try (PreparedStatement ps = conn.prepareStatement("""
			INSERT OR REPLACE INTO friends (player_uuid, friend_uuid, friend_name, created_at)
			VALUES (?, ?, ?, ?)
		""")) {
			ps.setString(1, a.toString());
			ps.setString(2, b.toString());
			ps.setString(3, bName);
			ps.setLong(4, now);
			ps.addBatch();

			ps.setString(1, b.toString());
			ps.setString(2, a.toString());
			ps.setString(3, aName);
			ps.setLong(4, now);
			ps.addBatch();

			ps.executeBatch();
		}
	}
}

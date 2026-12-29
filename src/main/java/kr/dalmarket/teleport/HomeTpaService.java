package kr.dalmarket.teleport;

import kr.dalmarket.db.DatabaseManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Built-in Home, TPA/TPAHERE, and Death-Back service.
 * Also supports seamless delegation to YATPA when installed on the server.
 */
public final class HomeTpaService {
	public static final int MAX_HOMES = 12;
	public static final long TPA_EXPIRE_MS = 60_000L;

	public record SavedLocation(String name, String dimension, double x, double y, double z, float yaw, float pitch) {}

	public enum TpaType {
		TPA,      // Requester goes to target
		TPAHERE   // Target comes to requester
	}

	public record TpaRequest(UUID requesterUuid, String requesterName, UUID targetUuid, TpaType type, long expiresAt) {}

	private final DatabaseManager db;
	private final Map<UUID, TpaRequest> pendingTpa = new ConcurrentHashMap<>();
	private final Map<UUID, SavedLocation> lastDeathLocations = new ConcurrentHashMap<>();

	public HomeTpaService(DatabaseManager db) {
		this.db = db;
	}

	public boolean saveHome(UUID uuid, SavedLocation loc) {
		return db.inTransaction(conn -> {
			List<SavedLocation> existing = listHomesInternal(conn, uuid);
			boolean overwrite = existing.stream().anyMatch(h -> h.name().equalsIgnoreCase(loc.name()));
			if (!overwrite && existing.size() >= MAX_HOMES) {
				return false;
			}
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO homes (uuid, home_name, dimension, x, y, z, yaw, pitch, updated_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT(uuid, home_name) DO UPDATE SET
					dimension = excluded.dimension, x = excluded.x, y = excluded.y, z = excluded.z,
					yaw = excluded.yaw, pitch = excluded.pitch, updated_at = excluded.updated_at
			""")) {
				ps.setString(1, uuid.toString());
				ps.setString(2, loc.name());
				ps.setString(3, loc.dimension());
				ps.setDouble(4, loc.x());
				ps.setDouble(5, loc.y());
				ps.setDouble(6, loc.z());
				ps.setFloat(7, loc.yaw());
				ps.setFloat(8, loc.pitch());
				ps.setLong(9, System.currentTimeMillis());
				ps.executeUpdate();
			}
			return true;
		});
	}

	public boolean deleteHome(UUID uuid, String name) {
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM homes WHERE uuid = ? AND LOWER(home_name) = LOWER(?)")) {
				ps.setString(1, uuid.toString());
				ps.setString(2, name);
				return ps.executeUpdate() > 0;
			}
		});
	}

	public List<SavedLocation> listHomes(UUID uuid) {
		return db.inTransaction(conn -> listHomesInternal(conn, uuid));
	}

	public Optional<SavedLocation> getHome(UUID uuid, String name) {
		return listHomes(uuid).stream().filter(h -> h.name().equalsIgnoreCase(name)).findFirst();
	}

	private List<SavedLocation> listHomesInternal(java.sql.Connection conn, UUID uuid) throws java.sql.SQLException {
		List<SavedLocation> out = new ArrayList<>();
		try (PreparedStatement ps = conn.prepareStatement(
			"SELECT home_name, dimension, x, y, z, yaw, pitch FROM homes WHERE uuid = ? ORDER BY updated_at DESC")) {
			ps.setString(1, uuid.toString());
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					out.add(new SavedLocation(
						rs.getString(1), rs.getString(2),
						rs.getDouble(3), rs.getDouble(4), rs.getDouble(5),
						rs.getFloat(6), rs.getFloat(7)
					));
				}
			}
		}
		return out;
	}

	public void createTpa(UUID requesterUuid, String requesterName, UUID targetUuid, TpaType type) {
		pendingTpa.put(targetUuid, new TpaRequest(requesterUuid, requesterName, targetUuid, type, System.currentTimeMillis() + TPA_EXPIRE_MS));
	}

	public Optional<TpaRequest> getPendingTpa(UUID targetUuid) {
		TpaRequest req = pendingTpa.get(targetUuid);
		if (req == null) return Optional.empty();
		if (req.expiresAt() < System.currentTimeMillis()) {
			pendingTpa.remove(targetUuid);
			return Optional.empty();
		}
		return Optional.of(req);
	}

	public Optional<TpaRequest> consumeTpa(UUID targetUuid) {
		TpaRequest req = pendingTpa.remove(targetUuid);
		if (req == null || req.expiresAt() < System.currentTimeMillis()) {
			return Optional.empty();
		}
		return Optional.of(req);
	}

	public void recordDeath(UUID uuid, SavedLocation loc) {
		lastDeathLocations.put(uuid, loc);
	}

	public Optional<SavedLocation> getLastDeath(UUID uuid) {
		return Optional.ofNullable(lastDeathLocations.get(uuid));
	}
}

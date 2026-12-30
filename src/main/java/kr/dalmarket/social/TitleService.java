package kr.dalmarket.social;

import kr.dalmarket.db.DatabaseManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Admin-managed custom text title system (create, delete, grant, revoke, equip/unequip, join announce).
 */
public final class TitleService {
	public static final Set<String> RESERVED_FAME_KEYS = Set.of(
		"fame_absolute", "fame_sword_saint", "fame_sword_emperor"
	);

	private static final Set<String> AUTOMATIC_REWARD_KEYS = Set.of(
		"luna_devotee", "starlight_collector", "moonlight_blessed", "warden_barehand",
		"netherite_beacon", "wealth_10m", "legend_master", "raphael_descent", "warden_nemesis"
	);

	public record TitleDef(String key, String displayText, String colorHex, boolean joinAnnounce) {
		public TitleDef(String key, String displayText, String colorHex) {
			this(key, displayText, colorHex, false);
		}

		public int rgb() {
			try {
				String clean = colorHex.startsWith("#") ? colorHex.substring(1) : colorHex;
				return Integer.parseInt(clean, 16) & 0xFFFFFF;
			} catch (Exception e) {
				return 0xFACC15;
			}
		}
	}

	public record OwnedTitle(TitleDef def, boolean equipped) {}

	public record Result(boolean success, String message) {}

	private final DatabaseManager db;

	public TitleService(DatabaseManager db) {
		this.db = db;
		seedDefaults();
	}

	private void seedDefaults() {
		long now = System.currentTimeMillis();
		db.inTransactionVoid(conn -> {
			Object[][] defaults = {
				{"moon", "달빛수호자", "#F472B6", 0},
				{"vip", "VIP", "#FACC15", 0},
				{"builder", "건축장인", "#67E8F9", 0},
				{"hunter", "사냥꾼", "#FB7185", 0},
				{"luna_devotee", "루나의 단골", "#F472B6", 0},
				{"starlight_collector", "별빛수집가", "#C084FC", 0},
				{"moonlight_blessed", "달빛의 축복", "#FDE047", 0},
				{"warden_barehand", "✦ 심연의 맨손 ✦", "#A855F7", 1},
				{"netherite_beacon", "✦ 네더라이트 군주 ✦", "#F97316", 1},
				{"wealth_10m", "✧ 황금제국의 지배자 ✧", "#FDE047", 1},
				{"legend_master", "전설", "#FFD700", 1},
				{"raphael_descent", "라파엘의 강림", "#FDE68A", 1},
				{"warden_nemesis", "워든 대항마", "#06B6D4", 1},
				{"fame_absolute", "✦ 절대자 ✦", "#FF2E63", 1},
				{"fame_sword_saint", "✧ 검성 ✧", "#38BDF8", 1},
				{"fame_sword_emperor", "✦ 검황 ✦", "#F59E0B", 1},
			};
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT OR IGNORE INTO titles (title_key, display_text, color_hex, join_announce, created_at)
				VALUES (?, ?, ?, ?, ?)
			""")) {
				for (Object[] row : defaults) {
					ps.setString(1, (String) row[0]);
					ps.setString(2, (String) row[1]);
					ps.setString(3, (String) row[2]);
					ps.setInt(4, (Integer) row[3]);
					ps.setLong(5, now);
					ps.addBatch();
				}
				ps.executeBatch();
			}
		});
	}

	public Result createTitle(String rawKey, String displayText, String colorHex) {
		return createTitle(rawKey, displayText, colorHex, false);
	}

	public Result createTitle(String rawKey, String displayText, String colorHex, boolean joinAnnounce) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		String text = displayText == null ? "" : displayText.trim();
		if (key.isEmpty() || key.length() > 24) {
			return new Result(false, "칭호 아이디는 1~24자여야 합니다.");
		}
		if (text.isEmpty() || text.length() > 24) {
			return new Result(false, "칭호 표시 글씨는 1~24자여야 합니다.");
		}
		String hex = normalizeHex(colorHex);
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO titles (title_key, display_text, color_hex, join_announce, created_at)
				VALUES (?, ?, ?, ?, ?)
				ON CONFLICT(title_key) DO UPDATE SET
					display_text = excluded.display_text,
					color_hex = excluded.color_hex,
					join_announce = excluded.join_announce
			""")) {
				ps.setString(1, key);
				ps.setString(2, text);
				ps.setString(3, hex);
				ps.setInt(4, joinAnnounce ? 1 : 0);
				ps.setLong(5, System.currentTimeMillis());
				ps.executeUpdate();
			}
			return new Result(true, "칭호 [" + text + "] (ID: " + key + ", 색상: " + hex + ", 접속알림: " + (joinAnnounce ? "ON" : "OFF") + ")을(를) 등록했습니다!");
		});
	}

	public Result setJoinAnnounce(String rawKey, boolean enabled) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("UPDATE titles SET join_announce = ? WHERE title_key = ?")) {
				ps.setInt(1, enabled ? 1 : 0);
				ps.setString(2, key);
				if (ps.executeUpdate() == 0) {
					return new Result(false, "칭호 ID [" + key + "]을(를) 찾을 수 없습니다.");
				}
			}
			return new Result(true, "칭호 [" + key + "] 접속 알림: " + (enabled ? "ON" : "OFF"));
		});
	}

	public Optional<TitleDef> getTitleDef(String rawKey) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		return db.inTransaction(conn -> Optional.ofNullable(findTitleInternal(conn, key)));
	}

	public Result deleteTitle(String rawKey) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		if (RESERVED_FAME_KEYS.contains(key)) {
			return new Result(false, "명성 시스템 전용 칭호는 삭제할 수 없습니다.");
		}
		if (AUTOMATIC_REWARD_KEYS.contains(key)) return new Result(false, "자동 획득 보상 칭호는 삭제할 수 없습니다.");
		return db.inTransaction(conn -> {
			try (PreparedStatement refs = conn.prepareStatement("SELECT 1 FROM achievements WHERE reward_title_key = ? LIMIT 1")) {
				refs.setString(1, key);
				try (ResultSet rs = refs.executeQuery()) {
					if (rs.next()) return new Result(false, "업적 보상 연결을 먼저 해제해야 합니다.");
				}
			}
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM titles WHERE title_key = ?")) {
				ps.setString(1, key);
				if (ps.executeUpdate() == 0) {
					return new Result(false, "칭호 ID [" + key + "]을(를) 찾을 수 없습니다.");
				}
			}
			return new Result(true, "칭호 [" + key + "]을(를) 삭제했습니다.");
		});
	}

	public List<TitleDef> listAllTitles() {
		return db.inTransaction(conn -> {
			List<TitleDef> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("SELECT title_key, display_text, color_hex, join_announce FROM titles ORDER BY created_at ASC")) {
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new TitleDef(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4) != 0));
					}
				}
			}
			return out;
		});
	}

	public Result grantTitle(UUID playerUuid, String rawKey, boolean autoEquip) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		if (RESERVED_FAME_KEYS.contains(key)) {
			return new Result(false, "명성 전용 칭호는 수동 지급할 수 없습니다.");
		}
		return db.inTransaction(conn -> {
			TitleDef def = findTitleInternal(conn, key);
			if (def == null) {
				return new Result(false, "존재하지 않는 칭호 ID입니다: " + key);
			}
			if (autoEquip) {
				try (PreparedStatement un = conn.prepareStatement("UPDATE player_titles SET equipped = 0 WHERE player_uuid = ?")) {
					un.setString(1, playerUuid.toString());
					un.executeUpdate();
				}
			}
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_titles (player_uuid, title_key, equipped, granted_at)
				VALUES (?, ?, ?, ?)
				ON CONFLICT(player_uuid, title_key) DO UPDATE SET equipped = CASE WHEN ? = 1 THEN 1 ELSE equipped END
			""")) {
				ps.setString(1, playerUuid.toString());
				ps.setString(2, key);
				ps.setInt(3, autoEquip ? 1 : 0);
				ps.setLong(4, System.currentTimeMillis());
				ps.setInt(5, autoEquip ? 1 : 0);
				ps.executeUpdate();
			}
			return new Result(true, "칭호 [" + def.displayText() + "]을(를) 지급했습니다!");
		});
	}

	public Result revokeTitle(UUID playerUuid, String rawKey) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM player_titles WHERE player_uuid = ? AND title_key = ?")) {
				ps.setString(1, playerUuid.toString());
				ps.setString(2, key);
				if (ps.executeUpdate() == 0) {
					return new Result(false, "해당 플레이어가 보유하지 않은 칭호입니다.");
				}
			}
			return new Result(true, "칭호 [" + key + "]을(를) 회수했습니다.");
		});
	}

	public Result equipTitle(UUID playerUuid, String rawKey) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		if (RESERVED_FAME_KEYS.contains(key)) {
			return new Result(false, "명성 전용 칭호는 자동으로만 적용되며 수동 장착할 수 없습니다.");
		}
		return db.inTransaction(conn -> {
			try (PreparedStatement chk = conn.prepareStatement("SELECT 1 FROM player_titles WHERE player_uuid = ? AND title_key = ?")) {
				chk.setString(1, playerUuid.toString());
				chk.setString(2, key);
				try (ResultSet rs = chk.executeQuery()) {
					if (!rs.next()) return new Result(false, "보유하지 않은 칭호입니다.");
				}
			}
			try (PreparedStatement un = conn.prepareStatement("UPDATE player_titles SET equipped = 0 WHERE player_uuid = ?")) {
				un.setString(1, playerUuid.toString());
				un.executeUpdate();
			}
			try (PreparedStatement eq = conn.prepareStatement("UPDATE player_titles SET equipped = 1 WHERE player_uuid = ? AND title_key = ?")) {
				eq.setString(1, playerUuid.toString());
				eq.setString(2, key);
				eq.executeUpdate();
			}
			TitleDef def = findTitleInternal(conn, key);
			return new Result(true, "칭호 [" + (def != null ? def.displayText() : key) + "]을(를) 장착했습니다!");
		});
	}

	public void unequipTitle(UUID playerUuid) {
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("UPDATE player_titles SET equipped = 0 WHERE player_uuid = ?")) {
				ps.setString(1, playerUuid.toString());
				ps.executeUpdate();
			}
		});
	}

	/** Only explicitly equipped, announcement-enabled titles may trigger a join banner. */
	public Optional<TitleDef> getJoinAnnouncementTitle(UUID uuid) {
		return getEquippedTitle(uuid).filter(TitleDef::joinAnnounce);
	}

	public Optional<TitleDef> getEquippedTitle(UUID playerUuid) {
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT t.title_key, t.display_text, t.color_hex, t.join_announce
				FROM player_titles pt
				JOIN titles t ON t.title_key = pt.title_key
				WHERE pt.player_uuid = ? AND pt.equipped = 1
				LIMIT 1
			""")) {
				ps.setString(1, playerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						return Optional.of(new TitleDef(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4) != 0));
					}
				}
			}
			return Optional.empty();
		});
	}

	public List<OwnedTitle> getOwnedTitles(UUID playerUuid) {
		return db.inTransaction(conn -> {
			List<OwnedTitle> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT t.title_key, t.display_text, t.color_hex, t.join_announce, pt.equipped
				FROM player_titles pt
				JOIN titles t ON t.title_key = pt.title_key
				WHERE pt.player_uuid = ?
				ORDER BY pt.equipped DESC, pt.granted_at DESC
			""")) {
				ps.setString(1, playerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new OwnedTitle(
							new TitleDef(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4) != 0),
							rs.getInt(5) != 0
						));
					}
				}
			}
			return out;
		});
	}

	public boolean hasTitleInternal(java.sql.Connection conn, UUID playerUuid, String rawKey) throws java.sql.SQLException {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM player_titles WHERE player_uuid = ? AND title_key = ?")) {
			ps.setString(1, playerUuid.toString());
			ps.setString(2, key);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next();
			}
		}
	}

	public boolean grantTitleInternal(java.sql.Connection conn, UUID playerUuid, String rawKey, boolean autoEquip) throws java.sql.SQLException {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		TitleDef def = findTitleInternal(conn, key);
		if (def == null) return false;
		if (autoEquip) {
			try (PreparedStatement un = conn.prepareStatement("UPDATE player_titles SET equipped = 0 WHERE player_uuid = ?")) {
				un.setString(1, playerUuid.toString());
				un.executeUpdate();
			}
		}
		try (PreparedStatement ps = conn.prepareStatement("""
			INSERT INTO player_titles (player_uuid, title_key, equipped, granted_at)
			VALUES (?, ?, ?, ?)
			ON CONFLICT(player_uuid, title_key) DO UPDATE SET equipped = CASE WHEN ? = 1 THEN 1 ELSE equipped END
		""")) {
			ps.setString(1, playerUuid.toString());
			ps.setString(2, key);
			ps.setInt(3, autoEquip ? 1 : 0);
			ps.setLong(4, System.currentTimeMillis());
			ps.setInt(5, autoEquip ? 1 : 0);
			ps.executeUpdate();
		}
		return true;
	}

	private TitleDef findTitleInternal(java.sql.Connection conn, String key) throws java.sql.SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT title_key, display_text, color_hex, join_announce FROM titles WHERE title_key = ?")) {
			ps.setString(1, key);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? new TitleDef(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4) != 0) : null;
			}
		}
	}

	private static String normalizeHex(String raw) {
		if (raw == null || raw.isBlank()) return "#FACC15";
		String s = raw.trim().toUpperCase();
		if (!s.startsWith("#")) s = "#" + s;
		return s.matches("#[0-9A-F]{6}") ? s : "#FACC15";
	}
}

package kr.dalmarket.gameplay;

import kr.dalmarket.db.DatabaseManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Death-proof permanent RPG level system (Lv.1 .. Lv.1000).
 * requiredXp(level) = level * 250. Cached in ConcurrentHashMap for instant PvP/HUD checks.
 */
public final class PermanentLevelService {
	public static final int MAX_LEVEL = 1_000;

	public record LevelState(UUID uuid, String name, int level, int xp, long totalXp) {
		public int requiredXp() {
			return PermanentLevelService.requiredXp(level);
		}
	}

	private final DatabaseManager db;
	private final Map<UUID, LevelState> cache = new ConcurrentHashMap<>();
	private final Map<String, Long> sourceCooldowns = new ConcurrentHashMap<>();

	public PermanentLevelService(DatabaseManager db) {
		this.db = db;
	}

	public static int requiredXp(int level) {
		return Math.max(250, Math.min(MAX_LEVEL, Math.max(1, level)) * 250);
	}

	public LevelState get(UUID uuid) {
		if (uuid == null) return new LevelState(new UUID(0, 0), "Unknown", 1, 0, 0L);
		LevelState cached = cache.get(uuid);
		if (cached != null) return cached;

		LevelState loaded = db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT name, level, xp, total_xp FROM player_perm_levels WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						return new LevelState(uuid, rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getLong(4));
					}
				}
			}
			return new LevelState(uuid, "", 1, 0, 0L);
		});
		cache.put(uuid, loaded);
		return loaded;
	}

	public int getLevel(UUID uuid) {
		return get(uuid).level();
	}

	public void ensureLoaded(ServerPlayer player) {
		LevelState cur = get(player.getUUID());
		if (!player.getName().getString().equals(cur.name())) {
			LevelState updated = new LevelState(player.getUUID(), player.getName().getString(), cur.level(), cur.xp(), cur.totalXp());
			saveState(updated);
		}
	}

	public boolean addXpWithCooldown(ServerPlayer player, int amount, String source, long cooldownMs) {
		if (player == null || amount <= 0) return false;
		long now = System.currentTimeMillis();
		String key = player.getUUID() + ":" + source;
		Long until = sourceCooldowns.get(key);
		if (until != null && until > now) {
			return false;
		}
		sourceCooldowns.put(key, now + cooldownMs);
		addXp(player, amount, source);
		return true;
	}

	public LevelState addXpCore(UUID uuid, String name, int amount) {
		if (uuid == null || amount <= 0) {
			return uuid == null ? null : get(uuid);
		}
		LevelState cur = get(uuid);
		String safeName = (name == null || name.isBlank()) ? cur.name() : name;
		int level = cur.level();
		int xp = cur.xp();
		long totalXp = cur.totalXp() + amount;

		if (level < MAX_LEVEL) {
			xp += amount;
			while (level < MAX_LEVEL && xp >= requiredXp(level)) {
				xp -= requiredXp(level);
				level++;
			}
			if (level >= MAX_LEVEL) {
				level = MAX_LEVEL;
				xp = 0;
			}
		}

		LevelState next = new LevelState(uuid, safeName, level, xp, totalXp);
		saveState(next);
		return next;
	}

	public LevelState addXp(ServerPlayer player, int amount, String source) {
		if (player == null || amount <= 0) {
			return player == null ? null : get(player.getUUID());
		}
		int prevLevel = get(player.getUUID()).level();
		LevelState next = addXpCore(player.getUUID(), player.getName().getString(), amount);

		if (next.level() > prevLevel) {
			player.sendSystemMessage(Component.literal("★ [영구 레벨 UP!] Lv." + prevLevel + " → Lv." + next.level() + " 달성! (사망 시 유지)")
				.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
			kr.dalmarket.ui.UiTheme.playPrivateSound(player, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
			player.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, player.getX(), player.getY() + 1.0, player.getZ(), 18, 0.5, 0.6, 0.5, 0.08);
		}
		return next;
	}

	public LevelState setLevel(UUID uuid, String name, int rawLevel) {
		int clamped = Math.max(1, Math.min(MAX_LEVEL, rawLevel));
		LevelState cur = get(uuid);
		String safeName = (name == null || name.isBlank()) ? cur.name() : name;
		LevelState next = new LevelState(uuid, safeName, clamped, 0, cur.totalXp());
		saveState(next);
		return next;
	}

	public List<LevelState> getTopLevels(int limit) {
		return db.inTransaction(conn -> {
			List<LevelState> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT uuid, name, level, xp, total_xp
				FROM player_perm_levels
				ORDER BY level DESC, xp DESC, updated_at ASC
				LIMIT ?
			""")) {
				ps.setInt(1, Math.max(1, limit));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new LevelState(
							UUID.fromString(rs.getString(1)),
							rs.getString(2),
							rs.getInt(3),
							rs.getInt(4),
							rs.getLong(5)
						));
					}
				}
			}
			return out;
		});
	}

	private void saveState(LevelState state) {
		long now = System.currentTimeMillis();
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_perm_levels (uuid, name, level, xp, total_xp, updated_at)
				VALUES (?, ?, ?, ?, ?, ?)
				ON CONFLICT(uuid) DO UPDATE SET
					name = CASE WHEN excluded.name != '' THEN excluded.name ELSE player_perm_levels.name END,
					level = excluded.level,
					xp = excluded.xp,
					total_xp = excluded.total_xp,
					updated_at = excluded.updated_at
			""")) {
				ps.setString(1, state.uuid().toString());
				ps.setString(2, state.name());
				ps.setInt(3, state.level());
				ps.setInt(4, state.xp());
				ps.setLong(5, state.totalXp());
				ps.setLong(6, now);
				ps.executeUpdate();
			}
		});
		cache.put(state.uuid(), state);
	}
}

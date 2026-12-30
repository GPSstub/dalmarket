package kr.dalmarket.gameplay;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.ui.UiTheme;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.level.block.Blocks;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Achievement system with SQLite persistence, custom admin CRUD, 12 built-in legendary triggers,
 * the meta [전설] capstone achievement, and the 24h-cooldown Legend resurrection passive (5s full invulnerability).
 */
public final class AchievementService {
	public static volatile AchievementService INSTANCE;

	// Original 3 built-ins
	public static final String ACH_WARDEN_BAREHAND = "warden_barehand";
	public static final String ACH_NETHERITE_BEACON = "netherite_beacon";
	public static final String ACH_WEALTH_10M = "wealth_10m";

	// 9 new built-in achievements
	public static final String ACH_ALL_TRIM_NETHERITE = "all_trim_netherite";
	public static final String ACH_DIAMOND_BLOCKS_1728 = "diamond_blocks_1728";
	public static final String ACH_WITHER_1000 = "wither_1000";
	public static final String ACH_MINE_5M = "mine_5m";
	public static final String ACH_IRON_BLOCKS_1728 = "iron_blocks_1728";
	public static final String ACH_LADDER_CLUTCH_300 = "ladder_clutch_300";
	public static final String ACH_KILLSTREAK_100 = "killstreak_100";
	public static final String ACH_GIANT_SLAYER_10M = "giant_slayer_10m";
	public static final String ACH_PERM_LEVEL_300 = "perm_level_300";

	// Independent Angel Heart capstone (does not change existing Legend requirements).
	public static final String ACH_ANGEL_HEART_MAX = "angel_heart_max";
	public static final String TITLE_RAPHAEL_DESCENT = "raphael_descent";

	// Warden Nemesis title (10% on Wither kill -> Darkness immunity + 5x damage vs Warden)
	public static final String TITLE_WARDEN_NEMESIS = "warden_nemesis";
	public static final double WARDEN_NEMESIS_WITHER_DROP_CHANCE = 0.10;
	public static final float WARDEN_NEMESIS_DAMAGE_MULT = 5.0f;

	// Meta capstone achievement -> grants [전설] title
	public static final String ACH_ALL_LEGEND = "all_legend";
	public static final String TITLE_LEGEND_MASTER = "legend_master";

	public static final List<String> REQUIRED_FOR_LEGEND = List.of(
		ACH_WARDEN_BAREHAND,
		ACH_NETHERITE_BEACON,
		ACH_WEALTH_10M,
		ACH_ALL_TRIM_NETHERITE,
		ACH_DIAMOND_BLOCKS_1728,
		ACH_WITHER_1000,
		ACH_MINE_5M,
		ACH_IRON_BLOCKS_1728,
		ACH_LADDER_CLUTCH_300,
		ACH_KILLSTREAK_100,
		ACH_GIANT_SLAYER_10M,
		ACH_PERM_LEVEL_300
	);

	// Targets & constants
	public static final long WEALTH_TARGET = 10_000_000L;
	public static final int BLOCK_HOARD_TARGET = 1_728;
	public static final long WITHER_KILL_TARGET = 1_000L;
	public static final long MINE_BLOCKS_TARGET = 5_000_000L;
	public static final long KILLSTREAK_TARGET = 100L;
	public static final long GIANT_SLAYER_FAME_DIFF = 10_000_000L;
	public static final int PERM_LEVEL_TARGET = 300;
	public static final double LADDER_CLUTCH_MIN_Y = 300.0;
	public static final double LADDER_CLUTCH_MIN_FALL = 20.0;
	public static final int DEFAULT_TRIM_PATTERN_COUNT = 18; // 18 vanilla armor trims x 4 pieces = 72

	public static final long LEGEND_REVIVE_COOLDOWN_MS = 24L * 60L * 60L * 1000L;
	public static final long LEGEND_INVULN_DURATION_MS = 5_000L;

	// Stat keys in player_ach_stats
	public static final String STAT_WITHER_KILLS = "wither_kills";
	public static final String STAT_BLOCKS_BROKEN = "blocks_broken";
	public static final String STAT_PVP_KILLSTREAK = "pvp_killstreak";
	public static final String STAT_LEGEND_REVIVE_UNTIL = "legend_revive_until";

	public record AchievementDef(
		String key,
		String title,
		String description,
		String rewardTitleKey,
		long rewardMoney,
		String iconItem,
		boolean builtin,
		long createdAt
	) {}

	public record Result(boolean success, String message) {}

	private record LadderPlacement(BlockPos pos, long placedAtMs) {}

	private static final class WardenFightRecord {
		UUID soleAttacker;
		boolean disqualified;
	}

	private final DatabaseManager db;
	private final EconomyService economy;
	private final TitleService titles;

	private final Map<UUID, Set<String>> unlockedCache = new ConcurrentHashMap<>();
	private final Map<UUID, Map<String, Long>> statCache = new ConcurrentHashMap<>();
	private final Map<UUID, AtomicInteger> pendingMineFlush = new ConcurrentHashMap<>();
	private final Map<UUID, Set<String>> trimCache = new ConcurrentHashMap<>();

	// Runtime-only trackers (ladder clutch, 5s legend invulnerability, solo barehand warden fights)
	private final Map<UUID, Double> peakAirY = new ConcurrentHashMap<>();
	private final Map<UUID, LadderPlacement> recentLadderPlace = new ConcurrentHashMap<>();
	private final Map<UUID, Long> legendInvulnerableUntil = new ConcurrentHashMap<>();
	private final Map<UUID, WardenFightRecord> wardenFights = new ConcurrentHashMap<>();

	public AchievementService(DatabaseManager db, EconomyService economy, TitleService titles) {
		this.db = db;
		this.economy = economy;
		this.titles = titles;
		INSTANCE = this;
		seedBuiltins();
	}

	private void seedBuiltins() {
		long now = System.currentTimeMillis();
		db.inTransactionVoid(conn -> {
			Object[][] builtins = {
				{ACH_WARDEN_BAREHAND, "심연의 맨손 정복자", "포션 버프 허용! 혼자 처음부터 끝까지 빈손(주먹) 직접 타격으로만 워든을 처치하세요!", "warden_barehand", 100_000L, "minecraft:sculk_catalyst", 1},
				{ACH_NETHERITE_BEACON, "네더라이트 신호기의 군주", "4단 풀 네더라이트 블록(164개) 신호기를 완성하세요!", "netherite_beacon", 250_000L, "minecraft:beacon", 1},
				{ACH_WEALTH_10M, "황금제국의 지배자", "보유 잔액 10,000,000 달빛을 달성하세요!", "wealth_10m", 0L, "minecraft:gold_block", 1},
				{ACH_ALL_TRIM_NETHERITE, "모든 형판 네더라이트 풀세트", "모든 바닐라 갑옷 형판의 네더라이트 갑옷 풀세트를 수집하세요!", null, 300_000L, "minecraft:netherite_chestplate", 1},
				{ACH_DIAMOND_BLOCKS_1728, "다이아몬드 산맥", "다이아몬드 블록 1,728개(1셜커)를 보유하세요!", null, 150_000L, "minecraft:diamond_block", 1},
				{ACH_WITHER_1000, "위더 학살자", "위더를 누적 1,000마리 처치하세요!", null, 300_000L, "minecraft:wither_skeleton_skull", 1},
				{ACH_MINE_5M, "대지의 파괴자", "블록을 누적 5,000,000개 채굴하세요!", null, 300_000L, "minecraft:netherite_pickaxe", 1},
				{ACH_IRON_BLOCKS_1728, "강철 제국", "철 블록 1,728개(1셜커)를 보유하세요!", null, 100_000L, "minecraft:iron_block", 1},
				{ACH_LADDER_CLUTCH_300, "천공의 사다리 낙법", "Y=300 이상에서 낙하해 사다리 낙법에 성공하세요!", null, 150_000L, "minecraft:ladder", 1},
				{ACH_KILLSTREAK_100, "불패의 학살자", "사망하지 않고 PvP 연속 100킬을 달성하세요!", null, 250_000L, "minecraft:netherite_sword", 1},
				{ACH_GIANT_SLAYER_10M, "하극상의 증명", "자신보다 명성이 1,000만 이상 높은 상대를 PvP로 처치하세요!", null, 200_000L, "minecraft:dragon_head", 1},
				{ACH_PERM_LEVEL_300, "초월의 경지", "영구 레벨 Lv.300을 달성하세요!", null, 200_000L, "minecraft:experience_bottle", 1},
				{ACH_ANGEL_HEART_MAX, "천사의 심장", "천사의 심장으로 영구 추가 체력 +" + AngelHeartService.MAX_BONUS_HEARTS + "칸을 모두 채우세요!", TITLE_RAPHAEL_DESCENT, 0L, "minecraft:heart_of_the_sea", 1},
				{ACH_ALL_LEGEND, "살아있는 전설", "모든 기본 업적을 전부 달성! [전설] 칭호(사망 시 1회 부활+5초 무적, 24시간 쿨타임)", TITLE_LEGEND_MASTER, 1_000_000L, "minecraft:totem_of_undying", 1},
			};
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT OR IGNORE INTO achievements
					(ach_key, title, description, reward_title_key, reward_money, icon_item, is_builtin, created_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?)
			""")) {
				for (Object[] row : builtins) {
					ps.setString(1, (String) row[0]);
					ps.setString(2, (String) row[1]);
					ps.setString(3, (String) row[2]);
					ps.setString(4, (String) row[3]);
					ps.setLong(5, (Long) row[4]);
					ps.setString(6, (String) row[5]);
					ps.setInt(7, (Integer) row[6]);
					ps.setLong(8, now);
					ps.addBatch();
				}
				ps.executeBatch();
			}
			try (PreparedStatement q=conn.prepareStatement("UPDATE achievements SET description=? WHERE ach_key=? AND is_builtin=1")) {
				q.setString(1,(String)builtins[0][2]);
				q.setString(2,ACH_WARDEN_BAREHAND);
				q.executeUpdate();
			}
		});
	}

	// =========================================================================
	// CRUD & Query
	// =========================================================================

	public List<AchievementDef> listAll() {
		return db.inTransaction(conn -> {
			List<AchievementDef> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT ach_key, title, description, reward_title_key, reward_money, icon_item, is_builtin, created_at
				FROM achievements
				ORDER BY is_builtin DESC, created_at ASC
			""")) {
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new AchievementDef(
							rs.getString(1), rs.getString(2), rs.getString(3),
							rs.getString(4), rs.getLong(5), rs.getString(6),
							rs.getInt(7) != 0, rs.getLong(8)
						));
					}
				}
			}
			return out;
		});
	}

	public Optional<AchievementDef> getByKey(String rawKey) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT ach_key, title, description, reward_title_key, reward_money, icon_item, is_builtin, created_at
				FROM achievements WHERE ach_key = ?
			""")) {
				ps.setString(1, key);
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						return Optional.of(new AchievementDef(
							rs.getString(1), rs.getString(2), rs.getString(3),
							rs.getString(4), rs.getLong(5), rs.getString(6),
							rs.getInt(7) != 0, rs.getLong(8)
						));
					}
				}
			}
			return Optional.empty();
		});
	}

	public Result create(String rawKey, String title, String description, String rewardTitleKey, long rewardMoney, String iconItem) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		if (key.isEmpty() || key.length() > 32) {
			return new Result(false, "업적 ID는 1~32자여야 합니다.");
		}
		if (title == null || title.isBlank() || title.length() > 32) {
			return new Result(false, "업적 이름은 1~32자여야 합니다.");
		}
		String desc = description == null ? "" : description.trim();
		String rTitle = (rewardTitleKey == null || rewardTitleKey.isBlank() || rewardTitleKey.equalsIgnoreCase("none") || rewardTitleKey.equals("-"))
			? null : rewardTitleKey.trim().toLowerCase();
		if (rTitle != null && titles.getTitleDef(rTitle).isEmpty()) return new Result(false, "존재하지 않는 보상 칭호입니다: " + rTitle);
		long money = Math.max(0L, rewardMoney);
		String icon = (iconItem == null || iconItem.isBlank()) ? "minecraft:nether_star" : iconItem.trim();

		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO achievements (ach_key, title, description, reward_title_key, reward_money, icon_item, is_builtin, created_at)
				VALUES (?, ?, ?, ?, ?, ?, 0, ?)
				ON CONFLICT(ach_key) DO UPDATE SET
					title = excluded.title,
					description = excluded.description,
					reward_title_key = excluded.reward_title_key,
					reward_money = excluded.reward_money,
					icon_item = excluded.icon_item
			""")) {
				ps.setString(1, key);
				ps.setString(2, title.trim());
				ps.setString(3, desc);
				ps.setString(4, rTitle);
				ps.setLong(5, money);
				ps.setString(6, icon);
				ps.setLong(7, System.currentTimeMillis());
				ps.executeUpdate();
			}
			return new Result(true, "업적 [" + title.trim() + "] (ID: " + key + ")을(를) 등록했습니다!");
		});
	}

	public Result delete(String rawKey) {
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		return db.inTransaction(conn -> {
			try (PreparedStatement chk = conn.prepareStatement("SELECT is_builtin FROM achievements WHERE ach_key = ?")) {
				chk.setString(1, key);
				try (ResultSet rs = chk.executeQuery()) {
					if (!rs.next()) {
						return new Result(false, "존재하지 않는 업적 ID입니다: " + key);
					}
					if (rs.getInt(1) != 0) {
						return new Result(false, "기본 내장 업적은 삭제할 수 없습니다.");
					}
				}
			}
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM achievements WHERE ach_key = ?")) {
				ps.setString(1, key);
				ps.executeUpdate();
			}
			unlockedCache.values().forEach(set -> set.remove(key));
			return new Result(true, "업적 [" + key + "]을(를) 삭제했습니다.");
		});
	}

	public Set<String> getUnlockedKeys(UUID playerUuid) {
		Set<String> cached = unlockedCache.get(playerUuid);
		if (cached != null) {
			return Set.copyOf(cached);
		}
		Set<String> loaded = db.inTransaction(conn -> {
			Set<String> set = new HashSet<>();
			try (PreparedStatement ps = conn.prepareStatement("SELECT ach_key FROM player_achievements WHERE player_uuid = ?")) {
				ps.setString(1, playerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						set.add(rs.getString(1));
					}
				}
			}
			return set;
		});
		Set<String> conc = ConcurrentHashMap.newKeySet();
		conc.addAll(loaded);
		unlockedCache.put(playerUuid, conc);
		return Set.copyOf(conc);
	}

	public void evictCache(UUID playerUuid) {
		unlockedCache.remove(playerUuid);
	}

	public void onPlayerQuit(UUID playerUuid) {
		flushPlayerMineCount(playerUuid);
		peakAirY.remove(playerUuid);
		recentLadderPlace.remove(playerUuid);
		legendInvulnerableUntil.remove(playerUuid);
	}

	// =========================================================================
	// Persistent Stat Helpers
	// =========================================================================

	public long getStat(UUID playerUuid, String statKey) {
		if (playerUuid == null || statKey == null) return 0L;
		Map<String, Long> map = statCache.computeIfAbsent(playerUuid, this::loadStatsForPlayer);
		return map.getOrDefault(statKey, 0L);
	}

	private Map<String, Long> loadStatsForPlayer(UUID playerUuid) {
		Map<String, Long> map = new ConcurrentHashMap<>();
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("SELECT stat_key, value FROM player_ach_stats WHERE player_uuid = ?")) {
				ps.setString(1, playerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						map.put(rs.getString(1), rs.getLong(2));
					}
				}
			}
		});
		return map;
	}

	public long setStat(UUID playerUuid, String statKey, long value) {
		if (playerUuid == null || statKey == null) return 0L;
		long safe = Math.max(0L, value);
		Map<String, Long> map = statCache.computeIfAbsent(playerUuid, this::loadStatsForPlayer);
		map.put(statKey, safe);
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_ach_stats (player_uuid, stat_key, value)
				VALUES (?, ?, ?)
				ON CONFLICT(player_uuid, stat_key) DO UPDATE SET value = excluded.value
			""")) {
				ps.setString(1, playerUuid.toString());
				ps.setString(2, statKey);
				ps.setLong(3, safe);
				ps.executeUpdate();
			}
		});
		return safe;
	}

	public long incrementStat(UUID playerUuid, String statKey, long delta) {
		long next = getStat(playerUuid, statKey) + delta;
		return setStat(playerUuid, statKey, next);
	}

	public void flushAllMineCounts() {
		for (UUID uuid : new ArrayList<>(pendingMineFlush.keySet())) {
			flushPlayerMineCount(uuid);
		}
	}

	private void flushPlayerMineCount(UUID playerUuid) {
		AtomicInteger pending = pendingMineFlush.remove(playerUuid);
		if (pending != null && pending.get() > 0) {
			long current = getStat(playerUuid, STAT_BLOCKS_BROKEN);
			setStat(playerUuid, STAT_BLOCKS_BROKEN, current);
		}
	}

	public Set<String> getCollectedNetheriteTrims(UUID playerUuid) {
		if (playerUuid == null) return Set.of();
		return Set.copyOf(trimCache.computeIfAbsent(playerUuid, this::loadNetheriteTrims));
	}

	// The cache mapping function must never modify trimCache itself.
	private Set<String> loadNetheriteTrims(UUID playerUuid) {
		Set<String> loaded = db.inTransaction(conn -> {
			Set<String> set = new HashSet<>();
			try (PreparedStatement ps = conn.prepareStatement("SELECT trim_slot FROM player_netherite_trims WHERE player_uuid = ?")) {
				ps.setString(1, playerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						set.add(rs.getString(1));
					}
				}
			}
			return set;
		});
		Set<String> conc = ConcurrentHashMap.newKeySet();
		conc.addAll(loaded);
		return conc;
	}

	public int recordNetheriteTrim(UUID playerUuid, String trimSlotKey) {
		if (playerUuid == null || trimSlotKey == null || trimSlotKey.isBlank()) return 0;
		Set<String> set = trimCache.computeIfAbsent(playerUuid, this::loadNetheriteTrims);
		if (set.add(trimSlotKey)) {
			db.inTransactionVoid(conn -> {
				try (PreparedStatement ps = conn.prepareStatement("""
					INSERT OR IGNORE INTO player_netherite_trims (player_uuid, trim_slot)
					VALUES (?, ?)
				""")) {
					ps.setString(1, playerUuid.toString());
					ps.setString(2, trimSlotKey);
					ps.executeUpdate();
				}
			});
		}
		return set.size();
	}

	/**
	 * Returns a human-readable progress string for the /업적 UI lore, or empty string if none.
	 */
	public String getProgressLabel(UUID playerUuid, String achKey) {
		if (playerUuid == null || achKey == null) return "";
		return switch (achKey) {
			case ACH_WITHER_1000 -> "진행도: " + String.format("%,d / %,d 마리", getStat(playerUuid, STAT_WITHER_KILLS), WITHER_KILL_TARGET);
			case ACH_MINE_5M -> "진행도: " + String.format("%,d / %,d 개", getStat(playerUuid, STAT_BLOCKS_BROKEN), MINE_BLOCKS_TARGET);
			case ACH_KILLSTREAK_100 -> "현재 연속 킬: " + getStat(playerUuid, STAT_PVP_KILLSTREAK) + " / " + KILLSTREAK_TARGET;
			case ACH_ALL_TRIM_NETHERITE -> "형판 수집: " + getCollectedNetheriteTrims(playerUuid).size() + " / " + (DEFAULT_TRIM_PATTERN_COUNT * 4);
			case ACH_ANGEL_HEART_MAX -> "추가 체력: +" + getAngelHeartProgress(playerUuid) + " / +" + AngelHeartService.MAX_BONUS_HEARTS + "칸";
			case ACH_ALL_LEGEND -> {
				Set<String> unlocked = getUnlockedKeys(playerUuid);
				long done = REQUIRED_FOR_LEGEND.stream().filter(unlocked::contains).count();
				yield "업적 달성: " + done + " / " + REQUIRED_FOR_LEGEND.size();
			}
			default -> "";
		};
	}

	// =========================================================================
	// Unlocking & Capstone [전설] Check
	// =========================================================================

	/**
	 * Headless atomic unlock (grants money & title reward in a single SQLite transaction, once-only).
	 * Automatically checks if all 12 built-in achievements are unlocked to award [전설] (all_legend).
	 */
	public Optional<AchievementDef> unlockCore(UUID playerUuid, String playerName, String rawKey) {
		if (playerUuid == null) return Optional.empty();
		String key = rawKey == null ? "" : rawKey.trim().toLowerCase();
		Set<String> known = unlockedCache.get(playerUuid);
		if (known != null && known.contains(key)) {
			return Optional.empty();
		}

		AchievementDef unlockedDef = db.inTransaction(conn -> {
			AchievementDef def = null;
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT ach_key, title, description, reward_title_key, reward_money, icon_item, is_builtin, created_at
				FROM achievements WHERE ach_key = ?
			""")) {
				ps.setString(1, key);
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						def = new AchievementDef(
							rs.getString(1), rs.getString(2), rs.getString(3),
							rs.getString(4), rs.getLong(5), rs.getString(6),
							rs.getInt(7) != 0, rs.getLong(8)
						);
					}
				}
			}
			if (def == null) return null;

			try (PreparedStatement ins = conn.prepareStatement("""
				INSERT OR IGNORE INTO player_achievements (player_uuid, ach_key, unlocked_at)
				VALUES (?, ?, ?)
			""")) {
				ins.setString(1, playerUuid.toString());
				ins.setString(2, key);
				ins.setLong(3, System.currentTimeMillis());
				if (ins.executeUpdate() == 0) {
					return null; // Already unlocked
				}
			}

			if (def.rewardMoney() > 0) {
				economy.ensureAccountInternal(conn, playerUuid, playerName == null ? "" : playerName);
				long bal = economy.getBalanceInternal(conn, playerUuid);
				if (Long.MAX_VALUE - bal >= def.rewardMoney()) {
					economy.updateBalanceInternal(conn, playerUuid, bal + def.rewardMoney());
					economy.auditInternal(conn, playerUuid.toString(), null, "ACHIEVEMENT", def.rewardMoney(), "ach:" + key);
				}
			}
			if (def.rewardTitleKey() != null && !def.rewardTitleKey().isBlank()) {
				if (!titles.grantTitleInternal(conn, playerUuid, def.rewardTitleKey(), false)) {
					throw new java.sql.SQLException("Achievement reward title missing: " + def.rewardTitleKey());
				}
			}
			return def;
		});

		if (unlockedDef == null) {
			return Optional.empty();
		}

		// Ensure cache is loaded before adding
		getUnlockedKeys(playerUuid);
		unlockedCache.computeIfAbsent(playerUuid, k -> ConcurrentHashMap.newKeySet()).add(key);

		// Auto-check [전설] capstone when any required achievement unlocks
		if (!ACH_ALL_LEGEND.equals(key) && hasCompletedAllRequired(playerUuid)) {
			unlockCore(playerUuid, playerName, ACH_ALL_LEGEND);
		}
		return Optional.of(unlockedDef);
	}

	public boolean hasCompletedAllRequired(UUID playerUuid) {
		Set<String> unlocked = getUnlockedKeys(playerUuid);
		for (String req : REQUIRED_FOR_LEGEND) {
			if (!unlocked.contains(req)) return false;
		}
		return true;
	}

	/**
	 * Unlocks an achievement for a player if not already unlocked, grants rewards atomically, and broadcasts celebration.
	 */
	public Result unlock(ServerPlayer player, String rawKey) {
		if (player == null) return new Result(false, "플레이어를 찾을 수 없습니다.");
		boolean hadLegendBefore = getUnlockedKeys(player.getUUID()).contains(ACH_ALL_LEGEND);
		Optional<AchievementDef> opt = unlockCore(player.getUUID(), player.getName().getString(), rawKey);
		if (opt.isEmpty()) {
			return new Result(false, "이미 달성했거나 존재하지 않는 업적입니다.");
		}
		celebrateUnlock(player, opt.get());

		// If this unlock also just triggered the [전설] capstone, celebrate that too!
		if (!hadLegendBefore && !ACH_ALL_LEGEND.equals(opt.get().key())
			&& getUnlockedKeys(player.getUUID()).contains(ACH_ALL_LEGEND)) {
			getByKey(ACH_ALL_LEGEND).ifPresent(def -> celebrateUnlock(player, def));
		}
		return new Result(true, "업적 [" + opt.get().title() + "] 달성!");
	}

	private void celebrateUnlock(ServerPlayer player, AchievementDef unlockedDef) {
		MinecraftServer server = player.level().getServer();
		TitleService.TitleDef rewardTitle = unlockedDef.rewardTitleKey() != null
			? titles.getTitleDef(unlockedDef.rewardTitleKey()).orElse(null)
			: null;

		// Anonymous server-wide announcement (does NOT reveal achiever's nickname)
		MutableComponent serverBroadcast = Component.empty()
			.append(Component.literal("★ [업적 달성!] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
			.append(Component.literal("서버에 업적 [").withStyle(ChatFormatting.YELLOW))
			.append(Component.literal(unlockedDef.title()).withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
			.append(Component.literal("]의 새로운 획득자가 나타났습니다!").withStyle(ChatFormatting.YELLOW));
		if (rewardTitle != null) {
			serverBroadcast.append(Component.literal(" 보상 칭호: ").withStyle(ChatFormatting.GRAY))
				.append(UiTheme.formatTitleComponent(rewardTitle));
		}

		if (server != null) {
			server.getPlayerList().broadcastSystemMessage(serverBroadcast, false);
		} else {
			player.sendSystemMessage(serverBroadcast);
		}
		player.sendSystemMessage(Component.literal("★ [업적 달성!] 업적 [" + unlockedDef.title() + "]을(를) 달성했습니다!")
			.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
		if (unlockedDef.rewardMoney() > 0) {
			player.sendSystemMessage(Component.literal("✦ 업적 보상: " + EconomyService.formatMoney(unlockedDef.rewardMoney()) + " 지급!").withStyle(ChatFormatting.GREEN));
		}
		if (rewardTitle != null) {
			player.sendSystemMessage(Component.literal("✦ 칭호 보상 획득! /칭호 명령어로 장착할 수 있습니다.").withStyle(ChatFormatting.AQUA));
		}

		UiTheme.playPrivateSound(player, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
		player.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1.0, player.getZ(), 40, 0.7, 0.8, 0.7, 0.2);
	}

	// =========================================================================
	// [전설] Title Passive: 1x Resurrection + 5s Full Invulnerability (24h CD)
	// =========================================================================

	public boolean hasLegendTitleEquipped(UUID playerUuid) {
		if (playerUuid == null) return false;
		return titles.getEquippedTitle(playerUuid)
			.map(t -> TITLE_LEGEND_MASTER.equals(t.key()))
			.orElse(false);
	}

	public long getLegendReviveCooldownRemainingMs(UUID playerUuid) {
		if (playerUuid == null) return 0L;
		long until = getStat(playerUuid, STAT_LEGEND_REVIVE_UNTIL);
		long rem = until - System.currentTimeMillis();
		return Math.max(0L, rem);
	}

	public boolean isLegendInvulnerable(UUID playerUuid) {
		if (playerUuid == null) return false;
		Long until = legendInvulnerableUntil.get(playerUuid);
		if (until == null) return false;
		if (until <= System.currentTimeMillis()) {
			legendInvulnerableUntil.remove(playerUuid);
			return false;
		}
		return true;
	}

	/**
	 * Headless core check/consumption of the 24h Legend revive cooldown.
	 * Returns true if the player has [전설] equipped and cooldown is ready (sets 24h CD + 5s invuln).
	 */
	public boolean consumeLegendReviveCore(UUID playerUuid) {
		if (!hasLegendTitleEquipped(playerUuid)) return false;
		if (getLegendReviveCooldownRemainingMs(playerUuid) > 0L) return false;
		long now = System.currentTimeMillis();
		setStat(playerUuid, STAT_LEGEND_REVIVE_UNTIL, now + LEGEND_REVIVE_COOLDOWN_MS);
		legendInvulnerableUntil.put(playerUuid, now + LEGEND_INVULN_DURATION_MS);
		return true;
	}

	/**
	 * Called from ServerLivingEntityEvents.ALLOW_DEATH.
	 * Returns true if the player was revived (caller must return false to cancel death).
	 */
	public boolean tryLegendRevive(ServerPlayer player) {
		if (player == null || player.isCreative() || player.isSpectator()) return false;
		if (!consumeLegendReviveCore(player.getUUID())) return false;

		player.setHealth(player.getMaxHealth());
		player.clearFire();
		player.removeAllEffects();
		player.fallDistance = 0.0f;

		// Totem visual & sound effect
		player.level().broadcastEntityEvent(player, (byte) 35);
		player.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1.0, player.getZ(), 60, 0.7, 0.9, 0.7, 0.25);
		UiTheme.playPrivateSound(player, SoundEvents.TOTEM_USE, 1.0f, 1.0f);

		// Bottom actionbar message: "전설이 된 자는 쉽게 쓰러지지 않습니다."
		Component msg = Component.literal("✦ 전설이 된 자는 쉽게 쓰러지지 않습니다. ")
			.withStyle(Style.EMPTY.withColor(0xFFD700).withBold(true))
			.append(Component.literal("(5초 완전 무적)").withStyle(Style.EMPTY.withColor(0x38BDF8).withBold(true)));
		player.connection.send(new ClientboundSetActionBarTextPacket(msg));
		player.sendSystemMessage(Component.literal("✦ [전설] 칭호 효과 발동! 부활 및 5초간 완전 무적 상태가 됩니다. (쿨타임 24시간)")
			.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
		return true;
	}

	public static String formatCooldownShort(long remMs) {
		if (remMs <= 0L) return "준비 완료";
		long totalSec = (remMs + 999L) / 1000L;
		long hours = totalSec / 3600L;
		long mins = (totalSec % 3600L) / 60L;
		long secs = totalSec % 60L;
		if (hours > 0) return hours + "시간 " + mins + "분";
		if (mins > 0) return mins + "분 " + secs + "초";
		return secs + "초";
	}

	// =========================================================================
	// [워든 대항마] Title Passive: Darkness Immunity + 5x Damage vs Warden (10% on Wither kill)
	// =========================================================================

	public boolean hasWardenNemesisEquipped(UUID playerUuid) {
		if (playerUuid == null) return false;
		return titles.getEquippedTitle(playerUuid)
			.map(t -> TITLE_WARDEN_NEMESIS.equals(t.key()))
			.orElse(false);
	}

	public static boolean isWardenNemesisEquipped(UUID playerUuid) {
		AchievementService inst = INSTANCE;
		return inst != null && inst.hasWardenNemesisEquipped(playerUuid);
	}

	/** Atomic headless Wither-drop check: exact 10%, no regrant or accidental equip. */
	public boolean tryGrantWardenNemesisCore(UUID uuid, double roll) {
		if (uuid == null || !Double.isFinite(roll) || roll < 0 || roll >= WARDEN_NEMESIS_WITHER_DROP_CHANCE) return false;
		return db.inTransaction(conn -> {
			if (titles.hasTitleInternal(conn, uuid, TITLE_WARDEN_NEMESIS)) return false;
			return titles.grantTitleInternal(conn, uuid, TITLE_WARDEN_NEMESIS, false);
		});
	}

	public boolean tryGrantWardenNemesisOnWitherKill(ServerPlayer killer) {
		if (killer == null || killer.isCreative() || killer.isSpectator()) return false;
		if (!tryGrantWardenNemesisCore(killer.getUUID(), java.util.concurrent.ThreadLocalRandom.current().nextDouble())) return false;
		UiTheme.playPrivateSound(killer, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.15f);
		killer.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, killer.getX(), killer.getY() + 1.0, killer.getZ(), 35, 0.6, 0.7, 0.6, 0.15);
		killer.sendSystemMessage(Component.literal("✦ [칭호 획득!] 위더 처치로 [워든 대항마] 칭호를 획득했습니다! (장착 시 어둠 면역 + 워든 피해 5배, /칭호 로 장착)")
			.withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
		return true;
	}

	// =========================================================================
	// Built-in Triggers (12 Achievements)
	// =========================================================================

	// 1. Warden bare-handed (solo from start to finish, empty hand direct melee only; potion buffs allowed)
	public void recordWardenDamage(Warden warden, DamageSource source) {
		if (warden == null || source == null) return;
		UUID attackerUuid = null;
		boolean validHit = false;
		if (source.getEntity() instanceof ServerPlayer sp
			&& !sp.isCreative()
			&& !sp.isSpectator()
			&& source.isDirect()
			&& source.is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
			&& sp.getMainHandItem().isEmpty()) {
			attackerUuid = sp.getUUID();
			validHit = true;
		}
		recordWardenDamageCore(warden.getUUID(), attackerUuid, validHit);
	}

	public void recordWardenDamageCore(UUID wardenUuid, UUID attackerUuid, boolean validBarehandHit) {
		if (wardenUuid == null) return;
		WardenFightRecord rec = wardenFights.computeIfAbsent(wardenUuid, k -> new WardenFightRecord());
		synchronized (rec) {
			if (!validBarehandHit || attackerUuid == null) {
				rec.disqualified = true;
				return;
			}
			if (rec.soleAttacker == null) {
				rec.soleAttacker = attackerUuid;
			} else if (!rec.soleAttacker.equals(attackerUuid)) {
				rec.disqualified = true;
			}
		}
	}

	public boolean isWardenEligibleForBarehand(UUID wardenUuid, UUID killerUuid) {
		if (wardenUuid == null || killerUuid == null) return false;
		WardenFightRecord rec = wardenFights.remove(wardenUuid);
		if (rec == null) return false;
		synchronized (rec) {
			return !rec.disqualified && killerUuid.equals(rec.soleAttacker);
		}
	}

	public void clearWardenFight(UUID wardenUuid) {
		if (wardenUuid != null) {
			wardenFights.remove(wardenUuid);
		}
	}

	public void checkWardenBarehand(ServerPlayer killer, LivingEntity victim, DamageSource source) {
		if (!(victim instanceof Warden warden)) return;
		if (killer == null || source == null
			|| killer.isCreative() || killer.isSpectator()
			|| !killer.getMainHandItem().isEmpty()
			|| !source.isDirect() || !source.is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)) {
			clearWardenFight(warden.getUUID());
			return;
		}
		// AFTER_DAMAGE is not guaranteed for fatal damage. Record the lethal hit as well.
		recordWardenDamage(warden, source);
		if (isWardenEligibleForBarehand(warden.getUUID(), killer.getUUID())) {
			unlock(killer, ACH_WARDEN_BAREHAND);
		}
	}

	// 2. Full 4-tier Netherite Beacon
	public void checkNetheriteBeacon(ServerPlayer player, ServerLevel level, BlockPos pos) {
		if (player == null || level == null || pos == null) return;
		if (player.isCreative() || player.isSpectator()) return;
		if (getUnlockedKeys(player.getUUID()).contains(ACH_NETHERITE_BEACON)) return;

		if (level.getBlockState(pos).is(Blocks.BEACON)) {
			if (isFullNetheritePyramid(level, pos)) {
				unlock(player, ACH_NETHERITE_BEACON);
			}
			return;
		}

		if (level.getBlockState(pos).is(Blocks.NETHERITE_BLOCK)) {
			for (int dy = 1; dy <= 4; dy++) {
				for (int dx = -dy; dx <= dy; dx++) {
					for (int dz = -dy; dz <= dy; dz++) {
						BlockPos candidate = pos.offset(dx, dy, dz);
						if (level.getBlockState(candidate).is(Blocks.BEACON) && isFullNetheritePyramid(level, candidate)) {
							unlock(player, ACH_NETHERITE_BEACON);
							return;
						}
					}
				}
			}
		}
	}

	private static boolean isFullNetheritePyramid(ServerLevel level, BlockPos beaconPos) {
		for (int layer = 1; layer <= 4; layer++) {
			int y = beaconPos.getY() - layer;
			for (int dx = -layer; dx <= layer; dx++) {
				for (int dz = -layer; dz <= layer; dz++) {
					if (!level.getBlockState(new BlockPos(beaconPos.getX() + dx, y, beaconPos.getZ() + dz)).is(Blocks.NETHERITE_BLOCK)) {
						return false;
					}
				}
			}
		}
		return true;
	}

	// 3. 10M wealth
	public void checkWealth10M(ServerPlayer player) {
		if (player == null) return;
		if (getUnlockedKeys(player.getUUID()).contains(ACH_WEALTH_10M)) return;
		long bal = economy.getBalance(player.getUUID());
		if (bal >= WEALTH_TARGET) {
			unlock(player, ACH_WEALTH_10M);
		}
	}

	// 4 & 5 & 8. Inventory scan: Diamond blocks 1728, Iron blocks 1728, All-trim Netherite armor full sets
	public void checkInventoryAchievements(ServerPlayer player) {
		if (player == null || player.isCreative() || player.isSpectator()) return;
		UUID uuid = player.getUUID();
		Set<String> unlocked = getUnlockedKeys(uuid);
		boolean needDia = !unlocked.contains(ACH_DIAMOND_BLOCKS_1728);
		boolean needIron = !unlocked.contains(ACH_IRON_BLOCKS_1728);
		boolean needTrims = !unlocked.contains(ACH_ALL_TRIM_NETHERITE);
		if (!needDia && !needIron && !needTrims) return;

		int diaCount = 0;
		int ironCount = 0;

		List<ItemStack> allStacks = new ArrayList<>();
		var inv = player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty()) {
				allStacks.add(st);
				ItemContainerContents container = st.get(DataComponents.CONTAINER);
				if (container != null) {
					container.nonEmptyItems().forEach(tpl -> allStacks.add(tpl.create()));
				}
			}
		}
		for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
			ItemStack eq = player.getItemBySlot(slot);
			if (!eq.isEmpty()) allStacks.add(eq);
		}

		for (ItemStack st : allStacks) {
			Item item = st.getItem();
			if (needDia && item == Items.DIAMOND_BLOCK) {
				diaCount += st.getCount();
			} else if (needIron && item == Items.IRON_BLOCK) {
				ironCount += st.getCount();
			}
			if (needTrims) {
				String piece = netheriteArmorPieceName(item);
				if (piece != null) {
					ArmorTrim trim = st.get(DataComponents.TRIM);
					if (trim != null) {
						trim.pattern().unwrapKey().ifPresent(rk ->
							recordNetheriteTrim(uuid, rk.identifier().toString() + ":" + piece)
						);
					}
				}
			}
		}

		if (needDia && diaCount >= BLOCK_HOARD_TARGET) {
			unlock(player, ACH_DIAMOND_BLOCKS_1728);
		}
		if (needIron && ironCount >= BLOCK_HOARD_TARGET) {
			unlock(player, ACH_IRON_BLOCKS_1728);
		}
		if (needTrims) {
			int totalPatterns = DEFAULT_TRIM_PATTERN_COUNT;
			try {
				int regCount = (int) player.level().registryAccess().lookupOrThrow(Registries.TRIM_PATTERN).listElements().count();
				if (regCount > 0) totalPatterns = regCount;
			} catch (Exception ignored) {
			}
			if (getCollectedNetheriteTrims(uuid).size() >= totalPatterns * 4) {
				unlock(player, ACH_ALL_TRIM_NETHERITE);
			}
		}
	}

	private static String netheriteArmorPieceName(Item item) {
		if (item == Items.NETHERITE_HELMET) return "helmet";
		if (item == Items.NETHERITE_CHESTPLATE) return "chestplate";
		if (item == Items.NETHERITE_LEGGINGS) return "leggings";
		if (item == Items.NETHERITE_BOOTS) return "boots";
		return null;
	}

	// 6. Wither 1,000 cumulative kills
	public void recordWitherKill(ServerPlayer killer, LivingEntity victim) {
		if (killer == null || !(victim instanceof WitherBoss)) return;
		if (killer.isCreative() || killer.isSpectator()) return;
		long count = incrementStat(killer.getUUID(), STAT_WITHER_KILLS, 1L);
		if (count >= WITHER_KILL_TARGET) {
			unlock(killer, ACH_WITHER_1000);
		}
	}

	public long recordWitherKillCore(UUID playerUuid, String playerName, long countDelta) {
		long total = incrementStat(playerUuid, STAT_WITHER_KILLS, countDelta);
		if (total >= WITHER_KILL_TARGET) {
			unlockCore(playerUuid, playerName, ACH_WITHER_1000);
		}
		return total;
	}

	// 7. 5,000,000 cumulative blocks broken (batched in memory, flushed every 100 blocks or 60s/quit)
	public void recordBlockBroken(ServerPlayer player) {
		if (player == null || player.isCreative() || player.isSpectator()) return;
		UUID uuid = player.getUUID();
		Map<String, Long> map = statCache.computeIfAbsent(uuid, this::loadStatsForPlayer);
		long next = map.merge(STAT_BLOCKS_BROKEN, 1L, Long::sum);
		int dirty = pendingMineFlush.computeIfAbsent(uuid, k -> new AtomicInteger()).incrementAndGet();
		if (dirty >= 100) {
			pendingMineFlush.get(uuid).set(0);
			setStat(uuid, STAT_BLOCKS_BROKEN, next);
		}
		if (next >= MINE_BLOCKS_TARGET && !getUnlockedKeys(uuid).contains(ACH_MINE_5M)) {
			setStat(uuid, STAT_BLOCKS_BROKEN, next);
			unlock(player, ACH_MINE_5M);
		}
	}

	public long recordBlocksBrokenCore(UUID playerUuid, String playerName, long delta) {
		long total = incrementStat(playerUuid, STAT_BLOCKS_BROKEN, delta);
		if (total >= MINE_BLOCKS_TARGET) {
			unlockCore(playerUuid, playerName, ACH_MINE_5M);
		}
		return total;
	}

	// 9. Ladder clutch from Y >= 300
	public void onLadderPlaced(UUID playerUuid, BlockPos pos) {
		if (playerUuid == null || pos == null) return;
		recentLadderPlace.put(playerUuid, new LadderPlacement(pos, System.currentTimeMillis()));
	}

	public void tickLadderClutch(MinecraftServer server) {
		long now = System.currentTimeMillis();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (player.isCreative() || player.isSpectator() || !player.isAlive()) {
				peakAirY.remove(player.getUUID());
				continue;
			}
			UUID uuid = player.getUUID();
			if (getUnlockedKeys(uuid).contains(ACH_LADDER_CLUTCH_300)) continue;

			if (player.onClimbable()) {
				Double peak = peakAirY.remove(uuid);
				if (peak != null && peak >= LADDER_CLUTCH_MIN_Y && (peak - player.getY()) >= LADDER_CLUTCH_MIN_FALL) {
					BlockPos feet = player.blockPosition();
					boolean onLadder = player.level().getBlockState(feet).is(Blocks.LADDER)
						|| player.level().getBlockState(feet.above()).is(Blocks.LADDER);
					LadderPlacement placed = recentLadderPlace.get(uuid);
					boolean recentlyPlaced = placed != null
						&& (now - placed.placedAtMs() <= 3_000L)
						&& placed.pos().distSqr(feet) <= 9.0;
					if (onLadder && recentlyPlaced) {
						unlock(player, ACH_LADDER_CLUTCH_300);
					}
				}
			} else if (player.onGround() || player.isInWater() || player.isFallFlying() || player.getAbilities().flying) {
				peakAirY.remove(uuid);
			} else {
				double y = player.getY();
				peakAirY.merge(uuid, y, Math::max);
			}
		}
	}

	// 10 & 11. PvP killstreak 100 (without dying) & Giant Slayer (+10M higher fame opponent)
	public void recordPvpKill(ServerPlayer killer, long killerFameBefore, long victimFameBefore) {
		if (killer == null) return;
		UUID uuid = killer.getUUID();
		long streak = incrementStat(uuid, STAT_PVP_KILLSTREAK, 1L);
		if (streak >= KILLSTREAK_TARGET) {
			unlock(killer, ACH_KILLSTREAK_100);
		}
		if (victimFameBefore - killerFameBefore >= GIANT_SLAYER_FAME_DIFF) {
			unlock(killer, ACH_GIANT_SLAYER_10M);
		}
	}

	public long recordPvpKillCore(UUID killerUuid, String killerName, long killerFameBefore, long victimFameBefore) {
		long streak = incrementStat(killerUuid, STAT_PVP_KILLSTREAK, 1L);
		if (streak >= KILLSTREAK_TARGET) {
			unlockCore(killerUuid, killerName, ACH_KILLSTREAK_100);
		}
		if (victimFameBefore - killerFameBefore >= GIANT_SLAYER_FAME_DIFF) {
			unlockCore(killerUuid, killerName, ACH_GIANT_SLAYER_10M);
		}
		return streak;
	}

	public void resetKillstreak(UUID playerUuid) {
		if (playerUuid == null) return;
		if (getStat(playerUuid, STAT_PVP_KILLSTREAK) > 0L) {
			setStat(playerUuid, STAT_PVP_KILLSTREAK, 0L);
		}
	}

	// Angel Heart capstone: use persisted bonus hearts, never temporary health effects.
	private int getAngelHeartProgress(UUID playerUuid) {
		if (playerUuid == null) return 0;
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("SELECT bonus_hearts FROM player_angel_hearts WHERE uuid = ?")) {
				ps.setString(1, playerUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					return rs.next() ? Math.max(0, Math.min(AngelHeartService.MAX_BONUS_HEARTS, rs.getInt(1))) : 0;
				}
			}
		});
	}

	public void checkAngelHeartMax(ServerPlayer player, int bonusHearts) {
		if (player != null && bonusHearts >= AngelHeartService.MAX_BONUS_HEARTS
			&& !getUnlockedKeys(player.getUUID()).contains(ACH_ANGEL_HEART_MAX)) {
			unlock(player, ACH_ANGEL_HEART_MAX);
		}
	}

	public void checkAngelHeartMaxCore(UUID playerUuid, String playerName) {
		if (getAngelHeartProgress(playerUuid) >= AngelHeartService.MAX_BONUS_HEARTS) {
			unlockCore(playerUuid, playerName, ACH_ANGEL_HEART_MAX);
		}
	}

	// 12. Permanent level 300
	public void checkPermLevel300(ServerPlayer player, int level) {
		if (player == null) return;
		if (level >= PERM_LEVEL_TARGET && !getUnlockedKeys(player.getUUID()).contains(ACH_PERM_LEVEL_300)) {
			unlock(player, ACH_PERM_LEVEL_300);
		}
	}

	public void checkPermLevel300Core(UUID playerUuid, String playerName, int level) {
		if (level >= PERM_LEVEL_TARGET) {
			unlockCore(playerUuid, playerName, ACH_PERM_LEVEL_300);
		}
	}
}

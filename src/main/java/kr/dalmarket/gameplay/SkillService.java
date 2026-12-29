package kr.dalmarket.gameplay;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.runtime.SidebarHudManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 4 Life Skills (MINING, COMBAT, FARMING, WOODCUTTING):
 * - Max Lv.50, XP curve = 100 * level
 * - 5% proc bonus = level * 2 달빛 (1s cooldown + 5,000 달빛/day KST cap)
 * - Level-up reward = newLevel * 50 달빛
 * - Silk Touch ignored on ores; mature crops check for FARMING
 */
public final class SkillService {
	public static final int MAX_LEVEL = 50;
	public static final double PROC_CHANCE = 0.05;
	public static final long PROC_COOLDOWN_MS = 1_000L;
	public static final long DAILY_BONUS_CAP = 5_000L;

	public enum SkillType {
		MINING("채광", "광석과 돌을 채굴하여 숙련도를 높입니다.", Items.DIAMOND_PICKAXE, 0x60A5FA),
		COMBAT("전투", "적대적 몬스터를 토벌하여 전투력을 높입니다.", Items.DIAMOND_SWORD, 0xFB7185),
		FARMING("농사", "다 자란 농작물을 수확하여 수확력을 높입니다.", Items.GOLDEN_HOE, 0x4ADE80),
		WOODCUTTING("벌목", "원목을 벌목하여 목재 채집 숙련도를 높입니다.", Items.DIAMOND_AXE, 0xFACC15);

		public final String label;
		public final String description;
		public final Item iconItem;
		public final int colorRgb;

		SkillType(String label, String description, Item iconItem, int colorRgb) {
			this.label = label;
			this.description = description;
			this.iconItem = iconItem;
			this.colorRgb = colorRgb;
		}
	}

	public record SkillProgress(SkillType type, int level, int xp, int nextLevelXp, long totalXp) {}

	public record SkillGainResult(SkillType type, int xpGained, boolean leveledUp, int newLevel, long levelUpReward, long procBonus) {}

	public record SkillRankEntry(UUID uuid, String name, int totalLevel, long totalXp) {}

	private final DatabaseManager db;
	private final EconomyService economy;
	private final SidebarHudManager sidebar;
	private final Map<UUID, Long> procCooldowns = new ConcurrentHashMap<>();

	public SkillService(DatabaseManager db, EconomyService economy, SidebarHudManager sidebar) {
		this.db = db;
		this.economy = economy;
		this.sidebar = sidebar;
	}

	public static int xpForNextLevel(int level) {
		return 100 * Math.max(1, level);
	}

	public static boolean isMatureCrop(BlockState state) {
		if (state == null) return false;
		Block block = state.getBlock();
		if (block instanceof CropBlock crop) {
			return crop.isMaxAge(state);
		}
		if (block instanceof NetherWartBlock) {
			return state.getValue(NetherWartBlock.AGE) >= 3;
		}
		if (block instanceof CocoaBlock) {
			return state.getValue(CocoaBlock.AGE) >= 2;
		}
		if (block instanceof SweetBerryBushBlock) {
			return state.getValue(SweetBerryBushBlock.AGE) >= 3;
		}
		return block == Blocks.MELON || block == Blocks.PUMPKIN;
	}

	public static boolean isLogBlock(BlockState state) {
		return state != null && state.is(BlockTags.LOGS);
	}

	public static boolean isBaseStone(BlockState state) {
		if (state == null) return false;
		return state.is(BlockTags.BASE_STONE_OVERWORLD)
			|| state.is(BlockTags.BASE_STONE_NETHER)
			|| state.is(Blocks.END_STONE)
			|| state.is(Blocks.OBSIDIAN);
	}

	/**
	 * Called from PlayerBlockBreakEvents.AFTER *after* the single QuestService.consumeIfPlayerPlaced check.
	 */
	public void onBlockBroken(ServerPlayer player, BlockState state) {
		if (player == null || state == null) return;
		ItemStack tool = player.getMainHandItem();

		if (QuestService.isOreBlock(state)) {
			if (QuestService.hasSilkTouch(tool)) {
				return; // Silk Touch ignored on ores
			}
			grantXp(player, SkillType.MINING, 15);
			return;
		}
		if (isBaseStone(state)) {
			grantXp(player, SkillType.MINING, 2);
			return;
		}
		if (isLogBlock(state)) {
			grantXp(player, SkillType.WOODCUTTING, 8);
			return;
		}
		if (isMatureCrop(state)) {
			grantXp(player, SkillType.FARMING, 10);
		}
	}

	public void onHostileKilled(ServerPlayer player) {
		if (player == null) return;
		grantXp(player, SkillType.COMBAT, 12);
	}

	public SkillGainResult grantXp(ServerPlayer player, SkillType type, int xpGain) {
		if (player == null || type == null || xpGain <= 0) return null;
		UUID uuid = player.getUUID();
		String name = player.getName().getString();
		long now = System.currentTimeMillis();

		// 5% proc roll gated by 1s cooldown
		boolean tryProc = false;
		Long cdUntil = procCooldowns.get(uuid);
		if ((cdUntil == null || cdUntil <= now) && ThreadLocalRandom.current().nextDouble() < PROC_CHANCE) {
			tryProc = true;
		}

		SkillGainResult res = grantXpCore(uuid, name, type, xpGain, tryProc);
		if (res == null) return null;

		if (res.procBonus() > 0L) {
			procCooldowns.put(uuid, now + PROC_COOLDOWN_MS);
			player.sendSystemMessage(Component.literal("✦ [" + type.label + " 보너스!] +" + EconomyService.formatMoney(res.procBonus()))
				.withStyle(ChatFormatting.GOLD));
			kr.dalmarket.ui.UiTheme.playPrivateSound(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.4f, 1.5f);
		}
		if (res.leveledUp()) {
			player.sendSystemMessage(Component.literal("★ [스킬 레벨업!] [" + type.label + "] Lv." + res.newLevel()
				+ " 달성! 보상 " + EconomyService.formatMoney(res.levelUpReward()) + " 지급!")
				.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
			kr.dalmarket.ui.UiTheme.playPrivateSound(player, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.25f);
			player.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, player.getX(), player.getY() + 1.0, player.getZ(), 20, 0.5, 0.6, 0.5, 0.08);
		}
		if ((res.leveledUp() || res.procBonus() > 0L) && sidebar != null) {
			sidebar.refreshNow(player);
		}
		return res;
	}

	/**
	 * Core atomic SQLite XP/level-up/proc-bonus transaction.
	 */
	public SkillGainResult grantXpCore(UUID uuid, String name, SkillType type, int xpGain, boolean rollProc) {
		if (uuid == null || type == null || xpGain <= 0) return null;
		long now = System.currentTimeMillis();
		String today = QuestService.todayKey();

		return db.inTransaction(conn -> {
			int level = 1;
			int xp = 0;
			long totalXp = 0L;
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT level, xp, total_xp FROM player_skills WHERE uuid = ? AND skill_type = ?")) {
				ps.setString(1, uuid.toString());
				ps.setString(2, type.name());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						level = Math.max(1, Math.min(MAX_LEVEL, rs.getInt(1)));
						xp = Math.max(0, rs.getInt(2));
						totalXp = Math.max(0L, rs.getLong(3));
					}
				}
			}

			int origLevel = level;
			totalXp += xpGain;
			long levelUpReward = 0L;

			if (level < MAX_LEVEL) {
				xp += xpGain;
				while (level < MAX_LEVEL) {
					int needed = xpForNextLevel(level);
					if (xp < needed) break;
					xp -= needed;
					level++;
					levelUpReward += level * 50L;
				}
				if (level >= MAX_LEVEL) {
					xp = 0;
				}
			}

			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_skills (uuid, skill_type, level, xp, total_xp, updated_at)
				VALUES (?, ?, ?, ?, ?, ?)
				ON CONFLICT(uuid, skill_type) DO UPDATE SET
					level = excluded.level,
					xp = excluded.xp,
					total_xp = excluded.total_xp,
					updated_at = excluded.updated_at
			""")) {
				ps.setString(1, uuid.toString());
				ps.setString(2, type.name());
				ps.setInt(3, level);
				ps.setInt(4, xp);
				ps.setLong(5, totalXp);
				ps.setLong(6, now);
				ps.executeUpdate();
			}

			long procBonus = 0L;
			if (rollProc) {
				long rawBonus = level * 2L;
				long earnedToday = getDailyBonusInternal(conn, uuid, today);
				long remaining = Math.max(0L, DAILY_BONUS_CAP - earnedToday);
				procBonus = Math.min(rawBonus, remaining);
				if (procBonus > 0L) {
					try (PreparedStatement ps = conn.prepareStatement("""
						INSERT INTO player_skill_daily_cap (uuid, day_key, bonus_earned)
						VALUES (?, ?, ?)
						ON CONFLICT(uuid, day_key) DO UPDATE SET
							bonus_earned = player_skill_daily_cap.bonus_earned + excluded.bonus_earned
					""")) {
						ps.setString(1, uuid.toString());
						ps.setString(2, today);
						ps.setLong(3, procBonus);
						ps.executeUpdate();
					}
				}
			}

			long totalPayout = levelUpReward + procBonus;
			if (totalPayout > 0L) {
				economy.ensureAccountInternal(conn, uuid, name);
				long bal = economy.getBalanceInternal(conn, uuid);
				economy.updateBalanceInternal(conn, uuid, bal + totalPayout);
				if (levelUpReward > 0L) {
					economy.auditInternal(conn, uuid.toString(), null, "SKILL_LEVELUP", levelUpReward,
						type.name() + " Lv." + level);
				}
				if (procBonus > 0L) {
					economy.auditInternal(conn, uuid.toString(), null, "SKILL_PROC", procBonus,
						type.name() + " Lv." + level);
				}
			}

			return new SkillGainResult(type, xpGain, level > origLevel, level, levelUpReward, procBonus);
		});
	}

	public List<SkillProgress> getPlayerSkills(UUID uuid) {
		return db.inTransaction(conn -> {
			Map<SkillType, SkillProgress> map = new EnumMap<>(SkillType.class);
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT skill_type, level, xp, total_xp FROM player_skills WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						try {
							SkillType st = SkillType.valueOf(rs.getString(1));
							int lvl = Math.max(1, Math.min(MAX_LEVEL, rs.getInt(2)));
							int xp = Math.max(0, rs.getInt(3));
							long totalXp = Math.max(0L, rs.getLong(4));
							map.put(st, new SkillProgress(st, lvl, xp, xpForNextLevel(lvl), totalXp));
						} catch (IllegalArgumentException ignored) {
						}
					}
				}
			}
			List<SkillProgress> out = new ArrayList<>(4);
			for (SkillType st : SkillType.values()) {
				out.add(map.getOrDefault(st, new SkillProgress(st, 1, 0, xpForNextLevel(1), 0L)));
			}
			return out;
		});
	}

	public long getTodayBonusEarned(UUID uuid) {
		String today = QuestService.todayKey();
		return db.inTransaction(conn -> getDailyBonusInternal(conn, uuid, today));
	}

	public List<SkillRankEntry> getTopSkillPlayers(int limit) {
		return db.inTransaction(conn -> {
			List<SkillRankEntry> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT s.uuid, COALESCE(a.name, s.uuid),
				       SUM(s.level) + (4 - COUNT(*)) AS total_lvl,
				       SUM(s.total_xp) AS sum_xp
				FROM player_skills s
				LEFT JOIN accounts a ON a.uuid = s.uuid
				GROUP BY s.uuid
				ORDER BY total_lvl DESC, sum_xp DESC
				LIMIT ?
			""")) {
				ps.setInt(1, Math.max(1, limit));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new SkillRankEntry(
							UUID.fromString(rs.getString(1)),
							rs.getString(2),
							rs.getInt(3),
							rs.getLong(4)
						));
					}
				}
			}
			return out;
		});
	}

	private long getDailyBonusInternal(Connection conn, UUID uuid, String dayKey) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement(
			"SELECT bonus_earned FROM player_skill_daily_cap WHERE uuid = ? AND day_key = ?")) {
			ps.setString(1, uuid.toString());
			ps.setString(2, dayKey);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getLong(1) : 0L;
			}
		}
	}
}

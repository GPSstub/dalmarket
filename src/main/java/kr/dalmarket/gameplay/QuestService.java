package kr.dalmarket.gameplay;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.social.TitleService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Luna's Daily Check-In (7-day KST streak + Day 7 gacha ticket & title)
 * and 3 seeded Daily Quests + All-3-Complete bonus, with anti-exploit guards.
 */
public final class QuestService {
	public static final ZoneId KST = ZoneId.of("Asia/Seoul");
	public static final long[] STREAK_REWARDS = {500L, 750L, 1_000L, 1_250L, 1_500L, 2_000L, 5_000L};
	public static final int ALL_COMPLETE_SLOT = 99;
	public static final long ALL_COMPLETE_BONUS = 500L;
	public static final long MARKET_TRADE_MIN_VALUE = 50L;
	private static final int PLACED_BLOCK_LRU_MAX = 4096;

	public enum QuestType {
		MINE_BLOCKS("블록 채굴", "블록 32개 채굴하기", 32, 400L),
		MINE_ORES("광석 채굴", "광석 8개 채굴하기 (섬세한 손길 제외)", 8, 600L),
		KILL_HOSTILE("몬스터 토벌", "적대적 몹 15마리 처치하기", 15, 500L),
		MARKET_TRADE("상점 거래", "서버 상점 거래 2회 완료 (50달빛 이상)", 2, 350L),
		MARKET_SELL_VALUE("상점 판매액", "서버 상점에 총 500달빛 이상 판매하기", 500, 450L);

		public final String title;
		public final String description;
		public final int target;
		public final long rewardMoney;

		QuestType(String title, String description, int target, long rewardMoney) {
			this.title = title;
			this.description = description;
			this.target = target;
			this.rewardMoney = rewardMoney;
		}
	}

	public record CheckInStatus(boolean checkedInToday, int streak, int totalDays, int nextDayIndex, long nextReward) {}

	public record CheckInResult(boolean success, String message, int newStreak, long moneyReward, boolean grantedTicket, boolean grantedTitle) {}

	public record DailyQuest(int slot, QuestType type, int target, int progress, long rewardMoney, boolean claimed) {
		public boolean isCompleted() {
			return progress >= target;
		}
	}

	public record ClaimResult(boolean success, String message, long rewardMoney) {}

	public record CheckInRankEntry(UUID uuid, String name, int streak, int totalDays) {}

	private final DatabaseManager db;
	private final EconomyService economy;
	private final TitleService titles;

	// Bounded LRU set of recently player-placed block positions (anti-exploit for mining quests)
	private final Map<String, Boolean> recentlyPlacedBlocks = Collections.synchronizedMap(
		new LinkedHashMap<>(256, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
				return size() > PLACED_BLOCK_LRU_MAX;
			}
		}
	);

	public QuestService(DatabaseManager db, EconomyService economy, TitleService titles) {
		this.db = db;
		this.economy = economy;
		this.titles = titles;
	}

	public static String todayKey() {
		return LocalDate.now(KST).toString();
	}

	public static String yesterdayKey() {
		return LocalDate.now(KST).minusDays(1).toString();
	}

	// ---------------- Anti-Exploit Helpers ----------------

	public void markPlayerPlaced(String dimensionId, BlockPos pos) {
		if (dimensionId == null || pos == null) return;
		recentlyPlacedBlocks.put(blockKey(dimensionId, pos), Boolean.TRUE);
	}

	public boolean consumeIfPlayerPlaced(String dimensionId, BlockPos pos) {
		if (dimensionId == null || pos == null) return false;
		return recentlyPlacedBlocks.remove(blockKey(dimensionId, pos)) != null;
	}

	private static String blockKey(String dim, BlockPos pos) {
		return dim + ":" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
	}

	public static boolean isOreBlock(BlockState state) {
		if (state == null) return false;
		String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
		return path.endsWith("_ore") || path.equals("ancient_debris") || path.equals("gilded_blackstone");
	}

	public static boolean hasSilkTouch(ItemStack tool) {
		if (tool == null || tool.isEmpty()) return false;
		var enchants = EnchantmentHelper.getEnchantmentsForCrafting(tool);
		for (var holder : enchants.keySet()) {
			if (holder.is(Enchantments.SILK_TOUCH)) {
				return enchants.getLevel(holder) > 0;
			}
		}
		return false;
	}

	// ---------------- 7-Day Check-In ----------------

	public CheckInStatus getCheckInStatus(UUID uuid) {
		String today = todayKey();
		String yesterday = yesterdayKey();
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT last_day_key, streak, total_days FROM player_checkin WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						String lastDay = rs.getString(1);
						int streak = rs.getInt(2);
						int total = rs.getInt(3);
						boolean checkedToday = today.equals(lastDay);
						int nextDay;
						if (checkedToday) {
							nextDay = streak;
						} else if (yesterday.equals(lastDay)) {
							nextDay = (streak % 7) + 1;
						} else {
							nextDay = 1;
						}
						return new CheckInStatus(checkedToday, streak, total, nextDay, STREAK_REWARDS[nextDay - 1]);
					}
				}
			}
			return new CheckInStatus(false, 0, 0, 1, STREAK_REWARDS[0]);
		});
	}

	public CheckInResult checkIn(UUID uuid, String name) {
		String today = todayKey();
		String yesterday = yesterdayKey();
		long now = System.currentTimeMillis();
		return db.inTransaction(conn -> {
			String lastDay = null;
			int prevStreak = 0;
			int prevTotal = 0;
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT last_day_key, streak, total_days FROM player_checkin WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						lastDay = rs.getString(1);
						prevStreak = rs.getInt(2);
						prevTotal = rs.getInt(3);
					}
				}
			}
			if (today.equals(lastDay)) {
				return new CheckInResult(false, "오늘 이미 출석 체크를 완료했습니다! 내일(KST 00:00) 다시 방문해 주세요.", prevStreak, 0L, false, false);
			}

			int newStreak = yesterday.equals(lastDay) ? ((prevStreak % 7) + 1) : 1;
			int newTotal = prevTotal + 1;
			long reward = STREAK_REWARDS[newStreak - 1];

			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_checkin (uuid, last_day_key, streak, total_days, updated_at)
				VALUES (?, ?, ?, ?, ?)
				ON CONFLICT(uuid) DO UPDATE SET
					last_day_key = excluded.last_day_key,
					streak = excluded.streak,
					total_days = excluded.total_days,
					updated_at = excluded.updated_at
			""")) {
				ps.setString(1, uuid.toString());
				ps.setString(2, today);
				ps.setInt(3, newStreak);
				ps.setInt(4, newTotal);
				ps.setLong(5, now);
				ps.executeUpdate();
			}

			economy.ensureAccountInternal(conn, uuid, name);
			long bal = economy.getBalanceInternal(conn, uuid);
			economy.updateBalanceInternal(conn, uuid, bal + reward);
			economy.auditInternal(conn, uuid.toString(), null, "DAILY_CHECKIN", reward, "day=" + today + " streak=" + newStreak);

			boolean grantedTicket = false;
			boolean grantedTitle = false;
			if (newStreak == 7) {
				try (PreparedStatement ps = conn.prepareStatement("""
					INSERT INTO player_gacha_stats (uuid, pity_count, total_pulls, free_tickets, updated_at)
					VALUES (?, 0, 0, 1, ?)
					ON CONFLICT(uuid) DO UPDATE SET
						free_tickets = player_gacha_stats.free_tickets + 1,
						updated_at = excluded.updated_at
				""")) {
					ps.setString(1, uuid.toString());
					ps.setLong(2, now);
					ps.executeUpdate();
				}
				grantedTicket = true;

				if (!titles.hasTitleInternal(conn, uuid, "luna_devotee")) {
					titles.grantTitleInternal(conn, uuid, "luna_devotee", false);
					grantedTitle = true;
				}
			}

			StringBuilder msg = new StringBuilder();
			msg.append(newStreak).append("일차 출석 완료! ").append(EconomyService.formatMoney(reward)).append(" 지급");
			if (grantedTicket) msg.append(" + 무료 뽑기 티켓 1장");
			if (grantedTitle) msg.append(" + 칭호 [루나의 단골]");
			return new CheckInResult(true, msg.toString(), newStreak, reward, grantedTicket, grantedTitle);
		});
	}

	// ---------------- Daily Quests ----------------

	public List<DailyQuest> getTodayQuests(UUID uuid) {
		String today = todayKey();
		return db.inTransaction(conn -> {
			ensureTodayQuestsInternal(conn, uuid, today);
			return loadTodayQuestsInternal(conn, uuid, today);
		});
	}

	public boolean isAllBonusClaimed(UUID uuid) {
		String today = todayKey();
		return db.inTransaction(conn -> isSlotClaimedInternal(conn, uuid, today, ALL_COMPLETE_SLOT));
	}

	public int getCompletedCount(UUID uuid) {
		List<DailyQuest> list = getTodayQuests(uuid);
		int count = 0;
		for (DailyQuest q : list) {
			if (q.isCompleted()) count++;
		}
		return count;
	}

	/**
	 * Advances progress for matching daily quest(s) today.
	 * @return list of quests that JUST transitioned from incomplete to complete.
	 */
	public List<DailyQuest> recordProgress(UUID uuid, QuestType type, int delta) {
		if (delta <= 0) return List.of();
		String today = todayKey();
		return db.inTransaction(conn -> {
			ensureTodayQuestsInternal(conn, uuid, today);
			List<DailyQuest> quests = loadTodayQuestsInternal(conn, uuid, today);
			List<DailyQuest> newlyCompleted = new ArrayList<>();
			for (DailyQuest q : quests) {
				if (q.type() != type || q.isCompleted()) continue;
				int next = Math.min(q.target(), q.progress() + delta);
				try (PreparedStatement ps = conn.prepareStatement("""
					UPDATE player_daily_quests SET progress = ?
					WHERE uuid = ? AND day_key = ? AND slot = ?
				""")) {
					ps.setInt(1, next);
					ps.setString(2, uuid.toString());
					ps.setString(3, today);
					ps.setInt(4, q.slot());
					ps.executeUpdate();
				}
				if (next >= q.target()) {
					newlyCompleted.add(new DailyQuest(q.slot(), q.type(), q.target(), next, q.rewardMoney(), q.claimed()));
				}
			}
			return newlyCompleted;
		});
	}

	public ClaimResult claimQuest(UUID uuid, String name, int slot) {
		String today = todayKey();
		return db.inTransaction(conn -> {
			ensureTodayQuestsInternal(conn, uuid, today);
			DailyQuest target = null;
			for (DailyQuest q : loadTodayQuestsInternal(conn, uuid, today)) {
				if (q.slot() == slot) {
					target = q;
					break;
				}
			}
			if (target == null) {
				return new ClaimResult(false, "퀘스트를 찾을 수 없습니다.", 0L);
			}
			if (!target.isCompleted()) {
				return new ClaimResult(false, "아직 퀘스트를 완료하지 않았습니다. (" + target.progress() + "/" + target.target() + ")", 0L);
			}
			if (target.claimed()) {
				return new ClaimResult(false, "이미 보상을 수령한 퀘스트입니다.", 0L);
			}

			try (PreparedStatement ps = conn.prepareStatement("""
				UPDATE player_daily_quests SET claimed = 1
				WHERE uuid = ? AND day_key = ? AND slot = ? AND claimed = 0
			""")) {
				ps.setString(1, uuid.toString());
				ps.setString(2, today);
				ps.setInt(3, slot);
				if (ps.executeUpdate() == 0) {
					return new ClaimResult(false, "이미 보상을 수령했습니다.", 0L);
				}
			}

			economy.ensureAccountInternal(conn, uuid, name);
			long bal = economy.getBalanceInternal(conn, uuid);
			economy.updateBalanceInternal(conn, uuid, bal + target.rewardMoney());
			economy.auditInternal(conn, uuid.toString(), null, "DAILY_QUEST", target.rewardMoney(),
				today + " " + target.type().name());

			return new ClaimResult(true, "[" + target.type().title + "] 보상 " + EconomyService.formatMoney(target.rewardMoney()) + "을(를) 수령했습니다!", target.rewardMoney());
		});
	}

	public ClaimResult claimAllBonus(UUID uuid, String name) {
		String today = todayKey();
		return db.inTransaction(conn -> {
			ensureTodayQuestsInternal(conn, uuid, today);
			List<DailyQuest> quests = loadTodayQuestsInternal(conn, uuid, today);
			if (quests.size() < 3 || quests.stream().anyMatch(q -> !q.isCompleted())) {
				return new ClaimResult(false, "오늘의 일일 퀘스트 3개를 모두 완료해야 보너스를 받을 수 있습니다!", 0L);
			}
			if (isSlotClaimedInternal(conn, uuid, today, ALL_COMPLETE_SLOT)) {
				return new ClaimResult(false, "오늘의 올클리어 보너스를 이미 수령했습니다.", 0L);
			}

			// Atomic insert for slot=99
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT OR IGNORE INTO player_daily_quests (uuid, day_key, slot, quest_type, target, progress, reward_money, claimed)
				VALUES (?, ?, ?, 'ALL_BONUS', 3, 3, ?, 1)
			""")) {
				ps.setString(1, uuid.toString());
				ps.setString(2, today);
				ps.setInt(3, ALL_COMPLETE_SLOT);
				ps.setLong(4, ALL_COMPLETE_BONUS);
				if (ps.executeUpdate() == 0) {
					return new ClaimResult(false, "오늘의 올클리어 보너스를 이미 수령했습니다.", 0L);
				}
			}

			economy.ensureAccountInternal(conn, uuid, name);
			long bal = economy.getBalanceInternal(conn, uuid);
			economy.updateBalanceInternal(conn, uuid, bal + ALL_COMPLETE_BONUS);
			economy.auditInternal(conn, uuid.toString(), null, "DAILY_QUEST_BONUS", ALL_COMPLETE_BONUS, today);

			return new ClaimResult(true, "일일 퀘스트 올클리어 보너스 " + EconomyService.formatMoney(ALL_COMPLETE_BONUS) + "을(를) 수령했습니다!", ALL_COMPLETE_BONUS);
		});
	}

	public int pruneOldQuests(int keepDays) {
		String cutoff = LocalDate.now(KST).minusDays(Math.max(1, keepDays)).toString();
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM player_daily_quests WHERE day_key < ?")) {
				ps.setString(1, cutoff);
				return ps.executeUpdate();
			}
		});
	}

	public List<CheckInRankEntry> getTopCheckInStreaks(int limit) {
		return db.inTransaction(conn -> {
			List<CheckInRankEntry> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT c.uuid, COALESCE(a.name, c.uuid), c.streak, c.total_days
				FROM player_checkin c
				LEFT JOIN accounts a ON a.uuid = c.uuid
				WHERE c.total_days > 0
				ORDER BY c.streak DESC, c.total_days DESC, c.updated_at ASC
				LIMIT ?
			""")) {
				ps.setInt(1, Math.max(1, limit));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new CheckInRankEntry(
							UUID.fromString(rs.getString(1)),
							rs.getString(2),
							rs.getInt(3),
							rs.getInt(4)
						));
					}
				}
			}
			return out;
		});
	}

	private void ensureTodayQuestsInternal(Connection conn, UUID uuid, String today) throws SQLException {
		try (PreparedStatement chk = conn.prepareStatement(
			"SELECT COUNT(*) FROM player_daily_quests WHERE uuid = ? AND day_key = ? AND slot < 3")) {
			chk.setString(1, uuid.toString());
			chk.setString(2, today);
			try (ResultSet rs = chk.executeQuery()) {
				if (rs.next() && rs.getInt(1) >= 3) return;
			}
		}

		List<QuestType> pool = new ArrayList<>(List.of(QuestType.values()));
		// Deterministic daily shuffle seeded by KST date
		Collections.shuffle(pool, new Random(today.hashCode() * 31_415_927L));
		try (PreparedStatement ps = conn.prepareStatement("""
			INSERT OR IGNORE INTO player_daily_quests (uuid, day_key, slot, quest_type, target, progress, reward_money, claimed)
			VALUES (?, ?, ?, ?, ?, 0, ?, 0)
		""")) {
			for (int slot = 0; slot < 3; slot++) {
				QuestType qt = pool.get(slot);
				ps.setString(1, uuid.toString());
				ps.setString(2, today);
				ps.setInt(3, slot);
				ps.setString(4, qt.name());
				ps.setInt(5, qt.target);
				ps.setLong(6, qt.rewardMoney);
				ps.addBatch();
			}
			ps.executeBatch();
		}
	}

	private List<DailyQuest> loadTodayQuestsInternal(Connection conn, UUID uuid, String today) throws SQLException {
		List<DailyQuest> out = new ArrayList<>(3);
		try (PreparedStatement ps = conn.prepareStatement("""
			SELECT slot, quest_type, target, progress, reward_money, claimed
			FROM player_daily_quests
			WHERE uuid = ? AND day_key = ? AND slot < 3
			ORDER BY slot ASC
		""")) {
			ps.setString(1, uuid.toString());
			ps.setString(2, today);
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					try {
						out.add(new DailyQuest(
							rs.getInt(1),
							QuestType.valueOf(rs.getString(2)),
							rs.getInt(3),
							rs.getInt(4),
							rs.getLong(5),
							rs.getInt(6) != 0
						));
					} catch (IllegalArgumentException ignored) {
					}
				}
			}
		}
		return out;
	}

	private boolean isSlotClaimedInternal(Connection conn, UUID uuid, String today, int slot) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement(
			"SELECT claimed FROM player_daily_quests WHERE uuid = ? AND day_key = ? AND slot = ?")) {
			ps.setString(1, uuid.toString());
			ps.setString(2, today);
			ps.setInt(3, slot);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() && rs.getInt(1) != 0;
			}
		}
	}
}

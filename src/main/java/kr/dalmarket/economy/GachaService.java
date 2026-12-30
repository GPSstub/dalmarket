package kr.dalmarket.economy;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.ui.ItemCodecHelper;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import java.util.function.IntUnaryOperator;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Moonlight Gacha (달빛 뽑기):
 *  - 1 pull = 30,000 달빛 (or 1 free ticket), 5 pulls = 140,000 달빛
 *  - 500ms anti-spam cooldown, 90-pull hard pity for SSR
 *  - SecureRandom with 10,000 basis points (COMMON 57.2%, RARE 30%, EPIC 12%, SSR 0.8%)
 *  - Atomic transaction writing item rewards to mail_box via AuctionService.insertMailInternal
 */
public final class GachaService {
	public static final long SINGLE_COST = 30_000L;
	public static final long MULTI_COST = 140_000L;
	public static final int PITY_HARD = 90;
	public static final long COOLDOWN_MS = 500L;

	public enum Rarity {
		COMMON("일반", 0xCBD5E1, 5720),
		RARE("희귀", 0x60A5FA, 3000),
		EPIC("영웅", 0xC084FC, 1200),
		SSR("전설 SSR", 0xFACC15, 80);

		public final String label;
		public final int colorRgb;
		public final int basisPoints;

		Rarity(String label, int colorRgb, int basisPoints) {
			this.label = label;
			this.colorRgb = colorRgb;
			this.basisPoints = basisPoints;
		}
	}

	private enum RewardKind { MONEY, ITEM, TITLE, SET }
	public static final int EXECUTION_SET_BASIS_POINTS = 1; // 0.01% on EVERY pull, including pity

	private record PoolEntry(
		Rarity rarity,
		String key,
		String label,
		RewardKind kind,
		String itemOrTitleId,
		int count,
		long moneyOrCashback
	) {}

	public record GachaStats(int pityCount, int totalPulls, int freeTickets) {}

	public record PullEntry(
		Rarity rarity,
		String key,
		String label,
		List<Long> mailIds,
		long moneyAwarded,
		boolean duplicateTitleCashback,
		boolean pityTriggered
	) {
		public long mailId() { return mailIds.isEmpty() ? -1L : mailIds.getFirst(); }
	}

	public record PullOutcome(boolean success, String message, List<PullEntry> entries, GachaStats stats, boolean usedTicket) {}

	public record HistoryEntry(Rarity rarity, String rewardLabel, long createdAt) {}

	private static final List<PoolEntry> COMMON_POOL = List.of(
		new PoolEntry(Rarity.COMMON, "money_500", "500 달빛 캐시백", RewardKind.MONEY, null, 0, 500L),
		new PoolEntry(Rarity.COMMON, "iron_16", "철 주괴 x16", RewardKind.ITEM, "minecraft:iron_ingot", 16, 0L),
		new PoolEntry(Rarity.COMMON, "gold_8", "금 주괴 x8", RewardKind.ITEM, "minecraft:gold_ingot", 8, 0L),
		new PoolEntry(Rarity.COMMON, "exp_8", "경험치 병 x8", RewardKind.ITEM, "minecraft:experience_bottle", 8, 0L),
		new PoolEntry(Rarity.COMMON, "gapple_2", "황금 사과 x2", RewardKind.ITEM, "minecraft:golden_apple", 2, 0L)
	);

	private static final List<PoolEntry> RARE_POOL = List.of(
		new PoolEntry(Rarity.RARE, "money_2000", "2,000 달빛 캐시백", RewardKind.MONEY, null, 0, 2_000L),
		new PoolEntry(Rarity.RARE, "diamond_4", "다이아몬드 x4", RewardKind.ITEM, "minecraft:diamond", 4, 0L),
		new PoolEntry(Rarity.RARE, "emerald_16", "에메랄드 x16", RewardKind.ITEM, "minecraft:emerald", 16, 0L),
		new PoolEntry(Rarity.RARE, "ender_pearl_8", "엔더 진주 x8", RewardKind.ITEM, "minecraft:ender_pearl", 8, 0L),
		new PoolEntry(Rarity.RARE, "blaze_rod_6", "블레이즈 막대 x6", RewardKind.ITEM, "minecraft:blaze_rod", 6, 0L)
	);

	private static final List<PoolEntry> EPIC_POOL = List.of(
		new PoolEntry(Rarity.EPIC, "money_5000", "5,000 달빛 캐시백", RewardKind.MONEY, null, 0, 5_000L),
		new PoolEntry(Rarity.EPIC, "diamond_12", "다이아몬드 x12", RewardKind.ITEM, "minecraft:diamond", 12, 0L),
		new PoolEntry(Rarity.EPIC, "totem_1", "불사의 토템 x1", RewardKind.ITEM, "minecraft:totem_of_undying", 1, 0L),
		new PoolEntry(Rarity.EPIC, "shulker_2", "셜커 껍데기 x2", RewardKind.ITEM, "minecraft:shulker_shell", 2, 0L),
		new PoolEntry(Rarity.EPIC, "title_starlight", "칭호 [별빛수집가]", RewardKind.TITLE, "starlight_collector", 1, 3_500L)
	);

	private static final List<PoolEntry> SSR_POOL = List.of(
		new PoolEntry(Rarity.SSR, "money_15000", "15,000 달빛 잭팟", RewardKind.MONEY, null, 0, 15_000L),
		new PoolEntry(Rarity.SSR, "netherite_2", "네더라이트 주괴 x2", RewardKind.ITEM, "minecraft:netherite_ingot", 2, 0L),
		new PoolEntry(Rarity.SSR, "enchanted_gapple_2", "마법이 부여된 황금 사과 x2", RewardKind.ITEM, "minecraft:enchanted_golden_apple", 2, 0L),
		new PoolEntry(Rarity.SSR, "title_moonlight", "칭호 [달빛의 축복]", RewardKind.TITLE, "moonlight_blessed", 1, 10_000L),
		new PoolEntry(Rarity.SSR, "angel_heart", "천사의 심장 x1", RewardKind.ITEM, "dalmarket:angel_heart", 1, 0L)
	);

	private static final PoolEntry EXECUTION_SET = new PoolEntry(Rarity.SSR, "execution_set", "척살 세트", RewardKind.SET, null, 4, 0L);
	private static final List<String> EXECUTION_PIECES = List.of("helmet","chestplate","leggings","boots");
	private static final List<String> EXECUTION_NAMES = List.of("척살의 투구","척살의 흉갑","척살의 레깅스","척살의 부츠");

	static boolean isExecutionSetRoll(int roll) { return roll >= 0 && roll < EXECUTION_SET_BASIS_POINTS; }

	private static String encodeExecutionPiece(String id, String name, HolderLookup.Provider registries) {
		if (registries == null) {
			// Deterministic headless representation used by DB-only tests; game path uses actual ItemStack codec.
			return "{id:\"" + id + "\",count:1,components:{\"minecraft:unbreakable\":{},\"minecraft:enchantments\":{\"minecraft:protection\":10,\"minecraft:fire_protection\":10,\"minecraft:blast_protection\":10,\"minecraft:projectile_protection\":10}}}";
		}
		ItemStack stack = new ItemStack(ItemCodecHelper.resolveItem(id));
		stack.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(Style.EMPTY.withColor(0xB91C1C).withItalic(false).withBold(true)));
		var lookup = registries.lookupOrThrow(Registries.ENCHANTMENT);
		EnchantmentHelper.updateEnchantments(stack, mutable -> {
			for (var key : List.of(Enchantments.PROTECTION, Enchantments.FIRE_PROTECTION,
				Enchantments.BLAST_PROTECTION, Enchantments.PROJECTILE_PROTECTION)) {
				mutable.set(lookup.getOrThrow(key), 10);
			}
		});
		String snbt = ItemCodecHelper.encode(stack, registries);
		if (snbt.equals("{}")) throw new IllegalStateException("Unable to encode execution set: " + id);
		return snbt;
	}

	private final DatabaseManager db;
	private final EconomyService economy;
	private final AuctionService auction;
	private final TitleService titles;
	private final IntUnaryOperator rng;
	private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

	public GachaService(DatabaseManager db, EconomyService economy, AuctionService auction, TitleService titles) {
		this(db, economy, auction, titles, new SecureRandom()::nextInt);
	}
	GachaService(DatabaseManager db, EconomyService economy, AuctionService auction, TitleService titles, IntUnaryOperator rng) {
		this.rng = rng;
		this.db = db;
		this.economy = economy;
		this.auction = auction;
		this.titles = titles;
	}

	public GachaStats getStats(UUID uuid) {
		return db.inTransaction(conn -> loadStatsInternal(conn, uuid));
	}

	public List<HistoryEntry> getRecentHistory(UUID uuid, int limit) {
		return db.inTransaction(conn -> {
			List<HistoryEntry> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT rarity, reward_label, created_at
				FROM gacha_history
				WHERE uuid = ?
				ORDER BY id DESC
				LIMIT ?
			""")) {
				ps.setString(1, uuid.toString());
				ps.setInt(2, Math.max(1, Math.min(20, limit)));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						try {
							out.add(new HistoryEntry(Rarity.valueOf(rs.getString(1)), rs.getString(2), rs.getLong(3)));
						} catch (IllegalArgumentException ignored) {
						}
					}
				}
			}
			return out;
		});
	}

	public PullOutcome pull(UUID uuid, String name, int count, boolean useTicketIfAvailable) {
		return pull(uuid,name,count,useTicketIfAvailable,null);
	}

	public PullOutcome pull(UUID uuid, String name, int count, boolean useTicketIfAvailable, HolderLookup.Provider registries) {
		if (count != 1 && count != 5) {
			return new PullOutcome(false, "1회 또는 5회 뽑기만 가능합니다.", List.of(), getStats(uuid), false);
		}
		long now = System.currentTimeMillis();
		Long cd = cooldowns.get(uuid);
		if (cd != null && cd > now) {
			return new PullOutcome(false, "잠시 후 다시 뽑아주세요!", List.of(), getStats(uuid), false);
		}

		PullOutcome outcome = db.inTransaction(conn -> {
			GachaStats st = loadStatsInternal(conn, uuid);
			int pity = st.pityCount();
			int total = st.totalPulls();
			int tickets = st.freeTickets();

			economy.ensureAccountInternal(conn, uuid, name);
			boolean usedTicket = false;
			if (count == 1 && useTicketIfAvailable && tickets > 0) {
				tickets -= 1;
				usedTicket = true;
			} else {
				long cost = (count == 5) ? MULTI_COST : SINGLE_COST;
				long bal = economy.getBalanceInternal(conn, uuid);
				if (bal < cost) {
					return new PullOutcome(false, "잔액이 부족합니다. (필요: " + EconomyService.formatMoney(cost) + ")", List.of(), st, false);
				}
				economy.updateBalanceInternal(conn, uuid, bal - cost);
				economy.auditInternal(conn, uuid.toString(), null, "GACHA_PULL", -cost, "pulls=" + count);
			}

			List<PullEntry> results = new ArrayList<>(count);
			for (int i = 0; i < count; i++) {
				pity++;
				total++;
				int roll = rng.applyAsInt(10_000);
				boolean pityTriggered = false;
				Rarity rarity;
				if (pity >= PITY_HARD) {
					rarity = Rarity.SSR;
					pity = 0;
					pityTriggered = true;
				} else {
					if (roll < Rarity.SSR.basisPoints) {
						rarity = Rarity.SSR;
						pity = 0;
					} else if (roll < Rarity.SSR.basisPoints + Rarity.EPIC.basisPoints) {
						rarity = Rarity.EPIC;
					} else if (roll < Rarity.SSR.basisPoints + Rarity.EPIC.basisPoints + Rarity.RARE.basisPoints) {
						rarity = Rarity.RARE;
					} else {
						rarity = Rarity.COMMON;
					}
				}

				List<PoolEntry> pool = poolFor(rarity);
				PoolEntry pick = isExecutionSetRoll(roll) ? EXECUTION_SET : pool.get(rng.applyAsInt(pool.size()));

				List<Long> mailIds = new ArrayList<>();
				long moneyAwarded = 0L;
				boolean dupTitle = false;
				String displayLabel = pick.label();

				switch (pick.kind()) {
					case MONEY -> {
						long curBal = economy.getBalanceInternal(conn, uuid);
						economy.updateBalanceInternal(conn, uuid, curBal + pick.moneyOrCashback());
						economy.auditInternal(conn, uuid.toString(), null, "GACHA_REWARD", pick.moneyOrCashback(), pick.key());
						moneyAwarded = pick.moneyOrCashback();
					}
					case TITLE -> {
						if (titles.hasTitleInternal(conn, uuid, pick.itemOrTitleId())) {
							long curBal = economy.getBalanceInternal(conn, uuid);
							economy.updateBalanceInternal(conn, uuid, curBal + pick.moneyOrCashback());
							economy.auditInternal(conn, uuid.toString(), null, "GACHA_DUP_TITLE", pick.moneyOrCashback(), pick.itemOrTitleId());
							moneyAwarded = pick.moneyOrCashback();
							dupTitle = true;
							displayLabel = pick.label() + " (중복 환급 " + EconomyService.formatMoney(pick.moneyOrCashback()) + ")";
						} else {
							if (!titles.grantTitleInternal(conn, uuid, pick.itemOrTitleId(), false)) throw new SQLException("Missing gacha reward title: " + pick.itemOrTitleId());
						}
					}
					case ITEM -> {
						mailIds.add(auction.insertMailInternal(conn, uuid, pick.itemOrTitleId(), pick.label(), pick.count(),
							"{}", "달빛 뽑기 보상 (" + rarity.label + ")"));
					}
					case SET -> {
						for (int piece = 0; piece < EXECUTION_PIECES.size(); piece++) {
							String id = "minecraft:netherite_" + EXECUTION_PIECES.get(piece);
							String nameOfPiece = EXECUTION_NAMES.get(piece);
							mailIds.add(auction.insertMailInternal(conn, uuid, id, nameOfPiece, 1,
								encodeExecutionPiece(id, nameOfPiece, registries), "달빛 뽑기 보상 (척살 세트)"));
						}
					}
				}

				try (PreparedStatement hist = conn.prepareStatement("""
					INSERT INTO gacha_history (uuid, rarity, reward_key, reward_label, created_at)
					VALUES (?, ?, ?, ?, ?)
				""")) {
					hist.setString(1, uuid.toString());
					hist.setString(2, rarity.name());
					hist.setString(3, pick.key());
					hist.setString(4, displayLabel);
					hist.setLong(5, now);
					hist.executeUpdate();
				}

				results.add(new PullEntry(rarity, pick.key(), displayLabel, List.copyOf(mailIds), moneyAwarded, dupTitle, pityTriggered));
			}

			try (PreparedStatement up = conn.prepareStatement("""
				INSERT INTO player_gacha_stats (uuid, pity_count, total_pulls, free_tickets, updated_at)
				VALUES (?, ?, ?, ?, ?)
				ON CONFLICT(uuid) DO UPDATE SET
					pity_count = excluded.pity_count,
					total_pulls = excluded.total_pulls,
					free_tickets = excluded.free_tickets,
					updated_at = excluded.updated_at
			""")) {
				up.setString(1, uuid.toString());
				up.setInt(2, pity);
				up.setInt(3, total);
				up.setInt(4, tickets);
				up.setLong(5, now);
				up.executeUpdate();
			}

			GachaStats nextStats = new GachaStats(pity, total, tickets);
			return new PullOutcome(true, count + "회 뽑기 완료!", results, nextStats, usedTicket);
		});
		if (outcome.success()) {
			cooldowns.put(uuid, now + COOLDOWN_MS);
		}
		return outcome;
	}

	private static List<PoolEntry> poolFor(Rarity r) {
		return switch (r) {
			case COMMON -> COMMON_POOL;
			case RARE -> RARE_POOL;
			case EPIC -> EPIC_POOL;
			case SSR -> SSR_POOL;
		};
	}

	private GachaStats loadStatsInternal(Connection conn, UUID uuid) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement(
			"SELECT pity_count, total_pulls, free_tickets FROM player_gacha_stats WHERE uuid = ?")) {
			ps.setString(1, uuid.toString());
			try (ResultSet rs = ps.executeQuery()) {
				if (rs.next()) {
					return new GachaStats(rs.getInt(1), rs.getInt(2), rs.getInt(3));
				}
			}
		}
		return new GachaStats(0, 0, 0);
	}
}


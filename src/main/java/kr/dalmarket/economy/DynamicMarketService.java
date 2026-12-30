package kr.dalmarket.economy;

import kr.dalmarket.db.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 100% real-world supply/demand dynamic market (NO automatic mean reversion).
 * Prices stay where player supply & demand move them, with realistic Minecraft
 * survival/auto-farm tier pricing, floor/ceiling safety bounds, and daily sell limits.
 */
public final class DynamicMarketService {
	public static final double SELL_SPREAD_RATIO = 0.85; // Sell price = 85% of buy price (prevents instant flip arbitrage)

	private final DatabaseManager db;
	private final EconomyService economy;
	private final Map<String, MarketItem> catalog = new LinkedHashMap<>();
	private final Map<String, MarketItem> byItemId = new LinkedHashMap<>();

	public record TradeOutcome(boolean success, String message, long totalMoney, int count, long newBuyPrice, long newSellPrice) {}

	public DynamicMarketService(DatabaseManager db, EconomyService economy) {
		this.db = db;
		this.economy = economy;
		registerDefaults();
		initializeStateRows();
	}

	private void register(MarketItem item) {
		catalog.put(item.key(), item);
		byItemId.put(item.itemId(), item);
	}

	private void registerDefaults() {
		// MINERAL — Balanced for mining effort vs iron/gold/villager auto-farms
		register(new MarketItem("coal", "minecraft:coal", "석탄", MarketItem.Category.MINERAL, 10, 3, 48, 0.003, 512));
		register(new MarketItem("copper_ingot", "minecraft:copper_ingot", "구리 주괴", MarketItem.Category.MINERAL, 12, 3, 55, 0.003, 512));
		register(new MarketItem("iron_ingot", "minecraft:iron_ingot", "철 주괴", MarketItem.Category.MINERAL, 18, 4, 85, 0.004, 384));
		register(new MarketItem("gold_ingot", "minecraft:gold_ingot", "금 주괴", MarketItem.Category.MINERAL, 35, 8, 160, 0.005, 256));
		register(new MarketItem("redstone", "minecraft:redstone", "레드스톤 가루", MarketItem.Category.MINERAL, 10, 3, 48, 0.003, 512));
		register(new MarketItem("lapis_lazuli", "minecraft:lapis_lazuli", "청금석", MarketItem.Category.MINERAL, 16, 5, 75, 0.004, 384));
		register(new MarketItem("emerald", "minecraft:emerald", "에메랄드", MarketItem.Category.MINERAL, 30, 6, 140, 0.006, 192));
		register(new MarketItem("diamond", "minecraft:diamond", "다이아몬드", MarketItem.Category.MINERAL, 650, 180, 2800, 0.012, 96));
		register(new MarketItem("netherite_scrap", "minecraft:netherite_scrap", "네더라이트 파편", MarketItem.Category.MINERAL, 3200, 900, 12000, 0.018, 24));

		// FARM — Low unit price & responsive to oversupply from automatic crop farms
		register(new MarketItem("wheat", "minecraft:wheat", "밀", MarketItem.Category.FARM, 4, 1, 20, 0.003, 640));
		register(new MarketItem("carrot", "minecraft:carrot", "당근", MarketItem.Category.FARM, 4, 1, 20, 0.003, 640));
		register(new MarketItem("potato", "minecraft:potato", "감자", MarketItem.Category.FARM, 4, 1, 20, 0.003, 640));
		register(new MarketItem("sugar_cane", "minecraft:sugar_cane", "사탕수수", MarketItem.Category.FARM, 4, 1, 22, 0.003, 640));
		register(new MarketItem("pumpkin", "minecraft:pumpkin", "호박", MarketItem.Category.FARM, 6, 2, 30, 0.004, 512));
		register(new MarketItem("melon_slice", "minecraft:melon_slice", "수박 조각", MarketItem.Category.FARM, 2, 1, 12, 0.003, 768));
		register(new MarketItem("nether_wart", "minecraft:nether_wart", "네더 사마귀", MarketItem.Category.FARM, 10, 3, 45, 0.004, 384));
		register(new MarketItem("golden_apple", "minecraft:golden_apple", "황금 사과", MarketItem.Category.FARM, 320, 100, 1200, 0.010, 48));

		// BUILD — Labor & smelting cost reflected
		register(new MarketItem("oak_log", "minecraft:oak_log", "참나무 원목", MarketItem.Category.BUILD, 8, 2, 38, 0.003, 512));
		register(new MarketItem("spruce_log", "minecraft:spruce_log", "가문비나무 원목", MarketItem.Category.BUILD, 8, 2, 38, 0.003, 512));
		register(new MarketItem("glass", "minecraft:glass", "유리", MarketItem.Category.BUILD, 5, 2, 25, 0.003, 512));
		register(new MarketItem("white_concrete", "minecraft:white_concrete", "하얀색 콘크리트", MarketItem.Category.BUILD, 9, 3, 42, 0.003, 512));
		register(new MarketItem("quartz_block", "minecraft:quartz_block", "석영 블록", MarketItem.Category.BUILD, 28, 8, 120, 0.005, 256));
		register(new MarketItem("deepslate_bricks", "minecraft:deepslate_bricks", "심층암 벽돌", MarketItem.Category.BUILD, 6, 2, 30, 0.003, 512));
		register(new MarketItem("lantern", "minecraft:lantern", "랜턴", MarketItem.Category.BUILD, 18, 5, 75, 0.005, 192));

		register(new MarketItem("obsidian", "minecraft:obsidian", "흑요석", MarketItem.Category.BUILD, 800, 200, 3200, 0.012, 96));

		// MOB — Balanced for mob towers vs Nether fortress combat
		register(new MarketItem("gunpowder", "minecraft:gunpowder", "화약", MarketItem.Category.MOB, 14, 4, 65, 0.004, 384));
		register(new MarketItem("bone", "minecraft:bone", "뼈", MarketItem.Category.MOB, 6, 2, 30, 0.003, 512));
		register(new MarketItem("string", "minecraft:string", "실", MarketItem.Category.MOB, 6, 2, 30, 0.003, 512));
		register(new MarketItem("ender_pearl", "minecraft:ender_pearl", "엔더 진주", MarketItem.Category.MOB, 25, 6, 120, 0.006, 192));
		register(new MarketItem("blaze_rod", "minecraft:blaze_rod", "블레이즈 막대", MarketItem.Category.MOB, 55, 15, 240, 0.008, 160));
		register(new MarketItem("slime_ball", "minecraft:slime_ball", "슬라임볼", MarketItem.Category.MOB, 18, 5, 85, 0.005, 256));

		// SPECIAL — High-risk boss/End/rare progression rewards
		register(new MarketItem("experience_bottle", "minecraft:experience_bottle", "경험치 병", MarketItem.Category.SPECIAL, 90, 25, 400, 0.008, 128));
		register(new MarketItem("name_tag", "minecraft:name_tag", "이름표", MarketItem.Category.SPECIAL, 450, 120, 1800, 0.010, 48));
		register(new MarketItem("totem_of_undying", "minecraft:totem_of_undying", "불사의 토템", MarketItem.Category.SPECIAL, 1800, 450, 7500, 0.016, 16));
		register(new MarketItem("shulker_shell", "minecraft:shulker_shell", "셜커 껍데기", MarketItem.Category.SPECIAL, 2400, 700, 9500, 0.016, 24));
		register(new MarketItem("end_crystal", "minecraft:end_crystal", "엔드 크리스탈", MarketItem.Category.SPECIAL, 3500, 900, 14000, 0.016, 24));
		register(new MarketItem("nether_star", "minecraft:nether_star", "네더의 별", MarketItem.Category.SPECIAL, 12000, 3500, 45000, 0.022, 6));
	}

	private void initializeStateRows() {
		long now = System.currentTimeMillis();
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT OR IGNORE INTO market_state (item_key, current_price, total_bought, total_sold, last_updated)
				VALUES (?, ?, 0, 0, ?)
			""")) {
				for (MarketItem item : catalog.values()) {
					ps.setString(1, item.key());
					ps.setDouble(2, item.basePrice());
					ps.setLong(3, now);
					ps.addBatch();
				}
				ps.executeBatch();
			}
		});
	}

	public List<MarketItem> getItemsByCategory(MarketItem.Category category) {
		List<MarketItem> list = new ArrayList<>();
		for (MarketItem item : catalog.values()) {
			if (item.category() == category) {
				list.add(item);
			}
		}
		return list;
	}

	public Optional<MarketItem> findByItemId(String itemId) {
		return Optional.ofNullable(byItemId.get(itemId));
	}

	public Optional<MarketItem> findByKey(String key) {
		return Optional.ofNullable(catalog.get(key));
	}

	public List<String> getAllKeys() {
		return new ArrayList<>(catalog.keySet());
	}

	public MarketItem.Quote getQuote(MarketItem item, UUID playerUuid) {
		return db.inTransaction(conn -> buildQuote(conn, item, playerUuid));
	}

	public List<MarketItem.Quote> getCategoryQuotes(MarketItem.Category category, UUID playerUuid) {
		List<MarketItem> items = getItemsByCategory(category);
		return db.inTransaction(conn -> {
			List<MarketItem.Quote> quotes = new ArrayList<>(items.size());
			for (MarketItem item : items) {
				quotes.add(buildQuote(conn, item, playerUuid));
			}
			return quotes;
		});
	}

	private MarketItem.Quote buildQuote(Connection conn, MarketItem item, UUID playerUuid) throws SQLException {
		double current = getCurrentPriceInternal(conn, item);
		long buy = Math.max(1L, Math.round(current));
		long sell = Math.max(1L, Math.round(current * SELL_SPREAD_RATIO));
		double pct = ((current - item.basePrice()) / (double) item.basePrice()) * 100.0;
		MarketItem.Trend trend = pct >= 1.5 ? MarketItem.Trend.UP : (pct <= -1.5 ? MarketItem.Trend.DOWN : MarketItem.Trend.FLAT);
		int soldToday = playerUuid == null ? 0 : getDailySoldInternal(conn, playerUuid, item.key());
		return new MarketItem.Quote(item, buy, sell, pct, trend, soldToday);
	}

	public long estimateTrade(UUID uuid, MarketItem item,int count,boolean buy){
		if(count<=0) return 0;
		return db.inTransaction(conn -> {
			int rem=Math.min(count,10_000);
			if(!buy)rem=Math.min(rem,Math.max(0,item.dailySellLimit()-getDailySoldInternal(conn,uuid,item.key())));
			double price=getCurrentPriceInternal(conn,item);long total=0;
			while(rem>0){int chunk=Math.min(64,rem);long unit=Math.max(1,Math.round(price*(buy?1:SELL_SPREAD_RATIO)));total=Math.addExact(total,Math.multiplyExact(unit,chunk));price=clamp(price*(1+(buy?1:-1)*item.volatility()*chunk),item.minPrice(),item.maxPrice());rem-=chunk;}
			return total;
		});
	}

	public static final int MAX_BULK_COUNT = 10_000;

	/**
	 * Atomically charge player and raise dynamic market price with stepped 64-unit slippage.
	 */
	public TradeOutcome buyFromServer(UUID playerUuid, String playerName, String itemKey, int count) {
		MarketItem item = catalog.get(itemKey);
		if (item == null || count <= 0) {
			return new TradeOutcome(false, "유효하지 않은 상품입니다.", 0, 0, 0, 0);
		}
		if (count > MAX_BULK_COUNT) {
			return new TradeOutcome(false, "한 번에 최대 " + String.format("%,d", MAX_BULK_COUNT) + "개까지만 구매할 수 있습니다.", 0, 0, 0, 0);
		}
		return db.inTransaction(conn -> {
			economy.ensureAccountInternal(conn, playerUuid, playerName);
			double simPrice = getCurrentPriceInternal(conn, item);
			long totalCost = 0L;
			int rem = count;
			try {
				while (rem > 0) {
					int chunk = Math.min(64, rem);
					long unitBuy = Math.max(1L, Math.round(simPrice));
					totalCost = Math.addExact(totalCost, Math.multiplyExact(unitBuy, chunk));
					simPrice = clamp(simPrice * (1.0 + item.volatility() * chunk), item.minPrice(), item.maxPrice());
					rem -= chunk;
				}
			} catch (ArithmeticException overflow) {
				return new TradeOutcome(false, "구매 금액이 허용 범위를 초과했습니다.", 0, 0, 0, 0);
			}
			long bal = economy.getBalanceInternal(conn, playerUuid);
			if (bal < totalCost) {
				double cur = getCurrentPriceInternal(conn, item);
				return new TradeOutcome(false, "잔액이 부족합니다. (필요: " + EconomyService.formatMoney(totalCost) + ")",
					totalCost, count, Math.max(1L, Math.round(cur)), Math.max(1L, Math.round(cur * SELL_SPREAD_RATIO)));
			}
			economy.updateBalanceInternal(conn, playerUuid, bal - totalCost);
			updatePriceInternal(conn, item.key(), simPrice, count, 0);
			economy.auditInternal(conn, playerUuid.toString(), null, "MARKET_BUY", -totalCost, item.key() + " x" + count);
			return new TradeOutcome(true, item.displayName() + " " + String.format("%,d", count) + "개를 " + EconomyService.formatMoney(totalCost) + "에 구매했습니다.",
				totalCost, count, Math.max(1L, Math.round(simPrice)), Math.max(1L, Math.round(simPrice * SELL_SPREAD_RATIO)));
		});
	}

	/**
	 * Atomically credit player, enforce daily sell limit, and lower dynamic market price with stepped 64-unit slippage.
	 */
	public TradeOutcome sellToServer(UUID playerUuid, String playerName, String itemKey, int count) {
		MarketItem item = catalog.get(itemKey);
		if (item == null || count <= 0) {
			return new TradeOutcome(false, "상점에서 매입하지 않는 아이템입니다.", 0, 0, 0, 0);
		}
		if (count > MAX_BULK_COUNT) {
			return new TradeOutcome(false, "한 번에 최대 " + String.format("%,d", MAX_BULK_COUNT) + "개까지만 판매할 수 있습니다.", 0, 0, 0, 0);
		}
		return db.inTransaction(conn -> {
			economy.ensureAccountInternal(conn, playerUuid, playerName);
			int soldToday = getDailySoldInternal(conn, playerUuid, item.key());
			int remaining = item.dailySellLimit() - soldToday;
			if (remaining <= 0) {
				return new TradeOutcome(false, item.displayName() + " 일일 판매 한도(" + item.dailySellLimit() + "개)에 도달했습니다.", 0, 0, 0, 0);
			}
			int actualCount = Math.min(count, remaining);
			double simPrice = getCurrentPriceInternal(conn, item);
			long totalEarn = 0L;
			int rem = actualCount;
			try {
				while (rem > 0) {
					int chunk = Math.min(64, rem);
					long unitSell = Math.max(1L, Math.round(simPrice * SELL_SPREAD_RATIO));
					totalEarn = Math.addExact(totalEarn, Math.multiplyExact(unitSell, chunk));
					simPrice = clamp(simPrice * (1.0 - item.volatility() * chunk), item.minPrice(), item.maxPrice());
					rem -= chunk;
				}
			} catch (ArithmeticException overflow) {
				return new TradeOutcome(false, "판매 금액이 허용 범위를 초과했습니다.", 0, 0, 0, 0);
			}

			long bal = economy.getBalanceInternal(conn, playerUuid);
			if (Long.MAX_VALUE - bal < totalEarn) {
				return new TradeOutcome(false, "보유 금액 한도를 초과했습니다.", 0, 0, 0, 0);
			}
			economy.updateBalanceInternal(conn, playerUuid, bal + totalEarn);
			addDailySoldInternal(conn, playerUuid, item.key(), actualCount);

			updatePriceInternal(conn, item.key(), simPrice, 0, actualCount);
			economy.auditInternal(conn, playerUuid.toString(), null, "MARKET_SELL", totalEarn, item.key() + " x" + actualCount);

			String msg = item.displayName() + " " + String.format("%,d", actualCount) + "개를 " + EconomyService.formatMoney(totalEarn) + "에 판매했습니다.";
			if (actualCount < count) {
				msg += " (일일 한도로 일부만 판매)";
			}
			return new TradeOutcome(true, msg, totalEarn, actualCount,
				Math.max(1L, Math.round(simPrice)), Math.max(1L, Math.round(simPrice * SELL_SPREAD_RATIO)));
		});
	}

	/**
	 * Admin operation: reset all market item prices back to their basePrice immediately.
	 */
	public int resetAllPricesToBase() {
		long now = System.currentTimeMillis();
		return db.inTransaction(conn -> {
			int updated = 0;
			try (PreparedStatement ps = conn.prepareStatement("UPDATE market_state SET current_price = ?, last_updated = ? WHERE item_key = ?")) {
				for (MarketItem item : catalog.values()) {
					ps.setDouble(1, item.basePrice());
					ps.setLong(2, now);
					ps.setString(3, item.key());
					ps.addBatch();
					updated++;
				}
				ps.executeBatch();
			}
			return updated;
		});
	}

	private double getCurrentPriceInternal(Connection conn, MarketItem item) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT current_price FROM market_state WHERE item_key = ?")) {
			ps.setString(1, item.key());
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getDouble(1) : item.basePrice();
			}
		}
	}

	private void updatePriceInternal(Connection conn, String key, double nextPrice, int boughtDelta, int soldDelta) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("""
			UPDATE market_state
			SET current_price = ?, total_bought = total_bought + ?, total_sold = total_sold + ?, last_updated = ?
			WHERE item_key = ?
		""")) {
			ps.setDouble(1, nextPrice);
			ps.setInt(2, boughtDelta);
			ps.setInt(3, soldDelta);
			ps.setLong(4, System.currentTimeMillis());
			ps.setString(5, key);
			ps.executeUpdate();
		}
	}

	private int getDailySoldInternal(Connection conn, UUID uuid, String itemKey) throws SQLException {
		String day = todayKey();
		try (PreparedStatement ps = conn.prepareStatement(
			"SELECT sold_count FROM market_daily_limits WHERE uuid = ? AND item_key = ? AND day_key = ?")) {
			ps.setString(1, uuid.toString());
			ps.setString(2, itemKey);
			ps.setString(3, day);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getInt(1) : 0;
			}
		}
	}

	private void addDailySoldInternal(Connection conn, UUID uuid, String itemKey, int delta) throws SQLException {
		String day = todayKey();
		try (PreparedStatement ps = conn.prepareStatement("""
			INSERT INTO market_daily_limits (uuid, item_key, day_key, sold_count)
			VALUES (?, ?, ?, ?)
			ON CONFLICT(uuid, item_key, day_key) DO UPDATE SET sold_count = sold_count + excluded.sold_count
		""")) {
			ps.setString(1, uuid.toString());
			ps.setString(2, itemKey);
			ps.setString(3, day);
			ps.setInt(4, delta);
			ps.executeUpdate();
		}
	}

	private static String todayKey() {
		return LocalDate.now(ZoneId.systemDefault()).toString();
	}

	private static double clamp(double v, double min, double max) {
		return Math.max(min, Math.min(max, v));
	}
}


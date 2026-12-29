package kr.dalmarket.economy;

public record MarketItem(
	String key,
	String itemId,
	String displayName,
	Category category,
	long basePrice,
	long minPrice,
	long maxPrice,
	double volatility,
	int dailySellLimit
) {
	public enum Category {
		MINERAL("광물", "minecraft:diamond"),
		FARM("농산물", "minecraft:wheat"),
		BUILD("건축", "minecraft:oak_log"),
		MOB("몬스터", "minecraft:gunpowder"),
		SPECIAL("특수", "minecraft:nether_star");

		public final String label;
		public final String iconItemId;

		Category(String label, String iconItemId) {
			this.label = label;
			this.iconItemId = iconItemId;
		}
	}

	public enum Trend {
		UP, DOWN, FLAT
	}

	public record Quote(
		MarketItem item,
		long buyPrice,
		long sellPrice,
		double changePercent,
		Trend trend,
		int soldTodayByPlayer
	) {
		public int remainingDailyLimit() {
			return Math.max(0, item.dailySellLimit() - soldTodayByPlayer);
		}
	}
}

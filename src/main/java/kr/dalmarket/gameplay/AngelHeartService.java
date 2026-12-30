package kr.dalmarket.gameplay;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.AuctionService;
import kr.dalmarket.ui.ItemCodecHelper;
import kr.dalmarket.ui.UiTheme;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetComponentsFunction;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceCondition;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 천사의 심장 (Angel Heart) permanent +1 heart consumable system:
 *  - Uses 3D animated model `angel:heart_3d` from unified resource pack
 *  - Eating permanently adds +1 heart (+2.0 max HP), persisted in SQLite across deaths & restarts
 *  - Very rarely spawns in Desert Pyramid chests (3% per chest -> ~11.5% per 4-chest pyramid)
 */
public final class AngelHeartService {
	public static volatile AngelHeartService INSTANCE;

	public static final int MAX_BONUS_HEARTS = 10; // +10 hearts (+20 HP -> 20 total hearts)
	public static final float DESERT_PYRAMID_CHEST_CHANCE = 0.03f;
	public static final float ANCIENT_CITY_CHEST_CHANCE = 0.01f;
	public static final float END_CITY_CHEST_CHANCE = 0.005f;
	public static final double WARDEN_KILL_DROP_CHANCE = 0.02;
	public static final double WITHER_KILL_DROP_CHANCE = 0.005;
	public static final double DRAGON_KILL_DROP_CHANCE = 0.03;
	public static final double DAILY_ALL_QUEST_DROP_CHANCE = 0.003;
	public static final double CHECKIN_7DAY_DROP_CHANCE = 0.01;
	public static final String NBT_KEY = "dalmarket_angel_heart";
	public static final Identifier MODEL_ID = Identifier.fromNamespaceAndPath("angel", "heart_3d");
	public static final Identifier HEALTH_MODIFIER_ID = Identifier.fromNamespaceAndPath("dalmarket", "angel_heart_bonus");

	private final DatabaseManager db;
	private final AchievementService achievements;
	private final Map<UUID, Integer> bonusHeartsCache = new ConcurrentHashMap<>();

	public AngelHeartService(DatabaseManager db) {
		this(db, null);
	}

	public AngelHeartService(DatabaseManager db, AchievementService achievements) {
		this.db = db;
		this.achievements = achievements;
		INSTANCE = this;
	}

	public static Component itemName() {
		return Component.literal("✦ 천사의 심장 ✦")
			.withStyle(Style.EMPTY.withColor(0xF472B6).withBold(true).withItalic(false));
	}

	public static ItemLore itemLore() {
		return new ItemLore(List.of(
			UiTheme.line("섭취 시 최대 체력이 영구적으로 +1칸(♥) 증가합니다.", 0xFDE68A),
			UiTheme.line("사망 후 부활해도 추가된 체력은 영구 유지됩니다.", 0xCBD5E1),
			UiTheme.kvLine("최대 추가 한도", "+" + MAX_BONUS_HEARTS + "칸 (총 " + (10 + MAX_BONUS_HEARTS) + "칸)", 0xFB7185),
			UiTheme.line("획득처: 보스·구조물 상자·출석·일일퀘·가챠", 0x94A3B8)
		));
	}

	public static FoodProperties foodProperties() {
		return new FoodProperties(0, 0.0f, true);
	}

	public static Consumable consumableProperties() {
		return Consumable.builder()
			.consumeSeconds(1.8f)
			.animation(ItemUseAnimation.EAT)
			.sound(SoundEvents.GENERIC_EAT)
			.hasConsumeParticles(true)
			.build();
	}

	public static CustomData customDataTag() {
		CompoundTag tag = new CompoundTag();
		tag.putBoolean(NBT_KEY, true);
		return CustomData.of(tag);
	}

	public static ItemStack createAngelHeart(int count) {
		ItemStack stack = new ItemStack(Items.APPLE, Math.max(1, Math.min(16, count)));
		stack.set(DataComponents.ITEM_MODEL, MODEL_ID);
		stack.set(DataComponents.CUSTOM_NAME, itemName());
		stack.set(DataComponents.LORE, itemLore());
		stack.set(DataComponents.FOOD, foodProperties());
		stack.set(DataComponents.CONSUMABLE, consumableProperties());
		stack.set(DataComponents.CUSTOM_DATA, customDataTag());
		stack.set(DataComponents.MAX_STACK_SIZE, 16);
		return stack;
	}

	public static boolean isAngelHeart(ItemStack stack) {
		if (stack == null || stack.isEmpty()) return false;
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null) return false;
		return data.copyTag().getBooleanOr(NBT_KEY, false);
	}

	public static LootPool.Builder createDesertPyramidLootPool() {
		return createChestLootPool(DESERT_PYRAMID_CHEST_CHANCE);
	}

	public static LootPool.Builder createChestLootPool(float chance) {
		return LootPool.lootPool()
			.when(LootItemRandomChanceCondition.randomChance(chance))
			.add(LootItem.lootTableItem(Items.APPLE)
				.apply(SetComponentsFunction.setComponent(DataComponents.ITEM_MODEL, MODEL_ID))
				.apply(SetComponentsFunction.setComponent(DataComponents.CUSTOM_NAME, itemName()))
				.apply(SetComponentsFunction.setComponent(DataComponents.LORE, itemLore()))
				.apply(SetComponentsFunction.setComponent(DataComponents.FOOD, foodProperties()))
				.apply(SetComponentsFunction.setComponent(DataComponents.CONSUMABLE, consumableProperties()))
				.apply(SetComponentsFunction.setComponent(DataComponents.CUSTOM_DATA, customDataTag()))
				.apply(SetComponentsFunction.setComponent(DataComponents.MAX_STACK_SIZE, 16)));
	}

	/**
	 * Rolls a rare Angel Heart drop and delivers it safely via server mail_box.
	 */
	public static boolean tryDropToMail(ServerPlayer player, AuctionService auction, double chance, String sourceLabel) {
		if (player == null || auction == null || chance <= 0.0) return false;
		if (java.util.concurrent.ThreadLocalRandom.current().nextDouble() >= chance) return false;
		deliverToMail(player, auction, sourceLabel);
		return true;
	}

	public static void deliverToMail(ServerPlayer player, AuctionService auction, String sourceLabel) {
		if (player == null || auction == null) return;
		ItemStack heart = createAngelHeart(1);
		String snbt = ItemCodecHelper.encode(heart, player.level().registryAccess());
		auction.depositToMail(
			player.getUUID(),
			"minecraft:apple",
			"✦ 천사의 심장 ✦",
			1,
			snbt,
			"천사의 심장 획득 (" + sourceLabel + ")"
		);
		UiTheme.playPrivateSound(player, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.85f, 1.2f);
		player.level().sendParticles(ParticleTypes.HEART, player.getX(), player.getY() + 1.2, player.getZ(), 20, 0.6, 0.6, 0.6, 0.1);
		player.sendSystemMessage(Component.literal("♥ [천사의 심장 획득!] " + sourceLabel + " 보상으로 [✦ 천사의 심장 ✦] 1개가 서버 우편함(/우편함)으로 도착했습니다!")
			.withStyle(Style.EMPTY.withColor(0xF472B6).withBold(true)));
	}

	public int getBonusHearts(UUID uuid) {
		if (uuid == null) return 0;
		Integer cached = bonusHeartsCache.get(uuid);
		if (cached != null) return cached;
		int loaded = db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("SELECT bonus_hearts FROM player_angel_hearts WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					return rs.next() ? rs.getInt(1) : 0;
				}
			}
		});
		int clamped = Math.max(0, Math.min(MAX_BONUS_HEARTS, loaded));
		bonusHeartsCache.put(uuid, clamped);
		return clamped;
	}

	public int setBonusHearts(UUID uuid, int hearts) {
		if (uuid == null) return 0;
		int clamped = Math.max(0, Math.min(MAX_BONUS_HEARTS, hearts));
		long now = System.currentTimeMillis();
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_angel_hearts (uuid, bonus_hearts, updated_at)
				VALUES (?, ?, ?)
				ON CONFLICT(uuid) DO UPDATE SET
					bonus_hearts = excluded.bonus_hearts,
					updated_at = excluded.updated_at
			""")) {
				ps.setString(1, uuid.toString());
				ps.setInt(2, clamped);
				ps.setLong(3, now);
				ps.executeUpdate();
			}
		});
		bonusHeartsCache.put(uuid, clamped);
		return clamped;
	}

	/**
	 * Headless core increment (+1 bonus heart if under cap).
	 * Returns true if incremented, false if already at MAX_BONUS_HEARTS.
	 */
	public boolean addBonusHeartCore(UUID uuid) {
		int cur = getBonusHearts(uuid);
		if (cur >= MAX_BONUS_HEARTS) return false;
		setBonusHearts(uuid, cur + 1);
		return true;
	}

	public void applyBonusHealth(ServerPlayer player) {
		if (player == null) return;
		int hearts = getBonusHearts(player.getUUID());
		AttributeInstance attr = player.getAttribute(Attributes.MAX_HEALTH);
		if (attr == null) return;
		attr.removeModifier(HEALTH_MODIFIER_ID);
		if (hearts > 0) {
			attr.addPermanentModifier(new AttributeModifier(
				HEALTH_MODIFIER_ID,
				hearts * 2.0,
				AttributeModifier.Operation.ADD_VALUE
			));
		}
		if (player.getHealth() > player.getMaxHealth()) {
			player.setHealth(player.getMaxHealth());
		}
		// Invoked after consumption, on login, and after respawn; unlock is idempotent.
		if (achievements != null) {
			achievements.checkAngelHeartMax(player, hearts);
		}
	}

	/**
	 * Called when a ServerPlayer finishes eating an Angel Heart.
	 */
	public void onConsumeAngelHeart(ServerPlayer player) {
		if (player == null) return;
		if (!addBonusHeartCore(player.getUUID())) {
			// Refund 1 Angel Heart so the player does not waste a rare item at max cap
			ItemStack refund = createAngelHeart(1);
			if (!player.getInventory().add(refund)) {
				player.spawnAtLocation(player.level(), refund);
			}
			player.sendSystemMessage(Component.literal("✖ 이미 천사의 심장 최대치(+" + MAX_BONUS_HEARTS + "칸)에 도달해 심장을 반환했습니다.")
				.withStyle(ChatFormatting.RED));
			return;
		}
		int newHearts = getBonusHearts(player.getUUID());
		applyBonusHealth(player);
		player.heal(2.0f);
		UiTheme.playPrivateSound(player, SoundEvents.PLAYER_LEVELUP, 0.9f, 1.25f);
		player.level().sendParticles(ParticleTypes.HEART, player.getX(), player.getY() + 1.2, player.getZ(), 18, 0.5, 0.5, 0.5, 0.08);
		player.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1.0, player.getZ(), 25, 0.5, 0.6, 0.5, 0.12);
		player.sendSystemMessage(Component.literal("♥ [천사의 심장] 최대 체력이 영구적으로 +1칸 증가했습니다! (추가 체력: +" + newHearts + " / " + MAX_BONUS_HEARTS + "칸)")
			.withStyle(Style.EMPTY.withColor(0xF472B6).withBold(true)));
	}
}

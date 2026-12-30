package kr.dalmarket.ui;

import com.mojang.serialization.DataResult;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Lossless ItemStack <-> SNBT serialization for Minecraft 26.3 (preserves enchantments, custom names, components).
 */
public final class ItemCodecHelper {
	private ItemCodecHelper() {}

	public static String encode(ItemStack stack, HolderLookup.Provider registries) {
		if (stack == null || stack.isEmpty()) return "{}";
		DataResult<Tag> result = ItemStack.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), stack);
		return result.result().map(Tag::toString).orElse("{}");
	}

	public static ItemStack decode(String snbt, String fallbackItemId, int fallbackCount, HolderLookup.Provider registries) {
		if (snbt != null && !snbt.isBlank() && !"{}".equals(snbt)) {
			try {
				CompoundTag tag = TagParser.parseCompoundFully(snbt);
				DataResult<ItemStack> parsed = ItemStack.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), tag);
				if (parsed.result().isPresent()) {
					return parsed.result().get();
				}
			} catch (Exception ignored) {
			}
		}
		if ("dalmarket:angel_heart".equals(fallbackItemId)) return kr.dalmarket.gameplay.AngelHeartService.createAngelHeart(fallbackCount);
		Item item = resolveItem(fallbackItemId);
		return new ItemStack(item, Math.max(1, fallbackCount));
	}

	public static Item resolveItem(String itemId) {
		if (itemId == null) return Items.PAPER;
		Identifier id = Identifier.tryParse(itemId);
		if (id == null) return Items.PAPER;
		return BuiltInRegistries.ITEM.getOptional(id).orElse(Items.PAPER);
	}

	public static String itemIdOf(ItemStack stack) {
		return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
	}
}


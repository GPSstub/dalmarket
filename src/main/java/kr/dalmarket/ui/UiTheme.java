package kr.dalmarket.ui;

import kr.dalmarket.DalMarketMod;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TitleService;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Resource-pack UI theme helpers (Minecraft 26.3 DataComponents & FontDescription.Resource).
 * Applies pixel-art GUI background overlays via negative-space font shifts and custom 16x16 item_model icons.
 */
public final class UiTheme {
	public static final FontDescription UI_FONT = new FontDescription.Resource(
		Identifier.fromNamespaceAndPath(DalMarketMod.MOD_ID, "ui")
	);

	// Tiled 3x HD GUI Overlays (each tile <= 192x168px to respect Minecraft FontTexture.SIZE = 256!)
	// 6-row chests use 4x4 tiles (16 chars); 3-row popups use 3x4 tiles (12 chars).
	public static final String GUI_HUB = tiledGui(0xE300, 4);
	public static final String GUI_SHOP = tiledGui(0xE310, 4);
	public static final String GUI_MARKET = tiledGui(0xE320, 4);
	public static final String GUI_GUILD = tiledGui(0xE330, 4);
	public static final String GUI_TEAM = tiledGui(0xE340, 4);
	public static final String GUI_TELEPORT = tiledGui(0xE350, 4);
	public static final String GUI_CONFIRM = tiledGui(0xE360, 3);
	public static final String GUI_SETTINGS = tiledGui(0xE370, 4);
	public static final String GUI_FRIENDS = tiledGui(0xE380, 4);
	public static final String GUI_TRADE = tiledGui(0xE390, 4);
	public static final String GUI_VAULT = tiledGui(0xE3A0, 4);
	public static final String GUI_GACHA = tiledGui(0xE3B0, 4);
	public static final String GUI_LUNA_SHOP = tiledGui(0xE3C0,4);
	public static final String GUI_LUNA_RANK = tiledGui(0xE3D0,4);
	public static final String GUI_LUNA_HOME = tiledGui(0xE3E0,4);

	public static final String PANEL_LIST = tiledGui(0xE600,4);
	public static final String PANEL_INVENTORY = tiledGui(0xE610,4);
	public static final String PANEL_CHECKIN = tiledGui(0xE620,4);
	public static final String PANEL_CHECKED = tiledGui(0xE630,4);
	public static final String PANEL_TRANSFER = tiledGui(0xE640,4);
	public static final String PANEL_COMBAT = tiledGui(0xE650,4);
	public static final String PANEL_GOODS = tiledGui(0xE660,4);
	public static final String PANEL_BUY = tiledGui(0xE670,4);
	public static final String PANEL_SELL = tiledGui(0xE680,4);
	public static final String PANEL_LISTINGS = tiledGui(0xE690,4);
	public static final String PANEL_DURATION = tiledGui(0xE6A0,4);
	public static final String PANEL_REGISTER = tiledGui(0xE6B0,4);
	public static final String PANEL_CANCEL = tiledGui(0xE6C0,4);
	public static final String PANEL_BID = tiledGui(0xE6D0,4);
	public static final String PANEL_PURCHASE = tiledGui(0xE6E0,4);
	public static final String PANEL_MAIL_SEND = tiledGui(0xE6F0,4);
	public static final String PANEL_DIRECTORY = tiledGui(0xE700,4);
	public static final String PANEL_STORAGE = tiledGui(0xE710,4);
	public static final String PANEL_MANAGE = tiledGui(0xE720,4);
	public static final String PANEL_LEADERBOARD = tiledGui(0xE730,4);
	public static final String PANEL_QUESTS = tiledGui(0xE740,4);
	public static final String PANEL_DRAW = tiledGui(0xE750,4);
	public static final String PANEL_BOUNTIES = tiledGui(0xE760,4);
	public static final String PANEL_SKILLS = tiledGui(0xE770,4);
	public static final String PANEL_ADMIN = tiledGui(0xE780,4);
	public static final String PANEL_USER = tiledGui(0xE790,4);
	public static final String PANEL_EDITOR = tiledGui(0xE7A0,3);
	public static final String PANEL_ACHIEVEMENTS = tiledGui(0xE7B0,4);
	public static final String PANEL_TITLES = tiledGui(0xE7C0,4);
	public static final String PANEL_BUFFS = tiledGui(0xE7D0,4);
	public static final String PANEL_LEAVE = tiledGui(0xE7E0,4);
	public static final String GUI_GUILD_MEMBER = tiledGui(0xE500,4);
	public static final String GUI_GUILD_GUEST = tiledGui(0xE510,4);
	public static final String GUI_GUILD_SAFE = tiledGui(0xE520,4);
	public static final String GUI_MAIL_HUB = tiledGui(0xE530,4);
	public static final String GUI_SOCIAL_HUB = tiledGui(0xE540,4);
	public static final String GUI_DETAILS = tiledGui(0xE550,4);
	public static final String GUI_GUILD_MONEY = tiledGui(0xE560,4);

	private static String tiledGui(int baseCodePoint, int tileRows) {
		StringBuilder sb = new StringBuilder();
		int idx = 0;
		for (int r = 0; r < tileRows; r++) {
			if (r > 0) {
				// Return cursor from x=+176 back to x=-80 (-256pt = -128 -128)
				sb.append("\uF80C\uF80C");
			}
			for (int c = 0; c < 4; c++) {
				sb.append((char) (baseCodePoint + idx++));
				// Cancel Minecraft's automatic +1pt bitmap kerning after each 64pt tile
				sb.append("\uF801");
			}
		}
		return sb.toString();
	}

	// Pixel-art Badges & Mini Glyphs
	public static final String BADGE_ADMIN = "\uE200";
	public static final String BADGE_MASTER = "\uE201";
	public static final String BADGE_KNIGHT = "\uE202";
	public static final String BADGE_ALL = "\uE203";
	public static final String BADGE_GUILD = "\uE204";
	public static final String BADGE_TEAM = "\uE205";
	public static final String GLYPH_COIN = "\uE206";
	public static final String GLYPH_HEART = "\uE207";
	public static final String HP_SEG_FULL = "\uE210";
	public static final String HP_SEG_HALF = "\uE211";
	public static final String HP_SEG_EMPTY = "\uE212";
	public static final String HP_CAP_LEFT = "\uE213";
	public static final String HP_CAP_RIGHT = "\uE214";
	public static final String TEAM_BEACON = "\uE215";

	// Negative space shifts:
	// 256px extended canvas (80px left mascot stage + 176px chest):
	// Start at x=+8 -> shift left -88px (-64 -16 -8) to x=-80 -> draw 256px glyph -> cursor at +176
	// -> shift back -162px (-128 -32 -2) to x=+14 for crisp title inside right panel header!
	private static final String SHIFT_TO_ORIGIN = "\uF80B\uF809\uF808";
	private static final String SHIFT_BACK_TITLE = "\uF80C\uF80A\uF802";

	private UiTheme() {}

	public static Component containerTitle(String guiGlyph, String titleText, boolean resourcePackUi) {
		if (!resourcePackUi) {
			return Component.literal("✦ " + titleText).withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true));
		}
		// Keep long user-defined names inside the 176-point inventory header.
		int width=0;
		for(int i=0;i<titleText.length();){
			int cp=titleText.codePointAt(i);
			width+=cp==' '?5:cp<128?7:10;
			if(width>136){ titleText=titleText.substring(0,i)+"…"; break; }
			i+=Character.charCount(cp);
		}
		// White color (#FFFFFF) is mandatory so Minecraft does not darken the bitmap GUI overlay!
		return Component.empty()
			.append(Component.literal(SHIFT_TO_ORIGIN + guiGlyph + SHIFT_BACK_TITLE)
				.withStyle(Style.EMPTY.withFont(UI_FONT).withColor(0xFFFFFF)))
			.append(Component.literal("✦ " + titleText)
				.withStyle(Style.EMPTY.withColor(0xFFEEF8).withBold(true)));
	}

	public static ItemStack iconButton(String iconName, String title, int titleRgb, List<Component> lore, boolean resourcePackUi, Item fallbackItem) {
		ItemStack stack = new ItemStack(resourcePackUi ? Items.PAPER : fallbackItem);
		if (resourcePackUi) {
			stack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(DalMarketMod.MOD_ID, "ui/" + iconName));
		}
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(title).withStyle(Style.EMPTY.withColor(titleRgb).withItalic(false).withBold(true)));
		if (lore != null && !lore.isEmpty()) {
			List<Component> nonItalic = new ArrayList<>(lore.size());
			for (Component c : lore) {
				nonItalic.add(Component.empty().withStyle(Style.EMPTY.withItalic(false)).append(c));
			}
			stack.set(DataComponents.LORE, new ItemLore(nonItalic));
		}
		return stack;
	}

	public static ItemStack itemCard(ItemStack base, String title, int titleRgb, List<Component> lore) {
		ItemStack stack = base.copy();
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(title).withStyle(Style.EMPTY.withColor(titleRgb).withItalic(false).withBold(true)));
		if (lore != null && !lore.isEmpty()) {
			List<Component> nonItalic = new ArrayList<>(lore.size());
			for (Component c : lore) {
				nonItalic.add(Component.empty().withStyle(Style.EMPTY.withItalic(false)).append(c));
			}
			stack.set(DataComponents.LORE, new ItemLore(nonItalic));
		}
		return stack;
	}

	public static ItemStack invisibleSpacer(boolean resourcePackUi) {
		ItemStack stack = new ItemStack(resourcePackUi ? Items.PAPER : Items.GLASS_PANE);
		if (resourcePackUi) {
			stack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(DalMarketMod.MOD_ID, "ui/invisible"));
		}
		stack.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(true, new LinkedHashSet<>()));
		stack.set(DataComponents.CUSTOM_NAME, Component.empty());
		return stack;
	}

	/**
	 * Transparent hitbox item for multi-slot wide buttons (reveals baked 4x HD wide-card art underneath
	 * while showing crisp hover tooltip and catching clicks across the entire card).
	 */
	public static ItemStack wideHitbox(String title, int titleRgb, List<Component> lore, boolean resourcePackUi, Item fallbackItem) {
		return iconButton("invisible", title, titleRgb, lore, resourcePackUi, fallbackItem);
	}

	public static Component line(String text, int rgb) {
		return Component.literal(text).withStyle(Style.EMPTY.withColor(rgb).withItalic(false));
	}

	public static Component kvLine(String key, String value, int valueRgb) {
		return Component.literal(key + ": ").withStyle(Style.EMPTY.withColor(0x94A3B8).withItalic(false))
			.append(Component.literal(value).withStyle(Style.EMPTY.withColor(valueRgb).withItalic(false)));
	}

	/**
	 * Formats a single custom title with special multi-color gold/rainbow gradient for wealth_10m.
	 */
	public static MutableComponent formatTitleComponent(TitleService.TitleDef customTitle) {
		if (customTitle == null) return Component.empty();
		if ("wealth_10m".equals(customTitle.key())) {
			int[] palette = {0xFDE047, 0xFACC15, 0xFB923C, 0xF472B6, 0xC084FC, 0x38BDF8, 0x4ADE80, 0xFDE047};
			String full = "[" + customTitle.displayText() + "]";
			MutableComponent grad = Component.empty();
			int len = Math.max(1, full.length());
			for (int i = 0; i < full.length(); i++) {
				int rgb = palette[(i * palette.length) / len % palette.length];
				grad.append(Component.literal(String.valueOf(full.charAt(i)))
					.withStyle(Style.EMPTY.withColor(rgb).withBold(true).withItalic(false)));
			}
			return grad;
		}
		return Component.literal("[" + customTitle.displayText() + "]")
			.withStyle(Style.EMPTY.withColor(customTitle.rgb()).withBold(true).withItalic(false));
	}

	/**
	 * Parses &amp; legacy color/formatting codes and &amp;#RRGGBB hex codes with italic=false by default.
	 */
	public static MutableComponent parseColorCodes(String raw) {
		if (raw == null || raw.isEmpty()) return Component.empty();
		MutableComponent out = Component.empty();
		Style cur = Style.EMPTY.withItalic(false);
		StringBuilder buf = new StringBuilder();
		int n = raw.length();
		for (int i = 0; i < n; i++) {
			char c = raw.charAt(i);
			if (c == '&' && i + 1 < n) {
				if (raw.charAt(i + 1) == '#' && i + 7 < n) {
					String hex = raw.substring(i + 2, i + 8);
					if (hex.matches("[0-9a-fA-F]{6}")) {
						if (!buf.isEmpty()) {
							out.append(Component.literal(buf.toString()).withStyle(cur));
							buf.setLength(0);
						}
						cur = Style.EMPTY.withItalic(false).withColor(Integer.parseInt(hex, 16));
						i += 7;
						continue;
					}
				}
				char code = Character.toLowerCase(raw.charAt(i + 1));
				ChatFormatting fmt = ChatFormatting.getByCode(code);
				if (fmt != null) {
					if (!buf.isEmpty()) {
						out.append(Component.literal(buf.toString()).withStyle(cur));
						buf.setLength(0);
					}
					if (fmt == ChatFormatting.RESET) {
						cur = Style.EMPTY.withItalic(false);
					} else if (fmt.ordinal() < 16) {
						cur = Style.EMPTY.withItalic(false).withColor(fmt);
					} else {
						cur = cur.applyFormat(fmt);
					}
					i++;
					continue;
				}
			}
			buf.append(c);
		}
		if (!buf.isEmpty()) {
			out.append(Component.literal(buf.toString()).withStyle(cur));
		}
		return out;
	}

	/**
	 * Renders role & custom titles as crisp colored text (never bitmap image badges).
	 */
	public static MutableComponent roleBadge(boolean isAdmin, GuildService.GuildRole guildRole, TitleService.TitleDef customTitle) {
		MutableComponent out = Component.empty();
		if (isAdmin) {
			out.append(Component.literal("[어드민] ").withStyle(Style.EMPTY.withColor(0xFB7185).withBold(true)));
		}
		if (guildRole == GuildService.GuildRole.LEADER) {
			out.append(Component.literal("[길드장] ").withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true)));
		} else if (guildRole == GuildService.GuildRole.KNIGHT) {
			out.append(Component.literal("[길드기사] ").withStyle(Style.EMPTY.withColor(0x67E8F9).withBold(true)));
		}
		if (customTitle != null) {
			out.append(formatTitleComponent(customTitle)).append(Component.literal(" "));
		}
		return out;
	}

	public static Component channelBadge(PlayerSettingsService.ChatChannel ch, boolean rp) {
		if (rp) {
			String glyph = switch (ch) {
				case ALL -> BADGE_ALL;
				case GUILD -> BADGE_GUILD;
				case TEAM -> BADGE_TEAM;
			};
			return Component.literal(glyph).withStyle(Style.EMPTY.withFont(UI_FONT).withColor(0xFFFFFF));
		}
		return switch (ch) {
			case ALL -> Component.literal("[전체]").withStyle(ChatFormatting.GRAY);
			case GUILD -> Component.literal("[길드]").withStyle(ChatFormatting.GOLD);
			case TEAM -> Component.literal("[팀]").withStyle(ChatFormatting.AQUA);
		};
	}

	public static Component heartIcon(boolean rp) {
		if (rp) {
			return Component.literal(GLYPH_HEART).withStyle(Style.EMPTY.withFont(UI_FONT).withColor(0xFFFFFF));
		}
		return Component.literal("♥").withStyle(ChatFormatting.RED);
	}

	/**
	 * Builds a crisp 10-segment overhead HP bar using resource-pack HD segments (with vanilla fallback).
	 */
	public static Component buildSegmentedHpBar(float curHp, float maxHp, boolean rp) {
		int cur = Math.max(0, (int) Math.ceil(curHp));
		int max = Math.max(1, (int) Math.ceil(maxHp));
		double ratio = Math.max(0.0, Math.min(1.0, curHp / (double) Math.max(1.0f, maxHp)));
		double filled = ratio * 10.0;

		MutableComponent bar = Component.empty();
		if (rp) {
			StringBuilder sb = new StringBuilder();
			sb.append(HP_CAP_LEFT);
			for (int i = 0; i < 10; i++) {
				sb.append("\uF801"); // Seamless -1px join between segments
				if (filled >= i + 0.85) {
					sb.append(HP_SEG_FULL);
				} else if (filled >= i + 0.35) {
					sb.append(HP_SEG_HALF);
				} else {
					sb.append(HP_SEG_EMPTY);
				}
			}
			sb.append("\uF801").append(HP_CAP_RIGHT);
			bar.append(Component.literal(sb.toString()).withStyle(Style.EMPTY.withFont(UI_FONT).withColor(0xFFFFFF)));
		} else {
			int fullBars = (int) Math.round(filled);
			bar.append(Component.literal("[").withStyle(Style.EMPTY.withColor(0x94A3B8)));
			bar.append(Component.literal("■".repeat(Math.max(0, fullBars))).withStyle(Style.EMPTY.withColor(0xF43F5E)));
			bar.append(Component.literal("□".repeat(Math.max(0, 10 - fullBars))).withStyle(Style.EMPTY.withColor(0x475569)));
			bar.append(Component.literal("]").withStyle(Style.EMPTY.withColor(0x94A3B8)));
		}
		bar.append(Component.literal(" " + cur + "/" + max).withStyle(Style.EMPTY.withColor(0xFECDD3).withBold(true)));
		return bar;
	}

	public static Component teamBeaconIcon(boolean rp) {
		if (rp) {
			return Component.literal(TEAM_BEACON).withStyle(Style.EMPTY.withFont(UI_FONT).withColor(0xFFFFFF));
		}
		return Component.literal("◆").withStyle(Style.EMPTY.withColor(0x67E8F9).withBold(true));
	}

	/**
	 * Sends a sound packet strictly to the target player (never audible to nearby players).
	 */
	public static void playPrivateSound(ServerPlayer player, Holder<SoundEvent> sound, float volume, float pitch) {
		if (player == null || player.isRemoved()) return;
		player.connection.send(new ClientboundSoundPacket(
			sound, SoundSource.MASTER,
			player.getX(), player.getY(), player.getZ(),
			volume, pitch, player.level().getRandom().nextLong()
		));
	}

	public static void playPrivateSound(ServerPlayer player, SoundEvent sound, float volume, float pitch) {
		if (sound == null) return;
		playPrivateSound(player, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), volume, pitch);
	}
}


package kr.dalmarket.runtime;

import kr.dalmarket.economy.BountyService;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.gameplay.AchievementService;
import kr.dalmarket.gameplay.PermanentLevelService;
import kr.dalmarket.gameplay.QuestService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.ui.UiTheme;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.numbers.BlankFormat;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Packet-only per-player Sidebar HUD using a purely virtual Objective ("dm_hud").
 * NEVER touches the server's global Scoreboard or dm_r_* nameplate teams.
 * Diffs each line every 20 ticks to minimize packet overhead.
 */
public final class SidebarHudManager {
	private static final String OBJ_NAME = "dm_hud";

	private static final class PlayerSidebarState {
		boolean active = false;
		final Map<String, Component> lastLines = new HashMap<>();
	}

	private final PlayerSettingsService settings;
	private final EconomyService economy;
	private final GuildService guilds;
	private final TitleService titles;
	private final QuestService quests;
	private final PermanentLevelService permLevels;
	private final BountyService bounties;
	private final AchievementService achievements;

	private final Objective virtualObjective;
	private final Map<UUID, PlayerSidebarState> states = new ConcurrentHashMap<>();
	private int tickCounter = 0;

	public SidebarHudManager(PlayerSettingsService settings, EconomyService economy,
	                         GuildService guilds, TitleService titles, QuestService quests,
	                         PermanentLevelService permLevels, BountyService bounties,
	                         AchievementService achievements) {
		this.settings = settings;
		this.economy = economy;
		this.guilds = guilds;
		this.titles = titles;
		this.quests = quests;
		this.permLevels = permLevels;
		this.bounties = bounties;
		this.achievements = achievements;

		Component title = Component.literal("✦ 달빛상회 ✦").withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true));
		this.virtualObjective = new Objective(
			new Scoreboard(),
			OBJ_NAME,
			ObjectiveCriteria.DUMMY,
			title,
			ObjectiveCriteria.RenderType.INTEGER,
			false,
			BlankFormat.INSTANCE
		);
	}

	public void onPlayerQuit(ServerPlayer player) {
		states.remove(player.getUUID());
	}

	public void tick(MinecraftServer server) {
		tickCounter++;
		if (tickCounter % 20 != 0) return;
		List<ServerPlayer> players = server.getPlayerList().getPlayers();
		int onlineCount = players.size();
		for (ServerPlayer player : players) {
			updatePlayer(player, onlineCount);
		}
	}

	public void refreshNow(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		int onlineCount = server == null ? 1 : server.getPlayerList().getPlayers().size();
		updatePlayer(player, onlineCount);
	}

	private void updatePlayer(ServerPlayer player, int onlineCount) {
		UUID uuid = player.getUUID();
		boolean enabled = settings.get(uuid).sidebarEnabled();
		PlayerSidebarState state = states.computeIfAbsent(uuid, k -> new PlayerSidebarState());

		if (!enabled) {
			if (state.active) {
				player.connection.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, null));
				player.connection.send(new ClientboundSetObjectivePacket(virtualObjective, ClientboundSetObjectivePacket.METHOD_REMOVE));
				state.active = false;
				state.lastLines.clear();
			}
			return;
		}

		if (!state.active) {
			player.connection.send(new ClientboundSetObjectivePacket(virtualObjective, ClientboundSetObjectivePacket.METHOD_ADD));
			player.connection.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, virtualObjective));
			state.active = true;
			state.lastLines.clear();
		}

		long balance = economy.getBalance(uuid);
		Optional<GuildService.GuildInfo> guild = guilds.getGuildByPlayer(uuid);
		Optional<TitleService.TitleDef> title = bounties.getExclusiveFameTitle(uuid)
			.or(() -> titles.getEquippedTitle(uuid));
		int completedQuests = quests.getCompletedCount(uuid);
		PermanentLevelService.LevelState lv = permLevels.get(uuid);
		long fame = bounties.getFame(uuid);

		List<Component> lines = new ArrayList<>(10);
		lines.add(Component.literal("─────────────").withStyle(Style.EMPTY.withColor(0x475569)));
		lines.add(kv("보유", EconomyService.formatMoney(balance), 0x4ADE80));
		lines.add(kv("레벨", "Lv." + lv.level() + " (" + lv.xp() + "/" + lv.requiredXp() + ")", 0x38BDF8));
		lines.add(kv("명성", String.format("%,d", fame), 0xFB7185));
		lines.add(kv("길드", guild.map(g -> "[" + g.tag() + "] " + g.name()).orElse("없음"), guild.isPresent() ? 0xFDE68A : 0x64748B));
		lines.add(Component.literal(" 칭호 ").withStyle(Style.EMPTY.withColor(0x94A3B8))
			.append(title.map(t -> (Component) UiTheme.formatTitleComponent(t))
				.orElse(Component.literal("없음").withStyle(Style.EMPTY.withColor(0x64748B).withBold(true)))));
		if (achievements != null && achievements.hasLegendTitleEquipped(uuid)) {
			long remMs = achievements.getLegendReviveCooldownRemainingMs(uuid);
			String cdText = AchievementService.formatCooldownShort(remMs);
			lines.add(kv("전설부활", cdText, remMs <= 0L ? 0x4ADE80 : 0xFACC15));
		}
		lines.add(kv("일일퀘", completedQuests + " / 3 완료", completedQuests >= 3 ? 0x4ADE80 : 0x67E8F9));
		lines.add(kv("접속자", onlineCount + "명", 0xF8FAFC));
		lines.add(Component.literal("─────────────").withStyle(Style.EMPTY.withColor(0x475569)));
		lines.add(Component.literal("/메뉴 · /출석 · /업적").withStyle(Style.EMPTY.withColor(0xC084FC)));

		int totalLines = lines.size();
		for (int i = 0; i < totalLines; i++) {
			String owner = "dm_l_" + i;
			int score = totalLines - i;
			Component display = lines.get(i);
			Component prev = state.lastLines.get(owner);
			if (prev == null || !prev.equals(display)) {
				state.lastLines.put(owner, display);
				player.connection.send(new ClientboundSetScorePacket(
					owner,
					OBJ_NAME,
					score,
					Optional.of(display),
					Optional.of(BlankFormat.INSTANCE)
				));
			}
		}

		// Clean up any stale line keys if line count ever shrinks
		if (state.lastLines.size() > totalLines) {
			List<String> toRemove = new ArrayList<>();
			for (String key : state.lastLines.keySet()) {
				int idx = Integer.parseInt(key.substring("dm_l_".length()));
				if (idx >= totalLines) toRemove.add(key);
			}
			for (String key : toRemove) {
				state.lastLines.remove(key);
				player.connection.send(new ClientboundResetScorePacket(key, OBJ_NAME));
			}
		}
	}

	private static Component kv(String label, String value, int valueRgb) {
		return Component.literal(" " + label + " ").withStyle(Style.EMPTY.withColor(0x94A3B8))
			.append(Component.literal(value).withStyle(Style.EMPTY.withColor(valueRgb).withBold(true)));
	}
}

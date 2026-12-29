package kr.dalmarket.runtime;

import kr.dalmarket.economy.BountyService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TeamService;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.ui.UiTheme;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Handles interactive channel chat (ALL / GUILD / TEAM) with clickable channel switch pills,
 * role badges (Admin / Guild Master / Guild Knight), and interactive summon/TPA chat prompts.
 */
public final class ChatAndRoleHandler {
	private final PlayerSettingsService settings;
	private final GuildService guilds;
	private final TeamService teams;
	private final TitleService titles;
	private final BountyService bounties;

	public ChatAndRoleHandler(PlayerSettingsService settings, GuildService guilds, TeamService teams, TitleService titles, BountyService bounties) {
		this.settings = settings;
		this.guilds = guilds;
		this.teams = teams;
		this.titles = titles;
		this.bounties = bounties;
	}

	/**
	 * Intercepts chat message and broadcasts formatted channel message.
	 * Returns false so vanilla broadcast is replaced cleanly by our channel-aware formatted message.
	 */
	public boolean handleChat(ServerPlayer sender, String rawMessage) {
		MinecraftServer server = sender.level().getServer();
		if (server == null) return true;

		PlayerSettingsService.Settings senderSettings = settings.get(sender.getUUID());
		PlayerSettingsService.ChatChannel ch = senderSettings.chatChannel();

		// Quick inline prefixes (! = ALL, @ = GUILD, # = TEAM)
		String msg = rawMessage;
		if (msg.startsWith("!") && msg.length() > 1) {
			ch = PlayerSettingsService.ChatChannel.ALL;
			msg = msg.substring(1).trim();
		} else if (msg.startsWith("@") && msg.length() > 1) {
			ch = PlayerSettingsService.ChatChannel.GUILD;
			msg = msg.substring(1).trim();
		} else if (msg.startsWith("#") && msg.length() > 1) {
			ch = PlayerSettingsService.ChatChannel.TEAM;
			msg = msg.substring(1).trim();
		}

		boolean isAdmin = ServerHudManager.isAdmin(sender);
		Optional<GuildService.GuildMember> gm = guilds.getMember(sender.getUUID());
		GuildService.GuildRole guildRole = gm.map(GuildService.GuildMember::role).orElse(null);
		TitleService.TitleDef customTitle = bounties.getExclusiveFameTitle(sender.getUUID())
			.or(() -> titles.getEquippedTitle(sender.getUUID()))
			.orElse(null);

		if (ch == PlayerSettingsService.ChatChannel.GUILD) {
			if (gm.isEmpty()) {
				sender.sendSystemMessage(Component.literal("✦ 소속된 길드가 없어 전체 채팅으로 전환합니다.").withStyle(ChatFormatting.YELLOW));
				settings.setChatChannel(sender.getUUID(), PlayerSettingsService.ChatChannel.ALL);
				ch = PlayerSettingsService.ChatChannel.ALL;
			} else {
				List<GuildService.GuildMember> members = guilds.getMembers(gm.get().guildId());
				for (GuildService.GuildMember member : members) {
					ServerPlayer p = server.getPlayerList().getPlayer(member.uuid());
					if (p != null) {
						p.sendSystemMessage(formatChatLine(ch, isAdmin, guildRole, customTitle, sender.getName().getString(), msg, settings.get(p.getUUID()).resourcePackUi()));
					}
				}
				return false;
			}
		}

		if (ch == PlayerSettingsService.ChatChannel.TEAM) {
			Optional<TeamService.Team> team = teams.getTeam(sender.getUUID());
			if (team.isEmpty()) {
				sender.sendSystemMessage(Component.literal("✦ 소속된 팀이 없어 전체 채팅으로 전환합니다.").withStyle(ChatFormatting.YELLOW));
				settings.setChatChannel(sender.getUUID(), PlayerSettingsService.ChatChannel.ALL);
				ch = PlayerSettingsService.ChatChannel.ALL;
			} else {
				for (UUID memberId : team.get().members()) {
					ServerPlayer p = server.getPlayerList().getPlayer(memberId);
					if (p != null) {
						p.sendSystemMessage(formatChatLine(ch, isAdmin, guildRole, customTitle, sender.getName().getString(), msg, settings.get(p.getUUID()).resourcePackUi()));
					}
				}
				return false;
			}
		}

		// ALL channel
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			p.sendSystemMessage(formatChatLine(PlayerSettingsService.ChatChannel.ALL, isAdmin, guildRole, customTitle,
				sender.getName().getString(), msg, settings.get(p.getUUID()).resourcePackUi()));
		}
		return false;
	}

	private Component formatChatLine(PlayerSettingsService.ChatChannel ch, boolean isAdmin,
	                                 GuildService.GuildRole guildRole, TitleService.TitleDef customTitle,
	                                 String senderName, String msg, boolean rp) {
		MutableComponent channelPart = UiTheme.channelBadge(ch, rp).copy().withStyle(s -> s
			.withClickEvent(new ClickEvent.RunCommand("/채팅 " + nextChannelArg(ch)))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 채팅 채널 전환 (전체 ↔ 길드 ↔ 팀)").withStyle(ChatFormatting.GRAY)))
		);

		int msgColor = switch (ch) {
			case ALL -> 0xF1F5F9;
			case GUILD -> 0xFDE68A;
			case TEAM -> 0xA5F3FC;
		};

		return Component.empty()
			.append(channelPart)
			.append(Component.literal(" "))
			.append(UiTheme.roleBadge(isAdmin, guildRole, customTitle))
			.append(Component.literal(senderName).withStyle(Style.EMPTY.withColor(0xE2E8F0).withBold(true)))
			.append(Component.literal(" » ").withStyle(Style.EMPTY.withColor(0x64748B)))
			.append(Component.literal(msg).withStyle(Style.EMPTY.withColor(msgColor)));
	}

	private static String nextChannelArg(PlayerSettingsService.ChatChannel ch) {
		return switch (ch) {
			case ALL -> "길드";
			case GUILD -> "팀";
			case TEAM -> "전체";
		};
	}

	/**
	 * Sends a clickable channel selector bar in chat so players can switch channels without typing commands.
	 */
	public void sendClickableChannelBar(ServerPlayer player) {
		PlayerSettingsService.ChatChannel cur = settings.get(player.getUUID()).chatChannel();
		MutableComponent bar = Component.literal("✦ 채팅 채널 선택: ").withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true));
		bar.append(channelPill("전체", PlayerSettingsService.ChatChannel.ALL == cur, "/채팅 전체", 0xCBD5E1));
		bar.append(Component.literal(" "));
		bar.append(channelPill("길드", PlayerSettingsService.ChatChannel.GUILD == cur, "/채팅 길드", 0xFACC15));
		bar.append(Component.literal(" "));
		bar.append(channelPill("팀", PlayerSettingsService.ChatChannel.TEAM == cur, "/채팅 팀", 0x5EEAD4));
		bar.append(Component.literal(" "));
		bar.append(Component.literal("[통합 메뉴]").withStyle(Style.EMPTY
			.withColor(0xC084FC).withBold(true)
			.withClickEvent(new ClickEvent.RunCommand("/메뉴"))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 달빛상회 메뉴 열기")))));
		player.sendSystemMessage(bar);
	}

	private static Component channelPill(String label, boolean active, String cmd, int rgb) {
		String text = active ? "[● " + label + "]" : "[" + label + "]";
		return Component.literal(text).withStyle(Style.EMPTY
			.withColor(active ? 0x4ADE80 : rgb)
			.withBold(active)
			.withClickEvent(new ClickEvent.RunCommand(cmd))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 " + label + " 채팅으로 전환"))));
	}

	/**
	 * Sends an interactive clickable prompt for Guild Knight Summon.
	 */
	public void sendSummonPrompt(ServerPlayer knight, GuildService.SummonRequest req) {
		Component msg = Component.empty()
			.append(Component.literal("⚔ [길드기사 소환] ").withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true)))
			.append(Component.literal(req.leaderName() + " 길드장님이 곁으로 소환을 요청했습니다! ").withStyle(Style.EMPTY.withColor(0xF1F5F9)))
			.append(Component.literal("[✔ 수락 화면 열기]").withStyle(Style.EMPTY
				.withColor(0x4ADE80).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/길드 소환창"))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 인터랙티브 수락/거절 화면 열기")))))
			.append(Component.literal(" "))
			.append(Component.literal("[✖ 즉시 거절]").withStyle(Style.EMPTY
				.withColor(0xF87171).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/길드 거절소환"))));
		knight.sendSystemMessage(msg);
	}

	public void sendTpaPrompt(ServerPlayer target, String requesterName, boolean isHere) {
		String desc = isHere ? "님이 당신을 초대(TPAHERE)했습니다! " : "님이 당신에게 이동(TPA)을 요청했습니다! ";
		Component msg = Component.empty()
			.append(Component.literal("✦ [TPA] ").withStyle(Style.EMPTY.withColor(0x5EEAD4).withBold(true)))
			.append(Component.literal(requesterName + desc).withStyle(Style.EMPTY.withColor(0xF1F5F9)))
			.append(Component.literal("[✔ 수락 화면 열기]").withStyle(Style.EMPTY
				.withColor(0x4ADE80).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/tpa창"))))
			.append(Component.literal(" "))
			.append(Component.literal("[✖ 거절]").withStyle(Style.EMPTY
				.withColor(0xF87171).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/tpdeny"))));
		target.sendSystemMessage(msg);
	}

	public void sendFriendRequestPrompt(ServerPlayer target, String senderName) {
		Component msg = Component.empty()
			.append(Component.literal("♥ [친구 요청] ").withStyle(Style.EMPTY.withColor(0xF87171).withBold(true)))
			.append(Component.literal(senderName + "님이 친구 요청을 보냈습니다! ").withStyle(Style.EMPTY.withColor(0xF1F5F9)))
			.append(Component.literal("[✔ 수락]").withStyle(Style.EMPTY
				.withColor(0x4ADE80).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/친구 수락 " + senderName))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 바로 친구 수락")))))
			.append(Component.literal(" "))
			.append(Component.literal("[친구창 열기]").withStyle(Style.EMPTY
				.withColor(0xFACC15).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/친구"))));
		target.sendSystemMessage(msg);
	}
}

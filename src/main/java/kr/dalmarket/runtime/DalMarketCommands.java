package kr.dalmarket.runtime;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import kr.dalmarket.economy.AuctionService;
import kr.dalmarket.economy.BountyService;
import kr.dalmarket.economy.DynamicMarketService;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.economy.GachaService;
import kr.dalmarket.economy.MarketItem;
import kr.dalmarket.economy.TradeSessionManager;
import kr.dalmarket.economy.VaultService;
import kr.dalmarket.gameplay.AchievementService;
import kr.dalmarket.gameplay.AfkAndWelcomeService;
import kr.dalmarket.gameplay.AngelHeartService;
import kr.dalmarket.gameplay.PermanentLevelService;
import kr.dalmarket.gameplay.QuestService;
import kr.dalmarket.social.CombatTagService;
import kr.dalmarket.social.FriendService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TeamService;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.teleport.HomeTpaService;
import kr.dalmarket.teleport.RtpService;
import kr.dalmarket.ui.DalMarketScreens;
import kr.dalmarket.ui.ItemCodecHelper;
import kr.dalmarket.ui.UiTheme;
import kr.dalmarket.web.AdminWebServer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Registers all Korean & English commands for DalMarket 5.0.
 */
public final class DalMarketCommands {
	private DalMarketCommands() {}

	public static void register(CommandDispatcher<CommandSourceStack> d,
	                            EconomyService economy,
	                            DynamicMarketService market,
	                            AuctionService auction,
	                            GuildService guilds,
	                            TeamService teams,
	                            FriendService friends,
	                            TitleService titles,
	                            PlayerSettingsService settings,
	                            CombatTagService combat,
	                            HomeTpaService teleport,
	                            ServerHudManager hud,
	                            ChatAndRoleHandler chat,
	                            BountyService bounties,
	                            QuestService quests,
	                            GachaService gacha,
	                            SidebarHudManager sidebar,
	                            TradeSessionManager trades,
	                            RtpService rtp,
	                            VaultService vaults,
	                            AfkAndWelcomeService afkWelcome,
	                            AchievementService achievements,
	                            PermanentLevelService permLevels,
	                            AdminWebServer webAdmin,
	                            DalMarketScreens screens) {
		// /메뉴, /menu
		for (String alias : new String[]{"메뉴", "menu"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				screens.openHub(p);
				return 1;
			}));
		}

		// /돈, /money
		for (String alias : new String[]{"돈", "money"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				economy.ensureAccount(p.getUUID(), p.getName().getString());
				long bal = economy.getBalance(p.getUUID());
				p.sendSystemMessage(Component.literal("✦ 보유 잔액: " + EconomyService.formatMoney(bal)).withStyle(ChatFormatting.GOLD));
				return 1;
			}));
		}

		// /송금 <플레이어> <금액>, /pay
		for (String alias : new String[]{"송금", "pay"}) {
			d.register(Commands.literal(alias)
				.then(Commands.argument("target", EntityArgument.player())
					.then(Commands.argument("amount", LongArgumentType.longArg(1))
						.executes(ctx -> {
							ServerPlayer sender = ctx.getSource().getPlayerOrException();
							ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
							long amount = LongArgumentType.getLong(ctx, "amount");
							var res = economy.transfer(sender.getUUID(), sender.getName().getString(),
								target.getUUID(), target.getName().getString(), amount);
							sender.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
								.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
							if (res.success()) {
								target.sendSystemMessage(Component.literal("✦ " + sender.getName().getString() + "님으로부터 " + EconomyService.formatMoney(amount) + "을(를) 받았습니다.")
									.withStyle(ChatFormatting.GOLD));
								achievements.checkWealth10M(target);
								sidebar.refreshNow(sender);
								sidebar.refreshNow(target);
							}
							return 1;
						}))));
		}

		// /상점, /shop (+ /상점 테마)
		for (String alias : new String[]{"상점", "shop"}) {
			d.register(Commands.literal(alias)
				.executes(ctx -> {
					screens.openShopMenu(ctx.getSource().getPlayerOrException());
					return 1;
				})
				.then(Commands.literal("테마").executes(ctx -> {
					ServerPlayer p = ctx.getSource().getPlayerOrException();
					var next = settings.toggleResourcePackUi(p.getUUID());
					hud.syncRoleTeam(p);
					p.sendSystemMessage(Component.literal("✦ 리소스팩 도트 UI 테마: " + (next.resourcePackUi() ? "ON" : "OFF"))
						.withStyle(next.resourcePackUi() ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
					return 1;
				})));
		}

		// /구매 <아이템키 또는 한글이름> <수량>, /buy
		for (String alias : new String[]{"구매", "buy"}) {
			d.register(Commands.literal(alias)
				.then(Commands.argument("itemAndCount", StringArgumentType.greedyString())
					.suggests((ctx, builder) -> SharedSuggestionProvider.suggest(market.getAllKeys(), builder))
					.executes(ctx -> handleBuyOrSellCommand(ctx.getSource().getPlayerOrException(), market, screens,
						StringArgumentType.getString(ctx, "itemAndCount"), true))));
		}

		// /판매 [아이템키 또는 한글이름 수량], /sell, /sellitem
		for (String alias : new String[]{"판매", "sell"}) {
			d.register(Commands.literal(alias)
				.executes(ctx -> {
					screens.sellHandItem(ctx.getSource().getPlayerOrException());
					return 1;
				})
				.then(Commands.argument("itemAndCount", StringArgumentType.greedyString())
					.suggests((ctx, builder) -> SharedSuggestionProvider.suggest(market.getAllKeys(), builder))
					.executes(ctx -> handleBuyOrSellCommand(ctx.getSource().getPlayerOrException(), market, screens,
						StringArgumentType.getString(ctx, "itemAndCount"), false))));
		}
		d.register(Commands.literal("sellitem")
			.then(Commands.argument("itemAndCount", StringArgumentType.greedyString())
				.suggests((ctx, builder) -> SharedSuggestionProvider.suggest(market.getAllKeys(), builder))
				.executes(ctx -> handleBuyOrSellCommand(ctx.getSource().getPlayerOrException(), market, screens,
					StringArgumentType.getString(ctx, "itemAndCount"), false))));

		// /거래소, /경매장, /우편함
		for (String alias : new String[]{"거래소", "경매장", "ah"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				screens.openMarket(ctx.getSource().getPlayerOrException(), DalMarketScreens.MarketTab.AUCTION, 0);
				return 1;
			}));
		}
		d.register(Commands.literal("우편함").executes(ctx -> {
			screens.openMailMenu(ctx.getSource().getPlayerOrException());
			return 1;
		}));

		// /경매 등록 <가격>
		d.register(Commands.literal("경매")
			.then(Commands.literal("등록")
				.then(Commands.argument("price", LongArgumentType.longArg(1))
					.executes(ctx -> registerHandListing(ctx.getSource().getPlayerOrException(), auction,
						AuctionService.ListingType.AUCTION, LongArgumentType.getLong(ctx, "price"))))));

		// /유저상점 [등록 <가격>]
		d.register(Commands.literal("유저상점")
			.executes(ctx -> {
				screens.openMarket(ctx.getSource().getPlayerOrException(), DalMarketScreens.MarketTab.USER_SHOP, 0);
				return 1;
			})
			.then(Commands.literal("등록")
				.then(Commands.argument("price", LongArgumentType.longArg(1))
					.executes(ctx -> registerHandListing(ctx.getSource().getPlayerOrException(), auction,
						AuctionService.ListingType.USER_SHOP, LongArgumentType.getLong(ctx, "price"))))));

		// /길드
		d.register(Commands.literal("길드")
			.executes(ctx -> {
				screens.openGuildMenu(ctx.getSource().getPlayerOrException());
				return 1;
			})
			.then(Commands.literal("생성")
				.then(Commands.argument("nameAndTag", StringArgumentType.greedyString())
					.executes(ctx -> {
						ServerPlayer p = ctx.getSource().getPlayerOrException();
						String raw = StringArgumentType.getString(ctx, "nameAndTag").trim();
						String[] parts = raw.split("\\s+", 2);
						String name = parts[0];
						String tag = parts.length >= 2 && !parts[1].isBlank()
							? parts[1].trim()
							: name.substring(0, Math.min(3, name.length()));
						var res = guilds.createGuild(p.getUUID(), p.getName().getString(), name, tag);
						p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
							.withStyle(res.success() ? ChatFormatting.GOLD : ChatFormatting.RED));
						if (res.success()) hud.syncRoleTeam(p);
						return 1;
					})))
			.then(Commands.literal("초대")
				.then(Commands.argument("target", EntityArgument.player())
					.executes(ctx -> {
						ServerPlayer p = ctx.getSource().getPlayerOrException();
						ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
						var res = guilds.invitePlayer(p.getUUID(), p.getName().getString(), t.getUUID());
						p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
							.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
						if (res.success()) {
							t.sendSystemMessage(Component.literal("✦ " + p.getName().getString() + "님이 길드에 초대했습니다! (/길드 수락)").withStyle(ChatFormatting.GOLD));
						}
						return 1;
					})))
			.then(Commands.literal("수락").executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				var res = guilds.acceptInvite(p.getUUID(), p.getName().getString());
				p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
					.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
				if (res.success()) hud.syncRoleTeam(p);
				return 1;
			}))
			.then(Commands.literal("탈퇴").executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				var prevBuffs = guilds.getMember(p.getUUID())
					.map(m -> guilds.getActiveBuffs(m.guildId()))
					.orElse(java.util.List.of());
				var res = guilds.leaveGuild(p.getUUID());
				p.sendSystemMessage(Component.literal((res.success() ? "✦ " : "✖ ") + res.message())
					.withStyle(res.success() ? ChatFormatting.YELLOW : ChatFormatting.RED));
				if (res.success()) {
					guilds.stripGuildBuffs(p, prevBuffs);
				}
				hud.syncRoleTeam(p);
				return 1;
			}))
			.then(Commands.literal("버프").executes(ctx -> {
				screens.openGuildBuffs(ctx.getSource().getPlayerOrException());
				return 1;
			}))
			.then(Commands.literal("소환")
				.then(Commands.argument("knight", EntityArgument.player())
					.executes(ctx -> {
						ServerPlayer leader = ctx.getSource().getPlayerOrException();
						ServerPlayer knight = EntityArgument.getPlayer(ctx, "knight");
						screens.triggerKnightSummon(leader, knight.getUUID());
						return 1;
					})))
			.then(Commands.literal("소환창").executes(ctx -> {
				screens.openSummonConfirm(ctx.getSource().getPlayerOrException());
				return 1;
			}))
			.then(Commands.literal("수락소환").executes(ctx -> {
				screens.acceptKnightSummon(ctx.getSource().getPlayerOrException());
				return 1;
			}))
			.then(Commands.literal("거절소환").executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				guilds.consumeSummon(p.getUUID());
				p.sendSystemMessage(Component.literal("✦ 길드기사 소환 요청을 거절했습니다.").withStyle(ChatFormatting.YELLOW));
				return 1;
			})));

		// /팀
		d.register(Commands.literal("팀")
			.executes(ctx -> {
				screens.openTeam(ctx.getSource().getPlayerOrException());
				return 1;
			})
			.then(Commands.literal("생성").executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				var res = teams.createTeam(p.getUUID());
				p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message()).withStyle(ChatFormatting.AQUA));
				return 1;
			}))
			.then(Commands.literal("초대")
				.then(Commands.argument("target", EntityArgument.player())
					.executes(ctx -> {
						ServerPlayer p = ctx.getSource().getPlayerOrException();
						ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
						var res = teams.invite(p.getUUID(), p.getName().getString(), t.getUUID());
						p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message()).withStyle(ChatFormatting.AQUA));
						if (res.success()) {
							t.sendSystemMessage(Component.literal("✦ " + p.getName().getString() + "님이 팀에 초대했습니다! (/팀 수락)").withStyle(ChatFormatting.AQUA));
						}
						return 1;
					})))
			.then(Commands.literal("수락").executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				var res = teams.acceptInvite(p.getUUID());
				p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message()).withStyle(ChatFormatting.AQUA));
				return 1;
			}))
			.then(Commands.literal("탈퇴").executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				var res = teams.leaveOrDisconnect(p.getUUID());
				p.sendSystemMessage(Component.literal((res.success() ? "✦ " : "✖ ") + res.message()).withStyle(ChatFormatting.YELLOW));
				return 1;
			})));

		// /채팅 <전체|길드|팀>
		d.register(Commands.literal("채팅")
			.executes(ctx -> {
				chat.sendClickableChannelBar(ctx.getSource().getPlayerOrException());
				return 1;
			})
			.then(Commands.literal("전체").executes(ctx -> switchChat(ctx.getSource().getPlayerOrException(), settings, PlayerSettingsService.ChatChannel.ALL)))
			.then(Commands.literal("길드").executes(ctx -> switchChat(ctx.getSource().getPlayerOrException(), settings, PlayerSettingsService.ChatChannel.GUILD)))
			.then(Commands.literal("팀").executes(ctx -> switchChat(ctx.getSource().getPlayerOrException(), settings, PlayerSettingsService.ChatChannel.TEAM))));

		// /홈 & /tpa & /tpa창 & /back
		d.register(Commands.literal("홈")
			.executes(ctx -> {
				screens.openTeleport(ctx.getSource().getPlayerOrException());
				return 1;
			})
			.then(Commands.literal("설정")
				.then(Commands.argument("name", StringArgumentType.greedyString())
					.executes(ctx -> {
						ServerPlayer p = ctx.getSource().getPlayerOrException();
						String name = StringArgumentType.getString(ctx, "name").trim();
						boolean ok = teleport.saveHome(p.getUUID(), new HomeTpaService.SavedLocation(
							name, p.level().dimension().identifier().toString(),
							p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot()));
						p.sendSystemMessage(Component.literal(ok ? "✔ 홈 [" + name + "]을(를) 저장했습니다!" : "✖ 홈 최대 개수 초과")
							.withStyle(ok ? ChatFormatting.GREEN : ChatFormatting.RED));
						return 1;
					})))
			.then(Commands.literal("이동")
				.then(Commands.argument("name", StringArgumentType.greedyString())
					.executes(ctx -> {
						ServerPlayer p = ctx.getSource().getPlayerOrException();
						String name = StringArgumentType.getString(ctx, "name").trim();
						teleport.getHome(p.getUUID(), name).ifPresentOrElse(
							loc -> screens.teleportPlayerTo(p, loc),
							() -> p.sendSystemMessage(Component.literal("✖ 홈 [" + name + "]을(를) 찾을 수 없습니다.").withStyle(ChatFormatting.RED))
						);
						return 1;
					}))));

		d.register(Commands.literal("tpa창").executes(ctx -> {
			screens.openTpaConfirm(ctx.getSource().getPlayerOrException());
			return 1;
		}));
		// Only register /tpaccept, /tpdeny, /back when YATPA is NOT loaded to prevent command collision & recursion
		if (!FabricLoader.getInstance().isModLoaded("yatpa")) {
			d.register(Commands.literal("tpaccept").executes(ctx -> {
				screens.acceptTpa(ctx.getSource().getPlayerOrException());
				return 1;
			}));
			d.register(Commands.literal("tpdeny").executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				teleport.consumeTpa(p.getUUID());
				p.sendSystemMessage(Component.literal("✦ TPA 요청을 거절했습니다.").withStyle(ChatFormatting.YELLOW));
				return 1;
			}));
			d.register(Commands.literal("back").executes(ctx -> {
				screens.teleportBack(ctx.getSource().getPlayerOrException());
				return 1;
			}));
		}

		// /친구, /friend
		for (String alias : new String[]{"친구", "friend"}) {
			d.register(Commands.literal(alias)
				.executes(ctx -> {
					screens.openFriends(ctx.getSource().getPlayerOrException(), DalMarketScreens.FriendsTab.MY_FRIENDS, 0);
					return 1;
				})
				.then(Commands.literal("목록").executes(ctx -> {
					screens.openFriends(ctx.getSource().getPlayerOrException(), DalMarketScreens.FriendsTab.MY_FRIENDS, 0);
					return 1;
				}))
				.then(Commands.literal("추가")
					.then(Commands.argument("target", EntityArgument.player())
						.executes(ctx -> {
							ServerPlayer p = ctx.getSource().getPlayerOrException();
							ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
							var res = friends.sendRequest(p.getUUID(), p.getName().getString(), t.getUUID(), t.getName().getString());
							p.sendSystemMessage(Component.literal((res.success() ? "♥ " : "✖ ") + res.message())
								.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
							if (res.success() && !friends.areFriends(p.getUUID(), t.getUUID())) {
								chat.sendFriendRequestPrompt(t, p.getName().getString());
							}
							return 1;
						})))
				.then(Commands.literal("수락")
					.then(Commands.argument("target", EntityArgument.player())
						.executes(ctx -> {
							ServerPlayer p = ctx.getSource().getPlayerOrException();
							ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
							var res = friends.acceptRequest(p.getUUID(), p.getName().getString(), t.getUUID());
							p.sendSystemMessage(Component.literal((res.success() ? "♥ " : "✖ ") + res.message())
								.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
							if (res.success()) {
								t.sendSystemMessage(Component.literal("♥ " + p.getName().getString() + "님이 친구 요청을 수락했습니다!").withStyle(ChatFormatting.GREEN));
							}
							return 1;
						})))
				.then(Commands.literal("거절")
					.then(Commands.argument("target", EntityArgument.player())
						.executes(ctx -> {
							ServerPlayer p = ctx.getSource().getPlayerOrException();
							ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
							var res = friends.declineRequest(p.getUUID(), t.getUUID());
							p.sendSystemMessage(Component.literal((res.success() ? "✦ " : "✖ ") + res.message()).withStyle(ChatFormatting.YELLOW));
							return 1;
						})))
				.then(Commands.literal("삭제")
					.then(Commands.argument("target", EntityArgument.player())
						.executes(ctx -> {
							ServerPlayer p = ctx.getSource().getPlayerOrException();
							ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
							var res = friends.removeFriend(p.getUUID(), t.getUUID());
							p.sendSystemMessage(Component.literal((res.success() ? "✦ " : "✖ ") + res.message()).withStyle(ChatFormatting.YELLOW));
							return 1;
						}))));
		}

		// /칭호, /title (Player title equip UI)
		for (String alias : new String[]{"칭호", "title"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				screens.openMyTitles(ctx.getSource().getPlayerOrException());
				return 1;
			}));
		}

		// /출석, /checkin, /퀘스트, /quest (Luna's Daily Check-In & Quests)
		for (String alias : new String[]{"출석", "checkin", "퀘스트", "quest"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				if (alias.equals("출석") || alias.equals("checkin")) screens.openCheckIn(ctx.getSource().getPlayerOrException());
				else screens.openDailyHub(ctx.getSource().getPlayerOrException());
				return 1;
			}));
		}

		// /뽑기, /gacha (+ /뽑기 1, /뽑기 5)
		for (String alias : new String[]{"뽑기", "gacha"}) {
			d.register(Commands.literal(alias)
				.executes(ctx -> {
					screens.openGacha(ctx.getSource().getPlayerOrException());
					return 1;
				})
				.then(Commands.literal("1").executes(ctx -> {
					screens.executeGachaPull(ctx.getSource().getPlayerOrException(), 1, false);
					return 1;
				}))
				.then(Commands.literal("5").executes(ctx -> {
					screens.executeGachaPull(ctx.getSource().getPlayerOrException(), 5, false);
					return 1;
				})));
		}

		// /현상금, /bounty (+ /현상금 목록, /현상금 <플레이어> <금액>)
		for (String alias : new String[]{"현상금", "bounty"}) {
			d.register(Commands.literal(alias)
				.executes(ctx -> {
					screens.openBountyBoard(ctx.getSource().getPlayerOrException());
					return 1;
				})
				.then(Commands.literal("목록").executes(ctx -> {
					screens.openBountyBoard(ctx.getSource().getPlayerOrException());
					return 1;
				}))
				.then(Commands.argument("target", EntityArgument.player())
					.then(Commands.argument("amount", LongArgumentType.longArg(BountyService.MIN_BOUNTY))
						.executes(ctx -> {
							ServerPlayer issuer = ctx.getSource().getPlayerOrException();
							ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
							long amount = LongArgumentType.getLong(ctx, "amount");
							var res = bounties.placeBounty(
								issuer.getUUID(), issuer.getName().getString(),
								target.getUUID(), target.getName().getString(), amount
							);
							issuer.sendSystemMessage(Component.literal((res.success() ? "⚔ " : "✖ ") + res.message())
								.withStyle(res.success() ? ChatFormatting.GOLD : ChatFormatting.RED));
							if (res.success() && issuer.level().getServer() != null) {
								issuer.level().getServer().getPlayerList().broadcastSystemMessage(
									Component.literal("⚔ [현상금] " + issuer.getName().getString() + "님이 "
										+ target.getName().getString() + "님에게 " + EconomyService.formatMoney(amount)
										+ "의 현상금을 걸었습니다! (누적 " + EconomyService.formatMoney(res.newTotal()) + ")")
										.withStyle(ChatFormatting.RED, ChatFormatting.BOLD),
									false
								);
								sidebar.refreshNow(issuer);
							}
							return 1;
						}))));
		}

		// /사이드바, /sidebar (Toggle Live Sidebar HUD)
		for (String alias : new String[]{"사이드바", "sidebar"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				ServerPlayer p = ctx.getSource().getPlayerOrException();
				var next = settings.toggleSidebar(p.getUUID());
				sidebar.refreshNow(p);
				p.sendSystemMessage(Component.literal("✦ 사이드바 HUD: " + (next.sidebarEnabled() ? "ON" : "OFF"))
					.withStyle(next.sidebarEnabled() ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
				return 1;
			}));
		}

		// /교환, /trade (1:1 Safe Player Trading)
		for (String alias : new String[]{"교환", "trade"}) {
			d.register(Commands.literal(alias)
				.then(Commands.literal("수락").executes(ctx -> {
					trades.acceptTrade(ctx.getSource().getPlayerOrException());
					return 1;
				}))
				.then(Commands.literal("accept").executes(ctx -> {
					trades.acceptTrade(ctx.getSource().getPlayerOrException());
					return 1;
				}))
				.then(Commands.literal("거절").executes(ctx -> {
					trades.declineTrade(ctx.getSource().getPlayerOrException());
					return 1;
				}))
				.then(Commands.literal("decline").executes(ctx -> {
					trades.declineTrade(ctx.getSource().getPlayerOrException());
					return 1;
				}))
				.then(Commands.argument("target", EntityArgument.player())
					.executes(ctx -> {
						ServerPlayer requester = ctx.getSource().getPlayerOrException();
						ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
						trades.requestTrade(requester, target);
						return 1;
					})));
		}

		// /랜덤티피, /rtp (Safe Overworld Random Teleport)
		for (String alias : new String[]{"랜덤티피", "rtp"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				rtp.execute(ctx.getSource().getPlayerOrException());
				return 1;
			}));
		}

		// /창고 [페이지], /vault [page] (Personal Cloud Vault)
		for (String alias : new String[]{"창고", "vault"}) {
			d.register(Commands.literal(alias)
				.executes(ctx -> {
					vaults.openVault(ctx.getSource().getPlayerOrException(), 1);
					return 1;
				})
				.then(Commands.argument("page", IntegerArgumentType.integer(1, VaultService.MAX_PAGES))
					.executes(ctx -> {
						int page = IntegerArgumentType.getInteger(ctx, "page");
						vaults.openVault(ctx.getSource().getPlayerOrException(), page);
						return 1;
					})));
		}

		// /잠수, /afk (Manual AFK Toggle)
		for (String alias : new String[]{"잠수", "afk"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				afkWelcome.toggleAfk(ctx.getSource().getPlayerOrException());
				return 1;
			}));
		}

		// /스킬, /skills (My Life Skills GUI)
		for (String alias : new String[]{"스킬", "skills"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				screens.openMySkills(ctx.getSource().getPlayerOrException());
				return 1;
			}));
		}

		// /랭킹, /rank, /ranking (Hall of Fame 5-Tab Ranking GUI)
		for (String alias : new String[]{"랭킹", "rank", "ranking"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				screens.openRankMenu(ctx.getSource().getPlayerOrException());
				return 1;
			}));
		}

		// /업적, /achievements (6-row Achievements GUI)
		for (String alias : new String[]{"업적", "achievements"}) {
			d.register(Commands.literal(alias).executes(ctx -> {
				screens.openAchievements(ctx.getSource().getPlayerOrException(), 0);
				return 1;
			}));
		}

		// /레벨, /level (Permanent RPG Level)
		for (String alias : new String[]{"레벨", "level"}) {
			d.register(Commands.literal(alias)
				.executes(ctx -> {
					ServerPlayer p = ctx.getSource().getPlayerOrException();
					var st = permLevels.get(p.getUUID());
					p.sendSystemMessage(Component.literal("★ [영구 RPG 레벨] Lv." + st.level() + " / " + PermanentLevelService.MAX_LEVEL
						+ " (XP: " + st.xp() + " / " + st.requiredXp() + ", 누적: " + String.format("%,d", st.totalXp()) + " XP)")
						.withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
					return 1;
				})
				.then(Commands.literal("순위").executes(ctx -> {
					var top = permLevels.getTopLevels(10);
					ctx.getSource().sendSuccess(() -> Component.literal("★ 영구 RPG 레벨 TOP " + top.size()).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
					for (int i = 0; i < top.size(); i++) {
						var e = top.get(i);
						int rank = i + 1;
						ctx.getSource().sendSuccess(() -> Component.literal(" #" + rank + " " + e.name() + " — Lv." + e.level() + " (" + String.format("%,d", e.totalXp()) + " XP)")
							.withStyle(rank <= 3 ? ChatFormatting.YELLOW : ChatFormatting.GRAY), false);
					}
					return 1;
				})));
		}

		// /명성, /fame (+ /명성 순위)
		for (String alias : new String[]{"명성", "fame"}) {
			d.register(Commands.literal(alias)
				.executes(ctx -> {
					ServerPlayer p = ctx.getSource().getPlayerOrException();
					long fame = bounties.getFame(p.getUUID());
					double atkPct = BountyService.atkBonusForFame(fame) * 100.0;
					double defPct = BountyService.defReductionForFame(fame) * 100.0;
					var excl = bounties.getExclusiveFameTitle(p.getUUID());
					p.sendSystemMessage(Component.literal("⚔ [명성 정보] 보유 명성: " + String.format("%,d", fame)
						+ String.format(" | PvP 공격력 +%.1f%% · 방어력 +%.1f%%", atkPct, defPct))
						.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
					if (excl.isPresent()) {
						p.sendSystemMessage(Component.literal("✦ 적용 중인 전용 명성 칭호: ").withStyle(ChatFormatting.GRAY)
							.append(UiTheme.formatTitleComponent(excl.get())));
					} else {
						p.sendSystemMessage(Component.literal("✦ 40,000,000 이상 [✦ 검황 ✦] · 100,000,000 이상 [✧ 검성 ✧] · 서버 1위(1,000만 이상) [✦ 절대자 ✦]")
							.withStyle(ChatFormatting.GRAY));
					}
					return 1;
				})
				.then(Commands.literal("순위").executes(ctx -> {
					var top = bounties.getTopFame(10);
					ctx.getSource().sendSuccess(() -> Component.literal("⚔ 서버 명성 TOP " + top.size()).withStyle(ChatFormatting.RED, ChatFormatting.BOLD), false);
					for (int i = 0; i < top.size(); i++) {
						var e = top.get(i);
						int rank = i + 1;
						String badge = (rank == 1 && e.fame() >= BountyService.FAME_ABSOLUTE_MIN) ? "[✦ 절대자 ✦] " : (e.fame() >= BountyService.FAME_SWORD_SAINT ? "[✧ 검성 ✧] " : (e.fame() >= BountyService.FAME_SWORD_EMPEROR ? "[✦ 검황 ✦] " : ""));
						ctx.getSource().sendSuccess(() -> Component.literal(" #" + rank + " " + badge + e.name() + " — " + String.format("%,d", e.fame()))
							.withStyle(rank == 1 ? ChatFormatting.LIGHT_PURPLE : (rank <= 3 ? ChatFormatting.GOLD : ChatFormatting.GRAY)), false);
					}
					return 1;
				})));
		}

		// /관리, /admin (OP-only server management system)
		for (String alias : new String[]{"관리", "admin"}) {
			d.register(Commands.literal(alias)
				.requires(src -> {
					if (src.getEntity() instanceof ServerPlayer sp) {
						return ServerHudManager.isAdmin(sp);
					}
					return true; // Console allowed
				})
				.executes(ctx -> {
					screens.openAdminPanel(ctx.getSource().getPlayerOrException());
					return 1;
				})
				.then(Commands.literal("웹")
					.executes(ctx -> {
						sendWebMagicLink(ctx.getSource(), webAdmin);
						return 1;
					})
					.then(Commands.literal("포트")
						.then(Commands.argument("port", IntegerArgumentType.integer(1024, 65535))
							.executes(ctx -> {
								int port = IntegerArgumentType.getInteger(ctx, "port");
								if (webAdmin == null || !webAdmin.updatePortAndRestart(port)) {
									ctx.getSource().sendSuccess(() -> Component.literal("✖ 웹 패널 포트(" + port + ") 변경에 실패했습니다. 이미 사용 중이거나 권한이 없는 포트일 수 있습니다.").withStyle(ChatFormatting.RED), false);
									return 1;
								}
								ctx.getSource().sendSuccess(() -> Component.literal("✔ 웹 패널 포트를 " + port + "번으로 즉시 재시작했습니다!").withStyle(ChatFormatting.GREEN), false);
								sendWebMagicLink(ctx.getSource(), webAdmin);
								return 1;
							})))
					.then(Commands.literal("주소")
						.then(Commands.argument("host", StringArgumentType.greedyString())
							.executes(ctx -> {
								String host = StringArgumentType.getString(ctx, "host").trim()
									.replaceFirst("^https?://", "");
								int slash = host.indexOf('/');
								if (slash >= 0) host = host.substring(0, slash);
								if (webAdmin == null || !webAdmin.setPublicHost(host)) {
									ctx.getSource().sendSuccess(() -> Component.literal("✖ 웹 패널 주소 저장에 실패했습니다.").withStyle(ChatFormatting.RED), false);
									return 1;
								}
								String finalHost = host;
								ctx.getSource().sendSuccess(() -> Component.literal("✔ 웹 패널 주소를 " + finalHost + "(으)로 설정했습니다!").withStyle(ChatFormatting.GREEN), false);
								sendWebMagicLink(ctx.getSource(), webAdmin);
								return 1;
							}))))
				.then(Commands.literal("web")
					.executes(ctx -> {
						sendWebMagicLink(ctx.getSource(), webAdmin);
						return 1;
					}))
				.then(Commands.literal("돈")
					.then(Commands.literal("지급")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("amount", LongArgumentType.longArg(1))
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									long amt = LongArgumentType.getLong(ctx, "amount");
									economy.deposit(t.getUUID(), t.getName().getString(), amt, "ADMIN_GIVE", "by " + ctx.getSource().getTextName());
									ctx.getSource().sendSuccess(() -> Component.literal("✔ [관리자] " + t.getName().getString() + "님에게 " + EconomyService.formatMoney(amt) + " 지급").withStyle(ChatFormatting.GREEN), true);
									t.sendSystemMessage(Component.literal("✦ 관리자로부터 " + EconomyService.formatMoney(amt) + "을(를) 지급받았습니다.").withStyle(ChatFormatting.GOLD));
									return 1;
								}))))
					.then(Commands.literal("차감")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("amount", LongArgumentType.longArg(1))
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									long amt = LongArgumentType.getLong(ctx, "amount");
									boolean ok = economy.withdraw(t.getUUID(), t.getName().getString(), amt, "ADMIN_TAKE", "by " + ctx.getSource().getTextName());
									ctx.getSource().sendSuccess(() -> Component.literal(ok ? "✔ 차감 완료" : "✖ 대상 잔액 부족").withStyle(ok ? ChatFormatting.YELLOW : ChatFormatting.RED), false);
									return 1;
								}))))
					.then(Commands.literal("설정")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("amount", LongArgumentType.longArg(0))
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									long amt = LongArgumentType.getLong(ctx, "amount");
									economy.setBalance(t.getUUID(), t.getName().getString(), amt, ctx.getSource().getTextName(), "admin set");
									ctx.getSource().sendSuccess(() -> Component.literal("✔ [관리자] " + t.getName().getString() + "님의 잔액을 " + EconomyService.formatMoney(amt) + "(으)로 설정").withStyle(ChatFormatting.GOLD), true);
									return 1;
								})))))
				.then(Commands.literal("시세초기화").executes(ctx -> {
					int cnt = market.resetAllPricesToBase();
					ctx.getSource().sendSuccess(() -> Component.literal("✔ [관리자] " + cnt + "개 상품의 변동 시세를 기본가로 초기화했습니다.").withStyle(ChatFormatting.GOLD), true);
					return 1;
				}))
				.then(Commands.literal("전투해제")
					.then(Commands.argument("target", EntityArgument.player())
						.executes(ctx -> {
							ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
							combat.clear(t.getUUID());
							ctx.getSource().sendSuccess(() -> Component.literal("✔ " + t.getName().getString() + "님의 전투 모드를 해제했습니다.").withStyle(ChatFormatting.AQUA), true);
							t.sendSystemMessage(Component.literal("✦ 관리자에 의해 전투 모드가 해제되었습니다.").withStyle(ChatFormatting.AQUA));
							return 1;
						})))
				.then(Commands.literal("공지")
					.then(Commands.argument("message", StringArgumentType.greedyString())
						.executes(ctx -> {
							String msg = StringArgumentType.getString(ctx, "message");
							var server = ctx.getSource().getServer();
							Component banner = Component.empty()
								.append(Component.literal("\n★ [서버 공지] ").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
								.append(Component.literal(msg + "\n").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
							server.getPlayerList().broadcastSystemMessage(banner, false);
							return 1;
						})))
				.then(Commands.literal("로그").executes(ctx -> {
					screens.printAuditLogs(ctx.getSource().getPlayerOrException(), 10);
					return 1;
				}))
				.then(Commands.literal("길드해산")
					.then(Commands.argument("guildName", StringArgumentType.greedyString())
						.executes(ctx -> {
							var res = guilds.adminDisbandGuild(StringArgumentType.getString(ctx, "guildName").trim());
							ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
								.withStyle(res.success() ? ChatFormatting.YELLOW : ChatFormatting.RED), true);
							return 1;
						})))
				.then(Commands.literal("칭호")
					.then(Commands.literal("목록").executes(ctx -> {
						var all = titles.listAllTitles();
						ctx.getSource().sendSuccess(() -> Component.literal("★ 등록된 칭호 (" + all.size() + "개):").withStyle(ChatFormatting.GOLD), false);
						for (var td : all) {
							ctx.getSource().sendSuccess(() -> Component.literal(" - " + td.key() + " : ")
								.withStyle(ChatFormatting.GRAY)
								.append(Component.literal("[" + td.displayText() + "]").withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(td.rgb()).withBold(true)))
								.append(Component.literal(" (" + td.colorHex() + ")").withStyle(ChatFormatting.DARK_GRAY)), false);
						}
						return 1;
					}))
					.then(Commands.literal("생성")
						.then(Commands.argument("args", StringArgumentType.greedyString())
							.executes(ctx -> {
								String raw = StringArgumentType.getString(ctx, "args").trim();
								String[] split = raw.split("\\s+", 2);
								if (split.length < 2 || split[1].isBlank()) {
									ctx.getSource().sendSuccess(() -> Component.literal("✖ 사용법: /관리 칭호 생성 <ID> <칭호텍스트> [#색상코드]").withStyle(ChatFormatting.RED), false);
									return 0;
								}
								String id = split[0].trim();
								String rest = split[1].trim();
								String text = rest;
								String colorHex = "#FACC15";
								int lastSpace = rest.lastIndexOf(' ');
								if (lastSpace > 0 && rest.substring(lastSpace + 1).startsWith("#")) {
									text = rest.substring(0, lastSpace).trim();
									colorHex = rest.substring(lastSpace + 1).trim();
								}
								var res = titles.createTitle(id, text, colorHex);
								ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
									.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED), true);
								return 1;
							})))
					.then(Commands.literal("삭제")
						.then(Commands.argument("id", StringArgumentType.greedyString())
							.executes(ctx -> {
								var res = titles.deleteTitle(StringArgumentType.getString(ctx, "id").trim());
								ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✦ " : "✖ ") + res.message())
									.withStyle(res.success() ? ChatFormatting.YELLOW : ChatFormatting.RED), true);
								return 1;
							})))
					.then(Commands.literal("지급")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("id", StringArgumentType.greedyString())
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									String id = StringArgumentType.getString(ctx, "id").trim();
									var res = titles.grantTitle(t.getUUID(), id, true);
									if (res.success()) {
										hud.syncRoleTeam(t);
										t.sendSystemMessage(Component.literal("★ 관리자로부터 새 칭호를 받았습니다! (/칭호 로 변경 가능)").withStyle(ChatFormatting.GOLD));
									}
									ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
										.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED), true);
									return 1;
								}))))
					.then(Commands.literal("회수")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("id", StringArgumentType.greedyString())
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									var res = titles.revokeTitle(t.getUUID(), StringArgumentType.getString(ctx, "id").trim());
									if (res.success()) hud.syncRoleTeam(t);
									ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✦ " : "✖ ") + res.message())
										.withStyle(res.success() ? ChatFormatting.YELLOW : ChatFormatting.RED), true);
									return 1;
								}))))
					.then(Commands.literal("접속알림")
						.then(Commands.argument("args", StringArgumentType.greedyString())
							.executes(ctx -> {
								String[] parts = StringArgumentType.getString(ctx, "args").trim().split("\\s+");
								if (parts.length < 2) {
									ctx.getSource().sendSuccess(() -> Component.literal("✖ 사용법: /관리 칭호 접속알림 <칭호ID> <on|off>").withStyle(ChatFormatting.RED), false);
									return 0;
								}
								String id = parts[0].trim();
								String flag = parts[1].trim().toLowerCase();
								boolean on = flag.equals("on") || flag.equals("켜기") || flag.equals("true") || flag.equals("1");
								boolean off = flag.equals("off") || flag.equals("끄기") || flag.equals("false") || flag.equals("0");
								if (!on && !off) {
									ctx.getSource().sendSuccess(() -> Component.literal("✖ on 또는 off 를 입력해주세요.").withStyle(ChatFormatting.RED), false);
									return 0;
								}
								var res = titles.setJoinAnnounce(id, on);
								ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
									.withStyle(res.success() ? (on ? ChatFormatting.GREEN : ChatFormatting.YELLOW) : ChatFormatting.RED), true);
								return 1;
							}))))
				.then(Commands.literal("아이템")
					.executes(ctx -> {
						screens.openAdminItemEditor(ctx.getSource().getPlayerOrException());
						return 1;
					})
					.then(Commands.literal("이름")
						.then(Commands.argument("text", StringArgumentType.greedyString())
							.executes(ctx -> {
								ServerPlayer p = ctx.getSource().getPlayerOrException();
								ItemStack hand = p.getMainHandItem();
								if (hand.isEmpty()) {
									p.sendSystemMessage(Component.literal("✖ 손에 아이템을 들어주세요.").withStyle(ChatFormatting.RED));
									return 0;
								}
								hand.set(DataComponents.CUSTOM_NAME, UiTheme.parseColorCodes(StringArgumentType.getString(ctx, "text")));
								p.sendSystemMessage(Component.literal("✔ 아이템 이름을 변경했습니다!").withStyle(ChatFormatting.GREEN));
								return 1;
							})))
					.then(Commands.literal("설명추가")
						.then(Commands.argument("text", StringArgumentType.greedyString())
							.executes(ctx -> {
								ServerPlayer p = ctx.getSource().getPlayerOrException();
								ItemStack hand = p.getMainHandItem();
								if (hand.isEmpty()) {
									p.sendSystemMessage(Component.literal("✖ 손에 아이템을 들어주세요.").withStyle(ChatFormatting.RED));
									return 0;
								}
								ItemLore existing = hand.get(DataComponents.LORE);
								List<Component> lines = existing != null ? new ArrayList<>(existing.lines()) : new ArrayList<>();
								lines.add(UiTheme.parseColorCodes(StringArgumentType.getString(ctx, "text")));
								hand.set(DataComponents.LORE, new ItemLore(lines));
								p.sendSystemMessage(Component.literal("✔ 아이템 설명 줄을 추가했습니다!").withStyle(ChatFormatting.GREEN));
								return 1;
							})))
					.then(Commands.literal("설명초기화").executes(ctx -> {
						ServerPlayer p = ctx.getSource().getPlayerOrException();
						ItemStack hand = p.getMainHandItem();
						if (hand.isEmpty()) {
							p.sendSystemMessage(Component.literal("✖ 손에 아이템을 들어주세요.").withStyle(ChatFormatting.RED));
							return 0;
						}
						hand.remove(DataComponents.LORE);
						p.sendSystemMessage(Component.literal("✔ 아이템 설명(Lore)을 초기화했습니다.").withStyle(ChatFormatting.YELLOW));
						return 1;
					})))
				.then(Commands.literal("업적")
					.then(Commands.literal("추가")
						.then(Commands.argument("args", StringArgumentType.greedyString())
							.executes(ctx -> {
								String[] parts = StringArgumentType.getString(ctx, "args").trim().split("\\s+", 5);
								if (parts.length < 5) {
									ctx.getSource().sendSuccess(() -> Component.literal("✖ 사용법: /관리 업적 추가 <ID> <업적이름> <보상칭호ID|없음> <보상금액> <설명>")
										.withStyle(ChatFormatting.RED), false);
									return 0;
								}
								long money;
								try {
									money = Math.max(0L, Long.parseLong(parts[3]));
								} catch (NumberFormatException e) {
									ctx.getSource().sendSuccess(() -> Component.literal("✖ 보상금액은 숫자로 입력해주세요: " + parts[3]).withStyle(ChatFormatting.RED), false);
									return 0;
								}
								String rewardTitle = (parts[2].equals("없음") || parts[2].equals("-") || parts[2].equalsIgnoreCase("none")) ? "" : parts[2];
								var res = achievements.create(parts[0], parts[1], parts[4], rewardTitle, money, "minecraft:nether_star");
								ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
									.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED), true);
								return 1;
							})))
					.then(Commands.literal("삭제")
						.then(Commands.argument("id", StringArgumentType.greedyString())
							.executes(ctx -> {
								var res = achievements.delete(StringArgumentType.getString(ctx, "id").trim());
								ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✦ " : "✖ ") + res.message())
									.withStyle(res.success() ? ChatFormatting.YELLOW : ChatFormatting.RED), true);
								return 1;
							})))
					.then(Commands.literal("지급")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("id", StringArgumentType.greedyString())
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									var res = achievements.unlock(t, StringArgumentType.getString(ctx, "id").trim());
									ctx.getSource().sendSuccess(() -> Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
										.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED), true);
									return 1;
								})))))
				.then(Commands.literal("레벨")
					.then(Commands.literal("설정")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("level", IntegerArgumentType.integer(1, PermanentLevelService.MAX_LEVEL))
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									int lv = IntegerArgumentType.getInteger(ctx, "level");
									permLevels.setLevel(t.getUUID(), t.getName().getString(), lv);
									achievements.checkPermLevel300(t, lv);
									sidebar.refreshNow(t);
									ctx.getSource().sendSuccess(() -> Component.literal("✔ [관리자] " + t.getName().getString() + "님의 영구 레벨을 Lv." + lv + "(으)로 설정했습니다.").withStyle(ChatFormatting.AQUA), true);
									t.sendSystemMessage(Component.literal("✦ 관리자에 의해 영구 레벨이 Lv." + lv + "(으)로 설정되었습니다.").withStyle(ChatFormatting.AQUA));
									return 1;
								})))))
				.then(Commands.literal("심장")
					.then(Commands.literal("지급")
						.then(Commands.argument("target", EntityArgument.player())
							.executes(ctx -> {
								ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
								ItemStack heart = AngelHeartService.createAngelHeart(1);
								if (!t.getInventory().add(heart)) t.spawnAtLocation(t.level(), heart);
								ctx.getSource().sendSuccess(() -> Component.literal("♥ [관리자] " + t.getName().getString() + "님에게 천사의 심장 1개를 지급했습니다.").withStyle(ChatFormatting.LIGHT_PURPLE), true);
								t.sendSystemMessage(Component.literal("♥ 관리자로부터 [✦ 천사의 심장 ✦] 1개를 지급받았습니다!").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
								return 1;
							})
							.then(Commands.argument("count", IntegerArgumentType.integer(1, 16))
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									int cnt = IntegerArgumentType.getInteger(ctx, "count");
									ItemStack heart = AngelHeartService.createAngelHeart(cnt);
									if (!t.getInventory().add(heart)) t.spawnAtLocation(t.level(), heart);
									ctx.getSource().sendSuccess(() -> Component.literal("♥ [관리자] " + t.getName().getString() + "님에게 천사의 심장 " + cnt + "개를 지급했습니다.").withStyle(ChatFormatting.LIGHT_PURPLE), true);
									t.sendSystemMessage(Component.literal("♥ 관리자로부터 [✦ 천사의 심장 ✦] " + cnt + "개를 지급받았습니다!").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
									return 1;
								}))))
					.then(Commands.literal("설정")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("hearts", IntegerArgumentType.integer(0, AngelHeartService.MAX_BONUS_HEARTS))
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									int h = IntegerArgumentType.getInteger(ctx, "hearts");
									if (AngelHeartService.INSTANCE != null) {
										AngelHeartService.INSTANCE.setBonusHearts(t.getUUID(), h);
										AngelHeartService.INSTANCE.applyBonusHealth(t);
									}
									ctx.getSource().sendSuccess(() -> Component.literal("♥ [관리자] " + t.getName().getString() + "님의 천사의 심장 추가 체력을 +" + h + "칸으로 설정했습니다.").withStyle(ChatFormatting.LIGHT_PURPLE), true);
									return 1;
								})))))
				.then(Commands.literal("명성")
					.then(Commands.literal("설정")
						.then(Commands.argument("target", EntityArgument.player())
							.then(Commands.argument("amount", LongArgumentType.longArg(0))
								.executes(ctx -> {
									ServerPlayer t = EntityArgument.getPlayer(ctx, "target");
									long amt = LongArgumentType.getLong(ctx, "amount");
									bounties.setFame(t.getUUID(), t.getName().getString(), amt);
									hud.syncRoleTeam(t);
									sidebar.refreshNow(t);
									ctx.getSource().sendSuccess(() -> Component.literal("✔ [관리자] " + t.getName().getString() + "님의 명성을 " + String.format("%,d", amt) + "(으)로 설정했습니다.").withStyle(ChatFormatting.GOLD), true);
									t.sendSystemMessage(Component.literal("⚔ 관리자에 의해 명성이 " + String.format("%,d", amt) + "(으)로 설정되었습니다.").withStyle(ChatFormatting.GOLD));
									return 1;
								}))))));
		}
	}

	private static int handleBuyOrSellCommand(ServerPlayer p, DynamicMarketService market, DalMarketScreens screens, String rawArgs, boolean isBuy) {
		String raw = rawArgs == null ? "" : rawArgs.trim();
		int lastSpace = raw.lastIndexOf(' ');
		if (lastSpace <= 0) {
			p.sendSystemMessage(Component.literal("✖ 사용법: " + (isBuy ? "/구매" : "/판매") + " <아이템키 또는 이름> <수량>").withStyle(ChatFormatting.RED));
			return 0;
		}
		String query = raw.substring(0, lastSpace).trim();
		int count;
		try {
			count = Integer.parseInt(raw.substring(lastSpace + 1).trim());
		} catch (NumberFormatException e) {
			p.sendSystemMessage(Component.literal("✖ 수량은 1~" + DynamicMarketService.MAX_BULK_COUNT + " 사이의 숫자로 입력해주세요.").withStyle(ChatFormatting.RED));
			return 0;
		}
		if (count < 1 || count > DynamicMarketService.MAX_BULK_COUNT) {
			p.sendSystemMessage(Component.literal("✖ 수량은 1~" + DynamicMarketService.MAX_BULK_COUNT + " 사이여야 합니다.").withStyle(ChatFormatting.RED));
			return 0;
		}
		var opt = market.findByKey(query.toLowerCase());
		if (opt.isEmpty()) {
			String normQuery = query.replace(" ", "");
			for (String k : market.getAllKeys()) {
				var cand = market.findByKey(k);
				if (cand.isPresent()) {
					String dn = cand.get().displayName();
					if (dn.equalsIgnoreCase(query) || dn.replace(" ", "").equalsIgnoreCase(normQuery)) {
						opt = cand;
						break;
					}
				}
			}
		}
		if (opt.isEmpty()) {
			p.sendSystemMessage(Component.literal("✖ 존재하지 않는 상점 아이템입니다: " + query).withStyle(ChatFormatting.RED));
			return 0;
		}
		if (isBuy) {
			screens.handleMarketBuy(p, opt.get(), count);
		} else {
			screens.handleMarketSell(p, opt.get(), count);
		}
		return 1;
	}

	private static void sendWebMagicLink(CommandSourceStack src, AdminWebServer webAdmin) {
		if (webAdmin == null || !webAdmin.isRunning()) {
			src.sendSuccess(() -> Component.literal("✖ 웹 관리자 패널이 꺼져 있거나 포트가 막혀 있습니다. '/관리 웹 포트 <포트번호>'로 변경해보세요.")
				.withStyle(ChatFormatting.RED), false);
			return;
		}
		String url = webAdmin.createMagicLoginUrl();
		if (url == null) {
			src.sendSuccess(() -> Component.literal("✖ 웹 링크 생성에 실패했습니다.").withStyle(ChatFormatting.RED), false);
			return;
		}
		Component linkBtn = Component.literal("  ▶ [✦ 달빛상회 웹 관리자 패널 열기 (클릭) ✦]")
			.withStyle(style -> style
				.withColor(ChatFormatting.AQUA)
				.withBold(true)
				.withUnderlined(true)
				.withClickEvent(new ClickEvent.OpenUrl(URI.create(url)))
				.withHoverEvent(new HoverEvent.ShowText(
					Component.literal("클릭하면 비밀번호 입력 없이 바로 웹 패널에 로그인됩니다! (5분간 1회 유효)\n" + url)
						.withStyle(ChatFormatting.YELLOW))));
		src.sendSuccess(() -> Component.literal("\n✦ [DalMarket 웹 패널] 아래 버튼을 클릭해 바로 접속하세요!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
		src.sendSuccess(() -> linkBtn, false);
		src.sendSuccess(() -> Component.literal("  (포트 변경: /관리 웹 포트 <번호> · 주소 변경: /관리 웹 주소 <IP 또는 도메인>)\n").withStyle(ChatFormatting.DARK_GRAY), false);
	}

	private static int switchChat(ServerPlayer p, PlayerSettingsService settings, PlayerSettingsService.ChatChannel ch) {
		settings.setChatChannel(p.getUUID(), ch);
		p.sendSystemMessage(Component.literal("✦ 채팅 채널: [" + ch.label + "]").withStyle(ChatFormatting.AQUA));
		return 1;
	}

	private static int registerHandListing(ServerPlayer player, AuctionService auction, AuctionService.ListingType type, long price) {
		ItemStack hand = player.getMainHandItem();
		if (hand.isEmpty()) {
			player.sendSystemMessage(Component.literal("✖ 손에 등록할 아이템을 들어주세요.").withStyle(ChatFormatting.RED));
			return 0;
		}
		ItemStack copy = hand.copy();
		String itemId = ItemCodecHelper.itemIdOf(copy);
		String itemName = copy.getHoverName().getString();
		String snbt = ItemCodecHelper.encode(copy, player.level().registryAccess());

		// Remove from hand first, then insert into SQLite transaction (rollback restores if error)
		hand.setCount(0);
		try {
			auction.createListing(type, player.getUUID(), player.getName().getString(), itemId, itemName, copy.getCount(), snbt, price);
			String label = type == AuctionService.ListingType.AUCTION ? "경매장" : "유저 상점";
			player.sendSystemMessage(Component.literal("✔ " + label + "에 " + itemName + " x" + copy.getCount() + "을(를) " + EconomyService.formatMoney(price) + "에 등록했습니다!")
				.withStyle(ChatFormatting.GREEN));
			return 1;
		} catch (Exception e) {
			player.getInventory().add(copy);
			player.sendSystemMessage(Component.literal("✖ 매물 등록 중 오류가 발생해 아이템이 반환되었습니다.").withStyle(ChatFormatting.RED));
			return 0;
		}
	}
}


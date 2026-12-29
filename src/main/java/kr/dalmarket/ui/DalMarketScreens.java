package kr.dalmarket.ui;

import kr.dalmarket.economy.AuctionService;
import kr.dalmarket.economy.BountyService;
import kr.dalmarket.economy.DynamicMarketService;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.economy.GachaService;
import kr.dalmarket.economy.MarketItem;
import kr.dalmarket.gameplay.AchievementService;
import kr.dalmarket.gameplay.PermanentLevelService;
import kr.dalmarket.gameplay.QuestService;
import kr.dalmarket.gameplay.SkillService;
import kr.dalmarket.runtime.ChatAndRoleHandler;
import kr.dalmarket.runtime.ServerHudManager;
import kr.dalmarket.runtime.SidebarHudManager;
import kr.dalmarket.social.CombatTagService;
import kr.dalmarket.social.FriendService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TeamService;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.teleport.HomeTpaService;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Unit;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Unified interactive GUI controller matching the pixel-art resource pack layouts 1:1.
 */
public final class DalMarketScreens {
	public enum MarketTab {
		AUCTION("경매장"),
		USER_SHOP("유저 상점"),
		MY_LISTINGS("내 매물"),
		MAIL("안전 우편함");

		public final String label;
		MarketTab(String label) { this.label = label; }
	}

	public enum FriendsTab {
		MY_FRIENDS("내 친구"),
		REQUESTS("받은 요청"),
		ADD_ONLINE("온라인 추가");

		public final String label;
		FriendsTab(String label) { this.label = label; }
	}

	public enum RankTab {
		WEALTH("재산 TOP", Items.GOLD_INGOT, 0xFACC15),
		GUILD("길드 TOP", Items.SHIELD, 0x60A5FA),
		BOUNTY("현상금 TOP", Items.DIAMOND_SWORD, 0xFB7185),
		SKILLS("생활 스킬 TOP", Items.DIAMOND_PICKAXE, 0x4ADE80),
		CHECKIN("연속 출석 TOP", Items.NETHER_STAR, 0xF472B6);

		public final String label;
		public final net.minecraft.world.item.Item iconItem;
		public final int colorRgb;

		RankTab(String label, net.minecraft.world.item.Item iconItem, int colorRgb) {
			this.label = label;
			this.iconItem = iconItem;
			this.colorRgb = colorRgb;
		}
	}

	private final EconomyService economy;
	private final DynamicMarketService market;
	private final AuctionService auction;
	private final GuildService guilds;
	private final TeamService teams;
	private final FriendService friends;
	private final TitleService titles;
	private final PlayerSettingsService settings;
	private final CombatTagService combat;
	private final HomeTpaService teleport;
	private final ServerHudManager hud;
	private final ChatAndRoleHandler chat;
	private final BountyService bounties;
	private final QuestService quests;
	private final GachaService gacha;
	private final SidebarHudManager sidebar;
	private final SkillService skills;
	private final AchievementService achievements;
	private final PermanentLevelService permLevels;
	private final boolean yatpaLoaded;
	private final Set<UUID> bulkModePlayers = ConcurrentHashMap.newKeySet();

	public DalMarketScreens(EconomyService economy, DynamicMarketService market, AuctionService auction,
	                        GuildService guilds, TeamService teams, FriendService friends, TitleService titles,
	                        PlayerSettingsService settings, CombatTagService combat, HomeTpaService teleport,
	                        ServerHudManager hud, ChatAndRoleHandler chat,
	                        BountyService bounties, QuestService quests, GachaService gacha, SidebarHudManager sidebar,
	                        SkillService skills, AchievementService achievements, PermanentLevelService permLevels) {
		this.economy = economy;
		this.market = market;
		this.auction = auction;
		this.guilds = guilds;
		this.teams = teams;
		this.friends = friends;
		this.titles = titles;
		this.settings = settings;
		this.combat = combat;
		this.teleport = teleport;
		this.hud = hud;
		this.chat = chat;
		this.bounties = bounties;
		this.quests = quests;
		this.gacha = gacha;
		this.sidebar = sidebar;
		this.skills = skills;
		this.achievements = achievements;
		this.permLevels = permLevels;
		this.yatpaLoaded = FabricLoader.getInstance().isModLoaded("yatpa");
	}

	private boolean rp(ServerPlayer p) {
		return settings.get(p.getUUID()).resourcePackUi();
	}

	// =========================================================================
	// 1. 통합 메뉴 (Hub)
	// =========================================================================
	public void openHub(ServerPlayer player) {
		boolean rp = rp(player);
		economy.ensureAccount(player.getUUID(), player.getName().getString());
		long balance = economy.getBalance(player.getUUID());
		int mailCount = auction.getUnclaimedMail(player.getUUID()).size();
		Optional<GuildService.GuildInfo> guild = guilds.getGuildByPlayer(player.getUUID());
		Optional<TeamService.Team> team = teams.getTeam(player.getUUID());
		PlayerSettingsService.Settings st = settings.get(player.getUUID());

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_HUB, "달빛상회 통합 메뉴", rp))
			.withKey("hub");

		// Row 0: 3 Wide Quick Action Pills (0..2 Wallet/Rank, 3..5 Sell Hand, 6..8 Safe Mailbox)
		gui.setWideButton(0, 0, 0, 2, UiTheme.wideHitbox("내 지갑 · 명예의 전당", 0xFACC15, List.of(
			UiTheme.kvLine("보유 금액", EconomyService.formatMoney(balance), 0x4ADE80),
			UiTheme.kvLine("소속 길드", guild.map(g -> "[" + g.tag() + "] " + g.name()).orElse("없음"), 0xFDE68A),
			UiTheme.kvLine("소속 팀", team.map(t -> t.size() + " / " + TeamService.MAX_MEMBERS + "명").orElse("없음"), 0x5EEAD4),
			UiTheme.line("▸ 클릭하여 명예의 전당 (5개 랭킹) 보기", 0xFACC15)
		), rp, Items.GOLD_INGOT), (p, b, i) -> openHallOfFame(p, RankTab.WEALTH));

		gui.setWideButton(0, 3, 0, 5, UiTheme.wideHitbox("손에 든 아이템 즉시 판매", 0x4ADE80, List.of(
			UiTheme.line("현재 손에 들고 있는 아이템을 시세에 맞춰 즉시 판매합니다.", 0xCBD5E1),
			UiTheme.line("▸ 클릭하여 즉시 판매", 0x4ADE80)
		), rp, Items.GOLD_NUGGET), (p, b, i) -> {
			sellHandItem(p);
			openHub(p);
		});

		gui.setWideButton(0, 6, 0, 8, UiTheme.wideHitbox("안전 우편함 (" + mailCount + ")", mailCount > 0 ? 0x4ADE80 : 0xCBD5E1, List.of(
			UiTheme.line("거래소 구매/낙찰/취소 아이템이 안전하게 보관됩니다.", 0xCBD5E1),
			UiTheme.kvLine("미수령 아이템", mailCount + "건", mailCount > 0 ? 0x4ADE80 : 0x94A3B8),
			UiTheme.line("▸ 클릭하여 수령", 0xFACC15)
		), rp, Items.CHEST_MINECART), (p, b, i) -> openMarket(p, MarketTab.MAIL, 0));

		// Rows 1-2: 3 Massive 3x2 Hero Cards (Shop, Market, Guild)
		gui.setWideButton(1, 0, 2, 2, UiTheme.wideHitbox("변동시세 서버 상점", 0xFACC15, List.of(
			UiTheme.line("수요와 공급에 따라 실시간 시세가 변동합니다.", 0xCBD5E1),
			UiTheme.line("광물 · 농산물 · 건축 · 몬스터 · 특수", 0x94A3B8),
			UiTheme.line("▸ 클릭하여 입장", 0x4ADE80)
		), rp, Items.EMERALD), (p, b, i) -> openShop(p, MarketItem.Category.MINERAL, 0));

		gui.setWideButton(1, 3, 2, 5, UiTheme.wideHitbox("경매장 · 유저 상점", 0xC084FC, List.of(
			UiTheme.line("유저 간 자유 거래소 & 고정가 유저 상점", 0xCBD5E1),
			UiTheme.line("등록: /경매 등록 <가격> · /유저상점 등록 <가격>", 0x94A3B8),
			UiTheme.line("▸ 좌클릭: 경매장 | 우클릭: 유저 상점", 0xC084FC)
		), rp, Items.GOLD_BLOCK), (p, b, i) -> openMarket(p, b == 1 ? MarketTab.USER_SHOP : MarketTab.AUCTION, 0));

		gui.setWideButton(1, 6, 2, 8, UiTheme.wideHitbox("길드 관리", 0x60A5FA, List.of(
			UiTheme.line("최대 21명 · 공동 금고 · 길드기사 소환", 0xCBD5E1),
			UiTheme.kvLine("현재 길드", guild.map(g -> g.name() + " (Lv." + g.level() + ")").orElse("미가입"), 0xFDE68A),
			UiTheme.line("▸ 클릭하여 열기", 0xFACC15)
		), rp, Items.SHIELD), (p, b, i) -> openGuild(p));

		// Row 3: Team, Friends, Home & TPA
		gui.setWideButton(3, 0, 3, 2, UiTheme.wideHitbox("팀 (파티) 관리", 0x5EEAD4, List.of(
			UiTheme.line("최대 8명 · 실시간 좌표 공유 · 자동 위임", 0xCBD5E1),
			UiTheme.kvLine("현재 인원", team.map(t -> t.size() + "명").orElse("미가입"), 0x5EEAD4)
		), rp, Items.COMPASS), (p, b, i) -> openTeam(p));

		int friendCount = friends.getFriends(player.getUUID()).size();
		int reqCount = friends.getIncomingRequests(player.getUUID()).size();
		gui.setWideButton(3, 3, 3, 5, UiTheme.wideHitbox(
			reqCount > 0 ? "친구 관리 (" + friendCount + ") · 요청 " + reqCount : "친구 관리 (" + friendCount + ")",
			0xFCA5A5, List.of(
				UiTheme.kvLine("등록된 친구", friendCount + " / " + FriendService.MAX_FRIENDS + "명", 0x5EEAD4),
				UiTheme.kvLine("받은 요청", reqCount + "건", reqCount > 0 ? 0x4ADE80 : 0x94A3B8),
				UiTheme.line("▸ 클릭하여 친구창 열기", 0xFACC15)
			), rp, Items.POPPY), (p, b, i) -> openFriends(p, reqCount > 0 ? FriendsTab.REQUESTS : FriendsTab.MY_FRIENDS, 0));

		gui.setWideButton(3, 6, 3, 8, UiTheme.wideHitbox("홈 & TPA 이동", 0xC084FC, List.of(
			UiTheme.line(yatpaLoaded ? "YATPA 연동 + 달빛상회 빠른 이동" : "홈 저장 · TPA 찾아가기/불러오기", 0xCBD5E1),
			UiTheme.line("▸ 클릭하여 이동 메뉴 열기", 0xC084FC)
		), rp, Items.ENDER_PEARL), (p, b, i) -> openTeleport(p));

		// Row 4: Death Back, Chat Channel, Settings
		gui.setWideButton(4, 0, 4, 2, UiTheme.wideHitbox("사망지 복귀 (/back)", 0xC084FC, List.of(
			UiTheme.line("마지막으로 사망한 위치로 즉시 이동합니다.", 0xCBD5E1)
		), rp, Items.RECOVERY_COMPASS), (p, b, i) -> {
			p.closeContainer();
			teleportBack(p);
		});

		gui.setWideButton(4, 3, 4, 5, UiTheme.wideHitbox("채팅 채널: " + st.chatChannel().label, 0x5EEAD4, List.of(
			UiTheme.line("전체 · 길드 · 팀 채팅을 클릭으로 전환합니다.", 0xCBD5E1),
			UiTheme.line("▸ 좌클릭: 채널 순환 / 우클릭: 설정 화면", 0x4ADE80)
		), rp, Items.WRITABLE_BOOK), (p, b, i) -> {
			if (b == 1) {
				openSettings(p);
			} else {
				PlayerSettingsService.ChatChannel next = switch (settings.get(p.getUUID()).chatChannel()) {
					case ALL -> PlayerSettingsService.ChatChannel.GUILD;
					case GUILD -> PlayerSettingsService.ChatChannel.TEAM;
					case TEAM -> PlayerSettingsService.ChatChannel.ALL;
				};
				settings.setChatChannel(p.getUUID(), next);
				p.sendSystemMessage(Component.literal("✦ 채팅 채널이 [" + next.label + "](으)로 전환되었습니다.").withStyle(ChatFormatting.AQUA));
				openHub(p);
			}
		});

		gui.setWideButton(4, 6, 4, 8, UiTheme.wideHitbox("개인 UI & HUD 설정", 0xCBD5E1, List.of(
			UiTheme.kvLine("공격 대상 HP바", st.hpBarEnabled() ? "ON" : "OFF", st.hpBarEnabled() ? 0x4ADE80 : 0xF87171),
			UiTheme.kvLine("HD 리소스팩 UI", st.resourcePackUi() ? "ON" : "OFF", st.resourcePackUi() ? 0x4ADE80 : 0xF87171),
			UiTheme.line("▸ 클릭하여 설정 열기", 0xFACC15)
		), rp, Items.COMPARATOR), (p, b, i) -> openSettings(p));

		// Row 5 Footer: Chat Quick Bar (0..5) + Close (7..8)
		gui.setWideButton(5, 0, 5, 5, UiTheme.wideHitbox("채팅창 원클릭 채널 바 출력", 0x5EEAD4, List.of(
			UiTheme.line("채팅창에 클릭 가능한 [전체][길드][팀] 전환 버튼을 띄웁니다.", 0xCBD5E1)
		), rp, Items.PAPER), (p, b, i) -> {
			p.closeContainer();
			chat.sendClickableChannelBar(p);
		});

		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("메뉴 닫기", 0xF87171, List.of(), rp, Items.BARRIER),
			(p, b, i) -> p.closeContainer());

		gui.openOrRefresh(player);
	}

	// =========================================================================
	// 2. 변동시세 서버 상점 (Shop) + 대량 수량 선택기 (Bulk Picker)
	// =========================================================================
	public void openShop(ServerPlayer player, MarketItem.Category category, int page) {
		boolean rp = rp(player);
		long balance = economy.getBalance(player.getUUID());
		boolean bulkMode = bulkModePlayers.contains(player.getUUID());
		List<MarketItem.Quote> quotes = market.getCategoryQuotes(category, player.getUUID());
		int perPage = 28;
		int maxPage = Math.max(0, (quotes.size() - 1) / perPage);
		int safePage = Math.max(0, Math.min(page, maxPage));
		int start = safePage * perPage;

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "변동시세 상점 · " + category.label, rp))
			.withKey("shop_" + category.name() + "_" + safePage);

		// Row 0: Wallet + 5 Category Tabs + Info
		gui.setDisplay(0, UiTheme.iconButton("icon_wallet", EconomyService.formatMoney(balance), 0xFACC15, List.of(
			UiTheme.line("좌클릭: 1개 구매 | Shift+좌클릭: 16개 구매", 0x4ADE80),
			UiTheme.line("우클릭: 1개 판매 | Shift+우클릭: 보유분 전부 판매", 0xF87171),
			UiTheme.line("Q키 / 휠클릭 / 대량모드: 대량 수량 선택기 열기", 0x67E8F9)
		), rp, Items.GOLD_INGOT));

		MarketItem.Category[] cats = MarketItem.Category.values();
		for (int idx = 0; idx < cats.length; idx++) {
			MarketItem.Category cat = cats[idx];
			boolean active = cat == category;
			ItemStack tabIcon = UiTheme.itemCard(
				new ItemStack(ItemCodecHelper.resolveItem(cat.iconItemId)),
				(active ? "✦ " : "") + cat.label,
				active ? 0xFACC15 : 0xCBD5E1,
				List.of(UiTheme.line(active ? "현재 선택된 카테고리" : "▸ 클릭하여 보기", active ? 0x4ADE80 : 0x94A3B8))
			);
			gui.setButton(2 + idx, tabIcon, (p, b, i) -> openShop(p, cat, 0));
		}

		gui.setDisplay(8, UiTheme.iconButton("icon_trend_up", "현실 수급 변동 시세", 0x5EEAD4, List.of(
			UiTheme.line("• 구매량 증가 → 시세 영구 상승", 0x4ADE80),
			UiTheme.line("• 판매량 증가 → 시세 영구 하락", 0xF87171),
			UiTheme.line("• 대량 거래: 64개 단위 단계 슬리피지 적용", 0xFACC15)
		), rp, Items.CLOCK));

		for (int i = 0; i < perPage && start + i < quotes.size(); i++) {
			MarketItem.Quote q = quotes.get(start + i);
			int row = 1 + (i / 7);
			int col = 1 + (i % 7);
			int slot = row * 9 + col;

			String trendStr = switch (q.trend()) {
				case UP -> String.format("▲ +%.1f%%", q.changePercent());
				case DOWN -> String.format("▼ %.1f%%", q.changePercent());
				case FLAT -> String.format("■ %.1f%%", q.changePercent());
			};
			int trendColor = switch (q.trend()) {
				case UP -> 0x4ADE80;
				case DOWN -> 0xF87171;
				case FLAT -> 0x94A3B8;
			};

			ItemStack card = UiTheme.itemCard(
				new ItemStack(ItemCodecHelper.resolveItem(q.item().itemId())),
				q.item().displayName(),
				0xF8FAFC,
				List.of(
					UiTheme.kvLine("구매가", EconomyService.formatMoney(q.buyPrice()), 0xFACC15),
					UiTheme.kvLine("판매가", EconomyService.formatMoney(q.sellPrice()), 0x4ADE80),
					UiTheme.kvLine("시세 변동", trendStr, trendColor),
					UiTheme.kvLine("일일 판매 잔여", q.remainingDailyLimit() + " / " + q.item().dailySellLimit() + "개", 0x5EEAD4),
					UiTheme.line(" ", 0x000000),
					UiTheme.line(bulkMode ? "★ [대량모드 ON] 클릭 시 수량 선택기 열림!" : "좌클릭 1개 구매 · Shift+좌클릭 16개 구매", bulkMode ? 0x67E8F9 : 0x94A3B8),
					UiTheme.line("우클릭 1개 판매 · Shift+우클릭 보유분 판매 · Q/휠: 대량", 0x94A3B8)
				)
			);

			gui.setButton(slot, card, (p, btn, input) -> {
				if (input == ContainerInput.CLONE || input == ContainerInput.THROW || bulkModePlayers.contains(p.getUUID())) {
					openShopBulkPicker(p, q.item(), category, safePage);
					return;
				}
				boolean shift = input == ContainerInput.QUICK_MOVE;
				if (btn == 0) {
					int amt = shift ? 16 : 1;
					handleMarketBuy(p, q.item(), amt);
				} else if (btn == 1) {
					int amt = shift ? countPlayerItem(p, q.item().itemId()) : 1;
					handleMarketSell(p, q.item(), amt);
				}
				openShop(p, category, safePage);
			});
		}

		// Row 5 Footer (Wide Back 0..1, Slot 47 Bulk Toggle, Prev/Sell/Next, Wide Close 7..8)
		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW),
			(p, b, i) -> openHub(p));
		gui.setButton(47, UiTheme.iconButton(bulkMode ? "icon_toggle_on" : "icon_toggle_off",
			"대량 구매/판매 모드: " + (bulkMode ? "ON" : "OFF"),
			bulkMode ? 0x4ADE80 : 0xCBD5E1, List.of(
				UiTheme.line("ON 시 상품 클릭만으로 대량 수량 선택기가 열립니다!", 0xCBD5E1),
				UiTheme.line("직접 입력: /구매 <키> <수량> · /판매 <키> <수량>", 0x67E8F9)
			), rp, bulkMode ? Items.EMERALD : Items.HOPPER), (p, b, i) -> {
			if (!bulkModePlayers.remove(p.getUUID())) {
				bulkModePlayers.add(p.getUUID());
			}
			openShop(p, category, safePage);
		});
		if (safePage > 0) {
			gui.setButton(48, UiTheme.iconButton("icon_prev", "이전 페이지", 0xFACC15, List.of(), rp, Items.SPECTRAL_ARROW),
				(p, b, i) -> openShop(p, category, safePage - 1));
		}
		gui.setButton(49, UiTheme.iconButton("icon_wallet", "손에 든 아이템 판매", 0x4ADE80, List.of(), rp, Items.GOLD_NUGGET),
			(p, b, i) -> {
				sellHandItem(p);
				openShop(p, category, safePage);
			});
		if (safePage < maxPage) {
			gui.setButton(50, UiTheme.iconButton("icon_next", "다음 페이지", 0xFACC15, List.of(), rp, Items.SPECTRAL_ARROW),
				(p, b, i) -> openShop(p, category, safePage + 1));
		}
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER),
			(p, b, i) -> p.closeContainer());

		gui.openOrRefresh(player);
	}

	public void openShopBulkPicker(ServerPlayer player, MarketItem item, MarketItem.Category category, int page) {
		boolean rp = rp(player);
		MarketItem.Quote q = market.getQuote(item, player.getUUID());
		long balance = economy.getBalance(player.getUUID());
		int owned = countPlayerItem(player, item.itemId());

		InteractiveGui gui = new InteractiveGui(3, UiTheme.containerTitle(UiTheme.GUI_CONFIRM, "대량 거래 · " + item.displayName(), rp))
			.withKey("shop_bulk_" + item.key());

		gui.setDisplay(4, UiTheme.itemCard(
			new ItemStack(ItemCodecHelper.resolveItem(item.itemId())),
			item.displayName() + " (" + item.key() + ")",
			0xFACC15,
			List.of(
				UiTheme.kvLine("현재 구매가", EconomyService.formatMoney(q.buyPrice()), 0xFACC15),
				UiTheme.kvLine("현재 판매가", EconomyService.formatMoney(q.sellPrice()), 0x4ADE80),
				UiTheme.kvLine("내 보유 잔액", EconomyService.formatMoney(balance), 0x67E8F9),
				UiTheme.kvLine("인벤 보유 수량", owned + "개", 0xCBD5E1),
				UiTheme.kvLine("일일 판매 잔여", q.remainingDailyLimit() + " / " + item.dailySellLimit() + "개", 0x5EEAD4)
			)
		));

		int[] presets = {1, 16, 64, 128, 256, 512};
		int[] slots = {10, 11, 12, 13, 14, 15};
		for (int idx = 0; idx < presets.length; idx++) {
			int amt = presets[idx];
			ItemStack btnStack = new ItemStack(ItemCodecHelper.resolveItem(item.itemId()), Math.min(64, amt));
			gui.setButton(slots[idx], UiTheme.itemCard(btnStack, amt + "개 거래", 0x4ADE80, List.of(
				UiTheme.line("▸ 좌클릭: " + amt + "개 즉시 구매 (64개 단위 슬리피지)", 0x4ADE80),
				UiTheme.line("▸ 우클릭: " + amt + "개 즉시 판매 (일일 한도 내)", 0xF87171)
			)), (p, btn, in) -> {
				if (btn == 1) {
					handleMarketSell(p, item, amt);
				} else {
					handleMarketBuy(p, item, amt);
				}
				openShopBulkPicker(p, item, category, page);
			});
		}

		gui.setButton(16, UiTheme.iconButton("icon_settings", "직접 수량 입력 (채팅)", 0xC084FC, List.of(
			UiTheme.line("클릭하면 채팅창에 /구매 명령어를 안내합니다.", 0xCBD5E1),
			UiTheme.line("예: /구매 " + item.key() + " 1000 (최대 10,000개)", 0xFACC15)
		), rp, Items.WRITABLE_BOOK), (p, btn, in) -> {
			p.closeContainer();
			p.sendSystemMessage(Component.empty()
				.append(Component.literal("✦ [대량 거래] ").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
				.append(Component.literal("[/구매 " + item.key() + " <수량> 입력하기]")
					.withStyle(Style.EMPTY.withColor(0x4ADE80).withBold(true)
						.withClickEvent(new ClickEvent.SuggestCommand("/구매 " + item.key() + " "))
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 채팅 입력창에 /구매 " + item.key() + " 채우기")))))
				.append(Component.literal(" "))
				.append(Component.literal("[/판매 " + item.key() + " <수량> 입력하기]")
					.withStyle(Style.EMPTY.withColor(0xF87171).withBold(true)
						.withClickEvent(new ClickEvent.SuggestCommand("/판매 " + item.key() + " "))
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("클릭하여 채팅 입력창에 /판매 " + item.key() + " 채우기"))))));
		});

		gui.setButton(18, UiTheme.iconButton("icon_prev", "상점으로 돌아가기", 0x5EEAD4, List.of(), rp, Items.ARROW),
			(p, b, i) -> openShop(p, category, page));
		gui.setButton(26, UiTheme.iconButton("icon_close", "닫기", 0xF87171, List.of(), rp, Items.BARRIER),
			(p, b, i) -> p.closeContainer());

		gui.openOrRefresh(player);
	}

	public void handleMarketBuy(ServerPlayer player, MarketItem item, int count) {
		var outcome = market.buyFromServer(player.getUUID(), player.getName().getString(), item.key(), count);
		if (!outcome.success()) {
			player.sendSystemMessage(Component.literal("✖ " + outcome.message()).withStyle(ChatFormatting.RED));
			return;
		}
		Item resolvedItem = ItemCodecHelper.resolveItem(item.itemId());
		int maxStack = Math.max(1, resolvedItem.getDefaultMaxStackSize());
		int remaining = outcome.count();
		int overflowTotal = 0;
		while (remaining > 0) {
			int stackSize = Math.min(maxStack, remaining);
			ItemStack given = new ItemStack(resolvedItem, stackSize);
			if (!player.getInventory().add(given) && !given.isEmpty()) {
				String snbt = ItemCodecHelper.encode(given, player.level().registryAccess());
				auction.depositToMail(player.getUUID(), item.itemId(), item.displayName(), given.getCount(), snbt, "상점 구매(인벤토리 초과 보관)");
				overflowTotal += given.getCount();
			}
			remaining -= stackSize;
		}
		if (overflowTotal > 0) {
			player.sendSystemMessage(Component.literal("✦ 인벤토리가 가득 차 초과 아이템 " + String.format("%,d", overflowTotal) + "개가 안전 우편함(/우편함)에 보관되었습니다.")
				.withStyle(ChatFormatting.YELLOW));
		}
		player.sendSystemMessage(Component.literal("✔ " + outcome.message()).withStyle(ChatFormatting.GREEN));
		if (outcome.totalMoney() >= QuestService.MARKET_TRADE_MIN_VALUE) {
			celebrateQuestComplete(player, quests.recordProgress(player.getUUID(), QuestService.QuestType.MARKET_TRADE, 1));
		}
		permLevels.addXpWithCooldown(player, 15, "market_trade", 3_000L);
		sidebar.refreshNow(player);
	}

	public void handleMarketSell(ServerPlayer player, MarketItem item, int requestedCount) {
		int owned = countPlayerItem(player, item.itemId());
		if (owned <= 0 || requestedCount <= 0) {
			player.sendSystemMessage(Component.literal("✖ 인벤토리에 판매할 " + item.displayName() + "이(가) 없습니다.").withStyle(ChatFormatting.RED));
			return;
		}
		int toSell = Math.min(owned, requestedCount);
		var outcome = market.sellToServer(player.getUUID(), player.getName().getString(), item.key(), toSell);
		if (!outcome.success()) {
			player.sendSystemMessage(Component.literal("✖ " + outcome.message()).withStyle(ChatFormatting.RED));
			return;
		}
		removePlayerItem(player, item.itemId(), outcome.count());
		player.sendSystemMessage(Component.literal("✔ " + outcome.message()).withStyle(ChatFormatting.GREEN));
		if (outcome.totalMoney() >= QuestService.MARKET_TRADE_MIN_VALUE) {
			celebrateQuestComplete(player, quests.recordProgress(player.getUUID(), QuestService.QuestType.MARKET_TRADE, 1));
		}
		if (outcome.totalMoney() > 0) {
			int soldVal = (int) Math.min(Integer.MAX_VALUE, outcome.totalMoney());
			celebrateQuestComplete(player, quests.recordProgress(player.getUUID(), QuestService.QuestType.MARKET_SELL_VALUE, soldVal));
		}
		permLevels.addXpWithCooldown(player, 15, "market_trade", 3_000L);
		achievements.checkWealth10M(player);
		sidebar.refreshNow(player);
	}

	public void sellHandItem(ServerPlayer player) {
		ItemStack hand = player.getMainHandItem();
		if (hand.isEmpty()) {
			player.sendSystemMessage(Component.literal("✖ 손에 판매할 아이템을 들어주세요.").withStyle(ChatFormatting.RED));
			return;
		}
		String itemId = ItemCodecHelper.itemIdOf(hand);
		Optional<MarketItem> opt = market.findByItemId(itemId);
		if (opt.isEmpty()) {
			player.sendSystemMessage(Component.literal("✖ 이 아이템은 서버 상점 매입 대상이 아닙니다. (/경매 등록 또는 /유저상점 등록 이용)").withStyle(ChatFormatting.YELLOW));
			return;
		}
		int count = hand.getCount();
		var outcome = market.sellToServer(player.getUUID(), player.getName().getString(), opt.get().key(), count);
		if (!outcome.success()) {
			player.sendSystemMessage(Component.literal("✖ " + outcome.message()).withStyle(ChatFormatting.RED));
			return;
		}
		hand.shrink(outcome.count());
		player.sendSystemMessage(Component.literal("✔ " + outcome.message()).withStyle(ChatFormatting.GREEN));
		if (outcome.totalMoney() >= QuestService.MARKET_TRADE_MIN_VALUE) {
			celebrateQuestComplete(player, quests.recordProgress(player.getUUID(), QuestService.QuestType.MARKET_TRADE, 1));
		}
		if (outcome.totalMoney() > 0) {
			int soldVal = (int) Math.min(Integer.MAX_VALUE, outcome.totalMoney());
			celebrateQuestComplete(player, quests.recordProgress(player.getUUID(), QuestService.QuestType.MARKET_SELL_VALUE, soldVal));
		}
		permLevels.addXpWithCooldown(player, 15, "market_trade", 3_000L);
		achievements.checkWealth10M(player);
		sidebar.refreshNow(player);
	}

	// =========================================================================
	// 3. 경매장 · 유저상점 · 내 매물 · 안전 우편함 (Market)
	// =========================================================================
	public void openMarket(ServerPlayer player, MarketTab tab, int page) {
		boolean rp = rp(player);
		long balance = economy.getBalance(player.getUUID());
		int perPage = 28;
		int safePage = Math.max(0, page);
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_MARKET, "거래소 · " + tab.label, rp))
			.withKey("market_" + tab.name() + "_" + safePage);

		gui.setDisplay(0, UiTheme.iconButton("icon_wallet", EconomyService.formatMoney(balance), 0xFACC15, List.of(), rp, Items.GOLD_INGOT));
		gui.setButton(2, UiTheme.iconButton("icon_auction", "경매장", tab == MarketTab.AUCTION ? 0xFACC15 : 0xCBD5E1, List.of(), rp, Items.GOLD_BLOCK),
			(p, b, i) -> openMarket(p, MarketTab.AUCTION, 0));
		gui.setButton(3, UiTheme.iconButton("icon_usershop", "유저 상점", tab == MarketTab.USER_SHOP ? 0xFACC15 : 0xCBD5E1, List.of(), rp, Items.BARREL),
			(p, b, i) -> openMarket(p, MarketTab.USER_SHOP, 0));
		gui.setButton(5, UiTheme.iconButton("icon_shop", "내 매물 관리", tab == MarketTab.MY_LISTINGS ? 0xFACC15 : 0xCBD5E1, List.of(), rp, Items.CHEST),
			(p, b, i) -> openMarket(p, MarketTab.MY_LISTINGS, 0));
		gui.setButton(6, UiTheme.iconButton("icon_mail", "안전 우편함", tab == MarketTab.MAIL ? 0x4ADE80 : 0xCBD5E1, List.of(), rp, Items.CHEST_MINECART),
			(p, b, i) -> openMarket(p, MarketTab.MAIL, 0));
		gui.setDisplay(8, UiTheme.iconButton("icon_settings", "거래소 등록 방법", 0x5EEAD4, List.of(
			UiTheme.line("아이템을 손에 들고 입력:", 0xCBD5E1),
			UiTheme.line("/경매 등록 <가격>", 0xFACC15),
			UiTheme.line("/유저상점 등록 <가격>", 0x5EEAD4)
		), rp, Items.BOOK));

		if (tab == MarketTab.MAIL) {
			List<AuctionService.MailItem> mails = auction.getUnclaimedMail(player.getUUID());
			int start = safePage * perPage;
			for (int i = 0; i < perPage && start + i < mails.size(); i++) {
				AuctionService.MailItem m = mails.get(start + i);
				int slot = (1 + i / 7) * 9 + (1 + i % 7);
				ItemStack decoded = ItemCodecHelper.decode(m.itemSnbt(), m.itemId(), m.itemCount(), player.level().registryAccess());
				ItemStack card = UiTheme.itemCard(decoded, m.itemName() + " x" + m.itemCount(), 0x4ADE80, List.of(
					UiTheme.kvLine("사유", m.reason(), 0xCBD5E1),
					UiTheme.line("▸ 클릭하여 인벤토리로 수령", 0xFACC15)
				));
				gui.setButton(slot, card, (p, b, in) -> {
					if (p.getInventory().getFreeSlot() == -1) {
						p.sendSystemMessage(Component.literal("✖ 인벤토리에 빈 공간이 없어 수령할 수 없습니다. 공간을 비운 뒤 다시 클릭하세요.").withStyle(ChatFormatting.RED));
						return;
					}
					AuctionService.MailItem claimed = auction.claimMail(m.id(), p.getUUID());
					if (claimed != null) {
						ItemStack stack = ItemCodecHelper.decode(claimed.itemSnbt(), claimed.itemId(), claimed.itemCount(), p.level().registryAccess());
						if (!p.getInventory().add(stack) && !stack.isEmpty()) {
							// Put remainder safely back into mailbox
							String remSnbt = ItemCodecHelper.encode(stack, p.level().registryAccess());
							auction.depositToMail(p.getUUID(), claimed.itemId(), claimed.itemName(), stack.getCount(), remSnbt, claimed.reason());
						}
						p.sendSystemMessage(Component.literal("✔ 우편함에서 " + claimed.itemName() + " x" + claimed.itemCount() + "을(를) 수령했습니다.").withStyle(ChatFormatting.GREEN));
					}
					openMarket(p, MarketTab.MAIL, safePage);
				});
			}
		} else {
			List<AuctionService.Listing> listings = switch (tab) {
				case AUCTION -> auction.listActive(AuctionService.ListingType.AUCTION, safePage, perPage);
				case USER_SHOP -> auction.listActive(AuctionService.ListingType.USER_SHOP, safePage, perPage);
				case MY_LISTINGS -> auction.listBySeller(player.getUUID());
				default -> List.of();
			};
			for (int i = 0; i < Math.min(perPage, listings.size()); i++) {
				AuctionService.Listing l = listings.get(i);
				int slot = (1 + i / 7) * 9 + (1 + i % 7);
				ItemStack decoded = ItemCodecHelper.decode(l.itemSnbt(), l.itemId(), l.itemCount(), player.level().registryAccess());
				boolean isMine = l.sellerUuid().equals(player.getUUID());
				boolean isAdmin = ServerHudManager.isAdmin(player);
				List<Component> cardLore = new ArrayList<>();
				cardLore.add(UiTheme.kvLine("판매자", l.sellerName(), 0x5EEAD4));
				cardLore.add(UiTheme.kvLine("가격", EconomyService.formatMoney(l.price()), 0xFACC15));
				cardLore.add(UiTheme.line(isMine ? "▸ 우클릭하여 매물 취소" : "▸ 좌클릭하여 즉시 구매", isMine ? 0xF87171 : 0x4ADE80));
				if (!isMine && isAdmin) {
					cardLore.add(UiTheme.line("▸ [관리자] 우클릭: 강제 취소 (우편 반환)", 0xFB7185));
				}
				ItemStack card = UiTheme.itemCard(decoded, l.itemName() + " x" + l.itemCount(), 0xF8FAFC, cardLore);
				gui.setButton(slot, card, (p, b, in) -> {
					if ((isMine || ServerHudManager.isAdmin(p)) && b == 1) {
						var res = auction.cancelListing(l.id(), p.getUUID(), ServerHudManager.isAdmin(p));
						p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
							.withStyle(res.success() ? ChatFormatting.YELLOW : ChatFormatting.RED));
					} else if (!isMine && b == 0) {
						var res = auction.buyout(l.id(), p.getUUID(), p.getName().getString());
						p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
							.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
						if (res.success()) {
							p.sendSystemMessage(Component.literal("✦ 구매한 아이템이 안전 우편함에 도착했습니다! 우편함 탭에서 수령하세요.").withStyle(ChatFormatting.AQUA));
						}
					}
					openMarket(p, tab, safePage);
				});
			}
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW),
			(p, b, i) -> openHub(p));
		if (safePage > 0) {
			gui.setButton(48, UiTheme.iconButton("icon_prev", "이전 페이지", 0xFACC15, List.of(), rp, Items.SPECTRAL_ARROW),
				(p, b, i) -> openMarket(p, tab, safePage - 1));
		}
		gui.setButton(50, UiTheme.iconButton("icon_next", "다음 페이지", 0xFACC15, List.of(), rp, Items.SPECTRAL_ARROW),
			(p, b, i) -> openMarket(p, tab, safePage + 1));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER),
			(p, b, i) -> p.closeContainer());

		gui.openOrRefresh(player);
	}

	// =========================================================================
	// 4. 길드 관리 (Guild)
	// =========================================================================
	public void openGuild(ServerPlayer player) {
		boolean rp = rp(player);
		Optional<GuildService.GuildInfo> optGuild = guilds.getGuildByPlayer(player.getUUID());
		Optional<GuildService.GuildMember> me = guilds.getMember(player.getUUID());
		String title = optGuild.map(g -> "[" + g.tag() + "] " + g.name() + " · Lv." + g.level()).orElse("길드 미가입");
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_GUILD, title, rp));

		if (optGuild.isEmpty() || me.isEmpty()) {
			gui.setDisplay(22, UiTheme.iconButton("icon_guild", "소속된 길드가 없습니다", 0xFACC15, List.of(
				UiTheme.line("길드를 창설하거나 초대를 수락해 보세요!", 0xCBD5E1),
				UiTheme.line("창설: /길드 생성 <이름> [태그] (" + EconomyService.formatMoney(GuildService.CREATE_COST) + ")", 0xFDE68A),
				UiTheme.line("초대 수락: /길드 수락", 0x4ADE80)
			), rp, Items.SHIELD));
		} else {
			GuildService.GuildInfo g = optGuild.get();
			List<GuildService.GuildMember> members = guilds.getMembers(g.id());
			boolean isLeader = me.get().role() == GuildService.GuildRole.LEADER;

			gui.setDisplay(0, UiTheme.iconButton("icon_guild", g.name() + " [" + g.tag() + "]", 0xFACC15, List.of(
				UiTheme.kvLine("길드원", members.size() + " / " + GuildService.MAX_MEMBERS + "명", 0x5EEAD4),
				UiTheme.kvLine("내 역할", me.get().role().label, 0xFDE68A)
			), rp, Items.SHIELD));

			gui.setDisplay(2, UiTheme.iconButton("icon_rank", "길드 레벨 Lv." + g.level(), 0xFACC15, List.of(
				UiTheme.kvLine("누적 공헌도", String.format("%,d", g.contribution()), 0x4ADE80),
				UiTheme.line("금고에 입금할수록 길드 레벨이 성장합니다!", 0x94A3B8)
			), rp, Items.EXPERIENCE_BOTTLE));

			gui.setDisplay(4, UiTheme.iconButton("icon_vault", "길드 공동 금고", 0xFACC15, List.of(
				UiTheme.kvLine("보유 금고", EconomyService.formatMoney(g.vaultBalance()), 0x4ADE80)
			), rp, Items.ENDER_CHEST));

			List<GuildService.ActiveBuff> activeBuffs = guilds.getActiveBuffs(g.id());
			gui.setButton(3, UiTheme.iconButton("icon_accept", "길드 버프 (" + activeBuffs.size() + " 활성)", 0xC084FC, List.of(
				UiTheme.line("길드 금고로 전 길드원 30분 버프를 발동합니다!", 0xCBD5E1),
				UiTheme.line("성급함 II · 신속 II · 재생 I", 0xFDE68A),
				UiTheme.line("▸ 클릭하여 길드 버프 열기", 0x4ADE80)
			), rp, Items.BEACON), (p, b, i) -> openGuildBuffs(p));

			gui.setDisplay(6, UiTheme.iconButton("icon_summon", "길드기사 소환 시스템", 0x5EEAD4, List.of(
				UiTheme.line("길드장이 아래 명단에서 [길드기사]를 클릭하면", 0xCBD5E1),
				UiTheme.line("즉시 곁으로 소환을 요청합니다! (전투 중 제한)", 0x94A3B8)
			), rp, Items.DIAMOND_SWORD));

			gui.setButton(8, UiTheme.iconButton("icon_chat_guild", "길드 채팅 전환", 0xFACC15, List.of(
				UiTheme.line("▸ 클릭하여 길드 전용 채팅으로 전환", 0x4ADE80)
			), rp, Items.WRITABLE_BOOK), (p, b, i) -> {
				settings.setChatChannel(p.getUUID(), PlayerSettingsService.ChatChannel.GUILD);
				p.sendSystemMessage(Component.literal("✦ 채팅 채널이 [길드]로 전환되었습니다.").withStyle(ChatFormatting.GOLD));
				p.closeContainer();
			});

			// 21-member roster (Rows 1..3, Cols 1..7)
			MinecraftServer server = player.level().getServer();
			for (int idx = 0; idx < Math.min(21, members.size()); idx++) {
				GuildService.GuildMember m = members.get(idx);
				int slot = (1 + idx / 7) * 9 + (1 + idx % 7);
				boolean online = server != null && server.getPlayerList().getPlayer(m.uuid()) != null;
				String iconName = switch (m.role()) {
					case LEADER -> "icon_rank";
					case KNIGHT -> "icon_summon";
					case MEMBER -> "icon_guild";
				};
				List<Component> lore = new ArrayList<>();
				lore.add(UiTheme.kvLine("역할", m.role().label, m.role() == GuildService.GuildRole.KNIGHT ? 0x60A5FA : 0xFACC15));
				lore.add(UiTheme.kvLine("상태", online ? "온라인" : "오프라인", online ? 0x4ADE80 : 0x64748B));
				lore.add(UiTheme.kvLine("공헌도", String.format("%,d", m.contribution()), 0xCBD5E1));
				if (isLeader && !m.uuid().equals(player.getUUID())) {
					if (m.role() == GuildService.GuildRole.KNIGHT && online) {
						lore.add(UiTheme.line("▸ 좌클릭: 곁으로 소환 요청", 0x4ADE80));
					}
					lore.add(UiTheme.line("▸ 우클릭: 길드기사 임명/해제", 0xFACC15));
				}

				gui.setButton(slot, UiTheme.iconButton(iconName, m.name(), online ? 0xF8FAFC : 0x94A3B8, lore, rp, Items.PLAYER_HEAD), (p, b, in) -> {
					if (!isLeader || m.uuid().equals(p.getUUID())) return;
					if (b == 1) {
						GuildService.GuildRole nextRole = m.role() == GuildService.GuildRole.KNIGHT
							? GuildService.GuildRole.MEMBER : GuildService.GuildRole.KNIGHT;
						var res = guilds.setRole(p.getUUID(), m.uuid(), nextRole);
						p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
							.withStyle(res.success() ? ChatFormatting.GOLD : ChatFormatting.RED));
						ServerPlayer targetSp = server == null ? null : server.getPlayerList().getPlayer(m.uuid());
						if (targetSp != null) hud.syncRoleTeam(targetSp);
						openGuild(p);
					} else if (b == 0 && m.role() == GuildService.GuildRole.KNIGHT) {
						triggerKnightSummon(p, m.uuid());
						p.closeContainer();
					}
				});
			}

			// Row 4 Guild Wide Actions (0..2 Deposit, 3..5 Withdraw, 6..8 Summon Confirm)
			gui.setWideButton(4, 0, 4, 2, UiTheme.wideHitbox("금고 1,000달빛 입금", 0x4ADE80, List.of(
				UiTheme.line("길드 금고에 입금하고 공헌도를 획득합니다.", 0xCBD5E1)
			), rp, Items.EMERALD), (p, b, i) -> {
				var res = guilds.depositVault(p.getUUID(), p.getName().getString(), 1000L);
				p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
					.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
				openGuild(p);
			});

			gui.setWideButton(4, 3, 4, 5, UiTheme.wideHitbox("금고 1,000달빛 출금", 0xFACC15, List.of(
				UiTheme.line("길드장 전용 출금 버튼입니다.", 0xCBD5E1)
			), rp, Items.GOLD_INGOT), (p, b, i) -> {
				var res = guilds.withdrawVault(p.getUUID(), p.getName().getString(), 1000L);
				p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message())
					.withStyle(res.success() ? ChatFormatting.YELLOW : ChatFormatting.RED));
				openGuild(p);
			});

			gui.setWideButton(4, 6, 4, 8, UiTheme.wideHitbox("받은 소환 요청 확인", 0x5EEAD4, List.of(
				UiTheme.line("길드장에게 받은 소환 수락 화면을 엽니다.", 0xCBD5E1)
			), rp, Items.DIAMOND_SWORD), (p, b, i) -> openSummonConfirm(p));
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW),
			(p, b, i) -> openHub(p));
		gui.setWideButton(5, 3, 5, 5, UiTheme.wideHitbox("길드 채팅 ON", 0xFACC15, List.of(), rp, Items.BOOK), (p, b, i) -> {
			settings.setChatChannel(p.getUUID(), PlayerSettingsService.ChatChannel.GUILD);
			p.sendSystemMessage(Component.literal("✦ 길드 채팅 채널로 전환되었습니다.").withStyle(ChatFormatting.GOLD));
			p.closeContainer();
		});
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER),
			(p, b, i) -> p.closeContainer());

		gui.open(player);
	}

	public void triggerKnightSummon(ServerPlayer leader, UUID knightUuid) {
		MinecraftServer server = leader.level().getServer();
		if (server == null) return;
		ServerPlayer knight = server.getPlayerList().getPlayer(knightUuid);
		if (knight == null) {
			leader.sendSystemMessage(Component.literal("✖ 대상 길드기사가 오프라인입니다.").withStyle(ChatFormatting.RED));
			return;
		}
		String dim = leader.level().dimension().identifier().toString();
		var res = guilds.requestKnightSummon(leader.getUUID(), leader.getName().getString(), knightUuid,
			dim, leader.getBlockX(), leader.getBlockY(), leader.getBlockZ(), combat);
		leader.sendSystemMessage(Component.literal((res.success() ? "⚔ " : "✖ ") + res.message())
			.withStyle(res.success() ? ChatFormatting.GOLD : ChatFormatting.RED));
		if (res.success()) {
			guilds.getPendingSummon(knightUuid).ifPresent(req -> {
				chat.sendSummonPrompt(knight, req);
				// If knight has no container open, pop up the interactive accept/decline screen immediately!
				if (knight.containerMenu == knight.inventoryMenu) {
					openSummonConfirm(knight);
				}
			});
		}
	}

	// =========================================================================
	// 5. 팀 (파티) 관리 (Team)
	// =========================================================================
	public void openTeam(ServerPlayer player) {
		boolean rp = rp(player);
		Optional<TeamService.Team> opt = teams.getTeam(player.getUUID());
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_TEAM, "팀 (파티) · 좌표 공유", rp));

		gui.setWideButton(0, 0, 0, 2, UiTheme.wideHitbox("팀 정보", 0x5EEAD4, List.of(
			UiTheme.kvLine("인원", opt.map(t -> t.size() + " / " + TeamService.MAX_MEMBERS + "명").orElse("미가입"), 0x4ADE80),
			UiTheme.line("초대: /팀 초대 <닉네임> · /팀 수락", 0x94A3B8)
		), rp, Items.COMPASS), null);

		gui.setWideButton(0, 3, 0, 5, UiTheme.wideHitbox("새 팀 생성", 0x4ADE80, List.of(), rp, Items.EMERALD), (p, b, i) -> {
			var res = teams.createTeam(p.getUUID());
			p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message()).withStyle(res.success() ? ChatFormatting.AQUA : ChatFormatting.RED));
			openTeam(p);
		});

		gui.setWideButton(0, 6, 0, 8, UiTheme.wideHitbox("팀 채팅 전환", 0x5EEAD4, List.of(), rp, Items.WRITABLE_BOOK), (p, b, i) -> {
			settings.setChatChannel(p.getUUID(), PlayerSettingsService.ChatChannel.TEAM);
			p.sendSystemMessage(Component.literal("✦ 팀 채팅 채널로 전환되었습니다.").withStyle(ChatFormatting.AQUA));
			p.closeContainer();
		});

		int[] memberSlots = {10, 12, 14, 16, 28, 30, 32, 34};
		MinecraftServer server = player.level().getServer();
		if (opt.isPresent() && server != null) {
			List<UUID> ids = opt.get().members();
			for (int i = 0; i < Math.min(memberSlots.length, ids.size()); i++) {
				UUID uid = ids.get(i);
				ServerPlayer sp = server.getPlayerList().getPlayer(uid);
				boolean isLeader = uid.equals(opt.get().leaderUuid());
				String name = sp != null ? sp.getName().getString() : uid.toString().substring(0, 8);
				List<Component> lore = new ArrayList<>();
				lore.add(UiTheme.kvLine("직책", isLeader ? "★ 팀장" : "팀원", isLeader ? 0xFACC15 : 0xCBD5E1));
				if (sp != null) {
					lore.add(UiTheme.kvLine("좌표", String.format("X:%d Y:%d Z:%d", sp.getBlockX(), sp.getBlockY(), sp.getBlockZ()), 0x5EEAD4));
					lore.add(UiTheme.kvLine("체력", String.format("%.0f / %.0f", sp.getHealth(), sp.getMaxHealth()), 0xF87171));
				}
				gui.setDisplay(memberSlots[i], UiTheme.iconButton(isLeader ? "icon_rank" : "icon_team", name, 0xF8FAFC, lore, rp, Items.PLAYER_HEAD));
			}
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 3, 5, 5, UiTheme.wideHitbox("팀 탈퇴하기", 0xF87171, List.of(), rp, Items.REDSTONE), (p, b, i) -> {
			var res = teams.leaveOrDisconnect(p.getUUID());
			p.sendSystemMessage(Component.literal((res.success() ? "✦ " : "✖ ") + res.message()).withStyle(ChatFormatting.YELLOW));
			openTeam(p);
		});
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());

		gui.open(player);
	}

	// =========================================================================
	// 6. 홈 & TPA 이동 (Teleport)
	// =========================================================================
	public void openTeleport(ServerPlayer player) {
		boolean rp = rp(player);
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_TELEPORT, "홈 & TPA 빠른 이동", rp));

		gui.setWideButton(0, 0, 0, 2, UiTheme.wideHitbox("현재 위치 빠른 홈 저장", 0x4ADE80, List.of(
			UiTheme.line("현재 좌표를 새 홈으로 즉시 저장합니다.", 0xCBD5E1)
		), rp, Items.LANTERN), (p, b, i) -> {
			int nextIdx = teleport.listHomes(p.getUUID()).size() + 1;
			String homeName = "home" + nextIdx;
			if (yatpaLoaded) {
				runCommandAsPlayer(p, "sethome " + homeName);
			}
			boolean ok = teleport.saveHome(p.getUUID(), new HomeTpaService.SavedLocation(
				homeName, p.level().dimension().identifier().toString(),
				p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot()
			));
			p.sendSystemMessage(Component.literal(ok ? "✔ 홈 [" + homeName + "]을(를) 저장했습니다!" : "✖ 홈 최대 개수(" + HomeTpaService.MAX_HOMES + "개)에 도달했습니다.")
				.withStyle(ok ? ChatFormatting.GREEN : ChatFormatting.RED));
			openTeleport(p);
		});

		gui.setWideButton(0, 3, 0, 5, UiTheme.wideHitbox("받은 TPA 수락 화면", 0x5EEAD4, List.of(
			UiTheme.line("대기 중인 TPA 요청을 수락/거절합니다.", 0xCBD5E1)
		), rp, Items.EMERALD), (p, b, i) -> openTpaConfirm(p));

		gui.setWideButton(0, 6, 0, 8, UiTheme.wideHitbox("사망지 복귀 (/back)", 0xC084FC, List.of(), rp, Items.RECOVERY_COMPASS), (p, b, i) -> {
			p.closeContainer();
			teleportBack(p);
		});

		// Left 4x4: Homes
		List<HomeTpaService.SavedLocation> homes = teleport.listHomes(player.getUUID());
		for (int i = 0; i < Math.min(16, homes.size()); i++) {
			HomeTpaService.SavedLocation h = homes.get(i);
			int slot = (1 + i / 4) * 9 + (i % 4);
			gui.setButton(slot, UiTheme.iconButton("icon_home", h.name(), 0xFDE68A, List.of(
				UiTheme.kvLine("좌표", String.format("%d, %d, %d", (int) h.x(), (int) h.y(), (int) h.z()), 0xCBD5E1),
				UiTheme.line("▸ 좌클릭: 이동 | 우클릭: 삭제", 0x4ADE80)
			), rp, Items.LANTERN), (p, b, in) -> {
				if (b == 1) {
					teleport.deleteHome(p.getUUID(), h.name());
					p.sendSystemMessage(Component.literal("✦ 홈 [" + h.name() + "]을(를) 삭제했습니다.").withStyle(ChatFormatting.YELLOW));
					openTeleport(p);
				} else {
					p.closeContainer();
					if (combat.isInCombat(p.getUUID())) {
						p.sendSystemMessage(Component.literal("✖ 전투 중에는 홈으로 이동할 수 없습니다!").withStyle(ChatFormatting.RED));
						return;
					}
					if (yatpaLoaded) {
						runCommandAsPlayer(p, "home " + h.name());
					} else {
						teleportPlayerTo(p, h);
					}
				}
			});
		}

		// Right 4x4: Online Players for TPA / TPAHERE
		MinecraftServer server = player.level().getServer();
		if (server != null) {
			List<ServerPlayer> others = server.getPlayerList().getPlayers().stream()
				.filter(sp -> !sp.getUUID().equals(player.getUUID())).toList();
			for (int i = 0; i < Math.min(16, others.size()); i++) {
				ServerPlayer target = others.get(i);
				int slot = (1 + i / 4) * 9 + (5 + i % 4);
				gui.setButton(slot, UiTheme.iconButton("icon_tpa", target.getName().getString(), 0x5EEAD4, List.of(
					UiTheme.line("▸ 좌클릭: 찾아가기 (TPA)", 0x4ADE80),
					UiTheme.line("▸ 우클릭: 불러오기 (TPAHERE)", 0xFACC15)
				), rp, Items.PLAYER_HEAD), (p, b, in) -> {
					p.closeContainer();
					HomeTpaService.TpaType type = (b == 1) ? HomeTpaService.TpaType.TPAHERE : HomeTpaService.TpaType.TPA;
					if (yatpaLoaded) {
						runCommandAsPlayer(p, (type == HomeTpaService.TpaType.TPAHERE ? "tpahere " : "tpa ") + target.getName().getString());
					} else {
						teleport.createTpa(p.getUUID(), p.getName().getString(), target.getUUID(), type);
						p.sendSystemMessage(Component.literal("✦ " + target.getName().getString() + "님에게 " + type.name() + " 요청을 보냈습니다.").withStyle(ChatFormatting.AQUA));
						chat.sendTpaPrompt(target, p.getName().getString(), type == HomeTpaService.TpaType.TPAHERE);
					}
				});
			}
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());

		gui.open(player);
	}

	// =========================================================================
	// 7. 인터랙티브 수락/거절 팝업 (길드기사 소환 & TPA, 3-row)
	// =========================================================================
	public void openSummonConfirm(ServerPlayer knight) {
		Optional<GuildService.SummonRequest> opt = guilds.getPendingSummon(knight.getUUID());
		if (opt.isEmpty()) {
			knight.sendSystemMessage(Component.literal("✦ 현재 대기 중인 길드기사 소환 요청이 없습니다.").withStyle(ChatFormatting.YELLOW));
			return;
		}
		GuildService.SummonRequest req = opt.get();
		boolean rp = rp(knight);
		InteractiveGui gui = new InteractiveGui(3, UiTheme.containerTitle(UiTheme.GUI_CONFIRM, "길드기사 소환 요청", rp));

		gui.setDisplay(4, UiTheme.iconButton("icon_summon", "[" + req.guildName() + "] " + req.leaderName(), 0xFACC15, List.of(
			UiTheme.kvLine("소환 위치", String.format("%d, %d, %d", req.x(), req.y(), req.z()), 0x5EEAD4),
			UiTheme.line("전투 중에는 이동이 제한됩니다.", 0x94A3B8)
		), rp, Items.DIAMOND_SWORD));

		gui.setWideButton(1, 1, 1, 3, UiTheme.wideHitbox("소환 수락 (즉시 이동)", 0x4ADE80, List.of(
			UiTheme.line(req.leaderName() + " 길드장님 곁으로 즉시 이동합니다.", 0xCBD5E1)
		), rp, Items.EMERALD_BLOCK), (p, b, i) -> {
			p.closeContainer();
			acceptKnightSummon(p);
		});

		gui.setWideButton(1, 5, 1, 7, UiTheme.wideHitbox("소환 거절", 0xF87171, List.of(
			UiTheme.line("요청을 거절하고 닫습니다.", 0xCBD5E1)
		), rp, Items.REDSTONE_BLOCK), (p, b, i) -> {
			guilds.consumeSummon(p.getUUID());
			p.sendSystemMessage(Component.literal("✦ 길드기사 소환 요청을 거절했습니다.").withStyle(ChatFormatting.YELLOW));
			p.closeContainer();
		});

		gui.open(knight);
	}

	public void acceptKnightSummon(ServerPlayer knight) {
		if (combat.isInCombat(knight.getUUID())) {
			knight.sendSystemMessage(Component.literal("✖ 전투 중에는 소환에 응할 수 없습니다!").withStyle(ChatFormatting.RED));
			return;
		}
		Optional<GuildService.SummonRequest> opt = guilds.consumeSummon(knight.getUUID());
		if (opt.isEmpty()) {
			knight.sendSystemMessage(Component.literal("✖ 만료되었거나 유효하지 않은 소환 요청입니다.").withStyle(ChatFormatting.RED));
			return;
		}
		GuildService.SummonRequest req = opt.get();
		MinecraftServer server = knight.level().getServer();
		if (server == null) return;
		ServerPlayer leader = server.getPlayerList().getPlayer(req.leaderUuid());
		if (leader == null) {
			knight.sendSystemMessage(Component.literal("✖ 길드장이 오프라인 상태입니다.").withStyle(ChatFormatting.RED));
			return;
		}
		knight.teleportTo(leader.level(), leader.getX(), leader.getY(), leader.getZ(), Set.of(), leader.getYRot(), leader.getXRot(), false);
		knight.sendSystemMessage(Component.literal("⚔ " + leader.getName().getString() + " 길드장님의 곁으로 소환되었습니다!").withStyle(ChatFormatting.GREEN));
		leader.sendSystemMessage(Component.literal("⚔ 길드기사 " + knight.getName().getString() + "님이 소환에 응답했습니다!").withStyle(ChatFormatting.GOLD));
	}

	public void openTpaConfirm(ServerPlayer target) {
		Optional<HomeTpaService.TpaRequest> opt = teleport.getPendingTpa(target.getUUID());
		if (opt.isEmpty()) {
			target.sendSystemMessage(Component.literal("✦ 대기 중인 TPA 요청이 없습니다.").withStyle(ChatFormatting.YELLOW));
			return;
		}
		HomeTpaService.TpaRequest req = opt.get();
		boolean rp = rp(target);
		String label = req.type() == HomeTpaService.TpaType.TPAHERE ? "TPA 초대 요청" : "TPA 이동 요청";
		InteractiveGui gui = new InteractiveGui(3, UiTheme.containerTitle(UiTheme.GUI_CONFIRM, label, rp));

		gui.setDisplay(4, UiTheme.iconButton("icon_tpa", req.requesterName(), 0x5EEAD4, List.of(
			UiTheme.line(req.type() == HomeTpaService.TpaType.TPAHERE ? "요청자에게 이동합니다." : "요청자가 내 위치로 옵니다.", 0xCBD5E1)
		), rp, Items.ENDER_PEARL));
		gui.setWideButton(1, 1, 1, 3, UiTheme.wideHitbox("수락하고 이동", 0x4ADE80, List.of(), rp, Items.EMERALD_BLOCK), (p, b, i) -> {
			p.closeContainer();
			acceptTpa(p);
		});
		gui.setWideButton(1, 5, 1, 7, UiTheme.wideHitbox("요청 거절", 0xF87171, List.of(), rp, Items.REDSTONE_BLOCK), (p, b, i) -> {
			teleport.consumeTpa(p.getUUID());
			p.sendSystemMessage(Component.literal("✦ TPA 요청을 거절했습니다.").withStyle(ChatFormatting.YELLOW));
			p.closeContainer();
		});
		gui.open(target);
	}

	public void acceptTpa(ServerPlayer target) {
		if (yatpaLoaded) {
			runCommandAsPlayer(target, "tpaccept");
			return;
		}
		Optional<HomeTpaService.TpaRequest> opt = teleport.consumeTpa(target.getUUID());
		if (opt.isEmpty()) {
			target.sendSystemMessage(Component.literal("✖ 유효한 TPA 요청이 없습니다.").withStyle(ChatFormatting.RED));
			return;
		}
		HomeTpaService.TpaRequest req = opt.get();
		MinecraftServer server = target.level().getServer();
		if (server == null) return;
		ServerPlayer requester = server.getPlayerList().getPlayer(req.requesterUuid());
		if (requester == null) {
			target.sendSystemMessage(Component.literal("✖ 요청자가 오프라인입니다.").withStyle(ChatFormatting.RED));
			return;
		}
		if (combat.isInCombat(requester.getUUID()) || combat.isInCombat(target.getUUID())) {
			target.sendSystemMessage(Component.literal("✖ 전투 중에는 TPA 이동이 불가능합니다!").withStyle(ChatFormatting.RED));
			return;
		}
		if (req.type() == HomeTpaService.TpaType.TPAHERE) {
			target.teleportTo(requester.level(), requester.getX(), requester.getY(), requester.getZ(), Set.of(), requester.getYRot(), requester.getXRot(), false);
		} else {
			requester.teleportTo(target.level(), target.getX(), target.getY(), target.getZ(), Set.of(), target.getYRot(), target.getXRot(), false);
		}
		target.sendSystemMessage(Component.literal("✔ TPA 이동이 완료되었습니다!").withStyle(ChatFormatting.GREEN));
		requester.sendSystemMessage(Component.literal("✔ TPA 이동이 완료되었습니다!").withStyle(ChatFormatting.GREEN));
	}

	// =========================================================================
	// 8. 개인 설정 & 채팅 채널 (Settings)
	// =========================================================================
	public void openSettings(ServerPlayer player) {
		PlayerSettingsService.Settings st = settings.get(player.getUUID());
		boolean rp = st.resourcePackUi();
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SETTINGS, "채팅 채널 & 개인 설정", rp))
			.withKey("settings");

		// Row 1: 3 Wide Chat Channel Buttons (0..2, 3..5, 6..8)
		gui.setWideButton(1, 0, 1, 2, UiTheme.wideHitbox("전체 채팅", st.chatChannel() == PlayerSettingsService.ChatChannel.ALL ? 0x4ADE80 : 0xCBD5E1,
			List.of(UiTheme.line("서버 전체 플레이어와 대화합니다.", 0x94A3B8)), rp, Items.PAPER), (p, b, i) -> {
			settings.setChatChannel(p.getUUID(), PlayerSettingsService.ChatChannel.ALL);
			openSettings(p);
		});
		gui.setWideButton(1, 3, 1, 5, UiTheme.wideHitbox("길드 채팅", st.chatChannel() == PlayerSettingsService.ChatChannel.GUILD ? 0x4ADE80 : 0xFACC15,
			List.of(UiTheme.line("길드원끼리만 대화합니다.", 0x94A3B8)), rp, Items.GOLD_INGOT), (p, b, i) -> {
			settings.setChatChannel(p.getUUID(), PlayerSettingsService.ChatChannel.GUILD);
			openSettings(p);
		});
		gui.setWideButton(1, 6, 1, 8, UiTheme.wideHitbox("팀 채팅", st.chatChannel() == PlayerSettingsService.ChatChannel.TEAM ? 0x4ADE80 : 0x5EEAD4,
			List.of(UiTheme.line("팀원끼리만 대화합니다.", 0x94A3B8)), rp, Items.DIAMOND), (p, b, i) -> {
			settings.setChatChannel(p.getUUID(), PlayerSettingsService.ChatChannel.TEAM);
			openSettings(p);
		});

		// Rows 2-3: 3 Wide Toggle Cards (toggle switch icon centered on slots 28, 31, 34)
		gui.setWideButton(2, 0, 3, 2, UiTheme.wideHitbox("공격 대상 HP바: " + (st.hpBarEnabled() ? "ON" : "OFF"),
			st.hpBarEnabled() ? 0x4ADE80 : 0xF87171, List.of(UiTheme.line("클릭하여 ON/OFF 전환", 0xCBD5E1)), rp, Items.PAPER), (p, b, i) -> {
			settings.toggleHpBar(p.getUUID());
			openSettings(p);
		});
		gui.setButton(28, UiTheme.iconButton(st.hpBarEnabled() ? "icon_toggle_on" : "icon_toggle_off",
			"공격 대상 HP바: " + (st.hpBarEnabled() ? "ON" : "OFF"), st.hpBarEnabled() ? 0x4ADE80 : 0xF87171,
			List.of(UiTheme.line("플레이어/몹 공격 시 상단 HP바 표시 여부", 0xCBD5E1)), rp, st.hpBarEnabled() ? Items.EMERALD : Items.COAL), (p, b, i) -> {
			settings.toggleHpBar(p.getUUID());
			openSettings(p);
		});

		gui.setWideButton(2, 3, 3, 5, UiTheme.wideHitbox("HD 리소스팩 UI: " + (st.resourcePackUi() ? "ON" : "OFF"),
			st.resourcePackUi() ? 0x4ADE80 : 0xF87171, List.of(UiTheme.line("클릭하여 ON/OFF 전환", 0xCBD5E1)), rp, Items.PAPER), (p, b, i) -> {
			settings.toggleResourcePackUi(p.getUUID());
			hud.syncRoleTeam(p);
			openSettings(p);
		});
		gui.setButton(31, UiTheme.iconButton(st.resourcePackUi() ? "icon_toggle_on" : "icon_toggle_off",
			"HD 리소스팩 UI: " + (st.resourcePackUi() ? "ON" : "OFF"), st.resourcePackUi() ? 0x4ADE80 : 0xF87171,
			List.of(UiTheme.line("리소스팩 미적용 시 OFF로 전환 가능", 0xCBD5E1)), rp, st.resourcePackUi() ? Items.EMERALD : Items.COAL), (p, b, i) -> {
			settings.toggleResourcePackUi(p.getUUID());
			hud.syncRoleTeam(p);
			openSettings(p);
		});

		gui.setWideButton(2, 6, 3, 8, UiTheme.wideHitbox("거래소 알림: " + (st.tradeNotify() ? "ON" : "OFF"),
			st.tradeNotify() ? 0x4ADE80 : 0xF87171, List.of(UiTheme.line("클릭하여 ON/OFF 전환", 0xCBD5E1)), rp, Items.PAPER), (p, b, i) -> {
			settings.toggleTradeNotify(p.getUUID());
			openSettings(p);
		});
		gui.setButton(34, UiTheme.iconButton(st.tradeNotify() ? "icon_toggle_on" : "icon_toggle_off",
			"거래소 알림: " + (st.tradeNotify() ? "ON" : "OFF"), st.tradeNotify() ? 0x4ADE80 : 0xF87171,
			List.of(UiTheme.line("거래소 판매/낙찰 알림 표시 여부", 0xCBD5E1)), rp, st.tradeNotify() ? Items.EMERALD : Items.COAL), (p, b, i) -> {
			settings.toggleTradeNotify(p.getUUID());
			openSettings(p);
		});

		// Row 4: Sidebar HUD Toggle (cols 3..5, switch icon on slot 40)
		gui.setWideButton(4, 3, 4, 5, UiTheme.wideHitbox("사이드바 HUD: " + (st.sidebarEnabled() ? "ON" : "OFF"),
			st.sidebarEnabled() ? 0x4ADE80 : 0xF87171, List.of(
				UiTheme.line("우측 실시간 사이드바 HUD 표시 여부 (/사이드바)", 0xCBD5E1),
				UiTheme.line("▸ 클릭하여 ON/OFF 전환", 0xFACC15)
			), rp, Items.PAPER), (p, b, i) -> {
			settings.toggleSidebar(p.getUUID());
			sidebar.refreshNow(p);
			openSettings(p);
		});
		gui.setButton(40, UiTheme.iconButton(st.sidebarEnabled() ? "icon_toggle_on" : "icon_toggle_off",
			"사이드바 HUD: " + (st.sidebarEnabled() ? "ON" : "OFF"), st.sidebarEnabled() ? 0x4ADE80 : 0xF87171,
			List.of(UiTheme.line("우측 실시간 사이드바 HUD 표시 여부 (/사이드바)", 0xCBD5E1)), rp, st.sidebarEnabled() ? Items.EMERALD : Items.COAL), (p, b, i) -> {
			settings.toggleSidebar(p.getUUID());
			sidebar.refreshNow(p);
			openSettings(p);
		});

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 2, 5, 6, UiTheme.wideHitbox("채팅창 원클릭 전환 바 출력", 0xFACC15, List.of(), rp, Items.PAPER), (p, b, i) -> {
			p.closeContainer();
			chat.sendClickableChannelBar(p);
		});
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());

		gui.openOrRefresh(player);
	}

	// =========================================================================
	// 9. 명예의 전당 (Hall of Fame: WEALTH, GUILD, BOUNTY, SKILLS, CHECKIN)
	// =========================================================================
	public void openWealthRank(ServerPlayer player) {
		openHallOfFame(player, RankTab.WEALTH);
	}

	public void openHallOfFame(ServerPlayer player, RankTab tab) {
		boolean rp = rp(player);
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "명예의 전당 · " + tab.label, rp))
			.withKey("hall_of_fame_" + tab.name());

		// Row 0: 5 Rank Tabs (slots 2..6) + My Skills shortcut (slot 8)
		RankTab[] tabs = RankTab.values();
		for (int i = 0; i < tabs.length; i++) {
			RankTab t = tabs[i];
			boolean active = t == tab;
			gui.setButton(2 + i, UiTheme.itemCard(
				new ItemStack(t.iconItem),
				(active ? "★ " : "") + t.label,
				active ? t.colorRgb : 0xCBD5E1,
				List.of(UiTheme.line(active ? "현재 보고 있는 랭킹입니다." : "▸ 클릭하여 보기", active ? 0x4ADE80 : 0x94A3B8))
			), (p, b, in) -> openHallOfFame(p, t));
		}

		gui.setButton(8, UiTheme.itemCard(new ItemStack(Items.DIAMOND_PICKAXE), "내 생활 스킬 보기", 0x4ADE80, List.of(
			UiTheme.line("채광 · 전투 · 농사 · 벌목 레벨 확인", 0xCBD5E1),
			UiTheme.line("▸ 클릭하여 /스킬 열기", 0xFACC15)
		)), (p, b, in) -> openMySkills(p));

		switch (tab) {
			case WEALTH -> {
				List<EconomyService.BalanceEntry> top = economy.getTopBalances(28);
				for (int i = 0; i < top.size(); i++) {
					EconomyService.BalanceEntry e = top.get(i);
					int slot = (1 + i / 7) * 9 + (1 + i % 7);
					int rgb = rankColor(i);
					gui.setDisplay(slot, UiTheme.iconButton(i < 3 ? "icon_rank" : "icon_wallet",
						"#" + (i + 1) + " " + e.name(), rgb,
						List.of(UiTheme.kvLine("보유 금액", EconomyService.formatMoney(e.balance()), 0x4ADE80)), rp, Items.GOLD_NUGGET));
				}
			}
			case GUILD -> {
				List<GuildService.GuildRankEntry> top = guilds.getTopGuilds(28);
				for (int i = 0; i < top.size(); i++) {
					GuildService.GuildRankEntry g = top.get(i);
					int slot = (1 + i / 7) * 9 + (1 + i % 7);
					int rgb = rankColor(i);
					gui.setDisplay(slot, UiTheme.itemCard(new ItemStack(i < 3 ? Items.GOLDEN_HELMET : Items.SHIELD),
						"#" + (i + 1) + " [" + g.tag() + "] " + g.name(), rgb,
						List.of(
							UiTheme.kvLine("길드 레벨", "Lv." + g.level(), 0xFACC15),
							UiTheme.kvLine("누적 공헌도", String.format("%,d", g.contribution()), 0x5EEAD4),
							UiTheme.kvLine("길드 금고", EconomyService.formatMoney(g.vaultBalance()), 0x4ADE80),
							UiTheme.kvLine("길드원", g.memberCount() + " / " + GuildService.MAX_MEMBERS + "명", 0xCBD5E1)
						)));
				}
			}
			case BOUNTY -> {
				List<BountyService.BountyEntry> top = bounties.getTopBounties(28);
				MinecraftServer server = player.level().getServer();
				for (int i = 0; i < top.size(); i++) {
					BountyService.BountyEntry e = top.get(i);
					int slot = (1 + i / 7) * 9 + (1 + i % 7);
					boolean online = server != null && server.getPlayerList().getPlayer(e.targetUuid()) != null;
					gui.setDisplay(slot, UiTheme.itemCard(
						new ItemStack(online ? Items.PLAYER_HEAD : Items.SKELETON_SKULL),
						"#" + (i + 1) + " " + e.targetName(), rankColor(i),
						List.of(
							UiTheme.kvLine("누적 현상금", EconomyService.formatMoney(e.totalAmount()), 0xFB7185),
							UiTheme.kvLine("상태", online ? "● 온라인" : "○ 오프라인", online ? 0x4ADE80 : 0x64748B)
						)));
				}
			}
			case SKILLS -> {
				List<SkillService.SkillRankEntry> top = skills.getTopSkillPlayers(28);
				for (int i = 0; i < top.size(); i++) {
					SkillService.SkillRankEntry e = top.get(i);
					int slot = (1 + i / 7) * 9 + (1 + i % 7);
					gui.setDisplay(slot, UiTheme.itemCard(
						new ItemStack(i < 3 ? Items.NETHERITE_PICKAXE : Items.DIAMOND_PICKAXE),
						"#" + (i + 1) + " " + e.name(), rankColor(i),
						List.of(
							UiTheme.kvLine("종합 스킬 레벨", "Lv." + e.totalLevel() + " / " + (SkillService.MAX_LEVEL * 4), 0x4ADE80),
							UiTheme.kvLine("누적 경험치", String.format("%,d XP", e.totalXp()), 0x5EEAD4)
						)));
				}
			}
			case CHECKIN -> {
				List<QuestService.CheckInRankEntry> top = quests.getTopCheckInStreaks(28);
				for (int i = 0; i < top.size(); i++) {
					QuestService.CheckInRankEntry e = top.get(i);
					int slot = (1 + i / 7) * 9 + (1 + i % 7);
					gui.setDisplay(slot, UiTheme.itemCard(
						new ItemStack(i < 3 ? Items.NETHER_STAR : Items.AMETHYST_SHARD),
						"#" + (i + 1) + " " + e.name(), rankColor(i),
						List.of(
							UiTheme.kvLine("연속 출석", e.streak() + "일차", 0xF472B6),
							UiTheme.kvLine("누적 출석", e.totalDays() + "일", 0xFACC15)
						)));
				}
			}
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.openOrRefresh(player);
	}

	private static int rankColor(int idx) {
		return idx == 0 ? 0xFACC15 : (idx == 1 ? 0xE2E8F0 : (idx == 2 ? 0xFB923C : 0x94A3B8));
	}

	// =========================================================================
	// 9-B. 내 생활 스킬 (My Life Skills)
	// =========================================================================
	public void openMySkills(ServerPlayer player) {
		boolean rp = rp(player);
		List<SkillService.SkillProgress> list = skills.getPlayerSkills(player.getUUID());
		long todayEarned = skills.getTodayBonusEarned(player.getUUID());
		int totalLevel = list.stream().mapToInt(SkillService.SkillProgress::level).sum();

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "내 생활 스킬 · 종합 Lv." + totalLevel, rp));

		gui.setDisplay(0, UiTheme.iconButton("icon_rank", "생활 스킬 요약", 0xFACC15, List.of(
			UiTheme.kvLine("종합 레벨", "Lv." + totalLevel + " / " + (SkillService.MAX_LEVEL * 4), 0x4ADE80),
			UiTheme.kvLine("오늘 보너스 획득", EconomyService.formatMoney(todayEarned) + " / " + EconomyService.formatMoney(SkillService.DAILY_BONUS_CAP), 0x5EEAD4),
			UiTheme.line("매일 00:00 (KST) 일일 보너스 한도 초기화", 0x94A3B8)
		), rp, Items.NETHER_STAR));

		gui.setDisplay(4, UiTheme.iconButton("icon_settings", "스킬 효과 안내", 0xC084FC, List.of(
			UiTheme.line("• 채광/전투/농사/벌목 최대 Lv.50 성장", 0xCBD5E1),
			UiTheme.line("• 활동 시 5% 확률로 (레벨 × 2) 달빛 보너스!", 0x4ADE80),
			UiTheme.line("• 레벨업마다 (새 레벨 × 50) 달빛 즉시 지급!", 0xFACC15),
			UiTheme.line("• 광석 섬세한 손길 / 설치 블록 재채굴은 제외", 0x94A3B8)
		), rp, Items.BOOK));

		gui.setButton(8, UiTheme.iconButton("icon_rank", "생활 스킬 랭킹 보기", 0xFACC15, List.of(
			UiTheme.line("▸ 클릭하여 명예의 전당(스킬) 열기", 0x4ADE80)
		), rp, Items.GOLDEN_PICKAXE), (p, b, i) -> openHallOfFame(p, RankTab.SKILLS));

		int[] slots = {19, 21, 23, 25};
		for (int i = 0; i < Math.min(4, list.size()); i++) {
			SkillService.SkillProgress sp = list.get(i);
			boolean max = sp.level() >= SkillService.MAX_LEVEL;
			int filled = max ? 10 : Math.min(10, (int) Math.floor((sp.xp() * 10.0) / Math.max(1, sp.nextLevelXp())));
			String bar = "■".repeat(filled) + "□".repeat(10 - filled);

			List<Component> lore = new ArrayList<>();
			lore.add(UiTheme.line(sp.type().description, 0xCBD5E1));
			lore.add(UiTheme.kvLine("현재 레벨", "Lv." + sp.level() + " / " + SkillService.MAX_LEVEL, sp.type().colorRgb));
			lore.add(UiTheme.kvLine("경험치", max ? "MAX" : (sp.xp() + " / " + sp.nextLevelXp() + " XP  [" + bar + "]"), 0x5EEAD4));
			lore.add(UiTheme.kvLine("5% 발동 보너스", EconomyService.formatMoney(sp.level() * 2L), 0x4ADE80));
			if (!max) {
				lore.add(UiTheme.kvLine("다음 레벨업 보상", EconomyService.formatMoney((sp.level() + 1L) * 50L), 0xFACC15));
			}
			lore.add(UiTheme.kvLine("누적 경험치", String.format("%,d XP", sp.totalXp()), 0x94A3B8));

			gui.setDisplay(slots[i], UiTheme.itemCard(
				new ItemStack(sp.type().iconItem),
				"✦ " + sp.type().label + " Lv." + sp.level(),
				sp.type().colorRgb,
				lore
			));
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.open(player);
	}

	// =========================================================================
	// 10. 친구 관리 (Friends)
	// =========================================================================
	public void openFriends(ServerPlayer player, FriendsTab tab, int page) {
		boolean rp = rp(player);
		List<FriendService.FriendEntry> myFriends = friends.getFriends(player.getUUID());
		List<FriendService.FriendRequest> requests = friends.getIncomingRequests(player.getUUID());
		int perPage = 28;
		int safePage = Math.max(0, page);
		int start = safePage * perPage;
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_FRIENDS, "친구 관리 · " + tab.label, rp))
			.withKey("friends_" + tab.name() + "_" + safePage);

		MinecraftServer server = player.level().getServer();
		long onlineFriends = server == null ? 0 : myFriends.stream()
			.filter(f -> server.getPlayerList().getPlayer(f.friendUuid()) != null).count();

		gui.setDisplay(0, UiTheme.iconButton("icon_friend", "내 친구 현황", 0xFCA5A5, List.of(
			UiTheme.kvLine("전체 친구", myFriends.size() + " / " + FriendService.MAX_FRIENDS + "명", 0xF8FAFC),
			UiTheme.kvLine("온라인", onlineFriends + "명", 0x4ADE80),
			UiTheme.kvLine("받은 요청", requests.size() + "건", requests.isEmpty() ? 0x94A3B8 : 0xFACC15)
		), rp, Items.POPPY));

		gui.setButton(2, UiTheme.iconButton("icon_friend", "내 친구 (" + myFriends.size() + ")",
			tab == FriendsTab.MY_FRIENDS ? 0xFACC15 : 0xCBD5E1, List.of(), rp, Items.POPPY),
			(p, b, i) -> openFriends(p, FriendsTab.MY_FRIENDS, 0));

		gui.setButton(4, UiTheme.iconButton("icon_mail", "받은 요청 (" + requests.size() + ")",
			tab == FriendsTab.REQUESTS ? 0x4ADE80 : 0xCBD5E1, List.of(), rp, Items.PAPER),
			(p, b, i) -> openFriends(p, FriendsTab.REQUESTS, 0));

		gui.setButton(6, UiTheme.iconButton("icon_accept", "온라인 유저 추가",
			tab == FriendsTab.ADD_ONLINE ? 0x5EEAD4 : 0xCBD5E1, List.of(), rp, Items.EMERALD),
			(p, b, i) -> openFriends(p, FriendsTab.ADD_ONLINE, 0));

		gui.setDisplay(8, UiTheme.iconButton("icon_settings", "친구 명령어 안내", 0x94A3B8, List.of(
			UiTheme.line("/친구 추가 <닉네임>", 0xFDE68A),
			UiTheme.line("/친구 수락 <닉네임>", 0x4ADE80),
			UiTheme.line("/친구 삭제 <닉네임>", 0xF87171)
		), rp, Items.BOOK));

		if (tab == FriendsTab.MY_FRIENDS) {
			// Online friends first
			List<FriendService.FriendEntry> sorted = new ArrayList<>(myFriends);
			if (server != null) {
				sorted.sort((a, b) -> {
					boolean ao = server.getPlayerList().getPlayer(a.friendUuid()) != null;
					boolean bo = server.getPlayerList().getPlayer(b.friendUuid()) != null;
					if (ao != bo) return ao ? -1 : 1;
					return a.friendName().compareToIgnoreCase(b.friendName());
				});
			}
			for (int i = 0; i < perPage && start + i < sorted.size(); i++) {
				FriendService.FriendEntry f = sorted.get(start + i);
				int slot = (1 + i / 7) * 9 + (1 + i % 7);
				ServerPlayer onlineTarget = server == null ? null : server.getPlayerList().getPlayer(f.friendUuid());
				boolean isOnline = onlineTarget != null;
				List<Component> lore = new ArrayList<>();
				lore.add(UiTheme.kvLine("상태", isOnline ? "● 온라인" : "○ 오프라인", isOnline ? 0x4ADE80 : 0x64748B));
				if (isOnline) {
					lore.add(UiTheme.line("▸ 좌클릭: TPA 찾아가기 요청", 0x5EEAD4));
				}
				lore.add(UiTheme.line("▸ 우클릭: 친구 삭제", 0xF87171));

				gui.setButton(slot, UiTheme.iconButton(isOnline ? "icon_friend" : "icon_team", f.friendName(),
					isOnline ? 0xF8FAFC : 0x94A3B8, lore, rp, Items.PLAYER_HEAD), (p, b, in) -> {
					if (b == 1) {
						var res = friends.removeFriend(p.getUUID(), f.friendUuid());
						p.sendSystemMessage(Component.literal((res.success() ? "✦ " : "✖ ") + res.message()).withStyle(ChatFormatting.YELLOW));
						openFriends(p, FriendsTab.MY_FRIENDS, safePage);
					} else if (b == 0 && isOnline) {
						p.closeContainer();
						if (yatpaLoaded) {
							runCommandAsPlayer(p, "tpa " + onlineTarget.getName().getString());
						} else {
							teleport.createTpa(p.getUUID(), p.getName().getString(), onlineTarget.getUUID(), HomeTpaService.TpaType.TPA);
							p.sendSystemMessage(Component.literal("✦ 친구 " + onlineTarget.getName().getString() + "님에게 TPA를 보냈습니다.").withStyle(ChatFormatting.AQUA));
							chat.sendTpaPrompt(onlineTarget, p.getName().getString(), false);
						}
					}
				});
			}
		} else if (tab == FriendsTab.REQUESTS) {
			for (int i = 0; i < perPage && start + i < requests.size(); i++) {
				FriendService.FriendRequest req = requests.get(start + i);
				int slot = (1 + i / 7) * 9 + (1 + i % 7);
				gui.setButton(slot, UiTheme.iconButton("icon_mail", req.senderName(), 0xFACC15, List.of(
					UiTheme.line("친구 요청을 보냈습니다!", 0xCBD5E1),
					UiTheme.line("▸ 좌클릭: 수락", 0x4ADE80),
					UiTheme.line("▸ 우클릭: 거절", 0xF87171)
				), rp, Items.PLAYER_HEAD), (p, b, in) -> {
					if (b == 1) {
						var res = friends.declineRequest(p.getUUID(), req.senderUuid());
						p.sendSystemMessage(Component.literal("✦ " + res.message()).withStyle(ChatFormatting.YELLOW));
					} else {
						var res = friends.acceptRequest(p.getUUID(), p.getName().getString(), req.senderUuid());
						p.sendSystemMessage(Component.literal((res.success() ? "♥ " : "✖ ") + res.message())
							.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
						if (res.success() && server != null) {
							ServerPlayer senderSp = server.getPlayerList().getPlayer(req.senderUuid());
							if (senderSp != null) {
								senderSp.sendSystemMessage(Component.literal("♥ " + p.getName().getString() + "님이 친구 요청을 수락했습니다!").withStyle(ChatFormatting.GREEN));
							}
						}
					}
					openFriends(p, FriendsTab.REQUESTS, safePage);
				});
			}
		} else if (server != null) {
			List<ServerPlayer> candidates = server.getPlayerList().getPlayers().stream()
				.filter(sp -> !sp.getUUID().equals(player.getUUID()))
				.filter(sp -> !friends.areFriends(player.getUUID(), sp.getUUID()))
				.toList();
			for (int i = 0; i < perPage && start + i < candidates.size(); i++) {
				ServerPlayer cand = candidates.get(start + i);
				int slot = (1 + i / 7) * 9 + (1 + i % 7);
				gui.setButton(slot, UiTheme.iconButton("icon_accept", cand.getName().getString(), 0x5EEAD4, List.of(
					UiTheme.line("▸ 클릭하여 친구 요청 보내기", 0x4ADE80)
				), rp, Items.PLAYER_HEAD), (p, b, in) -> {
					var res = friends.sendRequest(p.getUUID(), p.getName().getString(), cand.getUUID(), cand.getName().getString());
					p.sendSystemMessage(Component.literal((res.success() ? "♥ " : "✖ ") + res.message())
						.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
					if (res.success() && !friends.areFriends(p.getUUID(), cand.getUUID())) {
						chat.sendFriendRequestPrompt(cand, p.getName().getString());
					}
					openFriends(p, FriendsTab.ADD_ONLINE, safePage);
				});
			}
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		if (safePage > 0) {
			gui.setButton(48, UiTheme.iconButton("icon_prev", "이전 페이지", 0xFACC15, List.of(), rp, Items.SPECTRAL_ARROW),
				(p, b, i) -> openFriends(p, tab, safePage - 1));
		}
		gui.setButton(49, UiTheme.iconButton("icon_friend", "새로고침", 0xFCA5A5, List.of(), rp, Items.POPPY),
			(p, b, i) -> openFriends(p, tab, safePage));
		gui.setButton(50, UiTheme.iconButton("icon_next", "다음 페이지", 0xFACC15, List.of(), rp, Items.SPECTRAL_ARROW),
			(p, b, i) -> openFriends(p, tab, safePage + 1));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());

		gui.openOrRefresh(player);
	}

	// =========================================================================
	// 11. 어드민 관리 대시보드 & 개별 유저 관리 (Admin)
	// =========================================================================
	public void openAdminPanel(ServerPlayer admin) {
		if (!ServerHudManager.isAdmin(admin)) {
			admin.sendSystemMessage(Component.literal("✖ 관리자(OP) 권한이 필요합니다.").withStyle(ChatFormatting.RED));
			return;
		}
		boolean rp = rp(admin);
		MinecraftServer server = admin.level().getServer();
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_MARKET, "어드민 관리 대시보드", rp));

		// Row 0: Server-wide quick controls
		gui.setButton(0, UiTheme.iconButton("icon_trend_flat", "전체 시세 기본가 초기화", 0xFACC15, List.of(
			UiTheme.line("모든 변동시세 품목을 기본 가격으로 즉시 되돌립니다.", 0xCBD5E1),
			UiTheme.line("▸ 클릭하여 초기화", 0x4ADE80)
		), rp, Items.CLOCK), (p, b, i) -> {
			int cnt = market.resetAllPricesToBase();
			p.sendSystemMessage(Component.literal("✔ [관리자] " + cnt + "개 상품의 시세를 기본가로 초기화했습니다.").withStyle(ChatFormatting.GOLD));
			openAdminPanel(p);
		});

		gui.setButton(2, UiTheme.iconButton("icon_auction", "만료 매물 즉시 정산", 0xC084FC, List.of(
			UiTheme.line("만료된 경매/유저상점 매물을 즉시 우편함으로 정산합니다.", 0xCBD5E1)
		), rp, Items.GOLD_BLOCK), (p, b, i) -> {
			int expired = auction.expireOldListings();
			p.sendSystemMessage(Component.literal("✔ [관리자] 만료 매물 " + expired + "건을 정산했습니다.").withStyle(ChatFormatting.AQUA));
			openAdminPanel(p);
		});

		gui.setButton(3, UiTheme.iconButton("icon_mail", "최근 거래 감사 로그 (10건)", 0x5EEAD4, List.of(
			UiTheme.line("SQLite 거래 감사 로그를 채팅창에 출력합니다.", 0xCBD5E1)
		), rp, Items.WRITABLE_BOOK), (p, b, i) -> {
			p.closeContainer();
			printAuditLogs(p, 10);
		});

		gui.setButton(4, UiTheme.itemCard(new ItemStack(Items.ANVIL), "어드민 아이템 에디터", 0xC084FC, List.of(
			UiTheme.line("손에 든 아이템의 수량/인챈트/이름/설명/파괴불가를 편집합니다.", 0xCBD5E1),
			UiTheme.line("▸ 클릭하여 아이템 에디터 열기 (/관리 아이템)", 0x4ADE80)
		)), (p, b, i) -> openAdminItemEditor(p));

		gui.setButton(5, UiTheme.iconButton("icon_accept", "전체 접속자 회복", 0x4ADE80, List.of(
			UiTheme.line("현재 접속 중인 모든 유저의 체력과 허기를 회복합니다.", 0xCBD5E1)
		), rp, Items.GOLDEN_APPLE), (p, b, i) -> {
			if (server != null) {
				for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
					sp.setHealth(sp.getMaxHealth());
					sp.getFoodData().setFoodLevel(20);
					sp.getFoodData().setSaturation(10.0f);
				}
				p.sendSystemMessage(Component.literal("✔ [관리자] 모든 접속자의 체력과 허기를 회복했습니다.").withStyle(ChatFormatting.GREEN));
			}
			openAdminPanel(p);
		});

		gui.setButton(6, UiTheme.iconButton("icon_shop", "거래소 감시 (강제 취소)", 0xF87171, List.of(
			UiTheme.line("경매장/유저상점에서 우클릭으로 타인 매물을 강제 취소할 수 있습니다.", 0xCBD5E1)
		), rp, Items.BARREL), (p, b, i) -> openMarket(p, MarketTab.AUCTION, 0));

		gui.setDisplay(8, UiTheme.iconButton("icon_settings", "관리자 명령어", 0xCBD5E1, List.of(
			UiTheme.line("/관리 돈 지급|차감|설정 <유저> <금액>", 0xFDE68A),
			UiTheme.line("/관리 공지 <메시지>", 0xFCA5A5),
			UiTheme.line("/관리 전투해제 <유저>", 0x5EEAD4),
			UiTheme.line("/관리 길드해산 <길드명>", 0xF87171)
		), rp, Items.BOOK));

		// Rows 1..4 (4x7): Online player management roster
		if (server != null) {
			List<ServerPlayer> players = server.getPlayerList().getPlayers();
			for (int i = 0; i < Math.min(28, players.size()); i++) {
				ServerPlayer target = players.get(i);
				int slot = (1 + i / 7) * 9 + (1 + i % 7);
				long bal = economy.getBalance(target.getUUID());
				boolean inCombat = combat.isInCombat(target.getUUID());
				String guildName = guilds.getGuildByPlayer(target.getUUID()).map(GuildService.GuildInfo::name).orElse("없음");

				gui.setButton(slot, UiTheme.iconButton(inCombat ? "icon_summon" : "icon_rank",
					target.getName().getString(), inCombat ? 0xFB7185 : 0xF8FAFC, List.of(
						UiTheme.kvLine("보유 금액", EconomyService.formatMoney(bal), 0x4ADE80),
						UiTheme.kvLine("길드", guildName, 0xFACC15),
						UiTheme.kvLine("전투 상태", inCombat ? "전투 중 (" + combat.remainingSeconds(target.getUUID()) + "초)" : "평화", inCombat ? 0xF87171 : 0x5EEAD4),
						UiTheme.kvLine("체력", String.format("%.0f / %.0f", target.getHealth(), target.getMaxHealth()), 0xFCA5A5),
						UiTheme.line("▸ 클릭하여 개별 유저 관리 열기", 0xFACC15)
					), rp, Items.PLAYER_HEAD), (p, b, in) -> openAdminPlayerDetail(p, target));
			}
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.open(admin);
	}

	public void openAdminPlayerDetail(ServerPlayer admin, ServerPlayer target) {
		if (!ServerHudManager.isAdmin(admin)) return;
		if (target == null || target.isRemoved()) {
			openAdminPanel(admin);
			return;
		}
		boolean rp = rp(admin);
		long bal = economy.getBalance(target.getUUID());
		String tName = target.getName().getString();
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "유저 관리 · " + tName, rp))
			.withKey("admin_player_" + target.getUUID());

		gui.setDisplay(0, UiTheme.iconButton("icon_wallet", tName, 0xFACC15, List.of(
			UiTheme.kvLine("잔액", EconomyService.formatMoney(bal), 0x4ADE80),
			UiTheme.kvLine("좌표", String.format("%d, %d, %d", target.getBlockX(), target.getBlockY(), target.getBlockZ()), 0x5EEAD4)
		), rp, Items.PLAYER_HEAD));

		// Row 1: Economy actions
		gui.setButton(10, UiTheme.iconButton("icon_accept", "+10,000 달빛 지급", 0x4ADE80, List.of(), rp, Items.EMERALD), (p, b, i) -> {
			economy.deposit(target.getUUID(), tName, 10_000L, "ADMIN_GIVE", "by " + p.getName().getString());
			p.sendSystemMessage(Component.literal("✔ " + tName + "님에게 10,000 달빛을 지급했습니다.").withStyle(ChatFormatting.GREEN));
			openAdminPlayerDetail(p, target);
		});
		gui.setButton(12, UiTheme.iconButton("icon_decline", "-10,000 달빛 차감", 0xF87171, List.of(), rp, Items.REDSTONE), (p, b, i) -> {
			boolean ok = economy.withdraw(target.getUUID(), tName, 10_000L, "ADMIN_TAKE", "by " + p.getName().getString());
			p.sendSystemMessage(Component.literal(ok ? "✔ 10,000 달빛을 차감했습니다." : "✖ 잔액이 부족해 차감할 수 없습니다.")
				.withStyle(ok ? ChatFormatting.YELLOW : ChatFormatting.RED));
			openAdminPlayerDetail(p, target);
		});
		gui.setButton(14, UiTheme.iconButton("icon_wallet", "잔액 1,000 초기화", 0xFACC15, List.of(), rp, Items.GOLD_INGOT), (p, b, i) -> {
			economy.setBalance(target.getUUID(), tName, EconomyService.STARTING_BALANCE, p.getUUID().toString(), "admin reset");
			p.sendSystemMessage(Component.literal("✔ " + tName + "님의 잔액을 1,000 달빛으로 초기화했습니다.").withStyle(ChatFormatting.GOLD));
			openAdminPlayerDetail(p, target);
		});
		gui.setButton(16, UiTheme.iconButton("icon_summon", "전투 모드 즉시 해제", 0x5EEAD4, List.of(), rp, Items.SHIELD), (p, b, i) -> {
			combat.clear(target.getUUID());
			p.sendSystemMessage(Component.literal("✔ " + tName + "님의 전투 모드를 해제했습니다.").withStyle(ChatFormatting.AQUA));
			target.sendSystemMessage(Component.literal("✦ 관리자에 의해 전투 모드가 해제되었습니다.").withStyle(ChatFormatting.AQUA));
			openAdminPlayerDetail(p, target);
		});

		// Row 3: Teleport, Heal, Kick
		gui.setButton(28, UiTheme.iconButton("icon_tpa", "유저에게 이동 (TP)", 0xC084FC, List.of(), rp, Items.ENDER_PEARL), (p, b, i) -> {
			p.closeContainer();
			p.teleportTo(target.level(), target.getX(), target.getY(), target.getZ(), Set.of(), target.getYRot(), target.getXRot(), false);
			p.sendSystemMessage(Component.literal("✦ " + tName + "님 위치로 이동했습니다.").withStyle(ChatFormatting.AQUA));
		});
		gui.setButton(30, UiTheme.iconButton("icon_home", "내 위치로 소환", 0x5EEAD4, List.of(), rp, Items.COMPASS), (p, b, i) -> {
			p.closeContainer();
			target.teleportTo(p.level(), p.getX(), p.getY(), p.getZ(), Set.of(), p.getYRot(), p.getXRot(), false);
			p.sendSystemMessage(Component.literal("✦ " + tName + "님을 내 위치로 소환했습니다.").withStyle(ChatFormatting.AQUA));
		});
		gui.setButton(32, UiTheme.iconButton("icon_accept", "체력·허기 완전 회복", 0x4ADE80, List.of(), rp, Items.GOLDEN_APPLE), (p, b, i) -> {
			target.setHealth(target.getMaxHealth());
			target.getFoodData().setFoodLevel(20);
			target.getFoodData().setSaturation(10.0f);
			p.sendSystemMessage(Component.literal("✔ " + tName + "님을 회복시켰습니다.").withStyle(ChatFormatting.GREEN));
			openAdminPlayerDetail(p, target);
		});
		gui.setButton(34, UiTheme.iconButton("icon_close", "강제 퇴장 (Kick)", 0xF87171, List.of(
			UiTheme.line("전투 패널티 없이 안전하게 퇴장시킵니다.", 0x94A3B8)
		), rp, Items.BARRIER), (p, b, i) -> {
			combat.clear(target.getUUID());
			target.connection.disconnect(Component.literal("관리자에 의해 서버에서 퇴장되었습니다."));
			p.sendSystemMessage(Component.literal("✦ " + tName + "님을 퇴장시켰습니다.").withStyle(ChatFormatting.YELLOW));
			openAdminPanel(p);
		});

		// Row 4: Custom Title Grant / Revoke shortcut
		gui.setButton(40, UiTheme.iconButton("icon_rank", "칭호 지급 / 회수 관리", 0xF472B6, List.of(
			UiTheme.kvLine("현재 장착 칭호", titles.getEquippedTitle(target.getUUID()).map(t -> "[" + t.displayText() + "]").orElse("없음"), 0xFACC15),
			UiTheme.line("▸ 클릭하여 칭호 지급/회수 화면 열기", 0x4ADE80)
		), rp, Items.NAME_TAG), (p, b, i) -> openAdminPlayerTitles(p, target));

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("어드민 목록으로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openAdminPanel(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.openOrRefresh(admin);
	}

	public void openAdminItemEditor(ServerPlayer admin) {
		if (!ServerHudManager.isAdmin(admin)) {
			admin.sendSystemMessage(Component.literal("✖ 관리자(OP) 권한이 필요합니다.").withStyle(ChatFormatting.RED));
			return;
		}
		boolean rp = rp(admin);
		ItemStack hand = admin.getMainHandItem();
		boolean hasItem = !hand.isEmpty();
		InteractiveGui gui = new InteractiveGui(3, UiTheme.containerTitle(UiTheme.GUI_CONFIRM, "어드민 아이템 에디터", rp))
			.withKey("admin_item_editor");

		// Slot 4: Main hand preview
		if (hasItem) {
			gui.setDisplay(4, hand.copy());
		} else {
			gui.setDisplay(4, UiTheme.iconButton("icon_decline", "손에 아이템을 들어주세요!", 0xF87171, List.of(
				UiTheme.line("오른손에 편집할 아이템을 들고 다시 열어주세요.", 0xCBD5E1)
			), rp, Items.BARRIER));
		}

		// Row 1: Count, Unbreakable, Lore, Clone, Chat Suggests
		gui.setButton(9, UiTheme.itemCard(new ItemStack(Items.SLIME_BALL), "수량 +1", 0x4ADE80, List.of(
			UiTheme.line("손에 든 아이템 수량을 1 증가합니다 (최대 64).", 0xCBD5E1)
		)), (p, b, i) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			ItemStack h = p.getMainHandItem();
			if (!h.isEmpty()) h.setCount(Math.min(Math.min(64, h.getMaxStackSize()), h.getCount() + 1));
			openAdminItemEditor(p);
		});

		gui.setButton(10, UiTheme.itemCard(new ItemStack(Items.EMERALD), "수량 +16", 0x4ADE80, List.of(
			UiTheme.line("손에 든 아이템 수량을 16 증가합니다 (최대 64).", 0xCBD5E1)
		)), (p, b, i) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			ItemStack h = p.getMainHandItem();
			if (!h.isEmpty()) h.setCount(Math.min(Math.min(64, h.getMaxStackSize()), h.getCount() + 16));
			openAdminItemEditor(p);
		});

		gui.setButton(11, UiTheme.itemCard(new ItemStack(Items.GOLD_BLOCK), "최대 스택 설정 (≤64)", 0xFACC15, List.of(
			UiTheme.line("아이템 수량을 최대 스택(최대 64)으로 채웁니다.", 0xCBD5E1)
		)), (p, b, i) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			ItemStack h = p.getMainHandItem();
			if (!h.isEmpty()) h.setCount(Math.min(64, h.getMaxStackSize()));
			openAdminItemEditor(p);
		});

		boolean isUnbreakable = hasItem && hand.has(DataComponents.UNBREAKABLE);
		gui.setButton(12, UiTheme.itemCard(new ItemStack(isUnbreakable ? Items.NETHERITE_INGOT : Items.BEDROCK),
			"파괴 불가 (UNBREAKABLE): " + (isUnbreakable ? "ON" : "OFF"),
			isUnbreakable ? 0x4ADE80 : 0xF87171, List.of(
				UiTheme.line("▸ 클릭하여 파괴 불가 속성 ON/OFF 전환", 0xCBD5E1)
			)), (p, b, i) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			ItemStack h = p.getMainHandItem();
			if (!h.isEmpty()) {
				if (h.has(DataComponents.UNBREAKABLE)) {
					h.remove(DataComponents.UNBREAKABLE);
				} else {
					h.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
				}
			}
			openAdminItemEditor(p);
		});

		gui.setButton(13, UiTheme.itemCard(new ItemStack(Items.PAPER), "설명(Lore) 초기화", 0xF87171, List.of(
			UiTheme.line("아이템의 커스텀 설명(Lore)을 모두 제거합니다.", 0xCBD5E1)
		)), (p, b, i) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			ItemStack h = p.getMainHandItem();
			if (!h.isEmpty()) h.remove(DataComponents.LORE);
			openAdminItemEditor(p);
		});

		gui.setButton(14, UiTheme.itemCard(new ItemStack(Items.ECHO_SHARD), "아이템 복제 (Clone)", 0x67E8F9, List.of(
			UiTheme.line("손에 든 아이템과 동일한 사본 1개를 인벤토리에 지급합니다.", 0xCBD5E1)
		)), (p, b, i) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			ItemStack h = p.getMainHandItem();
			if (!h.isEmpty()) {
				p.getInventory().add(h.copy());
				p.sendSystemMessage(Component.literal("✔ 아이템을 복제했습니다.").withStyle(ChatFormatting.AQUA));
			}
			openAdminItemEditor(p);
		});

		gui.setButton(15, UiTheme.itemCard(new ItemStack(Items.NAME_TAG), "이름 변경 명령어", 0xFACC15, List.of(
			UiTheme.line("클릭하여 채팅창에 /관리 아이템 이름 입력 안내", 0xCBD5E1),
			UiTheme.line("& 색상코드 및 &#RRGGBB HEX 지원!", 0x4ADE80)
		)), (p, b, i) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			p.closeContainer();
			p.sendSystemMessage(Component.empty()
				.append(Component.literal("✦ [아이템 에디터] ").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
				.append(Component.literal("[클릭하여 이름 변경 입력]")
					.withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true)
						.withClickEvent(new ClickEvent.SuggestCommand("/관리 아이템 이름 "))
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("/관리 아이템 이름 <이름> (& / &#RRGGBB 지원)"))))));
		});

		gui.setButton(16, UiTheme.itemCard(new ItemStack(Items.WRITABLE_BOOK), "설명(Lore) 추가 명령어", 0xC084FC, List.of(
			UiTheme.line("클릭하여 채팅창에 /관리 아이템 설명추가 입력 안내", 0xCBD5E1),
			UiTheme.line("& 색상코드 및 &#RRGGBB HEX 지원!", 0x4ADE80)
		)), (p, b, i) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			p.closeContainer();
			p.sendSystemMessage(Component.empty()
				.append(Component.literal("✦ [아이템 에디터] ").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
				.append(Component.literal("[클릭하여 설명 줄 추가 입력]")
					.withStyle(Style.EMPTY.withColor(0xC084FC).withBold(true)
						.withClickEvent(new ClickEvent.SuggestCommand("/관리 아이템 설명추가 "))
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("/관리 아이템 설명추가 <내용> (& / &#RRGGBB 지원)"))))));
		});

		// Row 2: Enchant buttons (Sharpness, Efficiency, Protection, Unbreaking +1/-1 capped at 10; Mending toggle)
		addEnchantButton(gui, admin, 19, hand, Enchantments.SHARPNESS, "날카로움 (Sharpness)", Items.DIAMOND_SWORD, false);
		addEnchantButton(gui, admin, 20, hand, Enchantments.EFFICIENCY, "효율 (Efficiency)", Items.DIAMOND_PICKAXE, false);
		addEnchantButton(gui, admin, 21, hand, Enchantments.PROTECTION, "보호 (Protection)", Items.DIAMOND_CHESTPLATE, false);
		addEnchantButton(gui, admin, 22, hand, Enchantments.UNBREAKING, "내구성 (Unbreaking)", Items.ANVIL, false);
		addEnchantButton(gui, admin, 23, hand, Enchantments.MENDING, "수선 (Mending)", Items.ENCHANTED_BOOK, true);

		gui.setButton(18, UiTheme.iconButton("icon_prev", "어드민 패널로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openAdminPanel(p));
		gui.setButton(26, UiTheme.iconButton("icon_close", "닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.openOrRefresh(admin);
	}

	private void addEnchantButton(InteractiveGui gui, ServerPlayer admin, int slot, ItemStack hand,
	                              ResourceKey<Enchantment> enchKey, String label, Item iconItem, boolean toggleOnly) {
		Holder<Enchantment> holder = admin.level().registryAccess()
			.lookupOrThrow(Registries.ENCHANTMENT)
			.getOrThrow(enchKey);
		int curLv = hand.isEmpty() ? 0 : EnchantmentHelper.getItemEnchantmentLevel(holder, hand);
		List<Component> lore = toggleOnly
			? List.of(
				UiTheme.kvLine("현재 상태", curLv > 0 ? "적용됨 (Lv.1)" : "미적용", curLv > 0 ? 0x4ADE80 : 0x94A3B8),
				UiTheme.line("▸ 클릭하여 수선(Mending) ON/OFF 토글", 0xC084FC))
			: List.of(
				UiTheme.kvLine("현재 레벨", "Lv." + curLv + " / 10", curLv > 0 ? 0x4ADE80 : 0x94A3B8),
				UiTheme.line("▸ 좌클릭: +1 | 우클릭: -1 (최대 10)", 0xFACC15));

		gui.setButton(slot, UiTheme.itemCard(new ItemStack(iconItem), label + " (" + curLv + ")",
			curLv > 0 ? 0xC084FC : 0xCBD5E1, lore), (p, btn, in) -> {
			if (!ServerHudManager.isAdmin(p)) return;
			ItemStack h = p.getMainHandItem();
			if (!h.isEmpty()) {
				Holder<Enchantment> ench = p.level().registryAccess()
					.lookupOrThrow(Registries.ENCHANTMENT)
					.getOrThrow(enchKey);
				int cur = EnchantmentHelper.getItemEnchantmentLevel(ench, h);
				int next = toggleOnly ? (cur > 0 ? 0 : 1) : (btn == 1 ? Math.max(0, cur - 1) : Math.min(10, cur + 1));
				EnchantmentHelper.updateEnchantments(h, mutable -> mutable.set(ench, next));
			}
			openAdminItemEditor(p);
		});
	}

	// =========================================================================
	// 11-B. 업적 (Achievements GUI)
	// =========================================================================
	public void openAchievements(ServerPlayer player, int page) {
		boolean rp = rp(player);
		List<AchievementService.AchievementDef> all = achievements.listAll();
		Set<String> unlocked = achievements.getUnlockedKeys(player.getUUID());
		int perPage = 28;
		int maxPage = Math.max(0, (all.size() - 1) / perPage);
		int safePage = Math.max(0, Math.min(page, maxPage));
		int start = safePage * perPage;

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "달빛상회 업적 (" + unlocked.size() + "/" + all.size() + ")", rp))
			.withKey("achievements_" + safePage);

		gui.setDisplay(0, UiTheme.iconButton("icon_rank", "내 업적 달성 현황", 0xFACC15, List.of(
			UiTheme.kvLine("달성 업적", unlocked.size() + " / " + all.size() + "개", 0x4ADE80),
			UiTheme.line("전설 업적을 달성하면 전용 화려한 칭호와", 0xCBD5E1),
			UiTheme.line("서버 전체 접속 알림 효과를 획득할 수 있습니다!", 0xF472B6)
		), rp, Items.NETHER_STAR));

		for (int i = 0; i < perPage && start + i < all.size(); i++) {
			AchievementService.AchievementDef def = all.get(start + i);
			boolean done = unlocked.contains(def.key());
			int slot = (1 + i / 7) * 9 + (1 + i % 7);

			List<Component> lore = new ArrayList<>();
			lore.add(UiTheme.line(def.description(), 0xCBD5E1));
			lore.add(UiTheme.kvLine("상태", done ? "★ 달성 완료!" : "미달성", done ? 0x4ADE80 : 0x64748B));
			if (!done) {
				String prog = achievements.getProgressLabel(player.getUUID(), def.key());
				if (!prog.isEmpty()) {
					lore.add(UiTheme.line(prog, 0x38BDF8));
				}
			}
			if (def.rewardMoney() > 0) {
				lore.add(UiTheme.kvLine("보상 금액", EconomyService.formatMoney(def.rewardMoney()), 0xFACC15));
			}
			if (def.rewardTitleKey() != null && !def.rewardTitleKey().isBlank()) {
				String tLabel = titles.getTitleDef(def.rewardTitleKey()).map(t -> "[" + t.displayText() + "]").orElse(def.rewardTitleKey());
				lore.add(UiTheme.kvLine("보상 칭호", tLabel, 0xF472B6));
			}

			Item iconItem = done ? ItemCodecHelper.resolveItem(def.iconItem()) : Items.COAL;
			ItemStack card;
			if (rp && def.builtin()) {
				card = UiTheme.iconButton("ach_" + def.key(), (done ? "★ " : "○ ") + def.title(),
					done ? 0xFACC15 : 0x94A3B8, lore, true, iconItem);
			} else {
				card = UiTheme.itemCard(
					new ItemStack(iconItem),
					(done ? "★ " : "○ ") + def.title(),
					done ? 0xFACC15 : 0x94A3B8,
					lore
				);
			}
			gui.setDisplay(slot, card);
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		if (safePage > 0) {
			gui.setButton(48, UiTheme.iconButton("icon_prev", "이전 페이지", 0xFACC15, List.of(), rp, Items.SPECTRAL_ARROW),
				(p, b, i) -> openAchievements(p, safePage - 1));
		}
		if (safePage < maxPage) {
			gui.setButton(50, UiTheme.iconButton("icon_next", "다음 페이지", 0xFACC15, List.of(), rp, Items.SPECTRAL_ARROW),
				(p, b, i) -> openAchievements(p, safePage + 1));
		}
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.openOrRefresh(player);
	}

	public void openAdminPlayerTitles(ServerPlayer admin, ServerPlayer target) {
		if (!ServerHudManager.isAdmin(admin) || target == null) return;
		boolean rp = rp(admin);
		String tName = target.getName().getString();
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "칭호 관리 · " + tName, rp));

		List<TitleService.TitleDef> all = titles.listAllTitles();
		var ownedSet = titles.getOwnedTitles(target.getUUID()).stream().map(o -> o.def().key()).collect(java.util.stream.Collectors.toSet());
		String equippedKey = titles.getEquippedTitle(target.getUUID()).map(TitleService.TitleDef::key).orElse(null);

		for (int i = 0; i < Math.min(28, all.size()); i++) {
			TitleService.TitleDef def = all.get(i);
			int slot = (1 + i / 7) * 9 + (1 + i % 7);
			boolean owned = ownedSet.contains(def.key());
			boolean eq = def.key().equals(equippedKey);
			gui.setButton(slot, UiTheme.iconButton(eq ? "icon_rank" : (owned ? "icon_accept" : "icon_mail"),
				"[" + def.displayText() + "]", def.rgb(), List.of(
					UiTheme.kvLine("ID", def.key(), 0x94A3B8),
					UiTheme.kvLine("보유 상태", eq ? "★ 장착 중" : (owned ? "보유 중" : "미보유"), eq ? 0xFACC15 : (owned ? 0x4ADE80 : 0x64748B)),
					UiTheme.line("▸ 좌클릭: 지급 및 즉시 장착", 0x4ADE80),
					UiTheme.line("▸ 우클릭: 회수", 0xF87171)
				), rp, Items.NAME_TAG), (p, b, in) -> {
				if (b == 1) {
					var res = titles.revokeTitle(target.getUUID(), def.key());
					p.sendSystemMessage(Component.literal((res.success() ? "✦ " : "✖ ") + res.message()).withStyle(ChatFormatting.YELLOW));
				} else {
					var res = titles.grantTitle(target.getUUID(), def.key(), true);
					p.sendSystemMessage(Component.literal((res.success() ? "✔ " : "✖ ") + res.message()).withStyle(ChatFormatting.GREEN));
					target.sendSystemMessage(Component.literal("★ 관리자로부터 칭호 [" + def.displayText() + "]을(를) 받았습니다!").withStyle(ChatFormatting.GOLD));
				}
				hud.syncRoleTeam(target);
				openAdminPlayerTitles(p, target);
			});
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("유저 관리로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openAdminPlayerDetail(p, target));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.open(admin);
	}

	public void openMyTitles(ServerPlayer player) {
		boolean rp = rp(player);
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "내 보유 칭호", rp))
			.withKey("my_titles");
		List<TitleService.OwnedTitle> owned = titles.getOwnedTitles(player.getUUID());

		gui.setButton(4, UiTheme.iconButton("icon_decline", "칭호 장착 해제", 0xF87171, List.of(
			UiTheme.line("현재 장착한 커스텀 칭호를 해제합니다.", 0xCBD5E1)
		), rp, Items.BARRIER), (p, b, i) -> {
			titles.unequipTitle(p.getUUID());
			hud.syncRoleTeam(p);
			p.sendSystemMessage(Component.literal("✦ 칭호 장착을 해제했습니다.").withStyle(ChatFormatting.YELLOW));
			openMyTitles(p);
		});

		for (int i = 0; i < Math.min(28, owned.size()); i++) {
			TitleService.OwnedTitle ot = owned.get(i);
			int slot = (1 + i / 7) * 9 + (1 + i % 7);
			gui.setButton(slot, UiTheme.iconButton(ot.equipped() ? "icon_rank" : "icon_accept",
				"[" + ot.def().displayText() + "]", ot.def().rgb(), List.of(
					UiTheme.kvLine("상태", ot.equipped() ? "★ 장착 중" : "보유 중", ot.equipped() ? 0xFACC15 : 0x4ADE80),
					UiTheme.line("▸ 클릭하여 장착", 0x5EEAD4)
				), rp, Items.NAME_TAG), (p, b, in) -> {
				var res = titles.equipTitle(p.getUUID(), ot.def().key());
				hud.syncRoleTeam(p);
				p.sendSystemMessage(Component.literal((res.success() ? "★ " : "✖ ") + res.message()).withStyle(ChatFormatting.GOLD));
				openMyTitles(p);
			});
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.openOrRefresh(player);
	}

	public void printAuditLogs(ServerPlayer admin, int limit) {
		var logs = economy.getRecentAuditLogs(limit);
		admin.sendSystemMessage(Component.literal("══════ 달빛상회 최근 거래 감사 로그 (" + logs.size() + "건) ══════").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
		for (var e : logs) {
			String sign = e.amount() >= 0 ? "+" : "";
			admin.sendSystemMessage(Component.literal(
				String.format("#%d [%s] %s%,d | %s", e.id(), e.txType(), sign, e.amount(), e.detail() == null ? "" : e.detail())
			).withStyle(ChatFormatting.GRAY));
		}
	}

	// =========================================================================
	// 12. 길드 금고 버프 (Guild Vault Buffs)
	// =========================================================================
	public void openGuildBuffs(ServerPlayer player) {
		boolean rp = rp(player);
		Optional<GuildService.GuildInfo> optGuild = guilds.getGuildByPlayer(player.getUUID());
		Optional<GuildService.GuildMember> me = guilds.getMember(player.getUUID());
		if (optGuild.isEmpty() || me.isEmpty()) {
			player.sendSystemMessage(Component.literal("✖ 길드에 소속되어 있어야 길드 버프를 이용할 수 있습니다.").withStyle(ChatFormatting.RED));
			return;
		}
		GuildService.GuildInfo g = optGuild.get();
		boolean canActivate = me.get().role() == GuildService.GuildRole.LEADER || me.get().role() == GuildService.GuildRole.KNIGHT;
		List<GuildService.ActiveBuff> activeBuffs = guilds.getActiveBuffs(g.id());
		long cdMs = guilds.getBuffCooldownRemainingMs(g.id());

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_GUILD, "길드 금고 버프 · " + g.name(), rp));

		gui.setDisplay(0, UiTheme.iconButton("icon_vault", "길드 금고 잔액", 0xFACC15, List.of(
			UiTheme.kvLine("보유 금고", EconomyService.formatMoney(g.vaultBalance()), 0x4ADE80),
			UiTheme.kvLine("내 역할", me.get().role().label, 0xFDE68A)
		), rp, Items.ENDER_CHEST));

		String cdText = cdMs > 0
			? String.format("%d분 %02d초 남음", (cdMs / 1000) / 60, (cdMs / 1000) % 60)
			: "발동 가능!";
		gui.setDisplay(4, UiTheme.iconButton("icon_rank", "길드 버프 안내", 0xC084FC, List.of(
			UiTheme.line("길드장 또는 길드기사가 금고로 전 길드원 버프를 발동합니다.", 0xCBD5E1),
			UiTheme.kvLine("지속 시간", "30분 (재접속 시 자동 재적용)", 0x5EEAD4),
			UiTheme.kvLine("버프 쿨타임", cdText, cdMs > 0 ? 0xF87171 : 0x4ADE80)
		), rp, Items.BEACON));

		GuildService.GuildBuffType[] types = GuildService.GuildBuffType.values();
		int[] buffSlots = {20, 22, 24};
		for (int i = 0; i < types.length; i++) {
			GuildService.GuildBuffType type = types[i];
			Optional<GuildService.ActiveBuff> active = activeBuffs.stream().filter(b -> b.type() == type).findFirst();
			List<Component> lore = new ArrayList<>();
			lore.add(UiTheme.line(type.description, 0xCBD5E1));
			lore.add(UiTheme.kvLine("비용 (길드 금고)", EconomyService.formatMoney(type.cost), 0xFACC15));
			if (active.isPresent()) {
				long remSec = active.get().remainingMs() / 1000;
				lore.add(UiTheme.kvLine("현재 상태", String.format("★ 활성 중 (%d분 %02d초 남음)", remSec / 60, remSec % 60), 0x4ADE80));
				lore.add(UiTheme.kvLine("발동자", active.get().activatedBy(), 0x94A3B8));
			} else {
				lore.add(UiTheme.kvLine("현재 상태", "비활성", 0x64748B));
			}
			lore.add(UiTheme.line(canActivate ? "▸ 클릭하여 30분 버프 발동" : "✖ 길드장 / 길드기사만 발동 가능",
				canActivate ? 0x4ADE80 : 0xF87171));

			gui.setButton(buffSlots[i], UiTheme.itemCard(
				new ItemStack(type.displayItem),
				(active.isPresent() ? "★ " : "") + type.label,
				active.isPresent() ? 0x4ADE80 : 0xFACC15,
				lore
			), (p, b, in) -> {
				var res = guilds.activateBuff(p.getUUID(), p.getName().getString(), type);
				if (!res.success()) {
					p.sendSystemMessage(Component.literal("✖ " + res.message()).withStyle(ChatFormatting.RED));
				} else {
					guilds.applyBuffToOnlineMembers(p.level().getServer(), res.guildId(), type, res.expiresAt(), p.getName().getString());
				}
				openGuildBuffs(p);
			});
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("길드 화면으로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openGuild(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.open(player);
	}

	// =========================================================================
	// 13. 루나의 일일 출석 & 일일 퀘스트 (Daily Hub)
	// =========================================================================
	public void openDailyHub(ServerPlayer player) {
		boolean rp = rp(player);
		QuestService.CheckInStatus ci = quests.getCheckInStatus(player.getUUID());
		List<QuestService.DailyQuest> dailyQuests = quests.getTodayQuests(player.getUUID());
		boolean allBonusClaimed = quests.isAllBonusClaimed(player.getUUID());
		boolean allDone = dailyQuests.size() >= 3 && dailyQuests.stream().allMatch(QuestService.DailyQuest::isCompleted);

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "루나의 출석 & 일일 퀘스트", rp))
			.withKey("daily_hub");

		// Row 0: Header info
		gui.setDisplay(0, UiTheme.iconButton("icon_wallet", "오늘의 출석 현황", 0xF472B6, List.of(
			UiTheme.kvLine("연속 출석", ci.streak() + "일차", 0xFACC15),
			UiTheme.kvLine("누적 출석", ci.totalDays() + "일", 0x5EEAD4),
			UiTheme.line("매일 00:00 (KST) 초기화", 0x94A3B8)
		), rp, Items.CLOCK));

		gui.setButton(4, UiTheme.iconButton(ci.checkedInToday() ? "icon_accept" : "icon_rank",
			ci.checkedInToday() ? "✔ 오늘 출석 완료!" : "★ 오늘 출석 체크하기!",
			ci.checkedInToday() ? 0x4ADE80 : 0xFACC15, List.of(
				UiTheme.kvLine("오늘 보상 (" + ci.nextDayIndex() + "일차)", EconomyService.formatMoney(ci.nextReward()), 0x4ADE80),
				UiTheme.line("7일차 보너스: 무료 뽑기 티켓 1장 + [루나의 단골] 칭호!", 0xF472B6),
				UiTheme.line(ci.checkedInToday() ? "내일 다시 방문해 주세요!" : "▸ 클릭하여 출석 보상 받기", ci.checkedInToday() ? 0x94A3B8 : 0x4ADE80)
			), rp, ci.checkedInToday() ? Items.EMERALD : Items.NETHER_STAR), (p, b, i) -> {
			var res = quests.checkIn(p.getUUID(), p.getName().getString());
			p.sendSystemMessage(Component.literal((res.success() ? "★ [출석] " : "✖ ") + res.message())
				.withStyle(res.success() ? ChatFormatting.GOLD : ChatFormatting.RED));
			if (res.success()) {
				UiTheme.playPrivateSound(p, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.3f);
				p.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, p.getX(), p.getY() + 1.0, p.getZ(), 24, 0.5, 0.7, 0.5, 0.15);
				sidebar.refreshNow(p);
			}
			openDailyHub(p);
		});

		gui.setButton(8, UiTheme.iconButton("icon_auction", "달빛 뽑기 바로가기", 0xC084FC, List.of(
			UiTheme.line("7일 출석 티켓이나 달빛으로 뽑기에 도전하세요!", 0xCBD5E1),
			UiTheme.line("▸ 클릭하여 /뽑기 열기", 0xFACC15)
		), rp, Items.AMETHYST_SHARD), (p, b, i) -> openGacha(p));

		// Row 1 (slots 10..16): 7-Day Streak Track
		for (int day = 1; day <= 7; day++) {
			int slot = 9 + day; // 10..16
			boolean claimed = ci.checkedInToday() ? (day <= ci.streak()) : (day < ci.nextDayIndex());
			boolean isToday = !ci.checkedInToday() && (day == ci.nextDayIndex());
			List<Component> lore = new ArrayList<>();
			lore.add(UiTheme.kvLine("보상", EconomyService.formatMoney(QuestService.STREAK_REWARDS[day - 1]), 0x4ADE80));
			if (day == 7) {
				lore.add(UiTheme.line("+ 무료 뽑기 티켓 1장", 0xC084FC));
				lore.add(UiTheme.line("+ 칭호 [루나의 단골]", 0xF472B6));
			}
			lore.add(UiTheme.line(claimed ? "✔ 수령 완료" : (isToday ? "★ 오늘 수령 가능!" : "잠김"),
				claimed ? 0x4ADE80 : (isToday ? 0xFACC15 : 0x64748B)));

			ItemStack icon = UiTheme.itemCard(
				new ItemStack(claimed ? Items.EMERALD : (isToday ? Items.GOLD_INGOT : (day == 7 ? Items.NETHER_STAR : Items.PAPER))),
				day + "일차 출석",
				claimed ? 0x4ADE80 : (isToday ? 0xFACC15 : 0xCBD5E1),
				lore
			);
			if (isToday) {
				gui.setButton(slot, icon, (p, b, in) -> {
					var res = quests.checkIn(p.getUUID(), p.getName().getString());
					p.sendSystemMessage(Component.literal((res.success() ? "★ [출석] " : "✖ ") + res.message())
						.withStyle(res.success() ? ChatFormatting.GOLD : ChatFormatting.RED));
					if (res.success()) {
						UiTheme.playPrivateSound(p, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.3f);
						p.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, p.getX(), p.getY() + 1.0, p.getZ(), 24, 0.5, 0.7, 0.5, 0.15);
						sidebar.refreshNow(p);
					}
					openDailyHub(p);
				});
			} else {
				gui.setDisplay(slot, icon);
			}
		}

		// Row 3 (slots 28, 30, 32): 3 Daily Quests + Slot 34: All-Complete Bonus
		int[] qSlots = {28, 30, 32};
		for (int i = 0; i < Math.min(3, dailyQuests.size()); i++) {
			QuestService.DailyQuest q = dailyQuests.get(i);
			boolean done = q.isCompleted();
			List<Component> lore = new ArrayList<>();
			lore.add(UiTheme.line(q.type().description, 0xCBD5E1));
			lore.add(UiTheme.kvLine("진행도", q.progress() + " / " + q.target(), done ? 0x4ADE80 : 0x5EEAD4));
			lore.add(UiTheme.kvLine("보상", EconomyService.formatMoney(q.rewardMoney()), 0xFACC15));
			lore.add(UiTheme.line(q.claimed() ? "✔ 보상 수령 완료" : (done ? "▸ 클릭하여 보상 수령!" : "진행 중..."),
				q.claimed() ? 0x64748B : (done ? 0x4ADE80 : 0x94A3B8)));

			ItemStack card = UiTheme.itemCard(
				new ItemStack(q.claimed() ? Items.COAL : (done ? Items.EMERALD : Items.WRITABLE_BOOK)),
				"퀘스트 #" + (i + 1) + " · " + q.type().title,
				q.claimed() ? 0x94A3B8 : (done ? 0x4ADE80 : 0xFACC15),
				lore
			);
			gui.setButton(qSlots[i], card, (p, b, in) -> {
				var res = quests.claimQuest(p.getUUID(), p.getName().getString(), q.slot());
				p.sendSystemMessage(Component.literal((res.success() ? "✔ [퀘스트] " : "✖ ") + res.message())
					.withStyle(res.success() ? ChatFormatting.GREEN : ChatFormatting.RED));
				if (res.success()) {
					UiTheme.playPrivateSound(p, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.4f);
					p.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX(), p.getY() + 1.0, p.getZ(), 16, 0.4, 0.5, 0.4, 0.05);
					sidebar.refreshNow(p);
				}
				openDailyHub(p);
			});
		}

		// Slot 34: All-3-Complete Bonus
		List<Component> bonusLore = List.of(
			UiTheme.line("오늘의 일일 퀘스트 3개를 모두 완료하면 지급!", 0xCBD5E1),
			UiTheme.kvLine("올클리어 보너스", EconomyService.formatMoney(QuestService.ALL_COMPLETE_BONUS), 0xFACC15),
			UiTheme.line(allBonusClaimed ? "✔ 오늘 보너스 수령 완료" : (allDone ? "▸ 클릭하여 보너스 수령!" : "3개 모두 완료 필요"),
				allBonusClaimed ? 0x64748B : (allDone ? 0x4ADE80 : 0x94A3B8))
		);
		gui.setButton(34, UiTheme.itemCard(
			new ItemStack(allBonusClaimed ? Items.COAL : (allDone ? Items.CHEST : Items.ENDER_CHEST)),
			"★ 일일 올클리어 보너스",
			allBonusClaimed ? 0x94A3B8 : (allDone ? 0x4ADE80 : 0xF472B6),
			bonusLore
		), (p, b, in) -> {
			var res = quests.claimAllBonus(p.getUUID(), p.getName().getString());
			p.sendSystemMessage(Component.literal((res.success() ? "★ [올클리어] " : "✖ ") + res.message())
				.withStyle(res.success() ? ChatFormatting.GOLD : ChatFormatting.RED));
			if (res.success()) {
				UiTheme.playPrivateSound(p, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.1f);
				p.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, p.getX(), p.getY() + 1.0, p.getZ(), 28, 0.6, 0.7, 0.6, 0.15);
				sidebar.refreshNow(p);
			}
			openDailyHub(p);
		});

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.openOrRefresh(player);
	}

	public void celebrateQuestComplete(ServerPlayer player, List<QuestService.DailyQuest> completed) {
		if (completed == null || completed.isEmpty()) return;
		for (QuestService.DailyQuest q : completed) {
			player.sendSystemMessage(Component.literal("★ [일일 퀘스트 완료!] [" + q.type().title + "] — /퀘스트 에서 보상 "
				+ EconomyService.formatMoney(q.rewardMoney()) + "을(를) 수령하세요!")
				.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
			permLevels.addXp(player, 40, "quest");
		}
		UiTheme.playPrivateSound(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.4f);
		player.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, player.getX(), player.getY() + 1.1, player.getZ(), 20, 0.5, 0.5, 0.5, 0.08);
		sidebar.refreshNow(player);
	}

	// =========================================================================
	// 14. 달빛 뽑기 (Moonlight Gacha — 1:1 aligned with gui_gacha)
	// =========================================================================
	public void openGacha(ServerPlayer player) {
		boolean rp = rp(player);
		long balance = economy.getBalance(player.getUUID());
		GachaService.GachaStats st = gacha.getStats(player.getUUID());
		int mailCount = auction.getUnclaimedMail(player.getUUID()).size();
		List<GachaService.HistoryEntry> hist = gacha.getRecentHistory(player.getUUID(), 7);

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_GACHA, "달빛 뽑기 · 천장 " + st.pityCount() + "/" + GachaService.PITY_HARD, rp))
			.withKey("gacha");

		// Row 1 (slots 12, 13, 14): 확률표 / 픽업 배너 & 최근 기록 / 천장 현황 & 잔액
		gui.setDisplay(12, UiTheme.iconButton("icon_settings", "확률표 & 보상 안내", 0xF472B6, List.of(
			UiTheme.line("■ 일반 (55%): 500달빛, 철x16, 금x8, 경험치병x8, 황금사과x2", 0xCBD5E1),
			UiTheme.line("■ 희귀 (30%): 2,000달빛, 다이아x4, 에메랄드x16, 엔더진주x8", 0x60A5FA),
			UiTheme.line("■ 영웅 (12%): 5,000달빛, 다이아x12, 토템, 셜커x2, [별빛수집가]", 0xC084FC),
			UiTheme.line("■ 전설 SSR (3%): 15,000달빛, 네더라이트x2, 네더의별, [달빛의 축복]", 0xFACC15)
		), rp, Items.BOOK));

		List<Component> bannerLore = new ArrayList<>();
		bannerLore.add(UiTheme.line("한정 칭호: [별빛수집가] (영웅) · [달빛의 축복] (SSR)", 0xC084FC));
		bannerLore.add(UiTheme.line("40회 뽑기마다 전설 SSR 100% 확정 지급!", 0xFDE68A));
		if (!hist.isEmpty()) {
			bannerLore.add(UiTheme.line("── 최근 뽑기 기록 ──", 0x94A3B8));
			for (GachaService.HistoryEntry h : hist) {
				bannerLore.add(UiTheme.line("• [" + h.rarity().label + "] " + h.rewardLabel(), h.rarity().colorRgb));
			}
		}
		gui.setDisplay(13, UiTheme.iconButton("icon_rank", "달빛 소원 픽업 배너", 0xFACC15, bannerLore, rp, Items.NETHER_STAR));

		gui.setDisplay(14, UiTheme.iconButton("icon_wallet", "천장 현황: " + st.pityCount() + " / " + GachaService.PITY_HARD, 0x67E8F9, List.of(
			UiTheme.kvLine("보유 잔액", EconomyService.formatMoney(balance), 0x4ADE80),
			UiTheme.kvLine("보유 무료 티켓", st.freeTickets() + "장", st.freeTickets() > 0 ? 0xFACC15 : 0x94A3B8),
			UiTheme.kvLine("누적 뽑기", st.totalPulls() + "회", 0x5EEAD4),
			UiTheme.kvLine("SSR 확정까지", Math.max(1, GachaService.PITY_HARD - st.pityCount()) + "회 남음", 0xF472B6)
		), rp, Items.GOLD_INGOT));

		// Row 3 (slots 29, 31, 33): 1회 뽑기 / ★ 무료 티켓 / 5회 연속 (aligned above Row 4 baked pills)
		boolean hasTicket = st.freeTickets() > 0;
		gui.setButton(29, UiTheme.itemCard(
			new ItemStack(Items.AMETHYST_SHARD),
			"✦ 1회 뽑기 (" + EconomyService.formatMoney(GachaService.SINGLE_COST) + ")",
			0x67E8F9, List.of(
				UiTheme.kvLine("비용", EconomyService.formatMoney(GachaService.SINGLE_COST), 0xFACC15),
				UiTheme.line("▸ 클릭하여 달빛으로 1회 뽑기", 0x4ADE80)
			)), (p, b, i) -> executeGachaPull(p, 1, false, true));

		gui.setButton(31, UiTheme.iconButton(
			"icon_mail",
			hasTicket ? "★ 무료 티켓 1회 뽑기 (" + st.freeTickets() + "장 보유)" : "★ 무료 티켓 뽑기 (0장 보유)",
			hasTicket ? 0xFACC15 : 0x94A3B8, List.of(
				UiTheme.kvLine("보유 티켓", st.freeTickets() + "장", hasTicket ? 0x4ADE80 : 0xF87171),
				UiTheme.line(hasTicket ? "▸ 클릭하여 무료 티켓 1장 사용!" : "7일 연속 출석(/출석)으로 무료 티켓을 획득하세요!", hasTicket ? 0x4ADE80 : 0xCBD5E1)
			), rp, Items.PAPER), (p, b, i) -> {
			if (gacha.getStats(p.getUUID()).freeTickets() <= 0) {
				p.sendSystemMessage(Component.literal("✖ 보유한 무료 뽑기 티켓이 없습니다. 7일 연속 출석(/출석)으로 획득할 수 있습니다!")
					.withStyle(ChatFormatting.YELLOW));
				return;
			}
			executeGachaPull(p, 1, true, true);
		});

		gui.setButton(33, UiTheme.itemCard(
			new ItemStack(Items.NETHER_STAR),
			"★ 5회 연속 뽑기 (" + EconomyService.formatMoney(GachaService.MULTI_COST) + ")",
			0xC084FC, List.of(
				UiTheme.kvLine("할인가", EconomyService.formatMoney(GachaService.MULTI_COST) + " (500달빛 절약!)", 0x4ADE80),
				UiTheme.line("▸ 클릭하여 5회 연속 뽑기", 0xFACC15)
			)), (p, b, i) -> executeGachaPull(p, 5, false, true));

		// Row 5 Footer: Wide Menu (45..46), Safe Mailbox (49), Wide Close (52..53)
		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setButton(49, UiTheme.iconButton("icon_mail", "안전 우편함 (" + mailCount + ")", mailCount > 0 ? 0x4ADE80 : 0xCBD5E1, List.of(
			UiTheme.line("인벤토리가 가득 찬 경우 보상이 우편함에 안전 보관됩니다.", 0xCBD5E1),
			UiTheme.line("▸ 클릭하여 우편함 열기", 0xFACC15)
		), rp, Items.CHEST_MINECART), (p, b, i) -> openMarket(p, MarketTab.MAIL, 0));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.openOrRefresh(player);
	}

	public void executeGachaPull(ServerPlayer player, int count, boolean reopenGui) {
		executeGachaPull(player, count, true, reopenGui);
	}

	public void executeGachaPull(ServerPlayer player, int count, boolean preferTicket, boolean reopenGui) {
		var outcome = gacha.pull(player.getUUID(), player.getName().getString(), count, preferTicket);
		if (!outcome.success()) {
			player.sendSystemMessage(Component.literal("✖ " + outcome.message()).withStyle(ChatFormatting.RED));
			if (reopenGui) openGacha(player);
			return;
		}

		boolean hitSsr = false;
		boolean hitEpic = false;
		int leftInMail = 0;
		for (GachaService.PullEntry e : outcome.entries()) {
			if (e.rarity() == GachaService.Rarity.SSR) hitSsr = true;
			if (e.rarity() == GachaService.Rarity.EPIC) hitEpic = true;

			// Deliver item reward from mail_box directly to inventory if free slot exists (zero dupe/loss!)
			if (e.mailId() > 0) {
				if (player.getInventory().getFreeSlot() != -1) {
					AuctionService.MailItem claimed = auction.claimMail(e.mailId(), player.getUUID());
					if (claimed != null) {
						ItemStack stack = ItemCodecHelper.decode(claimed.itemSnbt(), claimed.itemId(), claimed.itemCount(), player.level().registryAccess());
						if (!player.getInventory().add(stack) && !stack.isEmpty()) {
							String remSnbt = ItemCodecHelper.encode(stack, player.level().registryAccess());
							auction.depositToMail(player.getUUID(), claimed.itemId(), claimed.itemName(), stack.getCount(), remSnbt, claimed.reason());
							leftInMail++;
						}
					}
				} else {
					leftInMail++;
				}
			}

			String pityTag = e.pityTriggered() ? " (천장 확정!)" : "";
			player.sendSystemMessage(Component.literal("✦ [달빛 뽑기] ")
				.withStyle(Style.EMPTY.withColor(0xF472B6).withBold(true))
				.append(Component.literal("[" + e.rarity().label + "] ").withStyle(Style.EMPTY.withColor(e.rarity().colorRgb).withBold(true)))
				.append(Component.literal(e.label() + pityTag).withStyle(Style.EMPTY.withColor(0xF8FAFC))));

			if (e.rarity() == GachaService.Rarity.SSR && player.level().getServer() != null) {
				player.level().getServer().getPlayerList().broadcastSystemMessage(
					Component.literal("★ [달빛 뽑기 SSR!] " + player.getName().getString() + "님이 전설 보상 [" + e.label() + "]을(를) 획득했습니다!")
						.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
					false
				);
			}
		}

		if (leftInMail > 0) {
			player.sendSystemMessage(Component.literal("✦ 인벤토리가 가득 차 " + leftInMail + "건의 보상이 안전 우편함(/우편함)에 보관되었습니다.")
				.withStyle(ChatFormatting.YELLOW));
		}

		// Visual/Audio Juice
		if (hitSsr) {
			UiTheme.playPrivateSound(player, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
			player.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1.0, player.getZ(), 40, 0.7, 0.8, 0.7, 0.25);
		} else if (hitEpic) {
			UiTheme.playPrivateSound(player, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.3f);
			player.level().sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1.0, player.getZ(), 24, 0.5, 0.7, 0.5, 0.12);
		} else {
			UiTheme.playPrivateSound(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
		}

		achievements.checkWealth10M(player);
		sidebar.refreshNow(player);
		if (reopenGui) openGacha(player);
	}

	// =========================================================================
	// 15. 현상금 게시판 (Bounty Board)
	// =========================================================================
	public void openBountyBoard(ServerPlayer player) {
		boolean rp = rp(player);
		List<BountyService.BountyEntry> top = bounties.getTopBounties(28);
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.GUI_SHOP, "현상금 수배 게시판", rp));

		gui.setDisplay(0, UiTheme.iconButton("icon_summon", "현상금 시스템 안내", 0xFB7185, List.of(
			UiTheme.line("수배 대상을 PvP로 처치하면 현상금을 전액 획득합니다!", 0xCBD5E1),
			UiTheme.line("• 최소 현상금: " + EconomyService.formatMoney(BountyService.MIN_BOUNTY) + " (수수료 5% 별도)", 0xFACC15),
			UiTheme.line("• 팀원 / 같은 길드원 / 친구 처치는 수령 불가", 0x94A3B8)
		), rp, Items.DIAMOND_SWORD));

		gui.setDisplay(4, UiTheme.iconButton("icon_rank", "등록된 수배자: " + top.size() + "명", 0xFACC15, List.of(
			UiTheme.line("등록 명령어: /현상금 <플레이어> <금액>", 0x4ADE80)
		), rp, Items.PAPER));

		MinecraftServer server = player.level().getServer();
		for (int i = 0; i < Math.min(28, top.size()); i++) {
			BountyService.BountyEntry e = top.get(i);
			int slot = (1 + i / 7) * 9 + (1 + i % 7);
			boolean online = server != null && server.getPlayerList().getPlayer(e.targetUuid()) != null;
			gui.setDisplay(slot, UiTheme.itemCard(
				new ItemStack(online ? Items.PLAYER_HEAD : Items.SKELETON_SKULL),
				"#" + (i + 1) + " " + e.targetName(),
				online ? 0xFB7185 : 0x94A3B8, List.of(
					UiTheme.kvLine("누적 현상금", EconomyService.formatMoney(e.totalAmount()), 0xFACC15),
					UiTheme.kvLine("접속 상태", online ? "● 온라인" : "○ 오프라인", online ? 0x4ADE80 : 0x64748B)
				)));
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("통합 메뉴로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openHub(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.open(player);
	}

	// =========================================================================
	// Helpers
	// =========================================================================
	public void teleportBack(ServerPlayer player) {
		if (combat.isInCombat(player.getUUID())) {
			player.sendSystemMessage(Component.literal("✖ 전투 중에는 사망지 복귀를 사용할 수 없습니다!").withStyle(ChatFormatting.RED));
			return;
		}
		if (yatpaLoaded) {
			runCommandAsPlayer(player, "back");
			return;
		}
		Optional<HomeTpaService.SavedLocation> last = teleport.getLastDeath(player.getUUID());
		if (last.isEmpty()) {
			player.sendSystemMessage(Component.literal("✦ 기록된 최근 사망 위치가 없습니다.").withStyle(ChatFormatting.YELLOW));
			return;
		}
		teleportPlayerTo(player, last.get());
	}

	public void teleportPlayerTo(ServerPlayer player, HomeTpaService.SavedLocation loc) {
		MinecraftServer server = player.level().getServer();
		if (server == null) return;
		Identifier dimId = Identifier.tryParse(loc.dimension());
		ServerLevel targetLevel = null;
		if (dimId != null) {
			for (ServerLevel lvl : server.getAllLevels()) {
				if (lvl.dimension().identifier().equals(dimId)) {
					targetLevel = lvl;
					break;
				}
			}
		}
		if (targetLevel == null) targetLevel = server.getLevel(Level.OVERWORLD);
		if (targetLevel == null) return;
		player.teleportTo(targetLevel, loc.x(), loc.y(), loc.z(), Set.of(), loc.yaw(), loc.pitch(), false);
		player.sendSystemMessage(Component.literal("✦ [" + loc.name() + "] 위치로 이동했습니다!").withStyle(ChatFormatting.GREEN));
	}

	private void runCommandAsPlayer(ServerPlayer player, String cmd) {
		MinecraftServer server = player.level().getServer();
		if (server != null) {
			server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), cmd);
		}
	}

	private static int countPlayerItem(ServerPlayer player, String itemId) {
		int total = 0;
		for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
			ItemStack st = player.getInventory().getItem(i);
			if (!st.isEmpty() && ItemCodecHelper.itemIdOf(st).equals(itemId)) {
				total += st.getCount();
			}
		}
		return total;
	}

	private static void removePlayerItem(ServerPlayer player, String itemId, int amount) {
		int left = amount;
		for (int i = 0; i < player.getInventory().getContainerSize() && left > 0; i++) {
			ItemStack st = player.getInventory().getItem(i);
			if (!st.isEmpty() && ItemCodecHelper.itemIdOf(st).equals(itemId)) {
				int take = Math.min(left, st.getCount());
				st.shrink(take);
				left -= take;
			}
		}
	}
}

package kr.dalmarket.ui;

import kr.dalmarket.economy.AuctionService;
import kr.dalmarket.economy.VaultService;
import kr.dalmarket.economy.TradeSessionManager;
import kr.dalmarket.gameplay.AngelHeartService;
import net.minecraft.world.item.component.ResolvableProfile;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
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
		
		GUILD("길드 TOP", Items.SHIELD, 0x60A5FA),
		FAME("명성", Items.DIAMOND_SWORD, 0xFB7185),
		LEVEL("레벨", Items.EXPERIENCE_BOTTLE, 0xFACC15),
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
	private VaultService vaults;
	private TradeSessionManager trades;
	private LunaExtras extras;
	private final Map<UUID,String> shopSearch = new ConcurrentHashMap<>();
	private final Map<UUID,String> listingSearch = new ConcurrentHashMap<>();
	private final Map<UUID,AuctionService.Sort> listingSort = new ConcurrentHashMap<>();
	public void connectFeatures(VaultService v,TradeSessionManager t,LunaExtras e){vaults=v;trades=t;extras=e;}
	private InteractiveGui panel(ServerPlayer player,String glyph,String title){
		boolean themed=rp(player);
		return new InteractiveGui(6,UiTheme.containerTitle(glyph,title,themed)).themedCards(themed);
	}
	private ItemStack named(Item item,String label,int color,List<Component> lore){return UiTheme.itemCard(new ItemStack(item),label,color,lore);}
	private ItemStack head(UUID uuid,String label,int color,List<Component> lore){
		ItemStack head=new ItemStack(Items.PLAYER_HEAD);
		head.set(DataComponents.PROFILE,ResolvableProfile.createUnresolved(uuid));
		return UiTheme.itemCard(head,label,color,lore);
	}
	private void card(InteractiveGui gui,int r0,int c0,int r1,int c1,Item item,String label,Consumer<ServerPlayer> action){
		mainCard(gui,r0,c0,r1,c1,item,label,gui.themedCards(),action);


	}
	private void btn(InteractiveGui gui,int slot,Item item,String label,Consumer<ServerPlayer> action){
		gui.setButton(slot,named(item,label,0xA9C9FF,List.of()),(p,b,i)->action.accept(p));
	}
	private void back(InteractiveGui gui,Consumer<ServerPlayer> action){btn(gui,45,Items.ARROW,"뒤로 가기",action);}
	private void msg(ServerPlayer p,String s,boolean ok){p.sendSystemMessage(Component.literal(s).withStyle(ok?ChatFormatting.GREEN:ChatFormatting.RED));}
	private void inputNumber(ServerPlayer p,String title,long min,long max,java.util.function.BiConsumer<ServerPlayer,Long> action,Consumer<ServerPlayer> cancel){
		TextPrompt.open(p,title,"",(sp,value)->{
			try {long n=Long.parseLong(value.replace(",","").strip()); if(n<min||n>max)throw new NumberFormatException(); action.accept(sp,n);}
			catch (NumberFormatException e){msg(sp,"유효한 금액/수량을 입력하세요.",false);cancel.accept(sp);}
		});
	}
	private void choosePlayer(ServerPlayer p,String title, BiConsumer<ServerPlayer,ServerPlayer> action,Consumer<ServerPlayer> backTo){
		InteractiveGui gui=panel(p,UiTheme.PANEL_LIST,title); int slot=0;
		for(ServerPlayer target:p.level().getServer().getPlayerList().getPlayers()){
			if(target.getUUID().equals(p.getUUID())||slot>=45)continue;
			gui.setButton(slot++,head(target.getUUID(),target.getName().getString(),0xA9C9FF,List.of()),(sp,b,i)->action.accept(sp,target));
		}
		if(slot==0)gui.setDisplay(22,named(Items.PAPER,"선택할 유저가 없습니다",0xCBD5E1,List.of()));
		back(gui,backTo);gui.open(p);
	}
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
		boolean rp=rp(player);
		InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_HUB,"루나 야생",rp)).withKey("luna_main");
		mainCard(gui,0,0,1,4,Items.GOLDEN_HELMET,"랭킹",rp,this::openRankMenu);
		mainCard(gui,2,0,3,4,Items.EMERALD,"상점",rp,this::openShopMenu);
		mainCard(gui,0,5,2,8,Items.SHIELD,"길드",rp,this::openGuildMenu);
		mainCard(gui,3,5,4,8,Items.COMPASS,"마이홈",rp,this::openMyHome);
		PlayerSettingsService.ChatChannel[] channels={PlayerSettingsService.ChatChannel.GUILD,PlayerSettingsService.ChatChannel.ALL,PlayerSettingsService.ChatChannel.TEAM};
		int[] start={0,2,3},end={1,2,4};
		for(int j=0;j<3;j++){
			var ch=channels[j]; boolean active=settings.get(player.getUUID()).chatChannel()==ch;
			final String label=ch.label+(active?" ✓":"");
			mainCard(gui,4,start[j],4,end[j],Items.PAPER,label,rp,p->{settings.setChatChannel(p.getUUID(),ch);msg(p,"채팅: "+ch.label,true);openHub(p);});
		}
		mainCard(gui,5,0,5,2,Items.CHEST_MINECART,"우편",rp,this::openMailMenu);
		mainCard(gui,5,3,5,5,Items.CLOCK,"출석",rp,this::openCheckIn);
		mainCard(gui,5,6,5,8,Items.COMPARATOR,"설정",rp,this::openSettings);
		gui.openOrRefresh(player);
	}
 
	private void mainCard(InteractiveGui gui,int r0,int c0,int r1,int c1,Item item,String title,boolean rp,Consumer<ServerPlayer> action){
		if(rp)gui.setWideButton(r0,c0,r1,c1,UiTheme.wideHitbox(title,0xA9C9FF,List.of(),rp,item),(p,b,i)->action.accept(p));
		else {
			gui.setWideButton(r0,c0,r1,c1,ItemStack.EMPTY,(p,b,i)->action.accept(p));
			gui.setDisplay(((r0+r1)/2)*9+(c0+c1)/2,named(item,title,0xA9C9FF,List.of()));
		}
	}
	public void openShopMenu(ServerPlayer p){
		boolean rp=rp(p);InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_LUNA_SHOP,"달빛상회",rp));
		mainCard(gui,1,0,3,2,Items.EMERALD,"일반",rp,q->openShop(q,MarketItem.Category.MINERAL,0));
		mainCard(gui,1,3,3,5,Items.CHEST,"유저",rp,q->openMarket(q,MarketTab.USER_SHOP,0));
		mainCard(gui,1,6,3,8,Items.GOLD_BLOCK,"경매",rp,q->openMarket(q,MarketTab.AUCTION,0));
		mainCard(gui,4,0,4,8,Items.IRON_INGOT,"거래",rp,q->choosePlayer(q,"교환할 플레이어",(a,b)->{a.closeContainer();trades.requestTrade(a,b);},this::openShopMenu));
		mainCard(gui,5,3,5,5,Items.NETHER_STAR,"루나 뽑기",rp,this::openGacha);
		back(gui,this::openHub);gui.open(p);
	}
	public void openRankMenu(ServerPlayer p){
		boolean rp=rp(p);InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_LUNA_RANK,"명예의 전당",rp));
		mainCard(gui,0,0,1,4,Items.SHIELD,"길드",rp,q->openHallOfFame(q,RankTab.GUILD));
		mainCard(gui,0,5,1,8,Items.DIAMOND_SWORD,"명성",rp,q->openHallOfFame(q,RankTab.FAME));
		mainCard(gui,2,0,3,4,Items.EXPERIENCE_BOTTLE,"레벨",rp,q->openHallOfFame(q,RankTab.LEVEL));
		mainCard(gui,2,5,3,8,Items.CLOCK,"출석",rp,q->openHallOfFame(q,RankTab.CHECKIN));
		back(gui,this::openHub);btn(gui,53,Items.BARRIER,"닫기",ServerPlayer::closeContainer);gui.open(p);
	}
	public void openMyHome(ServerPlayer p){
		boolean rp=rp(p);InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_LUNA_HOME,"마이홈",rp));
		var lvl=permLevels.get(p.getUUID());
		gui.setDisplay(4,head(p.getUUID(),p.getName().getString(),0xF6D986,List.of(
			UiTheme.line("Lv."+lvl.level(),0xF6D986),UiTheme.kvLine("명성",String.format("%,d",bounties.getFame(p.getUUID())),0xFCA5A5),
			UiTheme.kvLine("나의 잔액",EconomyService.formatMoney(economy.getBalance(p.getUUID())),0xF6D986))));
		mainCard(gui,1,0,1,2,Items.EXPERIENCE_BOTTLE,"레벨·스킬",rp,this::openMySkills);
		mainCard(gui,1,3,1,5,Items.NETHER_STAR,"업적",rp,q->openAchievements(q,0));
		mainCard(gui,1,6,1,8,Items.NAME_TAG,"칭호",rp,this::openMyTitles);
		mainCard(gui,2,0,2,2,Items.ENDER_CHEST,"개인 창고",rp,q->vaults.openVault(q,1));
		mainCard(gui,2,3,2,5,Items.ENDER_PEARL,"홈·이동",rp,this::openTeleport);
		mainCard(gui,2,6,2,8,Items.PLAYER_HEAD,"친구·팀",rp,this::openSocialMenu);
		mainCard(gui,3,0,3,2,Items.BOOK,"퀘스트",rp,this::openDailyHub);
		mainCard(gui,3,3,3,5,Items.DIAMOND_SWORD,"전투 기록",rp,this::openCombatHistory);
		mainCard(gui,3,6,3,8,Items.GOLD_INGOT,"송금",rp,this::openTransfer);
		back(gui,this::openHub);gui.open(p);
	}
	private void openSocialMenu(ServerPlayer p){
		boolean rp=rp(p);InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_SOCIAL_HUB,"친구·팀",rp));
		mainCard(gui,1,0,3,4,Items.PLAYER_HEAD,"친구",rp,q->openFriends(q,FriendsTab.MY_FRIENDS,0));
		mainCard(gui,1,5,3,8,Items.COMPASS,"팀",rp,this::openTeam);
		back(gui,this::openMyHome);gui.open(p);
	}
	public void openCheckIn(ServerPlayer p){
		var ci=quests.getCheckInStatus(p.getUUID());InteractiveGui gui=panel(p,ci.checkedInToday()?UiTheme.PANEL_CHECKED:UiTheme.PANEL_CHECKIN,"출석 · 연속 "+ci.streak()+"일 / 누적 "+ci.totalDays()+"일");
		int today=ci.nextDayIndex();
		for(int i=0;i<7;i++){
			boolean done=(i+1<today)||(ci.checkedInToday()&&i+1==today);
			gui.setDisplay(10+i,named(done?Items.EMERALD:(i==6?Items.NETHER_STAR:Items.GOLD_INGOT),(i+1)+"일차 · "+EconomyService.formatMoney(QuestService.STREAK_REWARDS[i]),done?0x86EFAC:0xF6D986,i==6?List.of(UiTheme.line(done?"수령 완료":"출석 보상",0xCBD5E1),UiTheme.line("무료 뽑기 티켓 1장 + 루나의 단골 칭호 · 천사의 심장 1%",0xF6D986)):List.of(UiTheme.line(done?"수령 완료":"출석 보상",0xCBD5E1))));
		}
		card(gui,3,2,4,6,ci.checkedInToday()?Items.EMERALD:Items.CLOCK,ci.checkedInToday()?"오늘 출석 완료":"오늘 출석하기",q->{var r=quests.checkIn(q.getUUID(),q.getName().getString());msg(q,r.message(),r.success());if(r.success()&&r.newStreak()==7){AngelHeartService.tryDropToMail(q,auction,AngelHeartService.CHECKIN_7DAY_DROP_CHANCE,"7일 연속 출석");}sidebar.refreshNow(q);openCheckIn(q);});
		back(gui,this::openHub);gui.open(p);
	}
	private void openTransfer(ServerPlayer p){
		choosePlayer(p,"송금할 유저",(a,b)->inputNumber(a,"송금 금액",1,Long.MAX_VALUE,(sp,n)->{
			InteractiveGui gui=panel(sp,UiTheme.PANEL_TRANSFER,"송금 확인");gui.setDisplay(13,head(b.getUUID(),b.getName().getString(),0xF6D986,List.of(UiTheme.kvLine("송금액",EconomyService.formatMoney(n),0xF6D986))));
			card(gui,3,2,4,6,Items.EMERALD,"송금 확정",q->{var r=economy.transfer(q.getUUID(),q.getName().getString(),b.getUUID(),b.getName().getString(),n);msg(q,r.message(),r.success());if(r.success()){msg(b,q.getName().getString()+"님이 "+EconomyService.formatMoney(n)+"을 송금했습니다.",true);sidebar.refreshNow(q);sidebar.refreshNow(b);achievements.checkWealth10M(b);}openMyHome(q);});
			back(gui,this::openTransfer);gui.open(sp);
		},this::openTransfer),this::openMyHome);
	}
	private void openCombatHistory(ServerPlayer p){
		InteractiveGui gui=panel(p,UiTheme.PANEL_COMBAT,"전투 기록");var list=extras.combatHistory(p.getUUID(),28);
		var stat=extras.combatStats(p.getUUID());
		gui.setDisplay(4,named(Items.DIAMOND_SWORD,"PvP 명성 "+bounties.getFame(p.getUUID()),0xFCA5A5,List.of(UiTheme.kvLine("승리",String.valueOf(stat.wins()),0x86EFAC),UiTheme.kvLine("패배",String.valueOf(stat.losses()),0xFCA5A5),UiTheme.kvLine("K/D",String.format("%.2f",stat.wins()/(double)Math.max(1,stat.losses())),0xF6D986),UiTheme.kvLine("최고 연속 처치",String.valueOf(stat.bestStreak()),0xF6D986))));
		for(int i=0;i<list.size();i++){var e=list.get(i);gui.setDisplay((1+i/7)*9+1+i%7,named(e.won()?Items.EMERALD:Items.REDSTONE,e.opponent()+(e.won()?" · 승리":" · 패배"),e.won()?0x86EFAC:0xFCA5A5,List.of(UiTheme.kvLine("명성 변동",String.format("%+,d",e.fameDelta()),0xF6D986))));}
		if(list.isEmpty())gui.setDisplay(22,named(Items.PAPER,"전투 기록이 없습니다",0xCBD5E1,List.of()));
		back(gui,this::openMyHome);gui.open(p);
	}
	public void openMailMenu(ServerPlayer p){
		boolean rp=rp(p);InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_MAIL_HUB,"우편함",rp));mainCard(gui,1,0,4,4,Items.CHEST_MINECART,"서버 우편",rp,q->openMarket(q,MarketTab.MAIL,0));
		mainCard(gui,1,5,4,8,Items.BOOK,"개인 우편",rp,q->openPersonalMail(q,0));
		back(gui,this::openHub);gui.open(p);
	}
	public void openGuildMenu(ServerPlayer p){
		boolean rp=rp(p);InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(guilds.getGuildByPlayer(p.getUUID()).isPresent()?UiTheme.GUI_GUILD_MEMBER:UiTheme.GUI_GUILD_GUEST,"길드",rp));
		if(guilds.getGuildByPlayer(p.getUUID()).isPresent()){
			mainCard(gui,1,0,3,4,Items.SHIELD,"길드",rp,this::openGuild);
			mainCard(gui,1,5,3,8,Items.ENDER_CHEST,"금고",rp,this::openGuildVaultMenu);
		}else mainCard(gui,1,0,3,8,Items.SHIELD,"길드 가입",rp,q->openGuildList(q,0));
		mainCard(gui,4,0,4,8,Items.DIAMOND_SWORD,"현상수배",rp,this::openBountyBoard);back(gui,this::openHub);gui.open(p);
	}

	// =========================================================================
	// 2. 변동시세 서버 상점 (Shop) + 대량 수량 선택기 (Bulk Picker)
	// =========================================================================
	public void openShop(ServerPlayer player, MarketItem.Category category, int page) {
		boolean rp=rp(player);String query=shopSearch.getOrDefault(player.getUUID(),"");
		List<MarketItem.Quote> list=new ArrayList<>();
		for(var cat:MarketItem.Category.values()) if(query.isBlank()?cat==category:true)
			for(var q:market.getCategoryQuotes(cat,player.getUUID()))if(query.isBlank()||q.item().displayName().contains(query)||q.item().key().toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT)))list.add(q);
		int pg=Math.max(0,Math.min(page,Math.max(0,(list.size()-1)/28)));
		InteractiveGui gui=panel(player,UiTheme.PANEL_GOODS,"일반 상점 · "+(query.isBlank()?category.label:query));
		btn(gui,0,Items.ARROW,"상점 메뉴",this::openShopMenu);
		var cats=MarketItem.Category.values();for(int i=0;i<cats.length;i++){var c=cats[i];btn(gui,i+1,ItemCodecHelper.resolveItem(c.iconItemId),c.label,q->{shopSearch.remove(q.getUUID());openShop(q,c,0);});}
		card(gui,0,6,0,7,Items.COMPASS,"검색",q->TextPrompt.open(q,"상품 검색",query,(sp,text)->{shopSearch.put(sp.getUUID(),text);openShop(sp,category,0);}));
		gui.setDisplay(8,named(Items.GOLD_INGOT,EconomyService.formatMoney(economy.getBalance(player.getUUID())),0xF6D986,List.of()));
		for(int i=0;i<28 && pg*28+i<list.size();i++){var q=list.get(pg*28+i);int slot=(1+i/7)*9+1+i%7;
			gui.setButton(slot,named(ItemCodecHelper.resolveItem(q.item().itemId()),q.item().displayName(),0xF8FAFC,List.of(UiTheme.kvLine("구매가",EconomyService.formatMoney(q.buyPrice()),0x86EFAC),UiTheme.kvLine("판매가",EconomyService.formatMoney(q.sellPrice()),0xFCA5A5),UiTheme.kvLine("시세 변화",String.format("%+.1f%%",q.changePercent()),0xF6D986))),(sp,b,in)->openShopBulkPicker(sp,q.item(),category,pg));
		}
		if(list.isEmpty())gui.setDisplay(22,named(Items.PAPER,"상품이 없습니다",0xCBD5E1,List.of()));
		if(pg>0)btn(gui,45,Items.ARROW,"이전",q->openShop(q,category,pg-1));
		gui.setDisplay(49,named(Items.PAPER,(pg+1)+" / "+Math.max(1,(list.size()+27)/28)+" 페이지",0xCBD5E1,List.of()));
		if((pg+1)*28<list.size())btn(gui,53,Items.ARROW,"다음",q->openShop(q,category,pg+1));gui.open(player);
	}

	public void openShopBulkPicker(ServerPlayer player, MarketItem item, MarketItem.Category category, int page) {
		openShopAmount(player,item,category,page,true,1);
	}
 
	private void openShopAmount(ServerPlayer p,MarketItem item,MarketItem.Category category,int page,boolean buy,int count){
		InteractiveGui gui=panel(p,buy?UiTheme.PANEL_BUY:UiTheme.PANEL_SELL,item.displayName()+" · "+(buy?"구매":"판매"));var q=market.getQuote(item,p.getUUID());
		gui.setDisplay(4,named(ItemCodecHelper.resolveItem(item.itemId()),item.displayName(),0xF6D986,List.of(UiTheme.kvLine("현재 구매가",EconomyService.formatMoney(q.buyPrice()),0x86EFAC),UiTheme.kvLine("현재 판매가",EconomyService.formatMoney(q.sellPrice()),0xFCA5A5))));
		card(gui,1,1,1,3,Items.EMERALD,"구매",sp->openShopAmount(sp,item,category,page,true,count));
		card(gui,1,5,1,7,Items.REDSTONE,"판매",sp->openShopAmount(sp,item,category,page,false,count));
		int[] changes={-64,-1,1,64};int[] positions={19,21,23,25};
		for(int i=0;i<changes.length;i++){int d=changes[i];btn(gui,positions[i],d<0?Items.REDSTONE:Items.EMERALD,(d>0?"+":"")+d,sp->openShopAmount(sp,item,category,page,buy,Math.min(10000,Math.max(1,count+d))));}
		btn(gui,22,Items.PAPER,"수량: "+count,sp->inputNumber(sp,"거래 수량",1,10000,(qq,n)->openShopAmount(qq,item,category,page,buy,n.intValue()),qq->openShopAmount(qq,item,category,page,buy,count)));
		int actual=buy?count:Math.min(count,countPlayerItem(p,item.itemId()));
		long estimated=market.estimateTrade(p.getUUID(),item,actual,buy);
		gui.setDisplay(31,named(Items.GOLD_INGOT,"예상 금액: "+EconomyService.formatMoney(estimated),0xF6D986,List.of(UiTheme.line("실제 거래 직전 시세로 정산됩니다.",0xCBD5E1))));
		card(gui,4,2,4,6,buy?Items.EMERALD:Items.REDSTONE,(buy?"구매":"판매")+" 확정",sp->{if(buy)handleMarketBuy(sp,item,count);else handleMarketSell(sp,item,count);openShopAmount(sp,item,category,page,buy,count);});
		back(gui,sp->openShop(sp,category,page));gui.open(p);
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
		if(tab==MarketTab.MAIL){openServerMail(player,page);return;}
		String filter=listingSearch.getOrDefault(player.getUUID(),"");var sort=listingSort.getOrDefault(player.getUUID(),AuctionService.Sort.NEWEST);
		AuctionService.ListingType type=tab==MarketTab.AUCTION?AuctionService.ListingType.AUCTION:AuctionService.ListingType.USER_SHOP;
		int pg=Math.max(0,page);InteractiveGui gui=panel(player,UiTheme.PANEL_LISTINGS,tab.label+" · "+switch(sort){case NEWEST->"최신순";case PRICE_ASC->"가격 낮은순";case PRICE_DESC->"가격 높은순";});
		btn(gui,0,Items.ARROW,"상점 메뉴",this::openShopMenu);
		card(gui,0,1,0,2,Items.COMPASS,"검색",q->TextPrompt.open(q,"매물 검색",filter,(a,b)->{listingSearch.put(a.getUUID(),b);openMarket(a,tab,0);}));
		card(gui,0,3,0,4,Items.HOPPER,"정렬 · "+switch(sort){case NEWEST->"최신순";case PRICE_ASC->"낮은 개당 가격순";case PRICE_DESC->"높은 개당 가격순";},q->{listingSort.put(q.getUUID(),AuctionService.Sort.values()[(sort.ordinal()+1)%3]);openMarket(q,tab,0);});
		card(gui,0,5,0,6,Items.CHEST,"내 매물",q->openMarket(q,MarketTab.MY_LISTINGS,0));
		card(gui,0,7,0,8,Items.WRITABLE_BOOK,"판매 등록",q->openListingRegistration(q,type));
		List<AuctionService.Listing> list=tab==MarketTab.MY_LISTINGS?auction.searchPage(type,filter,sort,pg,28,player.getUUID()):auction.searchPage(type,filter,sort,pg,28,null);
		for(int i=0;i<Math.min(28,list.size());i++){
			var l=list.get(i);int slot=(1+i/7)*9+1+i%7;boolean mine=l.sellerUuid().equals(player.getUUID());
			long price=l.highestBid()>0?l.highestBid():l.price();
			List<Component> lore=new ArrayList<>();
			lore.add(UiTheme.kvLine("판매자",l.sellerName(),0xA9C9FF));lore.add(UiTheme.kvLine(l.type()==AuctionService.ListingType.AUCTION?"현재 입찰가":"판매가",EconomyService.formatMoney(price),0xF6D986));
			if(l.type()==AuctionService.ListingType.AUCTION)lore.add(UiTheme.kvLine("남은 시간",timeLeft(l.expiresAt()),0xCBD5E1));
			lore.add(UiTheme.line(mine?"내 매물 · 클릭하여 관리":"클릭하여 상세 보기",0x86EFAC));
			ItemStack stack=ItemCodecHelper.decode(l.itemSnbt(),l.itemId(),l.itemCount(),player.level().registryAccess());
			gui.setButton(slot,UiTheme.itemCard(stack,l.itemName()+" x"+l.itemCount(),0xF8FAFC,lore),(q,b,in)->openListingDetail(q,l,tab,pg));
		}
		if(list.isEmpty())gui.setDisplay(22,named(Items.PAPER,"매물이 없습니다",0xCBD5E1,List.of()));
		if(pg>0)btn(gui,45,Items.ARROW,"이전",q->openMarket(q,tab,pg-1));
		if(tab==MarketTab.AUCTION)btn(gui,46,Items.CLOCK,"내 최고 입찰",this::openMyBids);
		gui.setDisplay(49,named(Items.PAPER,(pg+1)+" 페이지",0xCBD5E1,List.of()));
		if(list.size()>28)btn(gui,53,Items.ARROW,"다음",q->openMarket(q,tab,pg+1));
		gui.open(player);
	}
 
	private static String timeLeft(long expires){long n=Math.max(0,(expires-System.currentTimeMillis())/1000);return String.format("%02d:%02d:%02d",n/3600,n/60%60,n%60);}
	private void selectInventory(ServerPlayer p,String title,BiConsumer<ServerPlayer,Integer> callback,Consumer<ServerPlayer> backTo){
		InteractiveGui gui=panel(p,UiTheme.PANEL_INVENTORY,title);
		for(int i=0;i<36;i++){int slot=i;ItemStack stack=p.getInventory().getItem(slot);
			if(!stack.isEmpty())gui.setButton(i,stack.copy(),(q,b,in)->callback.accept(q,slot));
		}
		back(gui,backTo);gui.open(p);
	}
	private boolean removeVerified(ServerPlayer p,int slot,ItemStack expected){
		ItemStack cur=p.getInventory().getItem(slot);
		if(cur.isEmpty()||cur.getCount()!=expected.getCount()||!ItemStack.isSameItemSameComponents(cur,expected))return false;
		p.getInventory().setItem(slot,ItemStack.EMPTY);return true;
	}
	private void restoreItem(ServerPlayer p,ItemStack item){
		ItemStack copy=item.copy();if(!p.getInventory().add(copy)&&!copy.isEmpty()){
			String snbt=ItemCodecHelper.encode(copy,p.level().registryAccess());
			auction.depositToMail(p.getUUID(),ItemCodecHelper.itemIdOf(copy),copy.getHoverName().getString(),copy.getCount(),snbt,"거래 취소 반환");
		}
	}
	private void openListingRegistration(ServerPlayer p,AuctionService.ListingType type){
		MarketTab tab=type==AuctionService.ListingType.AUCTION?MarketTab.AUCTION:MarketTab.USER_SHOP;
		selectInventory(p,"판매할 아이템 선택",(q,slot)->{
			ItemStack expected=q.getInventory().getItem(slot).copy();
			inputNumber(q,type==AuctionService.ListingType.AUCTION?"경매 시작가":"판매 가격",1,Long.MAX_VALUE/10,(sp,price)->{
				if(type==AuctionService.ListingType.AUCTION){
					InteractiveGui gui=panel(sp,UiTheme.PANEL_DURATION,"경매 기간 선택");int[] h={1,6,24,48};for(int i=0;i<h.length;i++){int hour=h[i];int row=1+(i/2)*2,col=1+i%2*4;card(gui,row,col,row+1,col+2,Items.CLOCK,hour+"시간",qq->confirmListing(qq,slot,expected,type,price,hour));}
					back(gui,qq->openMarket(qq,tab,0));gui.open(sp);
				}else confirmListing(sp,slot,expected,type,price,24);
			},sp->openMarket(sp,tab,0));
		},q->openMarket(q,tab,0));
	}
	private void confirmListing(ServerPlayer p,int slot,ItemStack expected,AuctionService.ListingType type,long price,int hours){
		InteractiveGui gui=panel(p,UiTheme.PANEL_REGISTER,"판매 등록 확인");
		gui.setDisplay(13,UiTheme.itemCard(expected,"판매 등록",0xF6D986,List.of(UiTheme.kvLine("가격",EconomyService.formatMoney(price),0xF6D986),UiTheme.kvLine("기간",type==AuctionService.ListingType.AUCTION?hours+"시간":"7일",0xCBD5E1))));
		card(gui,3,2,4,6,Items.EMERALD,"등록 확정",q->{
			if(!removeVerified(q,slot,expected)){msg(q,"선택한 아이템이 변경되었습니다.",false);openListingRegistration(q,type);return;}
			String snbt=ItemCodecHelper.encode(expected,q.level().registryAccess());
			try{if("{}".equals(snbt))throw new IllegalStateException("아이템 직렬화 실패");
				auction.createListing(type,q.getUUID(),q.getName().getString(),ItemCodecHelper.itemIdOf(expected),expected.getHoverName().getString(),expected.getCount(),snbt,price,hours);
			}catch(RuntimeException e){restoreItem(q,expected);msg(q,"등록 실패: 아이템 반환",false);openListingRegistration(q,type);return;}
			msg(q,"매물 등록 완료",true);openMarket(q,type==AuctionService.ListingType.AUCTION?MarketTab.AUCTION:MarketTab.USER_SHOP,0);
		});back(gui,q->openListingRegistration(q,type));gui.open(p);
	}
	private void openMyBids(ServerPlayer p){
		InteractiveGui gui=panel(p,UiTheme.PANEL_LIST,"내 최고 입찰");int i=0;for(var l:auction.listByBidder(p.getUUID())){if(i>=45)break;gui.setButton(i++,UiTheme.itemCard(ItemCodecHelper.decode(l.itemSnbt(),l.itemId(),l.itemCount(),p.level().registryAccess()),l.itemName(),0xF6D986,List.of(UiTheme.line(EconomyService.formatMoney(l.highestBid()),0xF6D986),UiTheme.line(timeLeft(l.expiresAt()),0xCBD5E1))),(q,b,in)->openListingDetail(q,l,MarketTab.AUCTION,0));}
		if(i==0)gui.setDisplay(22,named(Items.PAPER,"최고 입찰 중인 매물이 없습니다",0xCBD5E1,List.of()));
		back(gui,q->openMarket(q,MarketTab.AUCTION,0));gui.open(p);
	}
	private void openListingDetail(ServerPlayer p,AuctionService.Listing l,MarketTab tab,int page){
		InteractiveGui gui=panel(p,l.sellerUuid().equals(p.getUUID())?UiTheme.PANEL_CANCEL:l.type()==AuctionService.ListingType.AUCTION?UiTheme.PANEL_BID:UiTheme.PANEL_PURCHASE,l.itemName()+" x"+l.itemCount());
		boolean isAuction=l.type()==AuctionService.ListingType.AUCTION;
		List<Component> lore=new ArrayList<>();lore.add(UiTheme.kvLine("판매자",l.sellerName(),0xA9C9FF));lore.add(UiTheme.kvLine(isAuction?"시작가":"판매가",EconomyService.formatMoney(l.price()),0xF6D986));
		if(isAuction){lore.add(UiTheme.kvLine("최고 입찰가",EconomyService.formatMoney(l.highestBid()),0xF6D986));lore.add(UiTheme.kvLine("남은 시간",timeLeft(l.expiresAt()),0xCBD5E1));}
		gui.setDisplay(13,UiTheme.itemCard(ItemCodecHelper.decode(l.itemSnbt(),l.itemId(),l.itemCount(),p.level().registryAccess()),l.itemName(),0xF6D986,lore));
		if(!l.sellerUuid().equals(p.getUUID()) && ServerHudManager.isAdmin(p)){
			btn(gui,53,Items.BARRIER,"관리자 매물 취소",q->{
				if(!ServerHudManager.isAdmin(q))return;
				var r=auction.cancelListing(l.id(),q.getUUID(),true);
				msg(q,r.message(),r.success());openMarket(q,tab,page);
			});
		}
		if(l.sellerUuid().equals(p.getUUID())){
			card(gui,4,2,4,6,Items.REDSTONE,"매물 취소",q->{var r=auction.cancelListing(l.id(),q.getUUID(),ServerHudManager.isAdmin(q));msg(q,r.message(),r.success());openMarket(q,tab,page);});
		}else if(isAuction){card(gui,4,2,4,6,Items.EMERALD,"입찰하기",q->inputNumber(q,"입찰 금액",Math.max(l.price(),l.highestBid()+1),Long.MAX_VALUE/10,(sp,n)->{var r=auction.bid(l.id(),sp.getUUID(),sp.getName().getString(),n);msg(sp,r.message(),r.success());openMarket(sp,tab,page);sidebar.refreshNow(sp);},sp->openListingDetail(sp,l,tab,page)));}
		else card(gui,4,2,4,6,Items.EMERALD,"구매 확정",q->{var r=auction.buyout(l.id(),q.getUUID(),q.getName().getString());msg(q,r.message(),r.success());if(r.success()){sidebar.refreshNow(q);ServerPlayer seller=q.level().getServer().getPlayerList().getPlayer(l.sellerUuid());if(seller!=null&&settings.get(seller.getUUID()).tradeNotify())msg(seller,l.itemName()+" 판매 완료",true);}openMarket(q,tab,page);});
		back(gui,q->openMarket(q,tab,page));gui.open(p);
	}
	private boolean claimOne(ServerPlayer p,AuctionService.MailItem m){
		if(p.getInventory().getFreeSlot()==-1)return false;
		var claimed=auction.claimMail(m.id(),p.getUUID());if(claimed==null)return false;
		ItemStack stack=ItemCodecHelper.decode(claimed.itemSnbt(),claimed.itemId(),claimed.itemCount(),p.level().registryAccess());
		if(!p.getInventory().add(stack)&&!stack.isEmpty())auction.depositToMail(p.getUUID(),claimed.itemId(),claimed.itemName(),stack.getCount(),ItemCodecHelper.encode(stack,p.level().registryAccess()),claimed.reason());
		return true;
	}
	private void openServerMail(ServerPlayer p,int page){openMail(p,page,false);}
	private void openPersonalMail(ServerPlayer p,int page){openMail(p,page,true);}
	private void openMail(ServerPlayer p,int page,boolean personal){
		List<AuctionService.MailItem> list=auction.getUnclaimedMail(p.getUUID()).stream().filter(m->personal==m.reason().startsWith("개인 우편:")).toList();
		int pg=Math.max(0,Math.min(page,Math.max(0,(list.size()-1)/28)));InteractiveGui gui=panel(p,UiTheme.PANEL_DIRECTORY,personal?"개인 우편":"서버 우편");
		for(int i=0;i<28&&pg*28+i<list.size();i++){var m=list.get(pg*28+i);int slot=(1+i/7)*9+1+i%7;gui.setButton(slot,UiTheme.itemCard(ItemCodecHelper.decode(m.itemSnbt(),m.itemId(),m.itemCount(),p.level().registryAccess()),m.itemName(),0x86EFAC,List.of(UiTheme.line(m.reason(),0xCBD5E1))),(q,b,in)->{if(!claimOne(q,m))msg(q,"우편을 받을 공간이 없습니다.",false);openMail(q,pg,personal);});}
		if(list.isEmpty())gui.setDisplay(22,named(Items.PAPER,"우편이 없습니다",0xCBD5E1,List.of()));
		btn(gui,0,Items.ARROW,"우편함",this::openMailMenu);
		btn(gui,4,Items.CHEST,"모두 수령",q->{int count=0;for(var m:list){if(!claimOne(q,m))break;count++;}msg(q,count+"건 수령",true);openMail(q,pg,personal);});
		if(personal)btn(gui,8,Items.WRITABLE_BOOK,"우편 보내기",this::chooseMailRecipient);
		if(pg>0)btn(gui,45,Items.ARROW,"이전",q->openMail(q,pg-1,personal));if((pg+1)*28<list.size())btn(gui,53,Items.ARROW,"다음",q->openMail(q,pg+1,personal));gui.open(p);
	}
	private void chooseMailRecipient(ServerPlayer p){
		TextPrompt.open(p,"수신자 닉네임","",(q,query)->{
			var list=extras.players(query,45);InteractiveGui gui=panel(q,UiTheme.PANEL_LIST,"수신자 선택");int slot=0;
			for(var target:list)if(!target.uuid().equals(q.getUUID()))gui.setButton(slot++,head(target.uuid(),target.name(),0xA9C9FF,List.of()),(sp,b,in)->selectInventory(sp,"보낼 아이템 선택",(a,inv)->confirmPersonalMail(a,target,inv,a.getInventory().getItem(inv).copy()),a->openPersonalMail(a,0)));
		if(slot==0)gui.setDisplay(22,named(Items.PAPER,"검색 결과가 없습니다",0xCBD5E1,List.of()));
			back(gui,sp->openPersonalMail(sp,0));gui.open(q);
		});
	}
	private void confirmPersonalMail(ServerPlayer p,LunaExtras.PlayerRef target,int slot,ItemStack expected){
		InteractiveGui gui=panel(p,UiTheme.PANEL_MAIL_SEND,"개인 우편 전송 확인");gui.setDisplay(13,UiTheme.itemCard(expected,target.name()+"에게 전송",0xA9C9FF,List.of()));
		card(gui,3,2,4,6,Items.EMERALD,"보내기",q->{
			if(!removeVerified(q,slot,expected)){msg(q,"아이템이 변경되었습니다.",false);openPersonalMail(q,0);return;}
			try{String snbt=ItemCodecHelper.encode(expected,q.level().registryAccess());if("{}".equals(snbt))throw new IllegalStateException();
				auction.depositToMail(target.uuid(),ItemCodecHelper.itemIdOf(expected),expected.getHoverName().getString(),expected.getCount(),snbt,"개인 우편: "+q.getName().getString());
			}catch(RuntimeException e){restoreItem(q,expected);msg(q,"전송 실패 · 반환 완료",false);openPersonalMail(q,0);return;}
			msg(q,"전송 완료",true);ServerPlayer receiver=q.level().getServer().getPlayerList().getPlayer(target.uuid());if(receiver!=null)msg(receiver,"새 개인 우편이 도착했습니다.",true);openPersonalMail(q,0);
		});back(gui,q->openPersonalMail(q,0));gui.open(p);
	}
	private void openGuildList(ServerPlayer p,int page){
		InteractiveGui gui=panel(p,UiTheme.PANEL_DIRECTORY,"길드 가입");List<GuildService.GuildRankEntry> list=guilds.getTopGuilds(10000);int pg=Math.max(0,page);
		for(int i=0;i<28&&pg*28+i<list.size();i++){var g=list.get(pg*28+i);gui.setButton((1+i/7)*9+1+i%7,named(Items.SHIELD,g.name()+" ["+g.tag()+"]",0xA9C9FF,List.of(UiTheme.line("Lv."+g.level()+" · "+g.memberCount()+"/21",0xCBD5E1),UiTheme.line(extras.guildOptions(g.id()).openJoin()?"자유 가입":"승인제",0xF6D986))),(q,b,in)->{msg(q,extras.applyToGuild(g.id(),q.getUUID(),q.getName().getString()),true);hud.syncRoleTeam(q);openGuildMenu(q);});}
		if(list.isEmpty())gui.setDisplay(22,named(Items.PAPER,"가입할 길드가 없습니다",0xCBD5E1,List.of()));
		btn(gui,0,Items.ARROW,"뒤로",this::openGuildMenu);
		btn(gui,4,Items.PAPER,"받은 초대 수락",q->{var res=guilds.acceptInvite(q.getUUID(),q.getName().getString());msg(q,res.message(),res.success());hud.syncRoleTeam(q);openGuildMenu(q);});
		btn(gui,8,Items.SHIELD,"길드 생성",q->TextPrompt.open(q,"길드 이름","",(a,name)->TextPrompt.open(a,"길드 태그","",(b,tag)->{var res=guilds.createGuild(b.getUUID(),b.getName().getString(),name,tag);msg(b,res.message(),res.success());hud.syncRoleTeam(b);openGuildMenu(b);})));
		if(pg>0)btn(gui,45,Items.ARROW,"이전",q->openGuildList(q,pg-1));if((pg+1)*28<list.size())btn(gui,53,Items.ARROW,"다음",q->openGuildList(q,pg+1));gui.open(p);
	}
	private void openGuildVaultMenu(ServerPlayer p){
		var opt=guilds.getGuildByPlayer(p.getUUID());if(opt.isEmpty()){openGuildMenu(p);return;}
		boolean rp=rp(p);InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_GUILD_SAFE,"길드 금고",rp));mainCard(gui,1,0,4,4,Items.GOLD_INGOT,"공동 자금",rp,this::openGuildMoney);
		mainCard(gui,1,5,4,8,Items.ENDER_CHEST,"공동 창고",rp,q->openGuildItems(q,0));back(gui,this::openGuildMenu);gui.open(p);
	}
	private void openGuildMoney(ServerPlayer p){
		var g=guilds.getGuildByPlayer(p.getUUID()).orElse(null);if(g==null){openGuildMenu(p);return;}
		boolean rp=rp(p);InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_GUILD_MONEY,"공동 자금",rp));gui.setDisplay(13,named(Items.GOLD_BLOCK,EconomyService.formatMoney(g.vaultBalance()),0xF6D986,List.of()));
		mainCard(gui,3,1,4,3,Items.EMERALD,"입금",rp,q->inputNumber(q,"입금 금액",1,Long.MAX_VALUE/10,(a,n)->{var r=guilds.depositVault(a.getUUID(),a.getName().getString(),n);msg(a,r.message(),r.success());openGuildMoney(a);},this::openGuildMoney));
		mainCard(gui,3,5,4,7,Items.GOLD_INGOT,"출금 · 길드장",rp,q->inputNumber(q,"출금 금액",1,Long.MAX_VALUE/10,(a,n)->{var r=guilds.withdrawVault(a.getUUID(),a.getName().getString(),n);msg(a,r.message(),r.success());openGuildMoney(a);},this::openGuildMoney));
		back(gui,this::openGuildVaultMenu);gui.open(p);
	}
	private void openGuildItems(ServerPlayer p,int page){
		var g=guilds.getGuildByPlayer(p.getUUID()).orElse(null);if(g==null){openGuildMenu(p);return;}
		int cap=extras.guildCapacity(g.level());int pg=Math.max(0,Math.min(page,(cap-1)/45));InteractiveGui gui=panel(p,UiTheme.PANEL_STORAGE,"공동 창고 · "+(pg+1)+"/"+((cap+44)/45));
		for(var item:extras.guildItems(g.id())){if(item.slot()/45!=pg)continue;gui.setButton(item.slot()%45,UiTheme.itemCard(ItemCodecHelper.decode(item.snbt(),item.id(),item.count(),p.level().registryAccess()),item.name(),0xF6D986,List.of(UiTheme.line("클릭하여 우편함으로 출고",0xCBD5E1))),(q,b,in)->{boolean ok=extras.withdrawGuildItem(g.id(),item.slot(),q.getUUID(),q.getName().getString());msg(q,ok?"서버 우편으로 출고했습니다.":"권한이 없거나 이미 출고되었습니다.",ok);openGuildItems(q,pg);});}
		btn(gui,45,Items.ARROW,"금고 메뉴",this::openGuildVaultMenu);
		btn(gui,46,Items.CHEST,"입고",q->selectInventory(q,"입고할 아이템",(a,slot)->{
			ItemStack expected=a.getInventory().getItem(slot).copy();String snbt=ItemCodecHelper.encode(expected,a.level().registryAccess());if("{}".equals(snbt)||!removeVerified(a,slot,expected)){msg(a,"입고할 수 없는 아이템",false);openGuildItems(a,pg);return;}
			boolean ok;
			try{ok=extras.storeGuildItem(g.id(),a.getUUID(),a.getName().getString(),cap,ItemCodecHelper.itemIdOf(expected),expected.getHoverName().getString(),expected.getCount(),snbt);}catch(RuntimeException ex){ok=false;}
			if(!ok)restoreItem(a,expected);msg(a,ok?"입고 완료":"입고 실패 · 반환",ok);openGuildItems(a,pg);
		},a->openGuildItems(a,pg)));
		if(pg>0)btn(gui,47,Items.ARROW,"이전 페이지",q->openGuildItems(q,pg-1));
		btn(gui,49,Items.BOOK,"입출고 기록",q->{InteractiveGui logs=panel(q,UiTheme.PANEL_LIST,"입출고 기록");int i=0;for(var log:extras.guildLog(g.id()))logs.setDisplay(i++,named(Items.PAPER,log.actor()+" · "+log.action(),0xA9C9FF,List.of(UiTheme.line(log.itemName()+" x"+log.count(),0xCBD5E1))));back(logs,sp->openGuildItems(sp,pg));logs.open(q);});
		if((pg+1)*45<cap)btn(gui,53,Items.ARROW,"다음 페이지",q->openGuildItems(q,pg+1));gui.open(p);
	}
	private void openGuildManage(ServerPlayer p){
		var g=guilds.getGuildByPlayer(p.getUUID()).orElse(null);if(g==null){openGuildMenu(p);return;}
		var o=extras.guildOptions(g.id());InteractiveGui gui=panel(p,UiTheme.PANEL_MANAGE,"길드 관리");
		btn(gui,11,Items.PAPER,"가입 방식 · "+(o.openJoin()?"자유 가입":"승인제"),q->{extras.setOptions(g.id(),q.getUUID(),!o.openJoin(),o.withdrawRole());openGuildManage(q);});
		btn(gui,13,Items.ENDER_CHEST,"출고 권한 · "+o.withdrawRole(),q->{String next=switch(o.withdrawRole()){case "MEMBER"->"KNIGHT";case "KNIGHT"->"LEADER";default->"MEMBER";};extras.setOptions(g.id(),q.getUUID(),o.openJoin(),next);openGuildManage(q);});
		btn(gui,15,Items.PLAYER_HEAD,"가입 신청",q->openGuildApplications(q,g.id()));
		card(gui,3,2,3,6,Items.BARRIER,"길드 탈퇴",who->{
			InteractiveGui confirm=panel(who,UiTheme.PANEL_LEAVE,"정말 탈퇴할까요?");
			back(confirm,this::openGuildManage);
			card(confirm,2,2,3,6,Items.BARRIER,"탈퇴 확정",q->{
				if(guilds.getGuildByPlayer(q.getUUID()).filter(now->now.id()==g.id()).isEmpty()){openGuildMenu(q);return;}
				var r=guilds.leaveGuild(q.getUUID());msg(q,r.message(),r.success());hud.syncRoleTeam(q);openGuildMenu(q);});
			confirm.open(who);
		});
		back(gui,this::openGuild);gui.open(p);
	}
	private void openGuildApplications(ServerPlayer p,long guild){
		InteractiveGui gui=panel(p,UiTheme.PANEL_LIST,"가입 신청 · 좌 승인 / 우 거절");int slot=0;
		for(var req:extras.applications(guild)){if(slot>=45)break;gui.setButton(slot++,head(req.uuid(),req.name(),0xA9C9FF,List.of()),(q,b,in)->{if(b!=0&&b!=1)return;boolean ok=extras.handleApplication(guild,q.getUUID(),req.uuid(),b==0);msg(q,ok?"처리 완료":"처리 실패",ok);ServerPlayer target=q.level().getServer().getPlayerList().getPlayer(req.uuid());if(ok&&target!=null){hud.syncRoleTeam(target);msg(target,b==0?"길드 가입 승인":"길드 가입 거절",b==0);}openGuildApplications(q,guild);});}
		if(slot==0)gui.setDisplay(22,named(Items.PAPER,"가입 신청이 없습니다",0xCBD5E1,List.of()));
		back(gui,this::openGuildManage);gui.open(p);
	}

	// =========================================================================
	// 4. 길드 관리 (Guild)
	// =========================================================================
	public void openGuild(ServerPlayer player) {
		if(guilds.getGuildByPlayer(player.getUUID()).isEmpty()){openGuildMenu(player);return;}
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

		mainCard(gui,5,0,5,1,Items.ARROW,"길드 메뉴",rp,this::openGuildMenu);
		mainCard(gui,5,2,5,3,Items.PLAYER_HEAD,"길드원 초대",rp,q->choosePlayer(q,"길드원 초대",(a,b)->{var r=guilds.invitePlayer(a.getUUID(),a.getName().getString(),b.getUUID());msg(a,r.message(),r.success());if(r.success())b.sendSystemMessage(Component.literal(a.getName().getString()+"님의 길드 초대 ").append(Component.literal("[수락]").withStyle(Style.EMPTY.withColor(0x86EFAC).withClickEvent(new ClickEvent.RunCommand("/길드 수락")))));openGuild(a);},this::openGuild));
		mainCard(gui,5,4,5,5,Items.COMPARATOR,"길드 관리",rp,this::openGuildManage);
		mainCard(gui,5,6,5,8,Items.ENDER_CHEST,"금고",rp,this::openGuildVaultMenu);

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

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("뒤로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openSocialMenu(p));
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

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("뒤로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openMyHome(p));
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
		boolean rp=rp(player);var st=settings.get(player.getUUID());
		InteractiveGui gui=new InteractiveGui(6,UiTheme.containerTitle(UiTheme.GUI_SETTINGS,"개인 설정",rp)).withKey("settings_new");
		mainCard(gui,1,0,1,8,st.hpBarEnabled()?Items.EMERALD:Items.REDSTONE,"공격 대상 HP바 · "+(st.hpBarEnabled()?"ON":"OFF"),rp,q->{settings.toggleHpBar(q.getUUID());openSettings(q);});
		mainCard(gui,2,0,2,8,st.tradeNotify()?Items.EMERALD:Items.REDSTONE,"거래소 알림 · "+(st.tradeNotify()?"ON":"OFF"),rp,q->{settings.toggleTradeNotify(q.getUUID());openSettings(q);});
		mainCard(gui,3,0,3,8,st.sidebarEnabled()?Items.EMERALD:Items.REDSTONE,"사이드바 HUD · "+(st.sidebarEnabled()?"ON":"OFF"),rp,q->{settings.toggleSidebar(q.getUUID());sidebar.refreshNow(q);openSettings(q);});

		gui.setButton(16,UiTheme.iconButton(st.hpBarEnabled()?"icon_toggle_on":"icon_toggle_off","공격 대상 HP바",0xA9C9FF,List.of(),rp,st.hpBarEnabled()?Items.EMERALD:Items.REDSTONE),(q,b,in)->{settings.toggleHpBar(q.getUUID());openSettings(q);});
		gui.setButton(25,UiTheme.iconButton(st.tradeNotify()?"icon_toggle_on":"icon_toggle_off","거래소 알림",0xA9C9FF,List.of(),rp,st.tradeNotify()?Items.EMERALD:Items.REDSTONE),(q,b,in)->{settings.toggleTradeNotify(q.getUUID());openSettings(q);});
		gui.setButton(34,UiTheme.iconButton(st.sidebarEnabled()?"icon_toggle_on":"icon_toggle_off","사이드바 HUD",0xA9C9FF,List.of(),rp,st.sidebarEnabled()?Items.EMERALD:Items.REDSTONE),(q,b,in)->{settings.toggleSidebar(q.getUUID());sidebar.refreshNow(q);openSettings(q);});
		back(gui,this::openHub);gui.openOrRefresh(player);
	}

	// =========================================================================
	// 9. 명예의 전당 (Hall of Fame: WEALTH, GUILD, BOUNTY, SKILLS, CHECKIN)
	// =========================================================================
	public void openWealthRank(ServerPlayer player) {
		openRankMenu(player);
	}

	public void openHallOfFame(ServerPlayer player, RankTab tab) {
		openLeaderboard(player,tab,0);
	}
 
	private record RankLine(UUID uuid,String label,String value) {}
	private static final int[] RANK_LIST_SLOTS = {28,29,30,31,32,33,34,37,38,39,40,41,42,43};
	private void openLeaderboard(ServerPlayer p, RankTab tab, int requestedPage) {
		List<RankLine> lines = new ArrayList<>();
		UUID self = p.getUUID();
		switch(tab) {
			case GUILD -> { for(var e:guilds.getTopGuilds(10000)) lines.add(new RankLine(null,e.name()+" ["+e.tag()+"]","Lv."+e.level()+" · "+e.memberCount()+"/21")); }
			case FAME -> { for(var e:bounties.getTopFame(10000)) lines.add(new RankLine(e.uuid(),e.name(),String.format("%,d 명성",e.fame()))); }
			case LEVEL -> { for(var e:permLevels.getTopLevels(10000)) lines.add(new RankLine(e.uuid(),e.name(),"Lv."+e.level()+" · XP "+String.format("%,d",e.xp()))); }
			case CHECKIN -> { for(var e:quests.getTopCheckInStreaks(10000)) lines.add(new RankLine(e.uuid(),e.name(),e.streak()+"일 연속")); }
		}
		int pages = Math.max(1, (Math.max(0, lines.size()-3)+RANK_LIST_SLOTS.length-1)/RANK_LIST_SLOTS.length);
		int page = Math.max(0, Math.min(requestedPage, pages-1));
		int selfRank = -1;
		String myGuild = guilds.getGuildByPlayer(self).map(g->g.name()+" ["+g.tag()+"]").orElse("");
		for(int i=0;i<lines.size();i++) {
			var e=lines.get(i);
			if(self.equals(e.uuid()) || (tab==RankTab.GUILD && e.label().equals(myGuild))) { selfRank=i; break; }
		}
		String ownText = selfRank >= 0 ? (selfRank+1)+"위" : "미등록";
		InteractiveGui gui=panel(p,UiTheme.PANEL_LEADERBOARD,tab.label+" · "+(page+1)+"/"+pages+" · 내 "+ownText);
		RankTab[] tabs=RankTab.values();
		for(int i=0;i<tabs.length;i++) {
			var t=tabs[i];
			int col=1+i*2;
			card(gui,0,col,0,col+1,t.iconItem,t.label+(t==tab?" (선택 중)":""),q->openLeaderboard(q,t,0));
		}
		// Podium is fixed on all pages, in silver/gold/bronze order.
		int[] podium={1,0,2};
		for(int j=0;j<podium.length;j++) {
			int n=podium[j], slot=19+j*3;
			if(n<lines.size()) addRankEntry(gui,slot,lines.get(n),n,selfRank==n);
			else gui.setDisplay(slot,named(Items.PAPER,(n+1)+"위 · 기록 없음",0x94A3B8,List.of()));
		}
		for(int j=0;j<RANK_LIST_SLOTS.length;j++) {
			int n=3+page*RANK_LIST_SLOTS.length+j;
			if(n>=lines.size()) break;
			addRankEntry(gui,RANK_LIST_SLOTS[j],lines.get(n),n,selfRank==n);
		}
		if(lines.isEmpty()) gui.setDisplay(31,named(Items.PAPER,"아직 등록된 순위가 없습니다",0xCBD5E1,List.of()));
		btn(gui,45,Items.ARROW,"랭킹 메뉴로",this::openRankMenu);
		btn(gui,46,Items.COMPASS,"통합 메뉴로",this::openHub);
		if(page>0) btn(gui,47,Items.ARROW,"이전 페이지",q->openLeaderboard(q,tab,page-1));
		if(page+1<pages) btn(gui,51,Items.ARROW,"다음 페이지",q->openLeaderboard(q,tab,page+1));
		btn(gui,53,Items.BARRIER,"닫기",ServerPlayer::closeContainer);
		final int mine = selfRank;
		List<Component> selfLore = new ArrayList<>();
		selfLore.add(UiTheme.line("전체 "+lines.size()+"명/팀 · 페이지 "+(page+1)+"/"+pages,0xCBD5E1));
		if(mine>=0) {
			selfLore.add(UiTheme.line(lines.get(mine).value(),0xF6D986));
			selfLore.add(UiTheme.line("클릭하여 내 순위로 이동",0x5EEAD4));
		}
		ItemStack me=named(Items.PAPER,"내 순위: "+ownText,0xF6D986,selfLore);
		if(mine>=0) gui.setButton(49,me,(q,b,in)->openLeaderboard(q,tab,mine<3?0:(mine-3)/RANK_LIST_SLOTS.length));
		else gui.setDisplay(49,me);
		gui.open(p);
	}

	private void addRankEntry(InteractiveGui gui,int slot,RankLine e,int index,boolean self) {
		int color=rankColor(index);
		List<Component> lore=new ArrayList<>();
		lore.add(UiTheme.line(e.value(),0xF6D986));
		if(e.uuid()!=null) titles.getEquippedTitle(e.uuid()).ifPresent(t->lore.add(UiTheme.line("칭호: "+t.displayText(),t.rgb())));
		if(self) lore.add(UiTheme.line("★ 내 순위",0x5EEAD4));
		lore.add(UiTheme.line("클릭: 채팅에 상세 순위 표시",0x94A3B8));
		String label=(index+1)+"위 · "+e.label();
		ItemStack stack=e.uuid()==null?named(Items.PAPER,label,color,lore):head(e.uuid(),label,color,lore);
		if(index>=3 && index<64) stack.setCount(index+1);
		gui.setButton(slot,stack,(q,b,in)->q.sendSystemMessage(Component.literal(label+" | "+e.value()).withStyle(Style.EMPTY.withColor(color))));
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

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.PANEL_SKILLS, "내 생활 스킬 · 종합 Lv." + totalLevel, rp));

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

		gui.setButton(8, UiTheme.iconButton("icon_rank", "통합 레벨 랭킹 보기", 0xFACC15, List.of(
			UiTheme.line("▸ 클릭하여 명예의 전당(레벨) 열기", 0x4ADE80)
		), rp, Items.GOLDEN_PICKAXE), (p, b, i) -> openHallOfFame(p, RankTab.LEVEL));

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

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("뒤로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openMyHome(p));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		var level=permLevels.get(player.getUUID());
		gui.setDisplay(4,named(Items.EXPERIENCE_BOTTLE,"통합 레벨 Lv."+level.level()+"/1000",0xF6D986,List.of(UiTheme.kvLine("경험치",level.xp()+"/"+level.requiredXp(),0xA9C9FF))));
		btn(gui,45,Items.ARROW,"마이홈",this::openMyHome);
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

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("뒤로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openSocialMenu(p));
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
		openAdminPanel(admin, 0);
	}
	private void openAdminPanel(ServerPlayer admin, int requestedPage) {
		if (!ServerHudManager.isAdmin(admin)) {
			admin.sendSystemMessage(Component.literal("✖ 관리자(OP) 권한이 필요합니다.").withStyle(ChatFormatting.RED));
			return;
		}
		boolean rp = rp(admin);
		MinecraftServer server = admin.level().getServer();
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.PANEL_ADMIN, "어드민 관리 대시보드", rp));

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
		int page = Math.max(0, Math.min(requestedPage, (players.size()-1)/28));
		if(page>0)btn(gui,48,Items.ARROW,"이전 페이지",q->openAdminPanel(q,page-1));
		if((page+1)*28<players.size())btn(gui,50,Items.ARROW,"다음 페이지",q->openAdminPanel(q,page+1));
			for (int i = 0; i < Math.min(28, players.size()-page*28); i++) {
				ServerPlayer target = players.get(page*28+i);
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
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.PANEL_USER, "유저 관리 · " + tName, rp))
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
		InteractiveGui gui = new InteractiveGui(3, UiTheme.containerTitle(UiTheme.PANEL_EDITOR, "어드민 아이템 에디터", rp))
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
		List<AchievementService.AchievementDef> all = achievements.listAll().stream().filter(d->!d.key().equals(AchievementService.ACH_ALL_LEGEND)).toList();
		Set<String> unlocked = achievements.getUnlockedKeys(player.getUUID());
		long completed=all.stream().filter(d->unlocked.contains(d.key())).count();
		int perPage = 28;
		int maxPage = Math.max(0, (all.size() - 1) / perPage);
		int safePage = Math.max(0, Math.min(page, maxPage));
		int start = safePage * perPage;

		InteractiveGui gui = new InteractiveGui(6,UiTheme.containerTitle(UiTheme.PANEL_ACHIEVEMENTS,"업적 (" + completed + "/" + all.size() + ")",rp))
			.withKey("achievements_" + safePage + "_" + completed);

		gui.setDisplay(0, UiTheme.iconButton("icon_rank", "내 업적 달성 현황", 0xFACC15, List.of(
			UiTheme.kvLine("달성 업적", completed + " / " + all.size() + "개", 0x4ADE80),
			UiTheme.line("전설 업적을 달성하면 전용 화려한 칭호와", 0xCBD5E1),
			UiTheme.line("서버 전체 접속 알림 효과를 획득할 수 있습니다!", 0xF472B6)
		), rp, Items.NETHER_STAR));

		boolean legend=unlocked.contains(AchievementService.ACH_ALL_LEGEND);
		gui.setDisplay(4,named(Items.NETHER_STAR,legend?"전설 · 달성 완료":"전설 · 최종 업적",0xF6D986,List.of(UiTheme.line("기존 전설 조건 12개 모두 달성",0xCBD5E1))));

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

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("마이홈으로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openMyHome(p));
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
		openAdminPlayerTitles(admin, target, 0);
	}
	private void openAdminPlayerTitles(ServerPlayer admin, ServerPlayer target, int requestedPage) {
		if (!ServerHudManager.isAdmin(admin) || target == null) return;
		boolean rp = rp(admin);
		String tName = target.getName().getString();
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.PANEL_TITLES, "칭호 관리 · " + tName, rp));

		List<TitleService.TitleDef> all = titles.listAllTitles();
		var ownedSet = titles.getOwnedTitles(target.getUUID()).stream().map(o -> o.def().key()).collect(java.util.stream.Collectors.toSet());
		String equippedKey = titles.getEquippedTitle(target.getUUID()).map(TitleService.TitleDef::key).orElse(null);

		int page = Math.max(0, Math.min(requestedPage, (all.size()-1)/28));
		if(page>0)btn(gui,48,Items.ARROW,"이전 페이지",q->openAdminPlayerTitles(q, target,page-1));
		if((page+1)*28<all.size())btn(gui,50,Items.ARROW,"다음 페이지",q->openAdminPlayerTitles(q, target,page+1));
		for (int i = 0; i < Math.min(28, all.size()-page*28); i++) {
			TitleService.TitleDef def = all.get(page*28+i);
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
				openAdminPlayerTitles(p, target, page);
			});
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("유저 관리로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openAdminPlayerDetail(p, target));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.open(admin);
	}

	public void openMyTitles(ServerPlayer player) {
		openMyTitles(player, 0);
	}
	private void openMyTitles(ServerPlayer player, int requestedPage) {
		boolean rp = rp(player);
		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.PANEL_TITLES, "내 보유 칭호", rp))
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

		int page = Math.max(0, Math.min(requestedPage, (owned.size()-1)/28));
		if(page>0)btn(gui,48,Items.ARROW,"이전 페이지",q->openMyTitles(q,page-1));
		if((page+1)*28<owned.size())btn(gui,50,Items.ARROW,"다음 페이지",q->openMyTitles(q,page+1));
		for (int i = 0; i < Math.min(28, owned.size()-page*28); i++) {
			TitleService.OwnedTitle ot = owned.get(page*28+i);
			int slot = (1 + i / 7) * 9 + (1 + i % 7);
			gui.setButton(slot, UiTheme.iconButton(ot.equipped() ? "icon_rank" : "icon_accept",
				"[" + ot.def().displayText() + "]", ot.def().rgb(), List.of(
					UiTheme.kvLine("상태", ot.equipped() ? "★ 장착 중" : "보유 중", ot.equipped() ? 0xFACC15 : 0x4ADE80),
					UiTheme.line(AchievementService.TITLE_WARDEN_NEMESIS.equals(ot.def().key()) ? "워든 어둠 면역 · 워든 대상 피해 5배" : "▸ 클릭하여 장착", 0x5EEAD4)
				), rp, Items.NAME_TAG), (p, b, in) -> {
				var res = titles.equipTitle(p.getUUID(), ot.def().key());
				hud.syncRoleTeam(p);
				p.sendSystemMessage(Component.literal((res.success() ? "★ " : "✖ ") + res.message()).withStyle(ChatFormatting.GOLD));
				openMyTitles(p, page);
			});
		}

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("뒤로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openMyHome(p));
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

		InteractiveGui gui = new InteractiveGui(6, UiTheme.containerTitle(UiTheme.PANEL_BUFFS, "길드 금고 버프 · " + g.name(), rp));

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
        List<QuestService.DailyQuest> dailyQuests = quests.getTodayQuests(player.getUUID());
        boolean allBonusClaimed = quests.isAllBonusClaimed(player.getUUID());
        boolean allDone = dailyQuests.size() >= 3 && dailyQuests.stream().allMatch(QuestService.DailyQuest::isCompleted);
        boolean rp = rp(player);
        InteractiveGui gui = panel(player,UiTheme.PANEL_QUESTS,"일일 퀘스트").withKey("daily_hub");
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
			UiTheme.line("퀘스트 3개 완료 후 수령 시 천사의 심장 0.3%", 0xCBD5E1),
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
				AngelHeartService.tryDropToMail(p, auction, AngelHeartService.DAILY_ALL_QUEST_DROP_CHANCE, "일일 퀘스트 올클리어");
				UiTheme.playPrivateSound(p, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.1f);
				p.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, p.getX(), p.getY() + 1.0, p.getZ(), 28, 0.6, 0.7, 0.6, 0.15);
				sidebar.refreshNow(p);
			}
			openDailyHub(p);
		});

		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("마이홈으로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openMyHome(p));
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
			.withKey("gacha_" + st.pityCount());

		// Row 1 (slots 12, 13, 14): 확률표 / 픽업 배너 & 최근 기록 / 천장 현황 & 잔액
		gui.setDisplay(12, UiTheme.iconButton("icon_settings", "확률표 & 보상 안내", 0xF472B6, List.of(
			UiTheme.line("■ 일반 (57.2%): 500달빛, 철x16, 금x8, 경험치병x8, 황금사과x2", 0xCBD5E1),
			UiTheme.line("■ 희귀 (30%): 2,000달빛, 다이아x4, 에메랄드x16, 엔더진주x8", 0x60A5FA),
			UiTheme.line("■ 영웅 (12%): 5,000달빛, 다이아x12, 토템, 셜커x2, [별빛수집가]", 0xC084FC),
			UiTheme.line("■ 전설 SSR (0.8%): 15,000달빛, 네더라이트x2, 마법 황금사과 x2, [달빛의 축복], 천사의 심장", 0xFACC15),
			UiTheme.line("★ 척살 세트 0.01% (보호 4종 Lv.10, 파괴 불가 네더라이트 4종)", 0xFACC15)
		), rp, Items.BOOK));

		List<Component> bannerLore = new ArrayList<>();
		bannerLore.add(UiTheme.line("한정 칭호: [별빛수집가] (영웅) · [달빛의 축복] (SSR)", 0xC084FC));
		bannerLore.add(UiTheme.line("90회 뽑기 이내 전설 SSR 100% 확정 지급!", 0xFDE68A));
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
			)), (p, b, i) -> confirmGacha(p, 1, false));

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
			confirmGacha(p, 1, true);
		});

		gui.setButton(33, UiTheme.itemCard(
			new ItemStack(Items.NETHER_STAR),
			"★ 5회 연속 뽑기 (" + EconomyService.formatMoney(GachaService.MULTI_COST) + ")",
			0xC084FC, List.of(
				UiTheme.kvLine("할인가", EconomyService.formatMoney(GachaService.MULTI_COST) + " (10,000달빛 절약!)", 0x4ADE80),
				UiTheme.line("▸ 클릭하여 5회 연속 뽑기", 0xFACC15)
			)), (p, b, i) -> confirmGacha(p, 5, false));

		// Row 5 Footer: Wide Menu (45..46), Safe Mailbox (49), Wide Close (52..53)
		gui.setWideButton(5, 0, 5, 1, UiTheme.wideHitbox("상점으로", 0x5EEAD4, List.of(), rp, Items.ARROW), (p, b, i) -> openShopMenu(p));
		gui.setButton(49, UiTheme.iconButton("icon_mail", "안전 우편함 (" + mailCount + ")", mailCount > 0 ? 0x4ADE80 : 0xCBD5E1, List.of(
			UiTheme.line("인벤토리가 가득 찬 경우 보상이 우편함에 안전 보관됩니다.", 0xCBD5E1),
			UiTheme.line("▸ 클릭하여 우편함 열기", 0xFACC15)
		), rp, Items.CHEST_MINECART), (p, b, i) -> openMarket(p, MarketTab.MAIL, 0));
		gui.setWideButton(5, 7, 5, 8, UiTheme.wideHitbox("닫기", 0xF87171, List.of(), rp, Items.BARRIER), (p, b, i) -> p.closeContainer());
		gui.openOrRefresh(player);
	}

    private void confirmGacha(ServerPlayer p,int count,boolean ticket) {
        InteractiveGui gui=panel(p,UiTheme.PANEL_DRAW,"뽑기 확인");
        long cost=count==5?GachaService.MULTI_COST:GachaService.SINGLE_COST;
        gui.setDisplay(13,named(Items.NETHER_STAR,count+"회 뽑기",0xF6D986,List.of(UiTheme.kvLine("비용",ticket?"무료 티켓 1장":EconomyService.formatMoney(cost),0xF6D986))));
        card(gui,3,2,4,6,Items.EMERALD,"뽑기 확정",q->{
            if(ticket && gacha.getStats(q.getUUID()).freeTickets()<=0){msg(q,"무료 티켓이 없습니다.",false);openGacha(q);return;}
            executeGachaPull(q,count,ticket,true);
        });
        back(gui,this::openGacha);gui.open(p);
    }
	public void executeGachaPull(ServerPlayer player, int count, boolean reopenGui) {
		executeGachaPull(player, count, true, reopenGui);
	}

	public void executeGachaPull(ServerPlayer player, int count, boolean preferTicket, boolean reopenGui) {
		var outcome = gacha.pull(player.getUUID(), player.getName().getString(), count, preferTicket, player.level().registryAccess());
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
			for (long mailId : e.mailIds()) {
				if (player.getInventory().getFreeSlot() != -1) {
					AuctionService.MailItem claimed = auction.claimMail(mailId, player.getUUID());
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
		InteractiveGui gui=panel(player,UiTheme.PANEL_BOUNTIES,"현상수배");
		List<BountyService.BountyEntry> top=bounties.getTopBounties(28);
		for(int i=0;i<top.size();i++){var e=top.get(i);String guild=guilds.getGuildByPlayer(e.targetUuid()).map(x->x.name()).orElse("미가입");List<Component> lore=new ArrayList<>();lore.add(UiTheme.kvLine("길드",guild,0xA9C9FF));lore.add(UiTheme.kvLine("현상금",EconomyService.formatMoney(e.totalAmount()),0xF6D986));for(var c:bounties.getContributions(e.targetUuid()).stream().limit(8).toList())lore.add(UiTheme.line(c.issuerName()+" ["+c.guildName()+"] · "+EconomyService.formatMoney(c.amount()),0xCBD5E1));
			gui.setButton((1+i/7)*9+1+i%7,head(e.targetUuid(),e.targetName(),0xFCA5A5,lore),(p,b,in)->placeBountyPrompt(p,e.targetUuid(),e.targetName()));
		}
		if(top.isEmpty())gui.setDisplay(22,named(Items.PAPER,"수배 대상이 없습니다",0xCBD5E1,List.of()));
		btn(gui,0,Items.ARROW,"길드 메뉴",this::openGuildMenu);
		btn(gui,8,Items.DIAMOND_SWORD,"현상금 등록",q->{if(guilds.getGuildByPlayer(q.getUUID()).isEmpty()){msg(q,"길드 가입자만 등록할 수 있습니다.",false);return;}choosePlayer(q,"수배할 플레이어",(a,b)->placeBountyPrompt(a,b.getUUID(),b.getName().getString()),this::openBountyBoard);});gui.open(player);
	}

	private void placeBountyPrompt(ServerPlayer p,UUID target,String name){
		if(guilds.getGuildByPlayer(p.getUUID()).isEmpty()){msg(p,"길드 가입자만 등록할 수 있습니다.",false);return;}
		inputNumber(p,name+" 현상금",BountyService.MIN_BOUNTY,BountyService.MAX_TOTAL_BOUNTY,(q,n)->{var r=bounties.placeBounty(q.getUUID(),q.getName().getString(),target,name,n);msg(q,r.message(),r.success());sidebar.refreshNow(q);openBountyBoard(q);},this::openBountyBoard);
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


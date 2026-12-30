package kr.dalmarket;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.AuctionService;
import kr.dalmarket.economy.BountyService;
import kr.dalmarket.economy.DynamicMarketService;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.economy.GachaService;
import kr.dalmarket.economy.MarketItem;
import kr.dalmarket.economy.VaultService;
import kr.dalmarket.gameplay.AchievementService;
import kr.dalmarket.gameplay.AfkAndWelcomeService;
import kr.dalmarket.gameplay.AngelHeartService;
import kr.dalmarket.gameplay.PermanentLevelService;
import kr.dalmarket.gameplay.QuestService;
import kr.dalmarket.gameplay.SkillService;
import kr.dalmarket.social.CombatTagService;
import kr.dalmarket.social.FriendService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TeamService;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.teleport.HomeTpaService;
import kr.dalmarket.web.AdminWebServer;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

class DalMarketCoreTest {
	@TempDir
	Path tempDir;

	private DatabaseManager db;
	private EconomyService economy;
	private DynamicMarketService market;
	private AuctionService auction;
	private GuildService guilds;
	private TeamService teams;
	private FriendService friends;
	private TitleService titles;
	private PlayerSettingsService settings;
	private CombatTagService combat;
	private HomeTpaService teleport;
	private BountyService bounties;
	private QuestService quests;
	private GachaService gacha;
	private VaultService vaults;
	private SkillService skills;
	private AfkAndWelcomeService afkWelcome;
	private PermanentLevelService permLevels;
	private AchievementService achievements;

	@BeforeAll
	static void bootMinecraftRegistries() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@BeforeEach
	void setUp() throws Exception {
		db = new DatabaseManager(tempDir.resolve("test_dalmarket.db"));
		economy = new EconomyService(db);
		market = new DynamicMarketService(db, economy);
		auction = new AuctionService(db, economy);
		guilds = new GuildService(db, economy);
		teams = new TeamService();
		friends = new FriendService(db);
		titles = new TitleService(db);
		settings = new PlayerSettingsService(db);
		combat = new CombatTagService();
		teleport = new HomeTpaService(db);
		bounties = new BountyService(db, economy, teams, guilds, friends);
		permLevels = new PermanentLevelService(db);
		bounties.setPermanentLevels(permLevels);
		bounties.setTitles(titles);
		achievements = new AchievementService(db, economy, titles);
		quests = new QuestService(db, economy, titles);
		gacha = new GachaService(db, economy, auction, titles);
		vaults = new VaultService(db, economy, settings, combat, null);
		skills = new SkillService(db, economy, null);
		afkWelcome = new AfkAndWelcomeService(db, auction, null);
	}

	@AfterEach
	void tearDown() throws Exception {
		if (db != null) db.close();
	}

	@Test
	void joinBannerRequiresEquippedAnnouncingTitleEvenForFameLeader() {
		UUID p=UUID.randomUUID();
		bounties.setFame(p,"Leader",200_000_000L);
		assertTrue(bounties.getExclusiveFameTitle(p).isPresent());
		assertTrue(titles.getJoinAnnouncementTitle(p).isEmpty());
		assertTrue(titles.grantTitle(p,"warden_nemesis",false).success());
		assertTrue(titles.getJoinAnnouncementTitle(p).isEmpty());
		assertTrue(titles.equipTitle(p,"warden_nemesis").success());
		assertEquals("warden_nemesis",titles.getJoinAnnouncementTitle(p).orElseThrow().key());
		titles.unequipTitle(p);
		assertTrue(titles.getJoinAnnouncementTitle(p).isEmpty());
		assertTrue(titles.grantTitle(p,"moon",true).success());
		assertTrue(titles.getJoinAnnouncementTitle(p).isEmpty());
	}

	@Test
	void economyTransferAndRankingAndValidation() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		economy.ensureAccount(a, "Alice");
		economy.ensureAccount(b, "Bob");
		assertEquals(EconomyService.STARTING_BALANCE, economy.getBalance(a));

		// Reject self-transfer and negative amount
		assertFalse(economy.transfer(a, "Alice", a, "Alice", 100).success());
		assertFalse(economy.transfer(a, "Alice", b, "Bob", -50).success());
		assertFalse(economy.transfer(a, "Alice", b, "Bob", 999999).success());

		// Valid transfer
		var res = economy.transfer(a, "Alice", b, "Bob", 400);
		assertTrue(res.success());
		assertEquals(600, economy.getBalance(a));
		assertEquals(1400, economy.getBalance(b));

		// Wealth ranking
		var top = economy.getTopBalances(5);
		assertEquals("Bob", top.get(0).name());
		assertEquals("Alice", top.get(1).name());
	}

	@Test
	void dynamicMarketRealSupplyDemandAndDailyLimitWithoutAutoReversion() {
		UUID p = UUID.randomUUID();
		economy.deposit(p, "Miner", 500_000, "TEST", "seed");

		MarketItem diamond = market.findByKey("diamond").orElseThrow();
		MarketItem wheat = market.findByKey("wheat").orElseThrow();
		MarketItem netherStar = market.findByKey("nether_star").orElseThrow();

		// Realistic tier ordering: wheat < diamond < nether_star
		assertTrue(wheat.basePrice() < diamond.basePrice());
		assertTrue(diamond.basePrice() < netherStar.basePrice());

		long initialBuy = market.getQuote(diamond, p).buyPrice();

		// Buying raises price permanently (until someone sells)
		var buyRes = market.buyFromServer(p, "Miner", "diamond", 32);
		assertTrue(buyRes.success());
		assertTrue(buyRes.newBuyPrice() > initialBuy, "Price should rise after heavy buying");

		// Selling lowers price and enforces daily limit (diamond daily limit = 96)
		var sell1 = market.sellToServer(p, "Miner", "diamond", 70);
		assertTrue(sell1.success());
		assertEquals(70, sell1.count());

		// Remaining daily limit is 26 (96 - 70)
		var sell2 = market.sellToServer(p, "Miner", "diamond", 50);
		assertTrue(sell2.success());
		assertEquals(26, sell2.count(), "Should cap at remaining daily limit");

		// Next sell should be rejected
		var sell3 = market.sellToServer(p, "Miner", "diamond", 1);
		assertFalse(sell3.success());
	}

	@Test
	void auctionAndMailBoxPreventDoubleBuyAndDuplication() {
		UUID seller = UUID.randomUUID();
		UUID buyer1 = UUID.randomUUID();
		UUID buyer2 = UUID.randomUUID();
		economy.deposit(buyer1, "Buyer1", 10_000, "TEST", "seed");
		economy.deposit(buyer2, "Buyer2", 10_000, "TEST", "seed");

		long id = auction.createListing(AuctionService.ListingType.USER_SHOP, seller, "Seller",
			"minecraft:diamond_sword", "전설의 검", 1, "{id:\"minecraft:diamond_sword\",count:1}", 2000);
		assertTrue(id > 0);

		// Seller cannot buy own listing
		assertFalse(auction.buyout(id, seller, "Seller").success());

		// First buyer succeeds; second buyer blocked (no dupe)
		var buy1 = auction.buyout(id, buyer1, "Buyer1");
		assertTrue(buy1.success());
		var buy2 = auction.buyout(id, buyer2, "Buyer2");
		assertFalse(buy2.success());

		// 3% market fee deducted from seller payout (2000 - 60 = 1940)
		assertEquals(EconomyService.STARTING_BALANCE + 1940, economy.getBalance(seller));

		// Safe mailbox delivers item once; second claim returns null (no dupe)
		var mails = auction.getUnclaimedMail(buyer1);
		assertEquals(1, mails.size());
		assertNotNull(auction.claimMail(mails.get(0).id(), buyer1));
		assertNull(auction.claimMail(mails.get(0).id(), buyer1));
	}

    @Test
    void pureAuctionEscrowRefundAndSettlement() {
        UUID seller=UUID.randomUUID(), a=UUID.randomUUID(), b=UUID.randomUUID();
        economy.ensureAccount(seller,"Seller");
        economy.deposit(a,"A",10_000,"TEST","seed");
        economy.deposit(b,"B",10_000,"TEST","seed");
        long a0=economy.getBalance(a), b0=economy.getBalance(b), s0=economy.getBalance(seller);
        long id=auction.createListing(AuctionService.ListingType.AUCTION,seller,"Seller","minecraft:diamond","Diamond",1,"{}",2000);
        assertTrue(id>0);
        assertFalse(auction.buyout(id,a,"A").success());
        assertTrue(auction.bid(id,a,"A",2000).success());
        assertEquals(a0-2000,economy.getBalance(a));
        assertFalse(auction.cancelListing(id,seller,false).success());
        assertTrue(auction.bid(id,b,"B",3000).success());
        assertEquals(a0,economy.getBalance(a));
        assertEquals(b0-3000,economy.getBalance(b));
        db.inTransactionVoid(conn -> {
            try (PreparedStatement ps=conn.prepareStatement("UPDATE listings SET expires_at=0 WHERE id=?")) {
                ps.setLong(1,id); ps.executeUpdate();
            }
        });
        assertEquals(1,auction.expireOldListings());
        assertEquals(0,auction.expireOldListings());
        assertEquals(s0+2910,economy.getBalance(seller));
        assertEquals(1,auction.getUnclaimedMail(b).size());
    }

	@Test
	void marketPageFiltersOwnerAndKeepsLookaheadOnNextPage() {
		UUID seller=UUID.randomUUID();
		var type=AuctionService.ListingType.USER_SHOP;
		for(int i=1;i<=3;i++)
			assertTrue(auction.createListing(type,seller,"Seller","minecraft:diamond","보석",1,"{}",1000L*i)>0);
		var first=auction.searchPage(type,"보석",AuctionService.Sort.PRICE_ASC,0,2,seller);
		assertEquals(3,first.size());
		assertEquals(1000L,first.get(0).price());
		var last=auction.searchPage(type,"diamond",AuctionService.Sort.PRICE_ASC,1,2,seller);
		assertEquals(1,last.size());
		assertEquals(first.get(2).id(),last.get(0).id());
		assertTrue(auction.searchPage(type,"",AuctionService.Sort.NEWEST,0,2,UUID.randomUUID()).isEmpty());
		assertTrue(auction.searchPage(type,"gold",AuctionService.Sort.NEWEST,0,2,seller).isEmpty());
		assertEquals(3000L,auction.searchPage(type,"",AuctionService.Sort.PRICE_DESC,0,2,null).get(0).price());
	}

	@Test
	void guildRolesVaultLevelAndCombatSafeKnightSummon() {
		UUID leader = UUID.randomUUID();
		UUID knight = UUID.randomUUID();
		economy.deposit(leader, "King", 20_000, "TEST", "seed");

		assertTrue(guilds.createGuild(leader, "King", "달빛기사단", "달빛").success());
		assertTrue(guilds.invitePlayer(leader, "King", knight).success());
		assertTrue(guilds.acceptInvite(knight, "Lancelot").success());

		// Promote to KNIGHT
		assertTrue(guilds.setRole(leader, knight, GuildService.GuildRole.KNIGHT).success());

		// Deposit to vault increases contribution & level
		assertTrue(guilds.depositVault(leader, "King", 10_000).success());
		var info = guilds.getGuildByPlayer(leader).orElseThrow();
		assertEquals(10_000, info.vaultBalance());
		assertTrue(info.level() >= 2);

		// Combat tag (20s) blocks knight summon and reports newly-entered state
		assertEquals(20_000L, CombatTagService.COMBAT_DURATION_MS);
		assertTrue(combat.tag(leader));
		assertFalse(combat.tag(leader));
		assertTrue(combat.remainingSeconds(leader) >= 19);
		assertFalse(guilds.requestKnightSummon(leader, "King", knight, "minecraft:overworld", 10, 64, 10, combat).success());
		combat.clear(leader);

		// Clean summon succeeds and cooldown prevents spam
		assertTrue(guilds.requestKnightSummon(leader, "King", knight, "minecraft:overworld", 10, 64, 10, combat).success());
		assertTrue(guilds.getPendingSummon(knight).isPresent());
		assertFalse(guilds.requestKnightSummon(leader, "King", knight, "minecraft:overworld", 10, 64, 10, combat).success());
		assertTrue(guilds.consumeSummon(knight).isPresent());
		assertTrue(guilds.consumeSummon(knight).isEmpty());
	}

	@Test
	void teamMaxLimitAndAutoLeaderHandoff() {
		UUID p1 = UUID.randomUUID();
		UUID p2 = UUID.randomUUID();
		UUID p3 = UUID.randomUUID();
		assertTrue(teams.createTeam(p1).success());
		assertTrue(teams.invite(p1, "P1", p2).success());
		assertTrue(teams.acceptInvite(p2).success());

		// Friendly-fire check helper
		assertTrue(teams.areTeammates(p1, p2));
		assertTrue(teams.areTeammates(p2, p1));
		assertFalse(teams.areTeammates(p1, p3));
		assertFalse(teams.areTeammates(p1, p1));

		// Leader disconnects -> auto handoff to p2
		var leaveRes = teams.leaveOrDisconnect(p1);
		assertTrue(leaveRes.success());
		assertEquals(p2, leaveRes.newLeaderUuid());
		assertEquals(p2, teams.getTeam(p2).orElseThrow().leaderUuid());
		assertFalse(teams.areTeammates(p1, p2));
	}

	@Test
	void playerSettingsDefaultsAndHomesPersistence() {
		UUID u = UUID.randomUUID();
		var def = settings.get(u);
		assertTrue(def.hpBarEnabled());
		assertTrue(def.resourcePackUi(), "Resource pack UI should be enabled by default");
		assertEquals(PlayerSettingsService.ChatChannel.ALL, def.chatChannel());

		settings.toggleHpBar(u);
		settings.setChatChannel(u, PlayerSettingsService.ChatChannel.GUILD);
		assertFalse(settings.get(u).hpBarEnabled());
		assertEquals(PlayerSettingsService.ChatChannel.GUILD, settings.get(u).chatChannel());

		for (int i = 1; i <= HomeTpaService.MAX_HOMES; i++) {
			assertTrue(teleport.saveHome(u, new HomeTpaService.SavedLocation("h" + i, "minecraft:overworld", i, 64, i, 0, 0)));
		}
		assertFalse(teleport.saveHome(u, new HomeTpaService.SavedLocation("overflow", "minecraft:overworld", 0, 64, 0, 0, 0)));
	}

	@Test
	void friendRequestAcceptDeclineRemoveAndMutualAutoAccept() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID c = UUID.randomUUID();

		// Self-request blocked
		assertFalse(friends.sendRequest(a, "Alice", a, "Alice").success());

		// Request -> duplicate blocked -> accept -> mutual friends
		assertTrue(friends.sendRequest(a, "Alice", b, "Bob").success());
		assertFalse(friends.sendRequest(a, "Alice", b, "Bob").success());
		assertEquals(1, friends.getIncomingRequests(b).size());

		assertTrue(friends.acceptRequest(b, "Bob", a).success());
		assertTrue(friends.areFriends(a, b));
		assertTrue(friends.areFriends(b, a));
		assertEquals(0, friends.getIncomingRequests(b).size());

		// Mutual request auto-accepts
		assertTrue(friends.sendRequest(a, "Alice", c, "Charlie").success());
		assertTrue(friends.sendRequest(c, "Charlie", a, "Alice").success());
		assertTrue(friends.areFriends(a, c));

		// Remove removes both sides
		assertTrue(friends.removeFriend(a, b).success());
		assertFalse(friends.areFriends(a, b));
		assertFalse(friends.areFriends(b, a));
	}

	@Test
	void adminBalanceResetMarketResetAuditLogAndDisbandGuild() {
		UUID u = UUID.randomUUID();
		economy.deposit(u, "TestUser", 50_000, "TEST", "seed");
		assertTrue(economy.setBalance(u, "TestUser", 7777L, "ADMIN", "reset"));
		assertEquals(7777L, economy.getBalance(u));
		assertFalse(economy.getRecentAuditLogs(5).isEmpty());

		// Market reset restores base price
		MarketItem diamond = market.findByKey("diamond").orElseThrow();
		economy.deposit(u, "TestUser", 500_000, "TEST", "seed");
		market.buyFromServer(u, "TestUser", "diamond", 32);
		assertTrue(market.getQuote(diamond, u).buyPrice() > diamond.basePrice());
		assertTrue(market.resetAllPricesToBase() >= 30);
		assertEquals(diamond.basePrice(), market.getQuote(diamond, u).buyPrice());

		// Admin guild disband
		assertTrue(guilds.createGuild(u, "TestUser", "문제길드", "문제").success());
		assertTrue(guilds.adminDisbandGuild("문제길드").success());
		assertTrue(guilds.getGuildByPlayer(u).isEmpty());
	}

	@Test
	void adminTitleCreateGrantEquipRevokeAndDelete() {
		UUID p = UUID.randomUUID();
		assertTrue(titles.listAllTitles().size() >= 4);

		// Create custom title
		assertTrue(titles.createTitle("luna", "달빛요정", "#F472B6").success());
		assertTrue(titles.grantTitle(p, "luna", true).success());
		var eq = titles.getEquippedTitle(p).orElseThrow();
		assertEquals("달빛요정", eq.displayText());
		assertEquals(0xF472B6, eq.rgb());

		// Unequip & re-equip
		titles.unequipTitle(p);
		assertTrue(titles.getEquippedTitle(p).isEmpty());
		assertTrue(titles.equipTitle(p, "luna").success());
		assertTrue(titles.getEquippedTitle(p).isPresent());

		// Revoke & delete
		assertTrue(titles.revokeTitle(p, "luna").success());
		assertTrue(titles.getEquippedTitle(p).isEmpty());
		assertTrue(titles.deleteTitle("luna").success());
	}

	@Test
	void bountyPlacementStackingAntiFarmingAndAtomicClaim() {
		UUID issuer1 = UUID.randomUUID();
		UUID issuer2 = UUID.randomUUID();
		UUID target = UUID.randomUUID();
		UUID teammate = UUID.randomUUID();
		UUID guildmate = UUID.randomUUID();
		UUID friend = UUID.randomUUID();
		UUID hunter = UUID.randomUUID();

		economy.deposit(issuer1, "Issuer1", 50_000, "TEST", "seed");
		economy.deposit(issuer2, "Issuer2", 50_000, "TEST", "seed");
		economy.deposit(target, "Target", 20_000, "TEST", "seed");

		// Reject self-bounty, below min, negative, and Long.MAX_VALUE overflow
		assertFalse(bounties.placeBounty(issuer1, "Issuer1", issuer1, "Issuer1", 2_000).success());
		assertFalse(bounties.placeBounty(issuer1, "Issuer1", target, "Target", 999).success());
		assertFalse(bounties.placeBounty(issuer1, "Issuer1", target, "Target", -5_000).success());
		assertFalse(bounties.placeBounty(issuer1, "Issuer1", target, "Target", Long.MAX_VALUE).success());

		assertFalse(bounties.placeBounty(issuer1, "Issuer1", target, "Target", 2_000).success());
		assertTrue(guilds.createGuild(issuer1, "Issuer1", "IssuerGuild1", "I1").success());
		assertTrue(guilds.createGuild(issuer2, "Issuer2", "IssuerGuild2", "I2").success());
		// Valid placement charges 5% fee on top (2,000 + 100 = 2,100)
		long balBefore = economy.getBalance(issuer1);
		var p1 = bounties.placeBounty(issuer1, "Issuer1", target, "Target", 2_000);
		assertTrue(p1.success());
		assertEquals(2_000L, p1.newTotal());
		assertEquals(100L, p1.feePaid());
		assertEquals(balBefore - 2_100L, economy.getBalance(issuer1));

		// Cooldown blocks immediate second placement by same issuer
		assertFalse(bounties.placeBounty(issuer1, "Issuer1", target, "Target", 1_000).success());

		// Stacking by second issuer works
		var p2 = bounties.placeBounty(issuer2, "Issuer2", target, "Target", 3_000);
		assertTrue(p2.success());
		assertEquals(5_000L, p2.newTotal());
		assertEquals(5_000L, bounties.getBounty(target).orElseThrow().totalAmount());

		// Anti-farming: self, teammate, guildmate, friend all blocked
		assertFalse(bounties.claimOnKill(target, "Target", target, "Target").claimed());

		teams.createTeam(target);
		teams.invite(target, "Target", teammate);
		teams.acceptInvite(teammate);
		assertFalse(bounties.claimOnKill(teammate, "Teammate", target, "Target").claimed());

		guilds.createGuild(target, "Target", "현상금길드", "현상");
		guilds.invitePlayer(target, "Target", guildmate);
		guilds.acceptInvite(guildmate, "Guildmate");
		assertFalse(bounties.claimOnKill(guildmate, "Guildmate", target, "Target").claimed());

		friends.sendRequest(target, "Target", friend, "Friend");
		friends.acceptRequest(friend, "Friend", target);
		assertFalse(bounties.claimOnKill(friend, "Friend", target, "Target").claimed());

		// Bounty still intact after blocked claims
		assertEquals(5_000L, bounties.getBounty(target).orElseThrow().totalAmount());

		// Legitimate hunter claims atomically; second claim returns false (no double-claim)
		var claim1 = bounties.claimOnKill(hunter, "Hunter", target, "Target");
		assertTrue(claim1.claimed());
		assertEquals(5_000L, claim1.amount());
		assertEquals(EconomyService.STARTING_BALANCE + 5_000L, economy.getBalance(hunter));
		assertTrue(bounties.getBounty(target).isEmpty());

		var claim2 = bounties.claimOnKill(hunter, "Hunter", target, "Target");
		assertFalse(claim2.claimed());
		assertEquals(EconomyService.STARTING_BALANCE + 5_000L, economy.getBalance(hunter));
	}

	@Test
	void guildVaultBuffsPermissionsCooldownDuplicateAndInsufficientVault() {
		UUID leader = UUID.randomUUID();
		UUID knight = UUID.randomUUID();
		UUID member = UUID.randomUUID();
		economy.deposit(leader, "Leader", 50_000, "TEST", "seed");

		assertTrue(guilds.createGuild(leader, "Leader", "버프길드", "버프").success());
		assertTrue(guilds.invitePlayer(leader, "Leader", knight).success());
		assertTrue(guilds.acceptInvite(knight, "Knight").success());
		assertTrue(guilds.setRole(leader, knight, GuildService.GuildRole.KNIGHT).success());
		assertTrue(guilds.invitePlayer(leader, "Leader", member).success());
		assertTrue(guilds.acceptInvite(member, "Member").success());

		// Insufficient vault balance rejected
		assertFalse(guilds.activateBuff(leader, "Leader", GuildService.GuildBuffType.HASTE).success());

		// Deposit 5,000 into vault
		assertTrue(guilds.depositVault(leader, "Leader", 5_000).success());
		long guildId = guilds.getGuildByPlayer(leader).orElseThrow().id();

		// Regular MEMBER cannot activate buff
		assertFalse(guilds.activateBuff(member, "Member", GuildService.GuildBuffType.HASTE).success());

		// KNIGHT activates HASTE (cost 3,000) -> vault becomes 2,000
		var act1 = guilds.activateBuff(knight, "Knight", GuildService.GuildBuffType.HASTE);
		assertTrue(act1.success());
		assertEquals(2_000L, guilds.getGuildByPlayer(leader).orElseThrow().vaultBalance());
		assertEquals(1, guilds.getActiveBuffs(guildId).size());
		assertTrue(guilds.getBuffCooldownRemainingMs(guildId) > 0);

		// Cooldown blocks another buff immediately
		assertTrue(guilds.depositVault(leader, "Leader", 10_000).success());
		assertFalse(guilds.activateBuff(leader, "Leader", GuildService.GuildBuffType.SPEED).success());

		// Even after cooldown expires, duplicate activation of already-active HASTE is blocked
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guild_buff_cooldowns WHERE guild_id = ?")) {
				ps.setLong(1, guildId);
				ps.executeUpdate();
			}
		});
		long vaultBeforeDup = guilds.getGuildByPlayer(leader).orElseThrow().vaultBalance();
		assertFalse(guilds.activateBuff(leader, "Leader", GuildService.GuildBuffType.HASTE).success());
		assertEquals(vaultBeforeDup, guilds.getGuildByPlayer(leader).orElseThrow().vaultBalance());

		// Different buff (SPEED, cost 2,500) succeeds once cooldown is clear
		var act2 = guilds.activateBuff(leader, "Leader", GuildService.GuildBuffType.SPEED);
		assertTrue(act2.success());
		assertEquals(vaultBeforeDup - GuildService.GuildBuffType.SPEED.cost, guilds.getGuildByPlayer(leader).orElseThrow().vaultBalance());
		assertEquals(2, guilds.getActiveBuffs(guildId).size());
	}

	@Test
	void dailyCheckIn7DayStreakAndDailyQuestsAndAllBonusAndAntiExploit() {
		UUID p = UUID.randomUUID();
		economy.ensureAccount(p, "LunaFan");

		// Day 1 check-in succeeds
		var d1 = quests.checkIn(p, "LunaFan");
		assertTrue(d1.success());
		assertEquals(1, d1.newStreak());
		assertEquals(QuestService.STREAK_REWARDS[0], d1.moneyReward());
		assertFalse(d1.grantedTicket());
		assertFalse(d1.grantedTitle());

		// Duplicate same-day check-in blocked
		assertFalse(quests.checkIn(p, "LunaFan").success());

		// Simulate 6-day streak ending yesterday -> today is Day 7
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement(
				"UPDATE player_checkin SET last_day_key = ?, streak = 6, total_days = 6 WHERE uuid = ?")) {
				ps.setString(1, QuestService.yesterdayKey());
				ps.setString(2, p.toString());
				ps.executeUpdate();
			}
		});
		var d7 = quests.checkIn(p, "LunaFan");
		assertTrue(d7.success());
		assertEquals(7, d7.newStreak());
		assertEquals(QuestService.STREAK_REWARDS[6], d7.moneyReward());
		assertTrue(d7.grantedTicket());
		assertTrue(d7.grantedTitle());
		assertEquals(1, gacha.getStats(p).freeTickets());
		assertTrue(titles.getOwnedTitles(p).stream().anyMatch(ot -> ot.def().key().equals("luna_devotee")));

		// Anti-exploit block-place LRU
		BlockPos pos = new BlockPos(10, 64, -20);
		quests.markPlayerPlaced("minecraft:overworld", pos);
		assertTrue(quests.consumeIfPlayerPlaced("minecraft:overworld", pos));
		assertFalse(quests.consumeIfPlayerPlaced("minecraft:overworld", pos));

		// 3 Daily Quests progress, claim, double-claim block, and all-3 bonus
		List<QuestService.DailyQuest> todayQuests = quests.getTodayQuests(p);
		assertEquals(3, todayQuests.size());

		// Cannot claim incomplete quest or all-bonus yet
		assertFalse(quests.claimQuest(p, "LunaFan", 0).success());
		assertFalse(quests.claimAllBonus(p, "LunaFan").success());

		for (QuestService.DailyQuest q : todayQuests) {
			var completed = quests.recordProgress(p, q.type(), q.target());
			assertEquals(1, completed.size());
			var claim = quests.claimQuest(p, "LunaFan", q.slot());
			assertTrue(claim.success());
			assertEquals(q.rewardMoney(), claim.rewardMoney());
			// Double-claim blocked
			assertFalse(quests.claimQuest(p, "LunaFan", q.slot()).success());
		}

		// All-3-complete bonus succeeds once, blocked second time
		assertEquals(3, quests.getCompletedCount(p));
		var bonus1 = quests.claimAllBonus(p, "LunaFan");
		assertTrue(bonus1.success());
		assertEquals(QuestService.ALL_COMPLETE_BONUS, bonus1.rewardMoney());
		assertTrue(quests.isAllBonusClaimed(p));
		assertFalse(quests.claimAllBonus(p, "LunaFan").success());
	}

	@Test
	void gachaCostsFreeTicketHardPityDuplicateTitleAndMailboxDelivery() {
		// 1. Insufficient balance rejected (and does not lock cooldown)
		UUID broke = UUID.randomUUID();
		economy.ensureAccount(broke, "Broke"); // starts below 30,000
		assertFalse(gacha.pull(broke, "Broke", 1, true).success());
		economy.deposit(broke, "Broke", GachaService.SINGLE_COST, "TEST", "topup"); // now sufficient
		var singleOk = gacha.pull(broke, "Broke", 1, true);
		assertTrue(singleOk.success(), "Failed balance check should not trigger cooldown");
		assertEquals(1, singleOk.entries().size());
		assertEquals(1, singleOk.stats().totalPulls());

		// 2. 5x pull costs 140,000 달빛
		UUID whale = UUID.randomUUID();
		economy.deposit(whale, "Whale", GachaService.MULTI_COST, "TEST", "seed");
		var multi = gacha.pull(whale, "Whale", 5, false);
		assertTrue(multi.success());
		assertEquals(5, multi.entries().size());
		assertFalse(multi.usedTicket());
		// Verify mailbox delivery for any ITEM rewards
		long mailRewards = multi.entries().stream().mapToLong(e -> e.mailIds().size()).sum();
		assertEquals(mailRewards, auction.getUnclaimedMail(whale).size());

		// 3. Free ticket usage (0 money deducted) + 90-pull hard SSR pity guarantee
		UUID pityPlayer = UUID.randomUUID();
		economy.ensureAccount(pityPlayer, "PityUser");
		long startBal = economy.getBalance(pityPlayer);
		// Pre-grant SSR title to verify duplicate cashback if title rolls, and set pity=89 + 1 free ticket
		titles.grantTitle(pityPlayer, "moonlight_blessed", false);
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_gacha_stats (uuid, pity_count, total_pulls, free_tickets, updated_at)
				VALUES (?, 89, 89, 1, ?)
			""")) {
				ps.setString(1, pityPlayer.toString());
				ps.setLong(2, System.currentTimeMillis());
				ps.executeUpdate();
			}
		});
		var pityRes = gacha.pull(pityPlayer, "PityUser", 1, true);
		assertTrue(pityRes.success());
		assertTrue(pityRes.usedTicket());
		assertEquals(0, pityRes.stats().freeTickets());
		assertEquals(0, pityRes.stats().pityCount(), "Pity must reset to 0 on SSR");
		assertEquals(90, pityRes.stats().totalPulls());
		var entry = pityRes.entries().get(0);
		assertEquals(GachaService.Rarity.SSR, entry.rarity());
		assertTrue(entry.pityTriggered());
		assertTrue(economy.getBalance(pityPlayer) >= startBal, "Free ticket must not deduct balance");
		if (entry.key().equals("title_moonlight")) {
			assertTrue(entry.duplicateTitleCashback());
			assertEquals(10_000L, entry.moneyAwarded());
		}

		// 4. Deterministic verification of duplicate title cashback & safe mailbox claim
		boolean observedDupTitle = false;
		boolean observedMailItem = false;
		for (int attempt = 0; attempt < 100 && (!observedDupTitle || !observedMailItem); attempt++) {
			UUID u = UUID.randomUUID();
			economy.ensureAccount(u, "Tester" + attempt);
			titles.grantTitle(u, "moonlight_blessed", false);
			db.inTransactionVoid(conn -> {
				try (PreparedStatement ps = conn.prepareStatement("""
					INSERT INTO player_gacha_stats (uuid, pity_count, total_pulls, free_tickets, updated_at)
					VALUES (?, 89, 89, 1, ?)
				""")) {
					ps.setString(1, u.toString());
					ps.setLong(2, System.currentTimeMillis());
					ps.executeUpdate();
				}
			});
			var out = gacha.pull(u, "Tester" + attempt, 1, true);
			assertTrue(out.success());
			var e = out.entries().get(0);
			assertEquals(GachaService.Rarity.SSR, e.rarity());
			if (e.key().equals("title_moonlight")) {
				assertTrue(e.duplicateTitleCashback());
				assertEquals(10_000L, e.moneyAwarded());
				assertEquals(EconomyService.STARTING_BALANCE + 10_000L, economy.getBalance(u));
				observedDupTitle = true;
			}
			if (e.mailId() > 0) {
				var claimed = auction.claimMail(e.mailId(), u);
				assertNotNull(claimed);
				assertNull(auction.claimMail(e.mailId(), u), "Mail item must not be double-claimed");
				observedMailItem = true;
			}
		}
		assertTrue(observedDupTitle, "Duplicate SSR title cashback must trigger");
		assertTrue(observedMailItem, "SSR item reward must be safely delivered via mailbox");
	}

	@Test
	void sidebarEnabledSettingToggleAndPersistence() {
		UUID u = UUID.randomUUID();
		assertTrue(settings.get(u).sidebarEnabled(), "Sidebar should be ON by default");

		settings.toggleSidebar(u);
		assertFalse(settings.get(u).sidebarEnabled());

		// Fresh service instance reads persisted value from SQLite (bypasses in-memory cache)
		PlayerSettingsService fresh = new PlayerSettingsService(db);
		assertFalse(fresh.get(u).sidebarEnabled(), "sidebarEnabled=false must persist in SQLite");

		fresh.toggleSidebar(u);
		assertTrue(new PlayerSettingsService(db).get(u).sidebarEnabled(), "sidebarEnabled=true must persist in SQLite");
	}

	@Test
	void vaultServiceSequentialUnlocksCostsAndMaxPageCap() {
		UUID p = UUID.randomUUID();
		economy.ensureAccount(p, "VaultOwner"); // starts at 1,000

		// Default 1 unlocked page
		assertEquals(1, vaults.getUnlockedPages(p));

		// Insufficient balance for page 2 (needs 5,000) rejected
		var fail = vaults.unlockNextPage(p, "VaultOwner");
		assertFalse(fail.success());
		assertEquals(1, fail.newUnlockedPages());
		assertEquals(EconomyService.STARTING_BALANCE, economy.getBalance(p));

		// Fund exact total cost for pages 2..5: 5k + 15k + 30k + 50k = 100,000
		economy.deposit(p, "VaultOwner", 100_000L, "TEST", "seed");
		long expectedBal = EconomyService.STARTING_BALANCE + 100_000L;

		for (int targetPage = 2; targetPage <= VaultService.MAX_PAGES; targetPage++) {
			long cost = VaultService.PAGE_COSTS[targetPage - 1];
			var res = vaults.unlockNextPage(p, "VaultOwner");
			assertTrue(res.success(), "Unlocking page " + targetPage + " should succeed");
			assertEquals(targetPage, res.newUnlockedPages());
			assertEquals(targetPage, vaults.getUnlockedPages(p));
			expectedBal -= cost;
			assertEquals(expectedBal, economy.getBalance(p));
		}

		// Max page cap (already 5/5) rejected without deducting money
		var capFail = vaults.unlockNextPage(p, "VaultOwner");
		assertFalse(capFail.success());
		assertEquals(VaultService.MAX_PAGES, capFail.newUnlockedPages());
		assertEquals(expectedBal, economy.getBalance(p));
	}

	@Test
	void skillServiceXpLevelUpMaxCapDailyBonusCapAndLeaderboard() {
		UUID miner = UUID.randomUUID();
		UUID farmer = UUID.randomUUID();
		economy.ensureAccount(miner, "MasterMiner");
		economy.ensureAccount(farmer, "CasualFarmer");

		// Initial state: all 4 skills at Lv.1
		var initial = skills.getPlayerSkills(miner);
		assertEquals(4, initial.size());
		assertTrue(initial.stream().allMatch(s -> s.level() == 1 && s.xp() == 0));

		// Grant 100 XP -> Lv.1 -> Lv.2, reward = 2 * 50 = 100 달빛
		long balBefore = economy.getBalance(miner);
		var g1 = skills.grantXpCore(miner, "MasterMiner", SkillService.SkillType.MINING, 100, false);
		assertTrue(g1.leveledUp());
		assertEquals(2, g1.newLevel());
		assertEquals(100L, g1.levelUpReward());
		assertEquals(0L, g1.procBonus());
		assertEquals(balBefore + 100L, economy.getBalance(miner));

		// Massive XP push to hit MAX_LEVEL (50) cap cleanly
		var gMax = skills.grantXpCore(miner, "MasterMiner", SkillService.SkillType.MINING, 200_000, false);
		assertTrue(gMax.leveledUp());
		assertEquals(SkillService.MAX_LEVEL, gMax.newLevel());
		assertTrue(gMax.levelUpReward() > 0L);

		// Further XP at Lv.50 does not level up or pay level-up reward
		var gAfterMax = skills.grantXpCore(miner, "MasterMiner", SkillService.SkillType.MINING, 5_000, false);
		assertFalse(gAfterMax.leveledUp());
		assertEquals(SkillService.MAX_LEVEL, gAfterMax.newLevel());
		assertEquals(0L, gAfterMax.levelUpReward());
		var miningProg = skills.getPlayerSkills(miner).stream()
			.filter(s -> s.type() == SkillService.SkillType.MINING).findFirst().orElseThrow();
		assertEquals(SkillService.MAX_LEVEL, miningProg.level());
		assertEquals(0, miningProg.xp());

		// Daily proc bonus cap (5,000 달빛/day): at Lv.50 each proc gives 100 달빛 -> 50 procs fill cap, 51st gives 0
		long totalProc = 0L;
		for (int i = 0; i < 60; i++) {
			var pRes = skills.grantXpCore(miner, "MasterMiner", SkillService.SkillType.MINING, 10, true);
			totalProc += pRes.procBonus();
		}
		assertEquals(SkillService.DAILY_BONUS_CAP, totalProc);
		assertEquals(SkillService.DAILY_BONUS_CAP, skills.getTodayBonusEarned(miner));
		assertEquals(0L, skills.grantXpCore(miner, "MasterMiner", SkillService.SkillType.MINING, 10, true).procBonus());

		// Top skill leaderboard ranks miner (total Lv = 50 + 3 = 53) ahead of farmer (total Lv = 2 + 3 = 5)
		skills.grantXpCore(farmer, "CasualFarmer", SkillService.SkillType.FARMING, 100, false);
		var top = skills.getTopSkillPlayers(10);
		assertEquals(2, top.size());
		assertEquals("MasterMiner", top.get(0).name());
		assertEquals(53, top.get(0).totalLevel());
		assertEquals("CasualFarmer", top.get(1).name());
		assertEquals(5, top.get(1).totalLevel());
	}

	@Test
	void hallOfFameTopCheckInStreaksAndTopGuilds() {
		// 1. Check-in streak leaderboard
		UUID p1 = UUID.randomUUID();
		UUID p2 = UUID.randomUUID();
		economy.ensureAccount(p1, "StreakKing");
		economy.ensureAccount(p2, "Newbie");
		quests.checkIn(p1, "StreakKing");
		quests.checkIn(p2, "Newbie");
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement(
				"UPDATE player_checkin SET streak = 7, total_days = 14 WHERE uuid = ?")) {
				ps.setString(1, p1.toString());
				ps.executeUpdate();
			}
		});
		var topCheckIn = quests.getTopCheckInStreaks(10);
		assertEquals(2, topCheckIn.size());
		assertEquals("StreakKing", topCheckIn.get(0).name());
		assertEquals(7, topCheckIn.get(0).streak());
		assertEquals(14, topCheckIn.get(0).totalDays());
		assertEquals("Newbie", topCheckIn.get(1).name());

		// 2. Guild leaderboard
		UUID l1 = UUID.randomUUID();
		UUID l2 = UUID.randomUUID();
		UUID m1 = UUID.randomUUID();
		economy.deposit(l1, "AlphaLeader", 50_000L, "TEST", "seed");
		economy.deposit(l2, "BetaLeader", 50_000L, "TEST", "seed");
		assertTrue(guilds.createGuild(l1, "AlphaLeader", "알파길드", "알파").success());
		assertTrue(guilds.createGuild(l2, "BetaLeader", "베타길드", "베타").success());
		assertTrue(guilds.invitePlayer(l1, "AlphaLeader", m1).success());
		assertTrue(guilds.acceptInvite(m1, "AlphaMember").success());
		assertTrue(guilds.depositVault(l1, "AlphaLeader", 25_000L).success());
		assertTrue(guilds.depositVault(l2, "BetaLeader", 5_000L).success());

		var topGuilds = guilds.getTopGuilds(10);
		assertEquals(2, topGuilds.size());
		assertEquals("알파길드", topGuilds.get(0).name());
		assertEquals(2, topGuilds.get(0).memberCount());
		assertEquals(25_000L, topGuilds.get(0).vaultBalance());
		assertEquals("베타길드", topGuilds.get(1).name());
		assertEquals(1, topGuilds.get(1).memberCount());
	}

	@Test
	void afkAndWelcomeAtomicOneTimeClaimAndAfkToggle() {
		UUID u = UUID.randomUUID();

		// Atomic 1-time welcome kit claim
		assertTrue(afkWelcome.claimWelcomeOnce(u), "First welcome claim must succeed");
		assertFalse(afkWelcome.claimWelcomeOnce(u), "Second welcome claim must be ignored");
		assertFalse(new AfkAndWelcomeService(db, auction, null).claimWelcomeOnce(u), "Welcome claim must persist in SQLite");

		// AFK state toggle & quit cleanup
		assertFalse(afkWelcome.isAfk(u));
		assertTrue(afkWelcome.toggleAfkState(u));
		assertTrue(afkWelcome.isAfk(u));
		assertFalse(afkWelcome.toggleAfkState(u));
		assertFalse(afkWelcome.isAfk(u));

		assertTrue(afkWelcome.toggleAfkState(u));
		afkWelcome.onPlayerQuit(u);
		assertFalse(afkWelcome.isAfk(u), "Quit must clear AFK state");
	}

	@Test
	void resourcePackZipIntegrityCheck() throws Exception {
		Path zipPath = Path.of("resourcepack/DalMarket-ResourcePack-26.3.zip");
		assertTrue(Files.exists(zipPath), "Resource pack ZIP must exist");
		try (ZipFile zf = new ZipFile(zipPath.toFile())) {
			assertNotNull(zf.getEntry("pack.mcmeta"));
			assertNotNull(zf.getEntry("assets/dalmarket/font/ui.json"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_hub_r0c0.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_hub_r3c3.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_shop_r0c0.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_confirm_r2c3.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_friends_r0c0.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_trade_r0c0.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_trade_r3c3.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_vault_r0c0.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_vault_r3c3.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_gacha_r0c0.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/gui/gui_gacha_r3c3.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/items/ui/icon_shop.json"));
			assertNotNull(zf.getEntry("assets/dalmarket/items/ui/icon_summon.json"));
			assertNotNull(zf.getEntry("assets/dalmarket/items/ui/icon_friend.json"));
			assertNotNull(zf.getEntry("assets/dalmarket/items/ui/ach_angel_heart_max.json"));
			assertNotNull(zf.getEntry("assets/angel/models/item/heart_2d.json"));
			assertNotNull(zf.getEntry("assets/angel/textures/item/heart_2d.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/items/ui/ach_warden_barehand.json"));
			assertNotNull(zf.getEntry("assets/dalmarket/items/ui/ach_all_legend.json"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/item/ui/ach_all_legend.png"));
			assertNotNull(zf.getEntry("assets/angel/items/heart_3d.json"));
			assertNotNull(zf.getEntry("assets/angel/models/item/heart_3d.json"));
			assertNotNull(zf.getEntry("assets/angel/textures/item/heart_3d_layer0.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/font/badge_admin.png"));
			assertNotNull(zf.getEntry("assets/dalmarket/textures/font/glyph_heart.png"));
		}
	}

	@Test
	void dynamicMarketSteppedSlippageBulkBuyAndMaxLimitRejection() {
		UUID whale = UUID.randomUUID();
		economy.deposit(whale, "BulkWhale", 50_000_000L, "TEST", "seed");

		MarketItem coal = market.findByKey("coal").orElseThrow();
		long baseBuy = market.getQuote(coal, whale).buyPrice();
		assertEquals(coal.basePrice(), baseBuy);

		// Reject > 10,000 units and non-positive counts
		assertFalse(market.buyFromServer(whale, "BulkWhale", "coal", DynamicMarketService.MAX_BULK_COUNT + 1).success());
		assertFalse(market.sellToServer(whale, "BulkWhale", "coal", DynamicMarketService.MAX_BULK_COUNT + 1).success());
		assertFalse(market.buyFromServer(whale, "BulkWhale", "coal", 0).success());
		assertFalse(market.buyFromServer(whale, "BulkWhale", "coal", -50).success());

		// Bulk buy 1,000 units uses 64-unit stepped slippage -> costs strictly more than flat baseBuy * 1000
		long balBefore = economy.getBalance(whale);
		var bulkRes = market.buyFromServer(whale, "BulkWhale", "coal", 1_000);
		assertTrue(bulkRes.success());
		assertEquals(1_000, bulkRes.count());
		assertTrue(bulkRes.totalMoney() > baseBuy * 1_000L, "Stepped slippage must exceed flat base price * 1000");
		assertTrue(bulkRes.newBuyPrice() > baseBuy);
		assertTrue(bulkRes.newBuyPrice() <= coal.maxPrice());
		assertEquals(balBefore - bulkRes.totalMoney(), economy.getBalance(whale));
	}

	@Test
	void permanentLevelXpProgressionMultiLevelUpSetLevelAndLeaderboard() {
		UUID p1 = UUID.randomUUID();
		UUID p2 = UUID.randomUUID();

		// Starts at Lv.1 with 0 XP
		assertEquals(1, permLevels.getLevel(p1));
		assertEquals(250, PermanentLevelService.requiredXp(1));
		assertEquals(500, PermanentLevelService.requiredXp(2));
		assertEquals(750, PermanentLevelService.requiredXp(3));

		// Single XP grant of 1,600 crosses Lv.1 (250) + Lv.2 (500) + Lv.3 (750) = 1,500 -> Lv.4 with 100 XP
		var st1 = permLevels.addXpCore(p1, "HeroA", 1_600);
		assertEquals(4, st1.level());
		assertEquals(100, st1.xp());
		assertEquals(1_600L, st1.totalXp());

		// setLevel clamps to [1, MAX_LEVEL]
		assertEquals(1, permLevels.setLevel(p2, "HeroB", -10).level());
		assertEquals(PermanentLevelService.MAX_LEVEL, permLevels.setLevel(p2, "HeroB", 5_000).level());
		assertEquals(250, permLevels.setLevel(p2, "HeroB", 250).level());

		// Leaderboard ranks HeroB (Lv.250) above HeroA (Lv.4)
		var top = permLevels.getTopLevels(5);
		assertEquals(2, top.size());
		assertEquals("HeroB", top.get(0).name());
		assertEquals(250, top.get(0).level());
		assertEquals("HeroA", top.get(1).name());
		assertEquals(4, top.get(1).level());
	}

	@Test
	void achievementBuiltinsDynamicCrudAtomicUnlockAndTitleJoinAnnounce() {
		UUID player = UUID.randomUUID();
		economy.ensureAccount(player, "Achiever");

		// 3 built-in achievements exist and cannot be deleted
		assertTrue(achievements.getByKey(AchievementService.ACH_WARDEN_BAREHAND).isPresent());
		assertTrue(achievements.getByKey(AchievementService.ACH_NETHERITE_BEACON).isPresent());
		assertTrue(achievements.getByKey(AchievementService.ACH_WEALTH_10M).isPresent());
		assertFalse(achievements.delete(AchievementService.ACH_WARDEN_BAREHAND).success());
		assertFalse(achievements.delete(AchievementService.ACH_NETHERITE_BEACON).success());
		assertFalse(achievements.delete(AchievementService.ACH_WEALTH_10M).success());

		// Built-in legendary titles have joinAnnounce = true; custom title joinAnnounce toggle works
		assertTrue(titles.getTitleDef("warden_barehand").orElseThrow().joinAnnounce());
		assertTrue(titles.createTitle("legend_ev", "이벤트 전설", "#C084FC", true).success());
		assertTrue(titles.getTitleDef("legend_ev").orElseThrow().joinAnnounce());
		assertTrue(titles.setJoinAnnounce("legend_ev", false).success());
		assertFalse(titles.getTitleDef("legend_ev").orElseThrow().joinAnnounce());

		// Dynamic admin create achievement
		assertTrue(achievements.create("dragon_slayer", "드래곤 슬레이어", "엔더 드래곤을 처치하세요!", "legend_ev", 50_000L, "minecraft:dragon_egg").success());
		assertTrue(achievements.getByKey("dragon_slayer").isPresent());

		// Atomic once-only unlock credits reward money & title once; second unlock returns empty without double payout
		long balBefore = economy.getBalance(player);
		var u1 = achievements.unlockCore(player, "Achiever", "dragon_slayer");
		assertTrue(u1.isPresent());
		assertEquals(balBefore + 50_000L, economy.getBalance(player));
		assertTrue(titles.getOwnedTitles(player).stream().anyMatch(ot -> ot.def().key().equals("legend_ev")));
		assertTrue(achievements.getUnlockedKeys(player).contains("dragon_slayer"));

		// Second unlock attempt (and after cache eviction) must be ignored
		assertTrue(achievements.unlockCore(player, "Achiever", "dragon_slayer").isEmpty());
		achievements.evictCache(player);
		assertTrue(achievements.unlockCore(player, "Achiever", "dragon_slayer").isEmpty());
		assertEquals(balBefore + 50_000L, economy.getBalance(player));

		// Dynamic admin delete works for custom achievement
		assertTrue(achievements.delete("dragon_slayer").success());
		assertTrue(achievements.getByKey("dragon_slayer").isEmpty());
	}

	@Test
	void expandedAchievementsLegendCapstoneAnd24hRevivePassive() {
		UUID hero = UUID.randomUUID();
		economy.ensureAccount(hero, "LegendHero");

		// All 12 required + 1 capstone built-in achievements exist and are protected from deletion
		for (String key : AchievementService.REQUIRED_FOR_LEGEND) {
			assertTrue(achievements.getByKey(key).isPresent(), "Missing built-in achievement: " + key);
			assertFalse(achievements.delete(key).success(), "Built-in achievement must not be deletable: " + key);
		}
		assertTrue(achievements.getByKey(AchievementService.ACH_ALL_LEGEND).isPresent());
		assertFalse(achievements.delete(AchievementService.ACH_ALL_LEGEND).success());
		assertTrue(titles.getTitleDef(AchievementService.TITLE_LEGEND_MASTER).isPresent());

		// Wither 1,000 kills
		achievements.recordWitherKillCore(hero, "LegendHero", 999);
		assertFalse(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_WITHER_1000));
		achievements.recordWitherKillCore(hero, "LegendHero", 1);
		assertTrue(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_WITHER_1000));

		// 5,000,000 blocks broken
		achievements.recordBlocksBrokenCore(hero, "LegendHero", 4_999_999L);
		assertFalse(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_MINE_5M));
		achievements.recordBlocksBrokenCore(hero, "LegendHero", 1L);
		assertTrue(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_MINE_5M));

		// Giant slayer (+10M higher fame ONLY, not lower!) & Killstreak 100 (reset on death)
		achievements.recordPvpKillCore(hero, "LegendHero", 20_000_000L, 5_000_000L); // victim lower -> must NOT unlock
		assertFalse(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_GIANT_SLAYER_10M));
		achievements.resetKillstreak(hero);
		assertEquals(0L, achievements.getStat(hero, AchievementService.STAT_PVP_KILLSTREAK));

		achievements.recordPvpKillCore(hero, "LegendHero", 5_000_000L, 15_000_000L); // victim +10M higher -> unlocks!
		assertTrue(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_GIANT_SLAYER_10M));
		for (int i = 0; i < 99; i++) {
			achievements.recordPvpKillCore(hero, "LegendHero", 100_000L, 100_000L);
		}
		assertTrue(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_KILLSTREAK_100));

		// Perm level 300
		achievements.checkPermLevel300Core(hero, "LegendHero", 299);
		assertFalse(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_PERM_LEVEL_300));
		achievements.checkPermLevel300Core(hero, "LegendHero", 300);
		assertTrue(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_PERM_LEVEL_300));

		// Unlock remaining required achievements -> automatically grants [전설] (all_legend + legend_master title)!
		assertFalse(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_ALL_LEGEND));
		for (String req : AchievementService.REQUIRED_FOR_LEGEND) {
			achievements.unlockCore(hero, "LegendHero", req);
		}
		assertTrue(achievements.getUnlockedKeys(hero).contains(AchievementService.ACH_ALL_LEGEND));
		assertTrue(titles.getOwnedTitles(hero).stream().anyMatch(ot -> ot.def().key().equals(AchievementService.TITLE_LEGEND_MASTER)));

		// [전설] revive passive: requires equipping legend_master
		assertFalse(achievements.hasLegendTitleEquipped(hero));
		assertFalse(achievements.consumeLegendReviveCore(hero));

		assertTrue(titles.equipTitle(hero, AchievementService.TITLE_LEGEND_MASTER).success());
		assertTrue(achievements.hasLegendTitleEquipped(hero));
		assertEquals(0L, achievements.getLegendReviveCooldownRemainingMs(hero));

		// First lethal hit consumes 24h cooldown and activates 5s invulnerability
		assertTrue(achievements.consumeLegendReviveCore(hero));
		assertTrue(achievements.isLegendInvulnerable(hero));
		assertTrue(achievements.getLegendReviveCooldownRemainingMs(hero) > 23L * 3600L * 1000L);

		// Second lethal hit while on 24h cooldown is blocked
		assertFalse(achievements.consumeLegendReviveCore(hero));
		assertEquals("준비 완료", AchievementService.formatCooldownShort(0L));
	}

	@Test
	void angelHeartPermanentHealthPersistenceAndCap() {
		AngelHeartService hearts = new AngelHeartService(db);
		UUID player = UUID.randomUUID();

		assertEquals(0, hearts.getBonusHearts(player));
		for (int i = 1; i <= AngelHeartService.MAX_BONUS_HEARTS; i++) {
			assertTrue(hearts.addBonusHeartCore(player), "Should allow heart #" + i);
			assertEquals(i, hearts.getBonusHearts(player));
		}
		// Exceeding max cap (+10 hearts) is blocked
		assertFalse(hearts.addBonusHeartCore(player));
		assertEquals(AngelHeartService.MAX_BONUS_HEARTS, hearts.getBonusHearts(player));

		// Persists across fresh service instance (simulates server restart)
		AngelHeartService fresh = new AngelHeartService(db);
		assertEquals(AngelHeartService.MAX_BONUS_HEARTS, fresh.getBonusHearts(player));
		assertEquals(3, fresh.setBonusHearts(player, 3));
		assertEquals(3, new AngelHeartService(db).getBonusHearts(player));
	}

	@Test
	void bountyFamePvpLevelGapBracketsUnderdogScalingExclusiveTitlesAndSoftcap() {
		UUID pLow1 = UUID.randomUUID();
		UUID pLow2 = UUID.randomUUID();
		UUID pHigh1 = UUID.randomUUID();
		UUID pHigh2 = UUID.randomUUID();
		UUID pUnderdog = UUID.randomUUID();
		UUID pGiant = UUID.randomUUID();

		// 1. Permanent level gap check: >100 blocked, <=100 allowed
		permLevels.setLevel(pLow1, "Low1", 10);
		permLevels.setLevel(pLow2, "Low2", 111); // gap 101 -> blocked
		bounties.setFame(pLow1, "Low1", 500_000L);
		bounties.setFame(pLow2, "Low2", 500_000L);
		var blocked = bounties.processPvpKill(pLow1, "Low1", pLow2, "Low2");
		assertFalse(blocked.validPvp());
		assertEquals(500_000L, bounties.getFame(pLow1));
		assertEquals(500_000L, bounties.getFame(pLow2));

		// Adjust to exact gap 100 -> allowed; equal fame <40M gives +30,000 / -10,000
		permLevels.setLevel(pLow2, "Low2", 110);
		var okLow = bounties.processPvpKill(pLow1, "Low1", pLow2, "Low2");
		assertTrue(okLow.validPvp());
		assertEquals(30_000L, okLow.fameGained());
		assertEquals(10_000L, okLow.fameLost());
		assertEquals(530_000L, bounties.getFame(pLow1));
		assertEquals(490_000L, bounties.getFame(pLow2));

		// 2. >=40M equal-fame PvP gives +30,000 / -30,000
		permLevels.setLevel(pHigh1, "High1", 200);
		permLevels.setLevel(pHigh2, "High2", 200);
		bounties.setFame(pHigh1, "High1", 50_000_000L);
		bounties.setFame(pHigh2, "High2", 50_000_000L);
		var okHigh = bounties.processPvpKill(pHigh1, "High1", pHigh2, "High2");
		assertTrue(okHigh.validPvp());
		assertEquals(30_000L, okHigh.fameGained());
		assertEquals(30_000L, okHigh.fameLost());

		// 3. Underdog difference scaling: low fame killing high fame gains > 30k & victim (>=40M) loses > 30k
		permLevels.setLevel(pUnderdog, "Underdog", 200);
		permLevels.setLevel(pGiant, "Giant", 200);
		bounties.setFame(pUnderdog, "Underdog", 100_000L);
		bounties.setFame(pGiant, "Giant", 60_000_000L);
		var underdogWin = bounties.processPvpKill(pUnderdog, "Underdog", pGiant, "Giant");
		assertTrue(underdogWin.validPvp());
		assertTrue(underdogWin.fameGained() > 30_000L, "Underdog should gain bonus fame (>30k)");
		assertTrue(underdogWin.fameLost() > 30_000L, "High-fame (>=40M) victim losing to underdog should lose >30k");

		// 4. Exclusive fame titles: #1 must have >= 10M fame for [✦ 절대자 ✦]
		// First verify a #1 player below 10M does NOT receive [✦ 절대자 ✦]
		BountyService freshBounties = new BountyService(db, economy, teams, guilds, friends);
		freshBounties.setTitles(titles);
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM player_fame")) {
				ps.executeUpdate();
			}
		});
		UUID sub10mTop1 = UUID.randomUUID();
		freshBounties.setFame(sub10mTop1, "Sub10M", 9_999_999L);
		assertTrue(freshBounties.getExclusiveFameTitle(sub10mTop1).isEmpty(), "#1 below 10M fame must not receive 절대자");
		freshBounties.setFame(sub10mTop1, "Sub10M", 10_000_000L);
		assertEquals("fame_absolute", freshBounties.getExclusiveFameTitle(sub10mTop1).orElseThrow().key());

		// #1 (>=10M) -> [✦ 절대자 ✦], #2 (>=100M) -> [✧ 검성 ✧], #3 (>=40M) -> [✦ 검황 ✦], <40M -> empty
		UUID rank1 = UUID.randomUUID();
		UUID rank2 = UUID.randomUUID();
		UUID rank3 = UUID.randomUUID();
		UUID normie = UUID.randomUUID();
		bounties.setFame(rank1, "AbsoluteOne", 200_000_000L);
		bounties.setFame(rank2, "SwordSaint", 120_000_000L);
		bounties.setFame(rank3, "SwordEmperor", 45_000_000L);
		bounties.setFame(normie, "Normie", 1_000_000L);

		assertEquals("fame_absolute", bounties.getExclusiveFameTitle(rank1).orElseThrow().key());
		assertEquals("fame_sword_saint", bounties.getExclusiveFameTitle(rank2).orElseThrow().key());
		assertEquals("fame_sword_emperor", bounties.getExclusiveFameTitle(rank3).orElseThrow().key());
		assertTrue(bounties.getExclusiveFameTitle(normie).isEmpty());

		// 5. Reserved fame titles cannot be manually granted, equipped, or deleted
		assertFalse(titles.grantTitle(normie, "fame_absolute", true).success());
		assertFalse(titles.equipTitle(normie, "fame_sword_saint").success());
		assertFalse(titles.deleteTitle("fame_sword_emperor").success());

		// 6. PvP damage scaling softcap bounds (<= +15% atk, <= -12% def)
		assertEquals(0.0, BountyService.atkBonusForFame(0L), 1e-9);
		assertEquals(0.0, BountyService.defReductionForFame(0L), 1e-9);
		assertTrue(BountyService.atkBonusForFame(10_000_000_000L) <= 0.15 + 1e-9);
		assertTrue(BountyService.defReductionForFame(10_000_000_000L) <= 0.12 + 1e-9);

		float maxBoosted = bounties.scalePvpDamage(rank1, UUID.randomUUID(), 10.0f);
		assertTrue(maxBoosted > 10.0f && maxBoosted <= 11.5001f, "Max atk scaling must be <= +15%");
		float maxReduced = bounties.scalePvpDamage(UUID.randomUUID(), rank1, 10.0f);
		assertTrue(maxReduced < 10.0f && maxReduced >= 8.7999f, "Max def scaling must be <= -12%");
		assertEquals(0.0f, bounties.scalePvpDamage(rank1, rank2, 0.0f));

		// 7. PvP combat teleport-only command blocklist check (general commands remain allowed)
		assertTrue(CombatTagService.isCommandBlockedInCombat("/tpa Friend"));
		assertTrue(CombatTagService.isCommandBlockedInCombat("tpaccept"));
		assertTrue(CombatTagService.isCommandBlockedInCombat("/back"));
		assertTrue(CombatTagService.isCommandBlockedInCombat("/홈"));
		assertTrue(CombatTagService.isCommandBlockedInCombat("/야생"));
		assertFalse(CombatTagService.isCommandBlockedInCombat("/메뉴"));
		assertFalse(CombatTagService.isCommandBlockedInCombat("/돈"));
		assertFalse(CombatTagService.isCommandBlockedInCombat("/w Friend hello"));
		assertFalse(CombatTagService.isCommandBlockedInCombat("/채팅 길드"));
	}

	@Test
	void adminWebServerLiveHttpAuthCookieAndApiEndpoints() throws Exception {
		int freePort;
		try (ServerSocket ss = new ServerSocket(0)) {
			freePort = ss.getLocalPort();
		}
		String token = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
		Path cfgPath = tempDir.resolve("web_admin.json");
		Files.writeString(cfgPath, """
			{
			  "enabled": true,
			  "bindHost": "127.0.0.1",
			  "port": %d,
			  "adminToken": "%s"
			}
			""".formatted(freePort, token), StandardCharsets.UTF_8);

		AdminWebServer web = new AdminWebServer(
			cfgPath, economy, market, guilds, titles, combat, bounties, achievements, permLevels, null, null
		);
		web.start(null);
		try {
			int port = web.getBoundPort();
			assertEquals(freePort, port);
			String base = "http://127.0.0.1:" + port;
			HttpClient client = HttpClient.newHttpClient();

			// 1. GET / -> 200 OK with security headers & XSS escaping helper
			var rootRes = client.send(HttpRequest.newBuilder(URI.create(base + "/")).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(200, rootRes.statusCode());
			assertEquals("DENY", rootRes.headers().firstValue("X-Frame-Options").orElse(""));
			assertTrue(rootRes.body().contains("escHtml"));

			// 2. Unauthenticated GET /api/overview -> 401
			var unauthRes = client.send(HttpRequest.newBuilder(URI.create(base + "/api/overview")).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(401, unauthRes.statusCode());

			// 3. POST /api/login with invalid token -> 401
			var badLogin = client.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString("{\"token\":\"wrong_token\"}")).build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(401, badLogin.statusCode());

			// 4. POST /api/login with valid token -> 200 + Set-Cookie (HttpOnly; SameSite=Strict)
			var goodLogin = client.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString("{\"token\":\"" + token + "\"}")).build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(200, goodLogin.statusCode());
			String setCookie = goodLogin.headers().firstValue("Set-Cookie").orElse("");
			assertTrue(setCookie.contains("dm_admin_session="), "Must set dm_admin_session cookie");
			assertTrue(setCookie.contains("HttpOnly"), "Cookie must be HttpOnly");
			assertTrue(setCookie.contains("SameSite=Strict"), "Cookie must be SameSite=Strict");
			String cookiePair = setCookie.split(";")[0].trim();

			// 5. Authenticated GET /api/titles & GET /api/achievements -> 200 OK
			var titlesRes = client.send(HttpRequest.newBuilder(URI.create(base + "/api/titles"))
				.header("Cookie", cookiePair).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(200, titlesRes.statusCode());
			assertTrue(titlesRes.body().contains("fame_absolute"));

			var achRes = client.send(HttpRequest.newBuilder(URI.create(base + "/api/achievements"))
				.header("Cookie", cookiePair).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(200, achRes.statusCode());
			assertTrue(achRes.body().contains("warden_barehand"));

			// 6. One-click LuckPerms-style /magic?t=... auto-login link: single-use 302 + session cookie
			String magicUrl = web.createMagicLoginUrl();
			assertNotNull(magicUrl);
			assertTrue(magicUrl.contains("/magic?t="));
			HttpClient noRedirect = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
			var magicRes = noRedirect.send(HttpRequest.newBuilder(URI.create(magicUrl)).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(302, magicRes.statusCode());
			assertEquals("/", magicRes.headers().firstValue("Location").orElse(""));
			String magicCookie = magicRes.headers().firstValue("Set-Cookie").orElse("").split(";")[0].trim();
			assertTrue(magicCookie.startsWith("dm_admin_session="));

			// Magic cookie works on authenticated API
			var magicAuthed = client.send(HttpRequest.newBuilder(URI.create(base + "/api/titles"))
				.header("Cookie", magicCookie).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(200, magicAuthed.statusCode());

			// Reusing the same magic link is rejected (401)
			var reuseRes = noRedirect.send(HttpRequest.newBuilder(URI.create(magicUrl)).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(401, reuseRes.statusCode());
		} finally {
			web.stop();
		}
	}
}


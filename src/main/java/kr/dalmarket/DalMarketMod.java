package kr.dalmarket;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.AuctionService;
import kr.dalmarket.economy.BountyService;
import kr.dalmarket.economy.DynamicMarketService;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.economy.GachaService;
import kr.dalmarket.economy.TradeSessionManager;
import kr.dalmarket.economy.VaultService;
import kr.dalmarket.gameplay.AchievementService;
import kr.dalmarket.gameplay.AfkAndWelcomeService;
import kr.dalmarket.gameplay.AngelHeartService;
import kr.dalmarket.gameplay.PermanentLevelService;
import kr.dalmarket.gameplay.QuestService;
import kr.dalmarket.gameplay.SkillService;
import kr.dalmarket.runtime.ChatAndRoleHandler;
import kr.dalmarket.runtime.DalMarketCommands;
import kr.dalmarket.runtime.ServerHudManager;
import kr.dalmarket.runtime.SidebarHudManager;
import kr.dalmarket.runtime.TeamHudAndWaypointManager;
import kr.dalmarket.social.CombatTagService;
import kr.dalmarket.social.FriendService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TeamService;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.teleport.HomeTpaService;
import kr.dalmarket.teleport.RtpService;
import kr.dalmarket.ui.DalMarketScreens;
import kr.dalmarket.ui.UiTheme;
import kr.dalmarket.web.AdminWebServer;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class DalMarketMod implements ModInitializer {
	public static final String MOD_ID = "dalmarket";
	public static final Logger LOGGER = LoggerFactory.getLogger("DalMarket");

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
	private ServerHudManager hud;
	private SidebarHudManager sidebar;
	private TeamHudAndWaypointManager teamHud;
	private ChatAndRoleHandler chat;
	private TradeSessionManager trades;
	private RtpService rtp;
	private VaultService vaults;
	private AfkAndWelcomeService afkWelcome;
	private SkillService skills;
	private AchievementService achievements;
	private PermanentLevelService permLevels;
	private AngelHeartService angelHearts;
	private AdminWebServer webAdmin;
	private DalMarketScreens screens;
	private kr.dalmarket.ui.LunaExtras extras;

	private final Map<UUID, Long> joinAnnounceCooldowns = new ConcurrentHashMap<>();
	private record DelayedJoinBanner(int triggerTick, UUID uuid, String titleKey, Component banner) {}
	private final java.util.List<DelayedJoinBanner> pendingJoinBanners = new java.util.concurrent.CopyOnWriteArrayList<>();
	private int schedulerTicks = 0;

	@Override
	public void onInitialize() {
		try {
			Path configDir = FabricLoader.getInstance().getConfigDir().resolve("dalmarket");
			Path dbPath = configDir.resolve("dalmarket.db");
			this.db = new DatabaseManager(dbPath);
			this.economy = new EconomyService(db);
			this.market = new DynamicMarketService(db, economy);
			this.auction = new AuctionService(db, economy);
			this.guilds = new GuildService(db, economy);
			this.teams = new TeamService();
			this.friends = new FriendService(db);
			this.titles = new TitleService(db);
			this.settings = new PlayerSettingsService(db);
			this.combat = new CombatTagService();
			this.teleport = new HomeTpaService(db);
			this.permLevels = new PermanentLevelService(db);
			this.bounties = new BountyService(db, economy, teams, guilds, friends);
			this.bounties.setPermanentLevels(permLevels);
			this.bounties.setTitles(titles);
			this.achievements = new AchievementService(db, economy, titles);
			this.angelHearts = new AngelHeartService(db, achievements);
			this.quests = new QuestService(db, economy, titles);
			this.gacha = new GachaService(db, economy, auction, titles);
			this.hud = new ServerHudManager(settings, guilds, titles, combat, bounties);
			this.sidebar = new SidebarHudManager(settings, economy, guilds, titles, quests, permLevels, bounties, achievements);
			this.teamHud = new TeamHudAndWaypointManager(teams, settings);
			this.chat = new ChatAndRoleHandler(settings, guilds, teams, titles, bounties);
			this.trades = new TradeSessionManager(db, economy, auction, settings, combat, sidebar);
			this.rtp = new RtpService(db, economy, combat, sidebar);
			this.vaults = new VaultService(db, economy, settings, combat, sidebar);
			this.afkWelcome = new AfkAndWelcomeService(db, auction, hud);
			this.hud.setAfkChecker(afkWelcome::isAfk);
			this.skills = new SkillService(db, economy, sidebar);
			this.webAdmin = new AdminWebServer(
				configDir.resolve("web_admin.json"),
				economy, market, guilds, titles, combat, bounties, achievements, permLevels, hud, sidebar
			);
			this.screens = new DalMarketScreens(
				economy, market, auction, guilds, teams, friends, titles, settings, combat, teleport,
				hud, chat, bounties, quests, gacha, sidebar, skills, achievements, permLevels
			);
			this.extras = new kr.dalmarket.ui.LunaExtras(db,auction);
			this.screens.connectFeatures(vaults,trades,extras);
		} catch (Exception e) {
			throw new RuntimeException("Failed to initialize DalMarket 6.0.2 SQLite core", e);
		}

		// 1. Register commands
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
			DalMarketCommands.register(
				dispatcher, economy, market, auction, guilds, teams, friends, titles, settings, combat,
				teleport, hud, chat, bounties, quests, gacha, sidebar, trades, rtp, vaults, afkWelcome,
				achievements, permLevels, webAdmin, screens
			)
		);

		// 2. Server lifecycle (disable locator bar + prune old quests/buffs + web admin + clean DB shutdown)
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			hud.disableLocatorBar(server);
			quests.pruneOldQuests(7);
			guilds.pruneExpiredBuffs();
			webAdmin.start(server);
			LOGGER.info("DalMarket (달빛상회) 6.0.2 ready on Minecraft 26.3!");
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			// Safe shutdown order: cancel trades -> flush open vaults -> stop web admin -> close SQLite DB
			try {
				if (trades != null) trades.cancelAllOnShutdown();
			} catch (Exception e) {
				LOGGER.error("Error cancelling active trades on shutdown", e);
			}
			try {
				if (vaults != null) vaults.flushAllOpenVaults();
			} catch (Exception e) {
				LOGGER.error("Error flushing open vaults on shutdown", e);
			}
			try {
				if (achievements != null) achievements.flushAllMineCounts();
			} catch (Exception e) {
				LOGGER.error("Error flushing achievement stats on shutdown", e);
			}
			try {
				if (webAdmin != null) webAdmin.stop();
			} catch (Exception e) {
				LOGGER.error("Error stopping DalMarket Admin Web Dashboard", e);
			}
			try {
				if (db != null) db.close();
			} catch (Exception e) {
				LOGGER.error("Error closing DalMarket SQLite DB", e);
			}
		});

		// 3. Player join/disconnect
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			ServerPlayer p = handler.getPlayer();
			economy.ensureAccount(p.getUUID(), p.getName().getString());
			permLevels.ensureLoaded(p);
			friends.updateCachedName(p.getUUID(), p.getName().getString());
			afkWelcome.onPlayerJoin(p);
			achievements.checkWealth10M(p);
			achievements.checkPermLevel300(p, permLevels.getLevel(p.getUUID()));
			achievements.checkInventoryAchievements(p);
			angelHearts.applyBonusHealth(p);
			hud.onPlayerJoin(p);
			guilds.applyActiveBuffsToPlayer(p);
			sidebar.refreshNow(p);

			// Flashy title join announcement (60s anti-spam cooldown)
			titles.getJoinAnnouncementTitle(p.getUUID())
				.ifPresent(titleDef -> {
					long now = System.currentTimeMillis();
					Long cd = joinAnnounceCooldowns.get(p.getUUID());
					if (cd != null && cd > now) return;
					joinAnnounceCooldowns.put(p.getUUID(), now + 60_000L);

					Component banner = Component.empty()
						.append(Component.literal("✦ [전설 강림] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
						.append(UiTheme.formatTitleComponent(titleDef))
						.append(Component.literal(" " + p.getName().getString()).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
						.append(Component.literal("님이 서버에 입장하셨습니다!").withStyle(ChatFormatting.YELLOW));
					// Delay 20 ticks (1s) so the joining player is fully registered & loaded and sees their own arrival banner too!
					pendingJoinBanners.add(new DelayedJoinBanner(schedulerTicks + 20, p.getUUID(), titleDef.key(), banner));
				});

			// Notify online friends
			for (FriendService.FriendEntry fe : friends.getFriends(p.getUUID())) {
				ServerPlayer friendSp = server.getPlayerList().getPlayer(fe.friendUuid());
				if (friendSp != null) {
					friendSp.sendSystemMessage(Component.literal("♥ [친구] " + p.getName().getString() + "님이 접속했습니다!").withStyle(ChatFormatting.GREEN));
				}
			}
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			ServerPlayer p = handler.getPlayer();
			pendingJoinBanners.removeIf(b -> b.uuid().equals(p.getUUID()));
			// Safe disconnect order: trades.cancelForPlayer -> vaults.flushAndClose -> combat-log dropAll/kill -> afkWelcome.onPlayerQuit
			trades.cancelForPlayer(p, p.getName().getString() + "님이 접속을 종료했습니다.");
			vaults.flushAndClose(p);
			// Combat-logging penalty: keep combat tag alive during p.kill() so AFTER_DEATH can resolve lastAttacker & pay bounty!
			if (combat.isInCombat(p.getUUID()) && p.isAlive() && !p.isCreative() && !p.isSpectator()) {
				p.getInventory().dropAll();
				p.kill(p.level());
				combat.clear(p.getUUID());
				server.getPlayerList().broadcastSystemMessage(
					Component.literal("⚔ [전투 이탈] " + p.getName().getString() + "님이 전투 중 접속을 종료하여 사망 처리되었습니다!")
						.withStyle(ChatFormatting.RED, ChatFormatting.BOLD),
					false
				);
			} else {
				combat.clear(p.getUUID());
			}
			afkWelcome.onPlayerQuit(p.getUUID());
			achievements.onPlayerQuit(p.getUUID());
			hud.onPlayerQuit(p);
			sidebar.onPlayerQuit(p);
			teamHud.onPlayerQuit(p);
			teams.leaveOrDisconnect(p.getUUID());
			for (FriendService.FriendEntry fe : friends.getFriends(p.getUUID())) {
				ServerPlayer friendSp = server.getPlayerList().getPlayer(fe.friendUuid());
				if (friendSp != null) {
					friendSp.sendSystemMessage(Component.literal("♥ [친구] " + p.getName().getString() + "님이 퇴장했습니다.").withStyle(ChatFormatting.GRAY));
				}
			}
		});
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
			angelHearts.applyBonusHealth(newPlayer);
		});
		LootTableEvents.MODIFY.register((key, tableBuilder, source, registries) -> {
			if (!source.isBuiltin()) return;
			if (BuiltInLootTables.DESERT_PYRAMID.equals(key)) {
				tableBuilder.withPool(AngelHeartService.createDesertPyramidLootPool());
			} else if (BuiltInLootTables.ANCIENT_CITY.equals(key)) {
				tableBuilder.withPool(AngelHeartService.createChestLootPool(AngelHeartService.ANCIENT_CITY_CHEST_CHANCE));
			} else if (BuiltInLootTables.END_CITY_TREASURE.equals(key)) {
				tableBuilder.withPool(AngelHeartService.createChestLootPool(AngelHeartService.END_CITY_CHEST_CHANCE));
			}
		});

		// 4. Channel chat interception (also clears AFK status)
		ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, params) -> {
			afkWelcome.onPlayerActivity(sender);
			return chat.handleChat(sender, message.signedContent());
		});

		// 5. Team friendly-fire protection + [전설] 5s invulnerability + [전설] 1x Revive + Combat HP bar + Bounty claim + Mob kill quest & Combat skill
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
			if (entity instanceof ServerPlayer victim) {
				if (achievements.isLegendInvulnerable(victim.getUUID())) {
					return false;
				}
				if (source.getEntity() instanceof ServerPlayer attacker && teams.areTeammates(attacker.getUUID(), victim.getUUID())) {
					return false;
				}
			}
			return true;
		});
		ServerLivingEntityEvents.ALLOW_DEATH.register((entity, damageSource, damageAmount) -> {
			if (entity instanceof ServerPlayer sp && achievements.tryLegendRevive(sp)) {
				sidebar.refreshNow(sp);
				return false; // Cancel death!
			}
			return true;
		});
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
			if (entity instanceof Warden warden && damageTaken > 0.0f) {
				achievements.recordWardenDamage(warden, source);
			}
			Entity attacker = source.getEntity();
			if (attacker instanceof ServerPlayer sp) {
				if (entity instanceof ServerPlayer victim && teams.areTeammates(sp.getUUID(), victim.getUUID())) {
					return;
				}
				hud.onPlayerAttack(sp, entity);
				if (entity instanceof ServerPlayer victim) {
					trades.cancelForPlayer(sp, "전투 상태로 전환되어 교환이 취소되었습니다.");
					trades.cancelForPlayer(victim, "전투 상태로 전환되어 교환이 취소되었습니다.");
					vaults.flushAndClose(sp);
					vaults.flushAndClose(victim);
				}
			}
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer victim) {
				trades.cancelForPlayer(victim, victim.getName().getString() + "님이 사망하여 교환이 취소되었습니다.");
				vaults.flushAndClose(victim);
				achievements.resetKillstreak(victim.getUUID());

				// Resolve killer (direct PvP or recent combat-tag attacker for combat-log / environmental finishes)
				UUID killerUuid = null;
				String killerName = null;
				if (source.getEntity() instanceof ServerPlayer directKiller && !directKiller.getUUID().equals(victim.getUUID())) {
					killerUuid = directKiller.getUUID();
					killerName = directKiller.getName().getString();
				} else {
					var lastAttacker = combat.getLastAttacker(victim.getUUID());
					if (lastAttacker.isPresent()) {
						killerUuid = lastAttacker.get().attackerUuid();
						killerName = lastAttacker.get().attackerName();
					}
				}

				if (killerUuid != null) {
					long killerFameBefore = bounties.getFame(killerUuid);
					long victimFameBefore = bounties.getFame(victim.getUUID());
					var pvp = bounties.processPvpKill(killerUuid, killerName, victim.getUUID(), victim.getName().getString());
					MinecraftServer server = victim.level().getServer();
					ServerPlayer killerSp = server == null ? null : server.getPlayerList().getPlayer(killerUuid);
					if (pvp.validPvp()) {
						extras.recordPvp(killerUuid,killerName,victim.getUUID(),victim.getName().getString(),pvp.fameGained(),pvp.fameLost());
						if (killerSp != null) {
							killerSp.sendSystemMessage(Component.literal("⚔ [PvP 승리] 명성 +" + String.format("%,d", pvp.fameGained())
								+ " (현재 명성: " + String.format("%,d", pvp.killerNewFame()) + ")").withStyle(ChatFormatting.GOLD));
							permLevels.addXp(killerSp, 60, "pvp");
							achievements.recordPvpKill(killerSp, killerFameBefore, victimFameBefore);
							achievements.checkPermLevel300(killerSp, permLevels.getLevel(killerSp.getUUID()));
							hud.syncRoleTeam(killerSp);
							sidebar.refreshNow(killerSp);
						}
						if (pvp.fameLost() > 0) {
							victim.sendSystemMessage(Component.literal("⚔ [PvP 패배] 명성 -" + String.format("%,d", pvp.fameLost())
								+ " (현재 명성: " + String.format("%,d", pvp.victimNewFame()) + ")").withStyle(ChatFormatting.RED));
						}
						hud.syncRoleTeam(victim);
						sidebar.refreshNow(victim);

						if (pvp.bountyClaimed() && server != null) {
							server.getPlayerList().broadcastSystemMessage(
								Component.literal("⚔ [현상금 사냥] " + pvp.bountyMessage()).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
								false
							);
							if (killerSp != null) {
								kr.dalmarket.ui.UiTheme.playPrivateSound(killerSp, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f);
								killerSp.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, killerSp.getX(), killerSp.getY() + 1.0, killerSp.getZ(), 24, 0.5, 0.6, 0.5, 0.15);
								achievements.checkWealth10M(killerSp);
								sidebar.refreshNow(killerSp);
							}
						}
					} else if (!pvp.blockReason().isBlank() && killerSp != null) {
						killerSp.sendSystemMessage(Component.literal("✦ [PvP] " + pvp.blockReason()).withStyle(ChatFormatting.GRAY));
					}
				}

				teleport.recordDeath(victim.getUUID(), new HomeTpaService.SavedLocation(
					"사망 위치", victim.level().dimension().identifier().toString(),
					victim.getX(), victim.getY(), victim.getZ(), victim.getYRot(), victim.getXRot()
				));
				combat.clear(victim.getUUID());
			} else if (source.getEntity() instanceof ServerPlayer killer) {
				achievements.checkWardenBarehand(killer, entity, source);
				achievements.recordWitherKill(killer, entity);
				if (!killer.isCreative() && !killer.isSpectator()) {
					if (entity instanceof Warden) {
						AngelHeartService.tryDropToMail(killer, auction, AngelHeartService.WARDEN_KILL_DROP_CHANCE, "워든 처치");
					} else if (entity instanceof WitherBoss) {
						achievements.tryGrantWardenNemesisOnWitherKill(killer);
						AngelHeartService.tryDropToMail(killer, auction, AngelHeartService.WITHER_KILL_DROP_CHANCE, "위더 처치");
					} else if (entity instanceof EnderDragon) {
						AngelHeartService.tryDropToMail(killer, auction, AngelHeartService.DRAGON_KILL_DROP_CHANCE, "엔더 드래곤 처치");
					}
					if (entity instanceof Enemy) {
						screens.celebrateQuestComplete(killer, quests.recordProgress(killer.getUUID(), QuestService.QuestType.KILL_HOSTILE, 1));
						skills.onHostileKilled(killer);
						int xp = (entity instanceof Warden || entity instanceof WitherBoss || entity instanceof EnderDragon) ? 200 : 12;
						permLevels.addXp(killer, xp, "mob");
						achievements.checkPermLevel300(killer, permLevels.getLevel(killer.getUUID()));
					}
				}
			} else if (entity instanceof Warden warden) {
				achievements.clearWardenFight(warden.getUUID());
			}
		});

		// 6. Daily Quest & Life Skill block-place anti-exploit, Netherite Beacon achievement, & block-break tracking
		UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
			if (!world.isClientSide() && player instanceof ServerPlayer sp && !sp.isCreative() && !sp.isSpectator()) {
				Item held = sp.getItemInHand(hand).getItem();
				BlockPos clickedPos = hitResult.getBlockPos();
				BlockPos placedPos = clickedPos.relative(hitResult.getDirection());
				if (held instanceof BlockItem) {
					quests.markPlayerPlaced(world.dimension().identifier().toString(), placedPos);
				}
				if (held == Items.LADDER) {
					achievements.onLadderPlaced(sp.getUUID(), placedPos);
				}
				if (world instanceof ServerLevel sl) {
					if (sl.getBlockState(clickedPos).is(Blocks.BEACON)) {
						sl.getServer().execute(() -> achievements.checkNetheriteBeacon(sp, sl, clickedPos));
					} else if (held == Items.BEACON || held == Items.NETHERITE_BLOCK) {
						sl.getServer().execute(() -> achievements.checkNetheriteBeacon(sp, sl, placedPos));
					}
				}
			}
			return InteractionResult.PASS;
		});
		PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
			if (player instanceof ServerPlayer sp && !sp.isCreative() && !sp.isSpectator()) {
				String dim = world.dimension().identifier().toString();
				// Single consumeIfPlayerPlaced check protects BOTH Daily Quests and Life Skills!
				if (quests.consumeIfPlayerPlaced(dim, pos)) {
					return;
				}
				screens.celebrateQuestComplete(sp, quests.recordProgress(sp.getUUID(), QuestService.QuestType.MINE_BLOCKS, 1));
				boolean isOre = QuestService.isOreBlock(state) && !QuestService.hasSilkTouch(sp.getMainHandItem());
				if (isOre) {
					screens.celebrateQuestComplete(sp, quests.recordProgress(sp.getUUID(), QuestService.QuestType.MINE_ORES, 1));
				}
				skills.onBlockBroken(sp, state);
				permLevels.addXp(sp, isOre ? 8 : 2, "mine");
				achievements.recordBlockBroken(sp);
				achievements.checkPermLevel300(sp, permLevels.getLevel(sp.getUUID()));
			}
		});

		// 7. Server tick (HUD updates, live sidebar, team head waypoints, trade countdowns, AFK, auction expiration, buff pruning, achievements)
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			hud.tick(server);
			sidebar.tick(server);
			teamHud.tick(server);
			trades.tick(server);
			afkWelcome.tick(server);
			schedulerTicks++;
			if (schedulerTicks % 2 == 0) {
				achievements.tickLadderClutch(server);
			}
			if (!pendingJoinBanners.isEmpty()) {
				for (DelayedJoinBanner djb : pendingJoinBanners) {
					if (schedulerTicks >= djb.triggerTick()) {
						pendingJoinBanners.remove(djb);
						if (server.getPlayerList().getPlayer(djb.uuid()) == null ||
							titles.getJoinAnnouncementTitle(djb.uuid()).filter(t -> t.key().equals(djb.titleKey())).isEmpty()) continue;
						for (ServerPlayer online : server.getPlayerList().getPlayers()) {
							online.sendSystemMessage(djb.banner());
						}
					}
				}
			}
			if (schedulerTicks % 20 == 0) { // Clear lingering Darkness if player equipped [워든 대항마]
				for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
					if (sp.hasEffect(MobEffects.DARKNESS) && achievements.hasWardenNemesisEquipped(sp.getUUID())) {
						sp.removeEffect(MobEffects.DARKNESS);
					}
				}
			}
			if (schedulerTicks % 100 == 0) { // Every 5s: inventory hoarding & armor trim & level 300 achievements
				for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
					achievements.checkInventoryAchievements(sp);
					achievements.checkPermLevel300(sp, permLevels.getLevel(sp.getUUID()));
				}
			}
			if (schedulerTicks % 1200 == 0) { // Every 60s
				auction.expireOldListings();
				guilds.pruneExpiredBuffs();
				achievements.flushAllMineCounts();
				for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
					achievements.checkWealth10M(sp);
				}
			}
		});

		LOGGER.info("DalMarket (달빛상회) 6.0.2 initialized.");
	}
}


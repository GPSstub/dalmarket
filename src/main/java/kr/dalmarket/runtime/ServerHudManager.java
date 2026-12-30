package kr.dalmarket.runtime;

import kr.dalmarket.economy.BountyService;
import kr.dalmarket.social.CombatTagService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.ui.UiTheme;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Manages:
 *  1. Attacker-only OVERHEAD segmented HP bar above the target's nameplate (virtual TextDisplay packets,
 *     resource-pack HD segments, 3s timeout, multi-point wall occlusion check, per-player toggle)
 *  2. Locator Bar hiding (keeps XP bar intact)
 *  3. Optimized wall-occluded nameplate visibility & role badges (respecting existing vanilla scoreboard teams)
 */
public final class ServerHudManager {
	private static final long HP_BAR_DURATION_MS = 3_000L;
	private static final double SIGHT_CHECK_RANGE_SQ = 48.0 * 48.0;
	private static final String TEAM_PREFIX = "dm_r_";
	private static final AtomicInteger NEXT_HP_DISPLAY_ID = new AtomicInteger(1_980_000_000);
	private static final AtomicInteger NEXT_TITLE_DISPLAY_ID = new AtomicInteger(1_970_000_000);

	private static final class OverheadTitleMarker {
		final int entityId;
		final UUID entityUuid;
		final Display.TextDisplay template;
		final java.util.Set<UUID> viewers = ConcurrentHashMap.newKeySet();
		String signature;

		OverheadTitleMarker(int entityId, UUID entityUuid, Display.TextDisplay template, String signature) {
			this.entityId = entityId;
			this.entityUuid = entityUuid;
			this.template = template;
			this.signature = signature;
		}
	}

	private static final class OverheadHpMarker {
		final int entityId;
		final UUID entityUuid;
		final Display.TextDisplay template;
		LivingEntity target;
		boolean spawned;
		long expiresAt;

		OverheadHpMarker(int entityId, UUID entityUuid, Display.TextDisplay template, LivingEntity target, long expiresAt) {
			this.entityId = entityId;
			this.entityUuid = entityUuid;
			this.template = template;
			this.target = target;
			this.spawned = false;
			this.expiresAt = expiresAt;
		}
	}

	private final PlayerSettingsService settings;
	private final GuildService guilds;
	private final TitleService titles;
	private final CombatTagService combat;
	private final BountyService bounties;
	private final Map<UUID, OverheadHpMarker> activeHpBars = new ConcurrentHashMap<>();
	private final Map<UUID, OverheadTitleMarker> activeOverheadTitles = new ConcurrentHashMap<>();
	private final java.util.Set<UUID> activeCombatActionBars = ConcurrentHashMap.newKeySet();
	private volatile Predicate<UUID> afkChecker = uuid -> false;
	private int tickCounter = 0;

	public ServerHudManager(PlayerSettingsService settings, GuildService guilds, TitleService titles, CombatTagService combat, BountyService bounties) {
		this.settings = settings;
		this.guilds = guilds;
		this.titles = titles;
		this.combat = combat;
		this.bounties = bounties;
	}

	public void setAfkChecker(Predicate<UUID> afkChecker) {
		this.afkChecker = afkChecker != null ? afkChecker : uuid -> false;
	}

	public void disableLocatorBar(MinecraftServer server) {
		for (ServerLevel level : server.getAllLevels()) {
			try {
				level.getGameRules().set(GameRules.LOCATOR_BAR, false, server);
			} catch (Exception ignored) {
			}
		}
	}

	public void onPlayerJoin(ServerPlayer player) {
		AttributeInstance attr = player.getAttribute(Attributes.WAYPOINT_TRANSMIT_RANGE);
		if (attr != null) {
			attr.setBaseValue(0.0);
		}
		syncRoleTeam(player);
	}

	public void onPlayerQuit(ServerPlayer player) {
		UUID uuid = player.getUUID();
		activeHpBars.remove(uuid);
		activeCombatActionBars.remove(uuid);
		OverheadTitleMarker own = activeOverheadTitles.remove(uuid);
		if (own != null) {
			MinecraftServer server = player.level().getServer();
			if (server != null) {
				for (UUID viewerId : own.viewers) {
					ServerPlayer viewer = server.getPlayerList().getPlayer(viewerId);
					if (viewer != null) {
						viewer.connection.send(new ClientboundRemoveEntitiesPacket(own.entityId));
					}
				}
			}
			own.viewers.clear();
		}
		for (OverheadTitleMarker m : activeOverheadTitles.values()) {
			m.viewers.remove(uuid);
		}
	}

	private void sendCombatActionBar(ServerPlayer player, long remainingSeconds) {
		Component bar = Component.empty()
			.append(Component.literal("⚔ PvP 전투 중입니다! ").withStyle(Style.EMPTY.withColor(0xF87171).withBold(true)))
			.append(Component.literal("(" + remainingSeconds + "초)").withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true)))
			.append(Component.literal(" · 이동 금지 · 퇴장 시 사망").withStyle(Style.EMPTY.withColor(0xCBD5E1)));
		player.connection.send(new ClientboundSetActionBarTextPacket(bar));
		activeCombatActionBars.add(player.getUUID());
	}

	/**
	 * Called whenever a LivingEntity is damaged by a player (melee or ranged projectile).
	 */
	public void onPlayerAttack(ServerPlayer attacker, LivingEntity target) {
		if (attacker == target) return;
		if (target instanceof ServerPlayer victim) {
			if (combat.tag(attacker.getUUID())) {
				attacker.sendSystemMessage(Component.literal("⚔ [전투 모드] 20초간 전투 상태입니다! 도중 퇴장 시 사망하며 아이템을 모두 잃습니다.")
					.withStyle(Style.EMPTY.withColor(0xF87171).withBold(true)));
			}
			sendCombatActionBar(attacker, combat.remainingSeconds(attacker.getUUID()));
			if (combat.tag(victim.getUUID(), attacker.getUUID(), attacker.getName().getString())) {
				victim.sendSystemMessage(Component.literal("⚔ [전투 모드] 20초간 전투 상태입니다! 도중 퇴장 시 사망하며 아이템을 모두 잃습니다.")
					.withStyle(Style.EMPTY.withColor(0xF87171).withBold(true)));
			}
			sendCombatActionBar(victim, combat.remainingSeconds(victim.getUUID()));
		}

		PlayerSettingsService.Settings s = settings.get(attacker.getUUID());
		if (!s.hpBarEnabled()) return;

		long expires = System.currentTimeMillis() + HP_BAR_DURATION_MS;
		OverheadHpMarker existing = activeHpBars.get(attacker.getUUID());
		if (existing != null) {
			if (existing.spawned) {
				attacker.connection.send(new ClientboundRemoveEntitiesPacket(existing.entityId));
			}
			activeHpBars.remove(attacker.getUUID());
		}

		int eid = NEXT_HP_DISPLAY_ID.incrementAndGet();
		UUID euuid = UUID.randomUUID();
		Display.TextDisplay display = new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, attacker.level());
		display.setId(eid);
		display.setUUID(euuid);
		double x = target.getX();
		double hpOffset = (target instanceof ServerPlayer tp && activeOverheadTitles.containsKey(tp.getUUID())) ? 0.86 : 0.62;
		double y = target.getY() + target.getBbHeight() + hpOffset;
		double z = target.getZ();
		display.setPos(x, y, z);
		((kr.dalmarket.mixin.DisplayInvoker)(Object)display).dalmarket$billboard(Display.BillboardConstraints.CENTER);
		((kr.dalmarket.mixin.DisplayInvoker)(Object)display).dalmarket$interpolation(2);
		// Not see-through so it naturally respects walls, plus our multi-point line-of-sight check
		((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$flags(Display.TextDisplay.FLAG_SHADOW);
		((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$background(0x00000000); // Transparent background so the HD segmented bar floats cleanly!
		((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$text(UiTheme.buildSegmentedHpBar(target.getHealth(), target.getMaxHealth(), s.resourcePackUi()));

		OverheadHpMarker marker = new OverheadHpMarker(eid, euuid, display, target, expires);
		if (hasLineOfSightMultiPoint(attacker, target)) {
			spawnMarker(attacker, marker);
		}
		activeHpBars.put(attacker.getUUID(), marker);
	}

	private void spawnMarker(ServerPlayer viewer, OverheadHpMarker m) {
		viewer.connection.send(new ClientboundAddEntityPacket(
			m.entityId, m.entityUuid, m.template.getX(), m.template.getY(), m.template.getZ(),
			0f, 0f, EntityTypes.TEXT_DISPLAY, 0, Vec3.ZERO, 0.0
		));
		var data = m.template.getEntityData().getNonDefaultValues();
		if (data != null && !data.isEmpty()) {
			viewer.connection.send(new ClientboundSetEntityDataPacket(m.entityId, data));
		}
		m.spawned = true;
	}

	public void tick(MinecraftServer server) {
		tickCounter++;
		long now = System.currentTimeMillis();

		// 1. Update attacker overhead segmented HP bars & centered overhead titles every tick (smooth interpolated movement)
		{
			Iterator<Map.Entry<UUID, OverheadHpMarker>> it = activeHpBars.entrySet().iterator();
			while (it.hasNext()) {
				Map.Entry<UUID, OverheadHpMarker> entry = it.next();
				ServerPlayer attacker = server.getPlayerList().getPlayer(entry.getKey());
				OverheadHpMarker m = entry.getValue();
				if (attacker == null || m.target == null || !m.target.isAlive() || now >= m.expiresAt
					|| !settings.get(attacker.getUUID()).hpBarEnabled()) {
					if (attacker != null && m.spawned) {
						attacker.connection.send(new ClientboundRemoveEntitiesPacket(m.entityId));
					}
					it.remove();
					continue;
				}
				boolean visible = hasLineOfSightMultiPoint(attacker, m.target);
				if (!visible) {
					if (m.spawned) {
						attacker.connection.send(new ClientboundRemoveEntitiesPacket(m.entityId));
						m.spawned = false;
					}
				} else {
					double hpOffset = (m.target instanceof ServerPlayer tp && activeOverheadTitles.containsKey(tp.getUUID())) ? 0.86 : 0.62;
					m.template.setPos(m.target.getX(), m.target.getY() + m.target.getBbHeight() + hpOffset, m.target.getZ());
					((kr.dalmarket.mixin.TextDisplayInvoker)(Object)m.template).dalmarket$text(UiTheme.buildSegmentedHpBar(m.target.getHealth(), m.target.getMaxHealth(), settings.get(attacker.getUUID()).resourcePackUi()));
					if (!m.spawned) {
						spawnMarker(attacker, m);
					} else {
						attacker.connection.send(ClientboundEntityPositionSyncPacket.of(m.template));
						var dirty = m.template.getEntityData().packDirty();
						if (dirty != null && !dirty.isEmpty()) {
							attacker.connection.send(new ClientboundSetEntityDataPacket(m.entityId, dirty));
						}
					}
				}
			}

			// 1b. Update centered overhead titles above nicknames every 2 ticks (0.1s)
			tickOverheadTitles(server);
		}

		// 2. Optimized nameplate wall-occlusion, role badge sync & PvP combat actionbar every 10 ticks (0.5s)
		if (tickCounter % 10 == 0) {
			var players = server.getPlayerList().getPlayers();
			for (ServerPlayer player : players) {
				updateNameplateVisibility(player, players);
				if (combat.isInCombat(player.getUUID())) {
					sendCombatActionBar(player, combat.remainingSeconds(player.getUUID()));
				} else if (activeCombatActionBars.remove(player.getUUID())) {
					player.connection.send(new ClientboundSetActionBarTextPacket(
						Component.literal("✔ PvP 전투 상태가 해제되었습니다.")
							.withStyle(Style.EMPTY.withColor(0x4ADE80).withBold(true))));
				}
			}
		}
	}

	public void syncRoleTeam(ServerPlayer player) {
		Scoreboard sb = player.level().getScoreboard();
		PlayerTeam current = sb.getPlayersTeam(player.getScoreboardName());
		String managedName = TEAM_PREFIX + player.getUUID().toString().replace("-", "").substring(0, 10);

		if (current != null && !current.getName().startsWith(TEAM_PREFIX)) {
			return;
		}
		PlayerTeam team = sb.getPlayerTeam(managedName);
		if (team == null) {
			team = sb.addPlayerTeam(managedName);
		}
		if (current != team) {
			sb.addPlayerToTeam(player.getScoreboardName(), team);
		}

		boolean isAdmin = isAdmin(player);
		GuildService.GuildRole role = guilds.getMember(player.getUUID()).map(GuildService.GuildMember::role).orElse(null);
		TitleService.TitleDef equipped = bounties.getExclusiveFameTitle(player.getUUID())
			.or(() -> titles.getEquippedTitle(player.getUUID()))
			.orElse(null);
		net.minecraft.network.chat.MutableComponent prefix = Component.empty();
		if (afkChecker != null && afkChecker.test(player.getUUID())) {
			prefix.append(Component.literal("[AFK] ").withStyle(Style.EMPTY.withColor(0x94A3B8).withBold(true)));
		}
		prefix.append(UiTheme.roleBadge(isAdmin, role, null));
		team.setPlayerPrefix(prefix);
		syncOverheadTitle(player, equipped);
	}

	private void syncOverheadTitle(ServerPlayer player, TitleService.TitleDef equipped) {
		UUID uuid = player.getUUID();
		MinecraftServer server = player.level().getServer();
		if (equipped == null) {
			OverheadTitleMarker removed = activeOverheadTitles.remove(uuid);
			if (removed != null && server != null) {
				for (UUID viewerId : removed.viewers) {
					ServerPlayer viewer = server.getPlayerList().getPlayer(viewerId);
					if (viewer != null) {
						viewer.connection.send(new ClientboundRemoveEntitiesPacket(removed.entityId));
					}
				}
				removed.viewers.clear();
			}
			return;
		}

		String sig = equipped.key() + "|" + equipped.displayText() + "|" + equipped.colorHex();
		OverheadTitleMarker existing = activeOverheadTitles.get(uuid);
		if (existing != null) {
			if (!sig.equals(existing.signature)) {
				existing.signature = sig;
				((kr.dalmarket.mixin.TextDisplayInvoker)(Object)existing.template).dalmarket$text(UiTheme.formatTitleComponent(equipped));
				var dirty = existing.template.getEntityData().packDirty();
				if (dirty != null && !dirty.isEmpty() && server != null) {
					for (UUID viewerId : existing.viewers) {
						ServerPlayer viewer = server.getPlayerList().getPlayer(viewerId);
						if (viewer != null) {
							viewer.connection.send(new ClientboundSetEntityDataPacket(existing.entityId, dirty));
						}
					}
				}
			}
			return;
		}

		int eid = NEXT_TITLE_DISPLAY_ID.incrementAndGet();
		UUID euuid = UUID.randomUUID();
		Display.TextDisplay display = new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, player.level());
		display.setId(eid);
		display.setUUID(euuid);
		display.setPos(player.getX(), player.getY() + player.getBbHeight() + 0.56, player.getZ());
		((kr.dalmarket.mixin.DisplayInvoker)(Object)display).dalmarket$billboard(Display.BillboardConstraints.CENTER);
		((kr.dalmarket.mixin.DisplayInvoker)(Object)display).dalmarket$interpolation(2);
		((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$flags(Display.TextDisplay.FLAG_SHADOW);
		((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$background(0x00000000);
		((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$text(UiTheme.formatTitleComponent(equipped));
		activeOverheadTitles.put(uuid, new OverheadTitleMarker(eid, euuid, display, sig));
	}

	private void tickOverheadTitles(MinecraftServer server) {
		if (activeOverheadTitles.isEmpty()) return;
		var players = server.getPlayerList().getPlayers();
		Iterator<Map.Entry<UUID, OverheadTitleMarker>> it = activeOverheadTitles.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<UUID, OverheadTitleMarker> entry = it.next();
			ServerPlayer target = server.getPlayerList().getPlayer(entry.getKey());
			OverheadTitleMarker m = entry.getValue();
			if (target == null) {
				for (UUID viewerId : m.viewers) {
					ServerPlayer viewer = server.getPlayerList().getPlayer(viewerId);
					if (viewer != null) {
						viewer.connection.send(new ClientboundRemoveEntitiesPacket(m.entityId));
					}
				}
				m.viewers.clear();
				it.remove();
				continue;
			}
			boolean hideAll = !target.isAlive() || target.isSpectator() || target.isInvisible() || target.isCrouching();
			m.template.setPos(target.getX(), target.getY() + target.getBbHeight() + 0.56, target.getZ());
			for (ServerPlayer viewer : players) {
				if (viewer == target) continue;
				UUID vid = viewer.getUUID();
				boolean visible = !hideAll
					&& viewer.level() == target.level()
					&& viewer.distanceToSqr(target) <= SIGHT_CHECK_RANGE_SQ
					&& hasLineOfSightMultiPoint(viewer, target);
				if (visible) {
					if (m.viewers.add(vid)) {
						viewer.connection.send(new ClientboundAddEntityPacket(
							m.entityId, m.entityUuid, m.template.getX(), m.template.getY(), m.template.getZ(),
							0f, 0f, EntityTypes.TEXT_DISPLAY, 0, Vec3.ZERO, 0.0
						));
						var data = m.template.getEntityData().getNonDefaultValues();
						if (data != null && !data.isEmpty()) {
							viewer.connection.send(new ClientboundSetEntityDataPacket(m.entityId, data));
						}
					} else {
						viewer.connection.send(ClientboundEntityPositionSyncPacket.of(m.template));
					}
				} else if (m.viewers.remove(vid)) {
					viewer.connection.send(new ClientboundRemoveEntitiesPacket(m.entityId));
				}
			}
		}
	}

	private void updateNameplateVisibility(ServerPlayer target, java.util.List<ServerPlayer> allPlayers) {
		Scoreboard sb = target.level().getScoreboard();
		PlayerTeam team = sb.getPlayersTeam(target.getScoreboardName());
		if (team == null || !team.getName().startsWith(TEAM_PREFIX)) {
			return;
		}

		boolean anyNearbyObserver = false;
		boolean visibleToAny = false;
		for (ServerPlayer viewer : allPlayers) {
			if (viewer == target || viewer.level() != target.level()) continue;
			if (viewer.distanceToSqr(target) > SIGHT_CHECK_RANGE_SQ) continue;
			anyNearbyObserver = true;
			if (hasLineOfSightMultiPoint(viewer, target)) {
				visibleToAny = true;
				break;
			}
		}
		Team.Visibility desired = (!anyNearbyObserver || visibleToAny) ? Team.Visibility.ALWAYS : Team.Visibility.NEVER;
		if (team.getNameTagVisibility() != desired) {
			team.setNameTagVisibility(desired);
		}
	}

	public static boolean hasLineOfSightMultiPoint(ServerPlayer viewer, Entity target) {
		if (viewer.level() != target.level()) return false;
		if (viewer.distanceToSqr(target) > SIGHT_CHECK_RANGE_SQ) return false;
		Vec3 eye = viewer.getEyePosition();
		Vec3 targetEye = target.getEyePosition();
		Vec3 targetCenter = target.getBoundingBox().getCenter();
		return isClear(viewer.level(), viewer, eye, targetEye) || isClear(viewer.level(), viewer, eye, targetCenter);
	}

	private static boolean isClear(ServerLevel level, Entity viewer, Vec3 from, Vec3 to) {
		ClipContext ctx = new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, viewer);
		return level.clip(ctx).getType() == HitResult.Type.MISS;
	}

	public static boolean isAdmin(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) return false;
		return server.getPlayerList().isOp(player.nameAndId());
	}
}


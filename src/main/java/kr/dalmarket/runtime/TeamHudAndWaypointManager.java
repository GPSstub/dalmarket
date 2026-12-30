package kr.dalmarket.runtime;

import kr.dalmarket.social.PlayerSettingsService;
import kr.dalmarket.social.TeamService;
import kr.dalmarket.ui.UiTheme;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Provides teammate-only floating head waypoints (virtual TextDisplay packets with see-through visibility,
 * invisible to non-teammates and leaving zero entities in the world).
 */
public final class TeamHudAndWaypointManager {
	private static final AtomicInteger NEXT_VIRTUAL_ID = new AtomicInteger(1_950_000_000);

	private static final class VirtualMarker {
		final int entityId;
		final UUID entityUuid;
		final Display.TextDisplay template;
		String dimension;

		VirtualMarker(int entityId, UUID entityUuid, Display.TextDisplay template, String dimension) {
			this.entityId = entityId;
			this.entityUuid = entityUuid;
			this.template = template;
			this.dimension = dimension;
		}
	}

	private final TeamService teams;
	private final PlayerSettingsService settings;
	// viewerUuid -> (targetUuid -> VirtualMarker)
	private final Map<UUID, Map<UUID, VirtualMarker>> markersByViewer = new ConcurrentHashMap<>();
	private int tickCounter = 0;

	public TeamHudAndWaypointManager(TeamService teams, PlayerSettingsService settings) {
		this.teams = teams;
		this.settings = settings;
	}

	public void onPlayerQuit(ServerPlayer player) {
		markersByViewer.remove(player.getUUID());
		// Remove this player's marker from all viewers
		for (Map.Entry<UUID, Map<UUID, VirtualMarker>> entry : markersByViewer.entrySet()) {
			VirtualMarker removed = entry.getValue().remove(player.getUUID());
			if (removed != null) {
				MinecraftServer server = player.level().getServer();
				if (server != null) {
					ServerPlayer viewer = server.getPlayerList().getPlayer(entry.getKey());
					if (viewer != null) {
						viewer.connection.send(new ClientboundRemoveEntitiesPacket(removed.entityId));
					}
				}
			}
		}
	}

	public void tick(MinecraftServer server) {
		tickCounter++;
		if (tickCounter % 5 != 0) return; // 0.25s smooth head waypoint tracking

		for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
			Optional<TeamService.Team> optTeam = teams.getTeam(viewer.getUUID());
			if (optTeam.isEmpty()) {
				clearAllMarkersFor(viewer);
				continue;
			}
			TeamService.Team team = optTeam.get();
			syncHeadWaypoints(server, viewer, team, team.members());
		}
	}

	private void syncHeadWaypoints(MinecraftServer server, ServerPlayer viewer, TeamService.Team team, List<UUID> memberIds) {
		Map<UUID, VirtualMarker> viewerMap = markersByViewer.computeIfAbsent(viewer.getUUID(), k -> new HashMap<>());
		Set<UUID> validTargets = new HashSet<>();
		String viewerDim = viewer.level().dimension().identifier().toString();

		for (UUID targetId : memberIds) {
			if (targetId.equals(viewer.getUUID())) continue;
			ServerPlayer target = server.getPlayerList().getPlayer(targetId);
			if (target == null || !target.isAlive()) continue;

			String targetDim = target.level().dimension().identifier().toString();
			if (!viewerDim.equals(targetDim)) continue;

			validTargets.add(targetId);
			double mx = target.getX();
			double my = target.getY() + target.getBbHeight() + 0.65;
			double mz = target.getZ();
			int dist = (int) Math.round(viewer.distanceTo(target));
			boolean isLeader = targetId.equals(team.leaderUuid());
			boolean lowHp = (target.getHealth() / Math.max(1.0f, target.getMaxHealth())) <= 0.30f;

			boolean rp = settings.get(viewer.getUUID()).resourcePackUi();
			Component label = buildWaypointText(target.getName().getString(), dist, isLeader, lowHp, rp);
			VirtualMarker vm = viewerMap.get(targetId);
			if (vm == null || !viewerDim.equals(vm.dimension)) {
				if (vm != null) {
					viewer.connection.send(new ClientboundRemoveEntitiesPacket(vm.entityId));
				}
				int eid = NEXT_VIRTUAL_ID.incrementAndGet();
				UUID euuid = UUID.randomUUID();
				Display.TextDisplay display = new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, viewer.level());
				display.setId(eid);
				display.setUUID(euuid);
				display.setPos(mx, my, mz);
				((kr.dalmarket.mixin.DisplayInvoker)(Object)display).dalmarket$billboard(Display.BillboardConstraints.CENTER);
				((kr.dalmarket.mixin.DisplayInvoker)(Object)display).dalmarket$interpolation(5);
				((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$flags((byte) (Display.TextDisplay.FLAG_SEE_THROUGH | Display.TextDisplay.FLAG_SHADOW));
				((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$background(0x781A1836);
				((kr.dalmarket.mixin.TextDisplayInvoker)(Object)display).dalmarket$text(label);

				viewer.connection.send(new ClientboundAddEntityPacket(
					eid, euuid, mx, my, mz, 0f, 0f, EntityTypes.TEXT_DISPLAY, 0, Vec3.ZERO, 0.0
				));
				var dataValues = display.getEntityData().getNonDefaultValues();
				if (dataValues != null && !dataValues.isEmpty()) {
					viewer.connection.send(new ClientboundSetEntityDataPacket(eid, dataValues));
				}
				viewerMap.put(targetId, new VirtualMarker(eid, euuid, display, viewerDim));
			} else {
				vm.template.setPos(mx, my, mz);
				((kr.dalmarket.mixin.TextDisplayInvoker)(Object)vm.template).dalmarket$text(label);
				viewer.connection.send(ClientboundEntityPositionSyncPacket.of(vm.template));
				var dirty = vm.template.getEntityData().packDirty();
				if (dirty != null && !dirty.isEmpty()) {
					viewer.connection.send(new ClientboundSetEntityDataPacket(vm.entityId, dirty));
				}
			}
		}

		// Remove stale markers (left team, switched dimension, or logged out)
		viewerMap.entrySet().removeIf(e -> {
			if (!validTargets.contains(e.getKey())) {
				viewer.connection.send(new ClientboundRemoveEntitiesPacket(e.getValue().entityId));
				return true;
			}
			return false;
		});
	}

	private void clearAllMarkersFor(ServerPlayer viewer) {
		Map<UUID, VirtualMarker> map = markersByViewer.remove(viewer.getUUID());
		if (map != null && !map.isEmpty()) {
			int[] ids = map.values().stream().mapToInt(m -> m.entityId).toArray();
			viewer.connection.send(new ClientboundRemoveEntitiesPacket(ids));
		}
	}

	private static Component buildWaypointText(String name, int distMeters, boolean isLeader, boolean lowHp, boolean rp) {
		int nameColor = lowHp ? 0xFB7185 : (isLeader ? 0xFDE047 : 0x67E8F9);
		return Component.empty()
			.append(UiTheme.teamBeaconIcon(rp))
			.append(Component.literal(" " + name).withStyle(Style.EMPTY.withColor(nameColor).withBold(true)))
			.append(Component.literal(" · " + distMeters + "m\n").withStyle(Style.EMPTY.withColor(0xF8FAFC)))
			.append(Component.literal("▼").withStyle(Style.EMPTY.withColor(nameColor).withBold(true)));
	}
}


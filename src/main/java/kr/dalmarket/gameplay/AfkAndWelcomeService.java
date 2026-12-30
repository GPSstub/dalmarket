package kr.dalmarket.gameplay;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.AuctionService;
import kr.dalmarket.runtime.ServerHudManager;
import kr.dalmarket.ui.ItemCodecHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AFK status manager (5-min auto-AFK, /잠수 manual toggle with 10s cooldown, [AFK] nameplate prefix)
 * and atomic once-per-UUID First-Join Welcome Kit + clickable Korean starter guide.
 * Intentionally does NOT modify vanilla sleep mechanics (no partial sleep).
 */
public final class AfkAndWelcomeService {
	public static final String DISCORD_URL = "https://discord.gg/ZNbres9dAs";
	public static final long AFK_TIMEOUT_MS = 5L * 60L * 1000L; // 5 minutes
	public static final long TOGGLE_COOLDOWN_MS = 10_000L;      // 10 seconds

	private record PoseSnapshot(double x, double y, double z, float yaw, float pitch) {
		boolean sameAs(ServerPlayer p) {
			return Math.abs(x - p.getX()) < 0.05
				&& Math.abs(y - p.getY()) < 0.05
				&& Math.abs(z - p.getZ()) < 0.05
				&& Math.abs(yaw - p.getYRot()) < 1.0f
				&& Math.abs(pitch - p.getXRot()) < 1.0f;
		}
	}

	private final DatabaseManager db;
	private final AuctionService auction;
	private final ServerHudManager hud;

	private final Map<UUID, Long> lastActiveAt = new ConcurrentHashMap<>();
	private final Map<UUID, PoseSnapshot> lastPose = new ConcurrentHashMap<>();
	private final Set<UUID> afkPlayers = ConcurrentHashMap.newKeySet();
	private final Map<UUID, Long> toggleCooldowns = new ConcurrentHashMap<>();
	private int tickCounter = 0;

	public AfkAndWelcomeService(DatabaseManager db, AuctionService auction, ServerHudManager hud) {
		this.db = db;
		this.auction = auction;
		this.hud = hud;
	}

	public boolean isAfk(UUID uuid) {
		return uuid != null && afkPlayers.contains(uuid);
	}

	/**
	 * Atomically records first-time welcome kit claim in SQLite.
	 * @return true ONLY on the very first call for this UUID.
	 */
	public boolean claimWelcomeOnce(UUID uuid) {
		if (uuid == null) return false;
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement(
				"INSERT OR IGNORE INTO player_welcome (uuid, granted_at) VALUES (?, ?)")) {
				ps.setString(1, uuid.toString());
				ps.setLong(2, System.currentTimeMillis());
				return ps.executeUpdate() > 0;
			}
		});
	}

	/**
	 * Toggles AFK state in memory and returns the new AFK state.
	 */
	public boolean toggleAfkState(UUID uuid) {
		if (uuid == null) return false;
		if (afkPlayers.remove(uuid)) {
			lastActiveAt.put(uuid, System.currentTimeMillis());
			return false;
		}
		afkPlayers.add(uuid);
		return true;
	}

	public void onPlayerJoin(ServerPlayer player) {
		UUID uuid = player.getUUID();
		afkPlayers.remove(uuid);
		lastActiveAt.put(uuid, System.currentTimeMillis());
		lastPose.put(uuid, new PoseSnapshot(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()));

		player.sendSystemMessage(Component.literal("✦ [루나] 공지와 업데이트 사항은 디스코드에 올라와요! ")
			.withStyle(Style.EMPTY.withColor(0xCBD5E1))
			.append(Component.literal(DISCORD_URL).withStyle(Style.EMPTY.withColor(0x67E8F9)
				.withUnderlined(true).withClickEvent(new ClickEvent.OpenUrl(java.net.URI.create(DISCORD_URL))))));
		if (claimWelcomeOnce(uuid)) {
			grantWelcomeKit(player);
			player.sendSystemMessage(Component.literal("✦ [루나] 마인리스트에서 서버를 추천하면 다이아몬드 방어구 + 도구 풀세트를 지급해요!")
				.withStyle(Style.EMPTY.withColor(0x67E8F9)));
		}
	}

	public void onPlayerQuit(UUID uuid) {
		afkPlayers.remove(uuid);
		lastActiveAt.remove(uuid);
		lastPose.remove(uuid);
		toggleCooldowns.remove(uuid);
	}

	public void onPlayerActivity(ServerPlayer player) {
		if (player == null) return;
		UUID uuid = player.getUUID();
		lastActiveAt.put(uuid, System.currentTimeMillis());
		lastPose.put(uuid, new PoseSnapshot(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()));
		if (afkPlayers.remove(uuid)) {
			hud.syncRoleTeam(player);
			player.sendSystemMessage(Component.literal("✦ [AFK] 자리비움 상태가 해제되었습니다.").withStyle(ChatFormatting.GREEN));
		}
	}

	public void toggleAfk(ServerPlayer player) {
		UUID uuid = player.getUUID();
		long now = System.currentTimeMillis();
		Long cdUntil = toggleCooldowns.get(uuid);
		if (cdUntil != null && cdUntil > now) {
			long sec = (cdUntil - now + 999) / 1000;
			player.sendSystemMessage(Component.literal("✖ 자리비움 전환 쿨타임이 남아 있습니다. (" + sec + "초)").withStyle(ChatFormatting.RED));
			return;
		}
		toggleCooldowns.put(uuid, now + TOGGLE_COOLDOWN_MS);

		if (afkPlayers.contains(uuid)) {
			afkPlayers.remove(uuid);
			lastActiveAt.put(uuid, now);
			lastPose.put(uuid, new PoseSnapshot(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()));
			hud.syncRoleTeam(player);
			player.sendSystemMessage(Component.literal("✦ [AFK] 자리비움 상태가 해제되었습니다.").withStyle(ChatFormatting.GREEN));
		} else {
			afkPlayers.add(uuid);
			lastPose.put(uuid, new PoseSnapshot(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()));
			hud.syncRoleTeam(player);
			player.sendSystemMessage(Component.literal("✦ [AFK] 자리비움 상태로 전환되었습니다. 움직이거나 채팅하면 자동 해제됩니다.").withStyle(ChatFormatting.GRAY));
		}
	}

	public void tick(MinecraftServer server) {
		tickCounter++;
		if (tickCounter % 20 != 0) return; // Check once per second

		long now = System.currentTimeMillis();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			UUID uuid = p.getUUID();
			PoseSnapshot prev = lastPose.get(uuid);
			if (prev == null || !prev.sameAs(p)) {
				onPlayerActivity(p);
			} else if (!afkPlayers.contains(uuid)) {
				long last = lastActiveAt.getOrDefault(uuid, now);
				if (now - last >= AFK_TIMEOUT_MS) {
					afkPlayers.add(uuid);
					hud.syncRoleTeam(p);
					p.sendSystemMessage(Component.literal("✦ [AFK] 5분간 움직임이 없어 자리비움 상태로 전환되었습니다.").withStyle(ChatFormatting.GRAY));
				}
			}
		}
	}

	private void grantWelcomeKit(ServerPlayer player) {
		List<ItemStack> kit = List.of(
			new ItemStack(Items.STONE_SWORD),
			new ItemStack(Items.STONE_PICKAXE),
			new ItemStack(Items.STONE_AXE),
			new ItemStack(Items.STONE_SHOVEL),
			new ItemStack(Items.BREAD, 16),
			new ItemStack(Items.TORCH, 16)
		);

		int mailed = 0;
		var registries = player.level().registryAccess();
		for (ItemStack item : kit) {
			ItemStack copy = item.copy();
			if (!player.getInventory().add(copy) && !copy.isEmpty()) {
				auction.depositToMail(
					player.getUUID(),
					ItemCodecHelper.itemIdOf(copy),
					copy.getHoverName().getString(),
					copy.getCount(),
					ItemCodecHelper.encode(copy, registries),
					"신규 유저 환영 키트"
				);
				mailed++;
			}
		}

		kr.dalmarket.ui.UiTheme.playPrivateSound(player, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.25f);

		player.sendSystemMessage(Component.literal("\n══════ ✦ 달빛상회(DalMarket)에 오신 것을 환영합니다! ✦ ══════")
			.withStyle(Style.EMPTY.withColor(0xFACC15).withBold(true)));
		player.sendSystemMessage(Component.literal("신규 모험가 환영 키트(돌 도구 세트 + 빵 16개 + 횃불 16개)가 지급되었습니다!"
			+ (mailed > 0 ? " (초과 " + mailed + "건은 /우편함 보관)" : ""))
			.withStyle(ChatFormatting.GREEN));

		MutableComponent guide = Component.literal("▸ 빠른 시작: ").withStyle(Style.EMPTY.withColor(0xCBD5E1));
		guide.append(guidePill("[통합 메뉴 /메뉴]", "/메뉴", "달빛상회 통합 메뉴 열기", 0xFACC15));
		guide.append(Component.literal(" "));
		guide.append(guidePill("[출석 체크 /출석]", "/출석", "일일 출석 보상 & 퀘스트 확인", 0xF472B6));
		guide.append(Component.literal(" "));
		guide.append(guidePill("[야생 이동 /랜덤티피]", "/랜덤티피", "안전한 오버월드 야생으로 첫 무료 이동!", 0x4ADE80));
		guide.append(Component.literal(" "));
		guide.append(guidePill("[개인 창고 /창고]", "/창고", "클라우드 개인 창고 열기", 0x67E8F9));
		player.sendSystemMessage(guide);
	}

	private static Component guidePill(String label, String cmd, String hover, int rgb) {
		return Component.literal(label).withStyle(Style.EMPTY
			.withColor(rgb).withBold(true)
			.withClickEvent(new ClickEvent.RunCommand(cmd))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover).withStyle(ChatFormatting.GRAY))));
	}
}

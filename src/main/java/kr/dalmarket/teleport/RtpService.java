package kr.dalmarket.teleport;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.runtime.SidebarHudManager;
import kr.dalmarket.social.CombatTagService;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.levelgen.Heightmap;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Safe Random Teleport (RTP) for the Overworld:
 * - 500..4000 radius around world spawn, clamped to WorldBorder
 * - 16 attempts checking solid non-hazard ground + 2 air blocks above
 * - Blocked in combat, 5-minute cooldown
 * - 1st use free, then 200 달빛 (charged ONLY AFTER a safe spot is found)
 */
public final class RtpService {
	public static final int MIN_RADIUS = 500;
	public static final int MAX_RADIUS = 4_000;
	public static final int MAX_ATTEMPTS = 16;
	public static final long COOLDOWN_MS = 5L * 60L * 1000L; // 5 minutes
	public static final long RTP_COST = 200L;

	private static final Set<Block> HAZARD_BLOCKS = Set.of(
		Blocks.LAVA,
		Blocks.WATER,
		Blocks.MAGMA_BLOCK,
		Blocks.CACTUS,
		Blocks.FIRE,
		Blocks.SOUL_FIRE,
		Blocks.CAMPFIRE,
		Blocks.SOUL_CAMPFIRE,
		Blocks.SWEET_BERRY_BUSH,
		Blocks.POWDER_SNOW,
		Blocks.POINTED_DRIPSTONE,
		Blocks.WITHER_ROSE
	);

	private record RtpStats(int uses, long lastUsedAt) {}

	private final DatabaseManager db;
	private final EconomyService economy;
	private final CombatTagService combat;
	private final SidebarHudManager sidebar;

	public RtpService(DatabaseManager db, EconomyService economy, CombatTagService combat, SidebarHudManager sidebar) {
		this.db = db;
		this.economy = economy;
		this.combat = combat;
		this.sidebar = sidebar;
	}

	public boolean execute(ServerPlayer player) {
		UUID uuid = player.getUUID();
		String name = player.getName().getString();

		if (combat.isInCombat(uuid)) {
			player.sendSystemMessage(Component.literal("✖ 전투 중에는 랜덤 텔레포트를 사용할 수 없습니다! (" + combat.remainingSeconds(uuid) + "초 남음)")
				.withStyle(ChatFormatting.RED));
			return false;
		}

		ServerLevel level = player.level();
		if (!level.dimension().equals(Level.OVERWORLD)) {
			player.sendSystemMessage(Component.literal("✖ 랜덤 텔레포트는 오버월드에서만 사용할 수 있습니다.").withStyle(ChatFormatting.RED));
			return false;
		}

		long now = System.currentTimeMillis();
		RtpStats stats = loadStats(uuid);
		long elapsed = now - stats.lastUsedAt();
		if (stats.lastUsedAt() > 0 && elapsed < COOLDOWN_MS) {
			long remSec = (COOLDOWN_MS - elapsed + 999) / 1000;
			player.sendSystemMessage(Component.literal(String.format("✖ 랜덤 텔레포트 쿨타임이 남아 있습니다. (%d분 %02d초)", remSec / 60, remSec % 60))
				.withStyle(ChatFormatting.RED));
			return false;
		}

		boolean isFree = stats.uses() == 0;
		if (!isFree) {
			long bal = economy.getBalance(uuid);
			if (bal < RTP_COST) {
				player.sendSystemMessage(Component.literal("✖ 잔액이 부족합니다. (필요: " + EconomyService.formatMoney(RTP_COST) + ")")
					.withStyle(ChatFormatting.RED));
				return false;
			}
		}

		BlockPos safe = findSafeSpot(level);
		if (safe == null) {
			player.sendSystemMessage(Component.literal("✖ 안전한 착지 지점을 찾지 못했습니다. 비용은 차감되지 않았습니다. 잠시 후 다시 시도해 주세요!")
				.withStyle(ChatFormatting.YELLOW));
			return false;
		}

		// Charge ONLY AFTER safe spot is confirmed, atomically with stats update
		String txError = db.inTransaction(conn -> {
			int curUses = 0;
			try (PreparedStatement ps = conn.prepareStatement("SELECT uses FROM player_rtp_stats WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) curUses = rs.getInt(1);
				}
			}
			boolean freeNow = curUses == 0;
			if (!freeNow) {
				economy.ensureAccountInternal(conn, uuid, name);
				long bal = economy.getBalanceInternal(conn, uuid);
				if (bal < RTP_COST) {
					return "잔액이 부족합니다. (필요: " + EconomyService.formatMoney(RTP_COST) + ")";
				}
				economy.updateBalanceInternal(conn, uuid, bal - RTP_COST);
				economy.auditInternal(conn, uuid.toString(), null, "RTP", -RTP_COST,
					"x=" + safe.getX() + " y=" + safe.getY() + " z=" + safe.getZ());
			}
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_rtp_stats (uuid, uses, last_used_at)
				VALUES (?, 1, ?)
				ON CONFLICT(uuid) DO UPDATE SET
					uses = player_rtp_stats.uses + 1,
					last_used_at = excluded.last_used_at
			""")) {
				ps.setString(1, uuid.toString());
				ps.setLong(2, now);
				ps.executeUpdate();
			}
			return null;
		});

		if (txError != null) {
			player.sendSystemMessage(Component.literal("✖ " + txError).withStyle(ChatFormatting.RED));
			return false;
		}

		player.teleportTo(level, safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5, Set.of(), player.getYRot(), player.getXRot(), false);
		level.playSound(null, safe, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.8f, 1.0f);
		level.sendParticles(ParticleTypes.PORTAL, safe.getX() + 0.5, safe.getY() + 1.0, safe.getZ() + 0.5, 32, 0.5, 0.8, 0.5, 0.2);

		String costNote = isFree ? "첫 사용 무료!" : EconomyService.formatMoney(RTP_COST) + " 차감";
		player.sendSystemMessage(Component.literal(String.format("✦ [랜덤 텔레포트] 안전한 야생 (%d, %d, %d)(으)로 이동했습니다! (%s)",
			safe.getX(), safe.getY(), safe.getZ(), costNote)).withStyle(ChatFormatting.GREEN));
		if (sidebar != null) {
			sidebar.refreshNow(player);
		}
		return true;
	}

	private BlockPos findSafeSpot(ServerLevel level) {
		BlockPos spawn = level.getLevelData().getRespawnData().pos();
		WorldBorder border = level.getWorldBorder();
		double minX = border.getMinX() + 16.0;
		double maxX = border.getMaxX() - 16.0;
		double minZ = border.getMinZ() + 16.0;
		double maxZ = border.getMaxZ() - 16.0;
		if (minX >= maxX || minZ >= maxZ) return null;

		ThreadLocalRandom rng = ThreadLocalRandom.current();
		for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
			double angle = rng.nextDouble(0.0, Math.PI * 2.0);
			double dist = rng.nextDouble(MIN_RADIUS, MAX_RADIUS);
			int x = (int) Math.round(Math.max(minX, Math.min(maxX, spawn.getX() + Math.cos(angle) * dist)));
			int z = (int) Math.round(Math.max(minZ, Math.min(maxZ, spawn.getZ() + Math.sin(angle) * dist)));

			// Ensure chunk is loaded so heightmap and block states are valid
			level.getChunk(x >> 4, z >> 4);
			int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			if (y <= level.getMinY() + 1 || y >= level.getMaxY() - 2) continue;

			BlockPos groundPos = new BlockPos(x, y - 1, z);
			BlockPos feetPos = new BlockPos(x, y, z);
			BlockPos headPos = new BlockPos(x, y + 1, z);

			BlockState ground = level.getBlockState(groundPos);
			BlockState feet = level.getBlockState(feetPos);
			BlockState head = level.getBlockState(headPos);

			if (isSafeGround(level, groundPos, ground) && feet.isAir() && head.isAir()) {
				return feetPos;
			}
		}
		return null;
	}

	private static boolean isSafeGround(ServerLevel level, BlockPos groundPos, BlockState state) {
		if (state == null || state.isAir()) return false;
		if (!state.getFluidState().isEmpty()) return false;
		if (HAZARD_BLOCKS.contains(state.getBlock())) return false;
		return !state.getCollisionShape(level, groundPos).isEmpty();
	}

	private RtpStats loadStats(UUID uuid) {
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("SELECT uses, last_used_at FROM player_rtp_stats WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						return new RtpStats(rs.getInt(1), rs.getLong(2));
					}
				}
			}
			return new RtpStats(0, 0L);
		});
	}
}

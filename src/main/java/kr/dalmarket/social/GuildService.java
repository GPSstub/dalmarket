package kr.dalmarket.social;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.EconomyService;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guild system: max 21 members, shared vault, contribution & level progression,
 * roles (LEADER / KNIGHT / MEMBER), and knight summon request management.
 */
public final class GuildService {
	public static final int MAX_MEMBERS = 21;
	public static final long CREATE_COST = 5000L;
	public static final long SUMMON_COOLDOWN_MS = 60_000L;
	public static final long SUMMON_EXPIRE_MS = 45_000L;
	public static final long INVITE_EXPIRE_MS = 120_000L;
	public static final long BUFF_DURATION_MS = 1_800_000L; // 30 minutes
	public static final long BUFF_COOLDOWN_MS = 600_000L;   // 10 minutes

	public enum GuildBuffType {
		HASTE("성급함 II", 3_000L, 1, "채굴 속도 대폭 증가 (30분)", Items.GOLDEN_PICKAXE, MobEffects.HASTE),
		SPEED("신속 II", 2_500L, 1, "이동 속도 대폭 증가 (30분)", Items.SUGAR, MobEffects.SPEED),
		REGENERATION("재생 I", 4_000L, 0, "지속적인 체력 회복 (30분)", Items.GHAST_TEAR, MobEffects.REGENERATION);

		public final String label;
		public final long cost;
		public final int amplifier;
		public final String description;
		public final Item displayItem;
		public final Holder<MobEffect> effect;

		GuildBuffType(String label, long cost, int amplifier, String description, Item displayItem, Holder<MobEffect> effect) {
			this.label = label;
			this.cost = cost;
			this.amplifier = amplifier;
			this.description = description;
			this.displayItem = displayItem;
			this.effect = effect;
		}
	}

	public record ActiveBuff(long guildId, GuildBuffType type, long expiresAt, String activatedBy) {
		public long remainingMs() {
			return Math.max(0L, expiresAt - System.currentTimeMillis());
		}
	}

	public record BuffActivateResult(boolean success, String message, long guildId, long expiresAt) {}

	public enum GuildRole {
		LEADER("길드장"),
		KNIGHT("길드기사"),
		MEMBER("길드원");

		public final String label;

		GuildRole(String label) {
			this.label = label;
		}
	}

	public record GuildInfo(long id, String name, String tag, UUID leaderUuid, long vaultBalance, int level, long contribution) {}

	public record GuildRankEntry(long id, String name, String tag, int level, long contribution, long vaultBalance, int memberCount) {}

	public record GuildMember(UUID uuid, String name, long guildId, GuildRole role, long contribution) {}

	public record Invite(long guildId, String guildName, UUID inviterUuid, String inviterName, long expiresAt) {}

	public record SummonRequest(
		long guildId,
		String guildName,
		UUID leaderUuid,
		String leaderName,
		UUID knightUuid,
		String dimension,
		int x, int y, int z,
		long expiresAt
	) {}

	public record Result(boolean success, String message) {}

	private final DatabaseManager db;
	private final EconomyService economy;
	private final Map<UUID, Invite> pendingInvites = new ConcurrentHashMap<>();
	private final Map<UUID, SummonRequest> pendingSummons = new ConcurrentHashMap<>();
	private final Map<UUID, Long> summonCooldowns = new ConcurrentHashMap<>();

	public GuildService(DatabaseManager db, EconomyService economy) {
		this.db = db;
		this.economy = economy;
	}

	public Result createGuild(UUID leaderUuid, String leaderName, String name, String tag) {
		String cleanName = name == null ? "" : name.trim();
		String cleanTag = tag == null ? "" : tag.trim();
		if (cleanName.length() < 2 || cleanName.length() > 16) {
			return new Result(false, "길드 이름은 2~16자여야 합니다.");
		}
		if (cleanTag.isEmpty() || cleanTag.length() > 5) {
			cleanTag = cleanName.substring(0, Math.min(3, cleanName.length()));
		}
		final String finalTag = cleanTag;

		return db.inTransaction(conn -> {
			if (findMemberInternal(conn, leaderUuid) != null) {
				return new Result(false, "이미 길드에 소속되어 있습니다.");
			}
			economy.ensureAccountInternal(conn, leaderUuid, leaderName);
			long bal = economy.getBalanceInternal(conn, leaderUuid);
			if (bal < CREATE_COST) {
				return new Result(false, "길드 창설 비용(" + EconomyService.formatMoney(CREATE_COST) + ")이 부족합니다.");
			}
			try (PreparedStatement check = conn.prepareStatement("SELECT 1 FROM guilds WHERE LOWER(name) = LOWER(?)")) {
				check.setString(1, cleanName);
				try (ResultSet rs = check.executeQuery()) {
					if (rs.next()) return new Result(false, "이미 사용 중인 길드 이름입니다.");
				}
			}

			economy.updateBalanceInternal(conn, leaderUuid, bal - CREATE_COST);
			economy.auditInternal(conn, leaderUuid.toString(), null, "GUILD_CREATE", -CREATE_COST, cleanName);

			long now = System.currentTimeMillis();
			long guildId;
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO guilds (name, tag, leader_uuid, vault_balance, level, contribution, created_at)
				VALUES (?, ?, ?, 0, 1, 0, ?)
			""", Statement.RETURN_GENERATED_KEYS)) {
				ps.setString(1, cleanName);
				ps.setString(2, finalTag);
				ps.setString(3, leaderUuid.toString());
				ps.setLong(4, now);
				ps.executeUpdate();
				try (ResultSet keys = ps.getGeneratedKeys()) {
					guildId = keys.next() ? keys.getLong(1) : -1L;
				}
			}

			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO guild_members (uuid, name, guild_id, role, contribution, joined_at)
				VALUES (?, ?, ?, 'LEADER', 0, ?)
			""")) {
				ps.setString(1, leaderUuid.toString());
				ps.setString(2, leaderName);
				ps.setLong(3, guildId);
				ps.setLong(4, now);
				ps.executeUpdate();
			}
			return new Result(true, "길드 [" + cleanName + "]이(가) 창설되었습니다!");
		});
	}

	public Optional<GuildMember> getMember(UUID uuid) {
		return db.inTransaction(conn -> Optional.ofNullable(findMemberInternal(conn, uuid)));
	}

	public Optional<GuildInfo> getGuildByPlayer(UUID uuid) {
		return db.inTransaction(conn -> {
			GuildMember m = findMemberInternal(conn, uuid);
			if (m == null) return Optional.empty();
			return Optional.ofNullable(findGuildInternal(conn, m.guildId()));
		});
	}

	public boolean areSameGuild(UUID a, UUID b) {
		if (a == null || b == null) return false;
		if (a.equals(b)) return true;
		return db.inTransaction(conn -> {
			GuildMember ma = findMemberInternal(conn, a);
			if (ma == null) return false;
			GuildMember mb = findMemberInternal(conn, b);
			return mb != null && ma.guildId() == mb.guildId();
		});
	}

	// ---------------- Guild Vault Buffs ----------------

	public BuffActivateResult activateBuff(UUID actorUuid, String actorName, GuildBuffType type) {
		long now = System.currentTimeMillis();
		return db.inTransaction(conn -> {
			GuildMember m = findMemberInternal(conn, actorUuid);
			if (m == null) {
				return new BuffActivateResult(false, "소속된 길드가 없습니다.", -1L, 0L);
			}
			if (m.role() != GuildRole.LEADER && m.role() != GuildRole.KNIGHT) {
				return new BuffActivateResult(false, "길드장 또는 길드기사만 길드 버프를 발동할 수 있습니다.", m.guildId(), 0L);
			}
			// Block duplicate activation if the same buff is already active
			try (PreparedStatement chk = conn.prepareStatement(
				"SELECT expires_at FROM guild_active_buffs WHERE guild_id = ? AND buff_type = ? AND expires_at > ?")) {
				chk.setLong(1, m.guildId());
				chk.setString(2, type.name());
				chk.setLong(3, now);
				try (ResultSet rs = chk.executeQuery()) {
					if (rs.next()) {
						long remSec = (rs.getLong(1) - now + 999) / 1000;
						return new BuffActivateResult(false,
							String.format("이미 [%s] 버프가 활성화되어 있습니다. (%d분 %02d초 남음)", type.label, remSec / 60, remSec % 60),
							m.guildId(), 0L);
					}
				}
			}

			long cdUntil = getBuffCooldownUntilInternal(conn, m.guildId());
			if (cdUntil > now) {
				long sec = (cdUntil - now + 999) / 1000;
				long min = sec / 60;
				long remSec = sec % 60;
				return new BuffActivateResult(false, String.format("길드 버프 쿨타임이 남아 있습니다. (%d분 %02d초)", min, remSec), m.guildId(), 0L);
			}

			// Atomic vault_balance >= cost guard
			try (PreparedStatement ps = conn.prepareStatement(
				"UPDATE guilds SET vault_balance = vault_balance - ? WHERE id = ? AND vault_balance >= ?")) {
				ps.setLong(1, type.cost);
				ps.setLong(2, m.guildId());
				ps.setLong(3, type.cost);
				if (ps.executeUpdate() == 0) {
					return new BuffActivateResult(false, "길드 금고 잔액이 부족합니다. (필요: " + EconomyService.formatMoney(type.cost) + ")", m.guildId(), 0L);
				}
			}

			long expiresAt = now + BUFF_DURATION_MS;
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO guild_active_buffs (guild_id, buff_type, expires_at, activated_by)
				VALUES (?, ?, ?, ?)
				ON CONFLICT(guild_id, buff_type) DO UPDATE SET expires_at = excluded.expires_at, activated_by = excluded.activated_by
			""")) {
				ps.setLong(1, m.guildId());
				ps.setString(2, type.name());
				ps.setLong(3, expiresAt);
				ps.setString(4, actorName);
				ps.executeUpdate();
			}

			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO guild_buff_cooldowns (guild_id, cooldown_until)
				VALUES (?, ?)
				ON CONFLICT(guild_id) DO UPDATE SET cooldown_until = excluded.cooldown_until
			""")) {
				ps.setLong(1, m.guildId());
				ps.setLong(2, now + BUFF_COOLDOWN_MS);
				ps.executeUpdate();
			}

			economy.auditInternal(conn, actorUuid.toString(), null, "GUILD_BUFF", -type.cost,
				"guild=" + m.guildId() + " buff=" + type.name());

			return new BuffActivateResult(true, "길드 버프 [" + type.label + "]을(를) 30분간 발동했습니다!", m.guildId(), expiresAt);
		});
	}

	public List<ActiveBuff> getActiveBuffs(long guildId) {
		long now = System.currentTimeMillis();
		return db.inTransaction(conn -> {
			List<ActiveBuff> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT guild_id, buff_type, expires_at, activated_by FROM guild_active_buffs WHERE guild_id = ? AND expires_at > ?")) {
				ps.setLong(1, guildId);
				ps.setLong(2, now);
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						try {
							out.add(new ActiveBuff(
								rs.getLong(1),
								GuildBuffType.valueOf(rs.getString(2)),
								rs.getLong(3),
								rs.getString(4)
							));
						} catch (IllegalArgumentException ignored) {
						}
					}
				}
			}
			return out;
		});
	}

	public long getBuffCooldownRemainingMs(long guildId) {
		long now = System.currentTimeMillis();
		return db.inTransaction(conn -> Math.max(0L, getBuffCooldownUntilInternal(conn, guildId) - now));
	}

	public int pruneExpiredBuffs() {
		long now = System.currentTimeMillis();
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guild_active_buffs WHERE expires_at <= ?")) {
				ps.setLong(1, now);
				return ps.executeUpdate();
			}
		});
	}

	public void applyActiveBuffsToPlayer(ServerPlayer player) {
		Optional<GuildMember> m = getMember(player.getUUID());
		if (m.isEmpty()) return;
		List<ActiveBuff> buffs = getActiveBuffs(m.get().guildId());
		for (ActiveBuff b : buffs) {
			int ticks = (int) Math.min(Integer.MAX_VALUE, b.remainingMs() / 50L);
			if (ticks > 20) {
				player.addEffect(new MobEffectInstance(b.type().effect, ticks, b.type().amplifier, true, true, true));
			}
		}
	}

	public void applyBuffToOnlineMembers(MinecraftServer server, long guildId, GuildBuffType type, long expiresAt, String actorName) {
		if (server == null) return;
		long remMs = Math.max(0L, expiresAt - System.currentTimeMillis());
		int ticks = (int) Math.min(Integer.MAX_VALUE, remMs / 50L);
		if (ticks <= 0) return;
		for (GuildMember m : getMembers(guildId)) {
			ServerPlayer sp = server.getPlayerList().getPlayer(m.uuid());
			if (sp != null) {
				sp.addEffect(new MobEffectInstance(type.effect, ticks, type.amplifier, true, true, true));
				sp.sendSystemMessage(Component.literal("✦ [길드 버프] " + actorName + "님이 [" + type.label + "] 버프를 30분간 발동했습니다!")
					.withStyle(net.minecraft.ChatFormatting.GOLD, net.minecraft.ChatFormatting.BOLD));
				kr.dalmarket.ui.UiTheme.playPrivateSound(sp, SoundEvents.BEACON_ACTIVATE, 0.7f, 1.2f);
				sp.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, sp.getX(), sp.getY() + 1.0, sp.getZ(), 18, 0.5, 0.6, 0.5, 0.05);
			}
		}
	}

	public void stripGuildBuffs(ServerPlayer player, List<ActiveBuff> previousBuffs) {
		if (player == null || previousBuffs == null) return;
		for (ActiveBuff b : previousBuffs) {
			player.removeEffect(b.type().effect);
		}
	}

	private long getBuffCooldownUntilInternal(Connection conn, long guildId) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT cooldown_until FROM guild_buff_cooldowns WHERE guild_id = ?")) {
			ps.setLong(1, guildId);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getLong(1) : 0L;
			}
		}
	}

	public List<GuildMember> getMembers(long guildId) {
		return db.inTransaction(conn -> {
			List<GuildMember> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT uuid, name, guild_id, role, contribution
				FROM guild_members WHERE guild_id = ?
				ORDER BY CASE role WHEN 'LEADER' THEN 0 WHEN 'KNIGHT' THEN 1 ELSE 2 END, contribution DESC, name ASC
			""")) {
				ps.setLong(1, guildId);
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new GuildMember(
							UUID.fromString(rs.getString(1)),
							rs.getString(2),
							rs.getLong(3),
							GuildRole.valueOf(rs.getString(4)),
							rs.getLong(5)
						));
					}
				}
			}
			return out;
		});
	}

	public Result invitePlayer(UUID inviterUuid, String inviterName, UUID targetUuid) {
		return db.inTransaction(conn -> {
			GuildMember inviter = findMemberInternal(conn, inviterUuid);
			if (inviter == null || inviter.role() == GuildRole.MEMBER) {
				return new Result(false, "길드장 또는 길드기사만 초대할 수 있습니다.");
			}
			if (findMemberInternal(conn, targetUuid) != null) {
				return new Result(false, "대상 플레이어는 이미 길드에 소속되어 있습니다.");
			}
			if (countMembersInternal(conn, inviter.guildId()) >= MAX_MEMBERS) {
				return new Result(false, "길드 최대 인원(" + MAX_MEMBERS + "명)에 도달했습니다.");
			}
			GuildInfo guild = findGuildInternal(conn, inviter.guildId());
			pendingInvites.put(targetUuid, new Invite(guild.id(), guild.name(), inviterUuid, inviterName, System.currentTimeMillis() + INVITE_EXPIRE_MS));
			return new Result(true, "초대를 보냈습니다.");
		});
	}

	public Result acceptInvite(UUID playerUuid, String playerName) {
		Invite inv = pendingInvites.get(playerUuid);
		if (inv == null || inv.expiresAt() < System.currentTimeMillis()) {
			pendingInvites.remove(playerUuid);
			return new Result(false, "유효한 길드 초대가 없습니다.");
		}
		return db.inTransaction(conn -> {
			if (findMemberInternal(conn, playerUuid) != null) {
				pendingInvites.remove(playerUuid);
				return new Result(false, "이미 길드에 소속되어 있습니다.");
			}
			if (countMembersInternal(conn, inv.guildId()) >= MAX_MEMBERS) {
				return new Result(false, "길드 인원이 가득 찼습니다.");
			}
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO guild_members (uuid, name, guild_id, role, contribution, joined_at)
				VALUES (?, ?, ?, 'MEMBER', 0, ?)
			""")) {
				ps.setString(1, playerUuid.toString());
				ps.setString(2, playerName);
				ps.setLong(3, inv.guildId());
				ps.setLong(4, System.currentTimeMillis());
				ps.executeUpdate();
			}
			pendingInvites.remove(playerUuid);
			return new Result(true, "[" + inv.guildName() + "] 길드에 가입했습니다!");
		});
	}

	public Result leaveGuild(UUID playerUuid) {
		return db.inTransaction(conn -> {
			GuildMember m = findMemberInternal(conn, playerUuid);
			if (m == null) return new Result(false, "소속된 길드가 없습니다.");
			if (m.role() == GuildRole.LEADER) {
				int cnt = countMembersInternal(conn, m.guildId());
				if (cnt > 1) {
					return new Result(false, "길드장은 다른 길드원에게 위임하거나 모든 멤버를 내보낸 뒤 해산할 수 있습니다.");
				}
				if (warehouseNotEmpty(conn,m.guildId())) return new Result(false,"길드 공동 창고를 먼저 비워 주세요.");
				try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guilds WHERE id = ?")) {
					ps.setLong(1, m.guildId());
					ps.executeUpdate();
				}
				return new Result(true, "길드가 해산되었습니다.");
			}
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guild_members WHERE uuid = ?")) {
				ps.setString(1, playerUuid.toString());
				ps.executeUpdate();
			}
			return new Result(true, "길드에서 탈퇴했습니다.");
		});
	}

	public Result setRole(UUID leaderUuid, UUID targetUuid, GuildRole newRole) {
		if (newRole == GuildRole.LEADER) {
			return new Result(false, "길드장 위임은 별도 명령어를 사용하세요.");
		}
		return db.inTransaction(conn -> {
			GuildMember leader = findMemberInternal(conn, leaderUuid);
			GuildMember target = findMemberInternal(conn, targetUuid);
			if (leader == null || leader.role() != GuildRole.LEADER) {
				return new Result(false, "길드장만 역할을 변경할 수 있습니다.");
			}
			if (target == null || target.guildId() != leader.guildId()) {
				return new Result(false, "같은 길드원이 아닙니다.");
			}
			if (target.role() == GuildRole.LEADER) {
				return new Result(false, "길드장의 역할은 변경할 수 없습니다.");
			}
			try (PreparedStatement ps = conn.prepareStatement("UPDATE guild_members SET role = ? WHERE uuid = ?")) {
				ps.setString(1, newRole.name());
				ps.setString(2, targetUuid.toString());
				ps.executeUpdate();
			}
			return new Result(true, target.name() + "님의 역할을 [" + newRole.label + "](으)로 변경했습니다.");
		});
	}

	public Result depositVault(UUID playerUuid, String playerName, long amount) {
		if (amount <= 0) return new Result(false, "1달빛 이상 입금해야 합니다.");
		return db.inTransaction(conn -> {
			GuildMember m = findMemberInternal(conn, playerUuid);
			if (m == null) return new Result(false, "소속된 길드가 없습니다.");
			economy.ensureAccountInternal(conn, playerUuid, playerName);
			long bal = economy.getBalanceInternal(conn, playerUuid);
			if (bal < amount) return new Result(false, "잔액이 부족합니다.");

			economy.updateBalanceInternal(conn, playerUuid, bal - amount);
			economy.auditInternal(conn, playerUuid.toString(), null, "GUILD_VAULT_DEPOSIT", -amount, "guild=" + m.guildId());

			long contribAdd = Math.max(1L, amount / 100L);
			try (PreparedStatement ps = conn.prepareStatement("""
				UPDATE guilds SET vault_balance = vault_balance + ?, contribution = contribution + ? WHERE id = ?
			""")) {
				ps.setLong(1, amount);
				ps.setLong(2, contribAdd);
				ps.setLong(3, m.guildId());
				ps.executeUpdate();
			}
			try (PreparedStatement ps = conn.prepareStatement("UPDATE guild_members SET contribution = contribution + ? WHERE uuid = ?")) {
				ps.setLong(1, contribAdd);
				ps.setString(2, playerUuid.toString());
				ps.executeUpdate();
			}
			recalcLevelInternal(conn, m.guildId());
			return new Result(true, "길드 금고에 " + EconomyService.formatMoney(amount) + "을(를) 입금했습니다. (공헌도 +" + contribAdd + ")");
		});
	}

	public Result withdrawVault(UUID playerUuid, String playerName, long amount) {
		if (amount <= 0) return new Result(false, "1달빛 이상 출금해야 합니다.");
		return db.inTransaction(conn -> {
			GuildMember m = findMemberInternal(conn, playerUuid);
			if (m == null || m.role() != GuildRole.LEADER) {
				return new Result(false, "길드장만 금고에서 출금할 수 있습니다.");
			}
			GuildInfo guild = findGuildInternal(conn, m.guildId());
			if (guild.vaultBalance() < amount) {
				return new Result(false, "길드 금고 잔액이 부족합니다.");
			}
			economy.ensureAccountInternal(conn, playerUuid, playerName);
			long bal = economy.getBalanceInternal(conn, playerUuid);
			economy.updateBalanceInternal(conn, playerUuid, bal + amount);
			try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET vault_balance = vault_balance - ? WHERE id = ?")) {
				ps.setLong(1, amount);
				ps.setLong(2, m.guildId());
				ps.executeUpdate();
			}
			economy.auditInternal(conn, playerUuid.toString(), null, "GUILD_VAULT_WITHDRAW", amount, "guild=" + m.guildId());
			return new Result(true, "길드 금고에서 " + EconomyService.formatMoney(amount) + "을(를) 출금했습니다.");
		});
	}

	// ---------------- Knight Summon System ----------------

	public Result requestKnightSummon(UUID leaderUuid, String leaderName, UUID knightUuid,
	                                  String dimension, int x, int y, int z, CombatTagService combat) {
		if (combat != null && combat.isInCombat(leaderUuid)) {
			return new Result(false, "전투 중에는 길드기사를 소환할 수 없습니다! (" + combat.remainingSeconds(leaderUuid) + "초 남음)");
		}
		if (combat != null && combat.isInCombat(knightUuid)) {
			return new Result(false, "대상 길드기사가 현재 전투 중입니다.");
		}
		long now = System.currentTimeMillis();
		Long cdUntil = summonCooldowns.get(leaderUuid);
		if (cdUntil != null && cdUntil > now) {
			long sec = (cdUntil - now + 999) / 1000;
			return new Result(false, "길드기사 소환 쿨타임이 남아 있습니다. (" + sec + "초)");
		}
		return db.inTransaction(conn -> {
			GuildMember leader = findMemberInternal(conn, leaderUuid);
			GuildMember knight = findMemberInternal(conn, knightUuid);
			if (leader == null || leader.role() != GuildRole.LEADER) {
				return new Result(false, "길드장만 길드기사를 소환할 수 있습니다.");
			}
			if (knight == null || knight.guildId() != leader.guildId() || knight.role() != GuildRole.KNIGHT) {
				return new Result(false, "같은 길드의 [길드기사]에게만 소환을 요청할 수 있습니다.");
			}
			GuildInfo guild = findGuildInternal(conn, leader.guildId());
			SummonRequest req = new SummonRequest(
				guild.id(), guild.name(), leaderUuid, leaderName, knightUuid, dimension, x, y, z, now + SUMMON_EXPIRE_MS
			);
			pendingSummons.put(knightUuid, req);
			summonCooldowns.put(leaderUuid, now + SUMMON_COOLDOWN_MS);
			return new Result(true, knight.name() + " 기사에게 소환 요청을 보냈습니다!");
		});
	}

	public Optional<SummonRequest> getPendingSummon(UUID knightUuid) {
		SummonRequest req = pendingSummons.get(knightUuid);
		if (req == null) return Optional.empty();
		if (req.expiresAt() < System.currentTimeMillis()) {
			pendingSummons.remove(knightUuid);
			return Optional.empty();
		}
		return Optional.of(req);
	}

	public Optional<SummonRequest> consumeSummon(UUID knightUuid) {
		SummonRequest req = pendingSummons.remove(knightUuid);
		if (req == null || req.expiresAt() < System.currentTimeMillis()) {
			return Optional.empty();
		}
		return Optional.of(req);
	}

	public Result adminDisbandGuild(String guildName) {
		return db.inTransaction(conn -> {
			try (PreparedStatement q=conn.prepareStatement("SELECT id FROM guilds WHERE LOWER(name)=LOWER(?)")) {
                q.setString(1,guildName);try(ResultSet rs=q.executeQuery()){if(rs.next() && warehouseNotEmpty(conn,rs.getLong(1))) return new Result(false,"길드 공동 창고를 먼저 비워 주세요.");}
            }
			try (PreparedStatement ps = conn.prepareStatement("DELETE FROM guilds WHERE LOWER(name) = LOWER(?)")) {
				ps.setString(1, guildName);
				int rows = ps.executeUpdate();
				if (rows == 0) return new Result(false, "길드 [" + guildName + "]을(를) 찾을 수 없습니다.");
				return new Result(true, "관리자 권한으로 길드 [" + guildName + "]을(를) 강제 해산했습니다.");
			}
		});
	}

    private boolean warehouseNotEmpty(Connection conn,long guildId) throws SQLException {
        try(PreparedStatement q=conn.prepareStatement("SELECT 1 FROM luna_guild_items WHERE guild_id=? LIMIT 1")) {
            q.setLong(1,guildId);try(ResultSet rs=q.executeQuery()){return rs.next();}
        }
    }

	public List<GuildRankEntry> getTopGuilds(int limit) {
		return db.inTransaction(conn -> {
			List<GuildRankEntry> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT g.id, g.name, g.tag, g.level, g.contribution, g.vault_balance,
				       (SELECT COUNT(*) FROM guild_members m WHERE m.guild_id = g.id) AS member_cnt
				FROM guilds g
				ORDER BY g.level DESC, g.contribution DESC, g.vault_balance DESC, g.id ASC
				LIMIT ?
			""")) {
				ps.setInt(1, Math.max(1, limit));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new GuildRankEntry(
							rs.getLong(1),
							rs.getString(2),
							rs.getString(3),
							rs.getInt(4),
							rs.getLong(5),
							rs.getLong(6),
							rs.getInt(7)
						));
					}
				}
			}
			return out;
		});
	}

	private void recalcLevelInternal(Connection conn, long guildId) throws SQLException {
		GuildInfo g = findGuildInternal(conn, guildId);
		if (g == null) return;
		int nextLevel = Math.min(20, 1 + (int) Math.floor(Math.sqrt(g.contribution() / 50.0)));
		if (nextLevel != g.level()) {
			try (PreparedStatement ps = conn.prepareStatement("UPDATE guilds SET level = ? WHERE id = ?")) {
				ps.setInt(1, nextLevel);
				ps.setLong(2, guildId);
				ps.executeUpdate();
			}
		}
	}

	private GuildMember findMemberInternal(Connection conn, UUID uuid) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT uuid, name, guild_id, role, contribution FROM guild_members WHERE uuid = ?")) {
			ps.setString(1, uuid.toString());
			try (ResultSet rs = ps.executeQuery()) {
				if (!rs.next()) return null;
				return new GuildMember(
					UUID.fromString(rs.getString(1)),
					rs.getString(2),
					rs.getLong(3),
					GuildRole.valueOf(rs.getString(4)),
					rs.getLong(5)
				);
			}
		}
	}

	private GuildInfo findGuildInternal(Connection conn, long id) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT id, name, tag, leader_uuid, vault_balance, level, contribution FROM guilds WHERE id = ?")) {
			ps.setLong(1, id);
			try (ResultSet rs = ps.executeQuery()) {
				if (!rs.next()) return null;
				return new GuildInfo(
					rs.getLong(1),
					rs.getString(2),
					rs.getString(3),
					UUID.fromString(rs.getString(4)),
					rs.getLong(5),
					rs.getInt(6),
					rs.getLong(7)
				);
			}
		}
	}

	private int countMembersInternal(Connection conn, long guildId) throws SQLException {
		try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM guild_members WHERE guild_id = ?")) {
			ps.setLong(1, guildId);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getInt(1) : 0;
			}
		}
	}
}


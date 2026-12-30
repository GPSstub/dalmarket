package kr.dalmarket.economy;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.gameplay.PermanentLevelService;
import kr.dalmarket.social.FriendService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.TeamService;
import kr.dalmarket.social.TitleService;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PvP Bounty & Fame System:
 *  - 5% placement fee (charged on top), 10s placement cooldown, atomic DELETE-before-payout
 *  - Persistent player_fame with exclusive top/#1/100M/40M fame titles
 *  - Anti-farming checks (blocks self, teammates, guildmates, friends, >100 perm-level gap, 5-min killer-victim cooldown)
 *  - PvP-only attack/defense fame scaling
 */
public final class BountyService {
	public static volatile BountyService INSTANCE;

	public static final long MIN_BOUNTY = 1_000L;
	public static final long MAX_TOTAL_BOUNTY = 10_000_000L;
	public static final double FEE_RATE = 0.05;
	public static final long PLACE_COOLDOWN_MS = 10_000L;

	public static final long FAME_ABSOLUTE_MIN = 10_000_000L;
	public static final long FAME_SWORD_EMPEROR = 40_000_000L;
	public static final long FAME_SWORD_SAINT = 100_000_000L;
	public static final long BASE_FAME_GAIN = 30_000L;
	public static final int MAX_PVP_LEVEL_GAP = 100;
	public static final long PVP_PAIR_COOLDOWN_MS = 5 * 60_000L;

	public record BountyEntry(UUID targetUuid, String targetName, long totalAmount, long updatedAt) {}

	public record FameEntry(UUID uuid, String name, long fame) {}

	public record PlaceResult(boolean success, String message, long newTotal, long feePaid) {}

	public record ClaimResult(boolean claimed, String message, long amount) {}

	public record PvpKillOutcome(
		boolean validPvp,
		String blockReason,
		long fameGained,
		long fameLost,
		long killerNewFame,
		long victimNewFame,
		boolean bountyClaimed,
		long bountyAmount,
		String bountyMessage
	) {}

	private final DatabaseManager db;
	private final EconomyService economy;
	private final TeamService teams;
	private final GuildService guilds;
	private final FriendService friends;
	private volatile PermanentLevelService permLevels;
	private volatile TitleService titles;

	private final Map<UUID, Long> placeCooldowns = new ConcurrentHashMap<>();
	private final Map<UUID, Long> fameCache = new ConcurrentHashMap<>();
	private final Map<String, Long> pvpPairCooldowns = new ConcurrentHashMap<>();
	private volatile UUID cachedTop1Uuid = null;
	private volatile long cachedTop1At = 0L;

	public BountyService(DatabaseManager db, EconomyService economy, TeamService teams, GuildService guilds, FriendService friends) {
		this.db = db;
		this.economy = economy;
		this.teams = teams;
		this.guilds = guilds;
		this.friends = friends;
		INSTANCE = this;
	}

	public void setPermanentLevels(PermanentLevelService permLevels) {
		this.permLevels = permLevels;
	}

	public void setTitles(TitleService titles) {
		this.titles = titles;
	}

	// =========================================================================
	// Fame & Exclusive Fame Titles
	// =========================================================================

	public long getFame(UUID uuid) {
		if (uuid == null) return 0L;
		Long cached = fameCache.get(uuid);
		if (cached != null) return cached;
		long loaded = db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("SELECT fame FROM player_fame WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					return rs.next() ? rs.getLong(1) : 0L;
				}
			}
		});
		fameCache.put(uuid, loaded);
		return loaded;
	}

	public long setFame(UUID uuid, String name, long amount) {
		long safe = Math.max(0L, amount);
		long now = System.currentTimeMillis();
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_fame (uuid, name, fame, updated_at)
				VALUES (?, ?, ?, ?)
				ON CONFLICT(uuid) DO UPDATE SET
					name = CASE WHEN excluded.name != '' THEN excluded.name ELSE player_fame.name END,
					fame = excluded.fame,
					updated_at = excluded.updated_at
			""")) {
				ps.setString(1, uuid.toString());
				ps.setString(2, name == null ? "" : name);
				ps.setLong(3, safe);
				ps.setLong(4, now);
				ps.executeUpdate();
			}
		});
		fameCache.put(uuid, safe);
		cachedTop1At = 0L; // Invalidate #1 cache
		return safe;
	}

	public List<FameEntry> getTopFame(int limit) {
		return db.inTransaction(conn -> {
			List<FameEntry> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT uuid, name, fame
				FROM player_fame
				WHERE fame > 0
				ORDER BY fame DESC, updated_at ASC
				LIMIT ?
			""")) {
				ps.setInt(1, Math.max(1, limit));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new FameEntry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3)));
					}
				}
			}
			return out;
		});
	}

	public Optional<UUID> getTop1Uuid() {
		long now = System.currentTimeMillis();
		if (now - cachedTop1At < 3_000L) {
			return Optional.ofNullable(cachedTop1Uuid);
		}
		UUID top1 = db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT uuid FROM player_fame
				WHERE fame > 0
				ORDER BY fame DESC, updated_at ASC
				LIMIT 1
			""")) {
				try (ResultSet rs = ps.executeQuery()) {
					return rs.next() ? UUID.fromString(rs.getString(1)) : null;
				}
			}
		});
		cachedTop1Uuid = top1;
		cachedTop1At = now;
		return Optional.ofNullable(top1);
	}

	/**
	 * Strictly mutually exclusive fame title:
	 *  - #1 in fame (>= 10,000,000) -> [✦ 절대자 ✦] ONLY
	 *  - non-#1 with fame >= 100,000,000 -> [✧ 검성 ✧] ONLY
	 *  - non-#1 with fame >= 40,000,000 -> [✦ 검황 ✦] ONLY
	 */
	public Optional<TitleService.TitleDef> getExclusiveFameTitle(UUID uuid) {
		if (uuid == null) return Optional.empty();
		long fame = getFame(uuid);
		if (fame <= 0L) return Optional.empty();
		Optional<UUID> top1 = getTop1Uuid();
		if (fame >= FAME_ABSOLUTE_MIN && top1.isPresent() && top1.get().equals(uuid)) {
			return Optional.of(resolveFameTitleDef("fame_absolute", "✦ 절대자 ✦", "#FF2E63"));
		}
		if (fame >= FAME_SWORD_SAINT) {
			return Optional.of(resolveFameTitleDef("fame_sword_saint", "✧ 검성 ✧", "#38BDF8"));
		}
		if (fame >= FAME_SWORD_EMPEROR) {
			return Optional.of(resolveFameTitleDef("fame_sword_emperor", "✦ 검황 ✦", "#F59E0B"));
		}
		return Optional.empty();
	}

	private TitleService.TitleDef resolveFameTitleDef(String key, String fallbackText, String fallbackHex) {
		if (titles != null) {
			return titles.getTitleDef(key).orElse(new TitleService.TitleDef(key, fallbackText, fallbackHex, true));
		}
		return new TitleService.TitleDef(key, fallbackText, fallbackHex, true);
	}

	// =========================================================================
	// PvP-Only Combat Scaling
	// =========================================================================

	public static double atkBonusForFame(long fame) {
		return Math.min(0.15, 0.03 * Math.log10(1.0 + Math.max(0L, fame) / 100_000.0));
	}

	public static double defReductionForFame(long fame) {
		return Math.min(0.12, 0.024 * Math.log10(1.0 + Math.max(0L, fame) / 100_000.0));
	}

	public float scalePvpDamage(UUID attackerUuid, UUID victimUuid, float baseDamage) {
		if (baseDamage <= 0f) return baseDamage;
		double atkBonus = atkBonusForFame(getFame(attackerUuid));
		double defReduction = defReductionForFame(getFame(victimUuid));
		double scaled = baseDamage * (1.0 + atkBonus) * (1.0 - defReduction);
		return (float) Math.max(Math.min(0.5, baseDamage), scaled);
	}

	// =========================================================================
	// PvP Kill Processing (Fame Transfer + Bounty Claim)
	// =========================================================================

	public PvpKillOutcome processPvpKill(UUID killerUuid, String killerName, UUID victimUuid, String victimName) {
		if (killerUuid == null || victimUuid == null || killerUuid.equals(victimUuid)) {
			return new PvpKillOutcome(false, "", 0, 0, 0, 0, false, 0, "");
		}
		if (teams.areTeammates(killerUuid, victimUuid)) {
			return new PvpKillOutcome(false, "팀원 처치는 명성 및 현상금에 반영되지 않습니다.", 0, 0, 0, 0, false, 0, "");
		}
		if (guilds.areSameGuild(killerUuid, victimUuid)) {
			return new PvpKillOutcome(false, "같은 길드원 처치는 명성 및 현상금에 반영되지 않습니다.", 0, 0, 0, 0, false, 0, "");
		}
		if (friends.areFriends(killerUuid, victimUuid)) {
			return new PvpKillOutcome(false, "친구 처치는 명성 및 현상금에 반영되지 않습니다.", 0, 0, 0, 0, false, 0, "");
		}
		if (permLevels != null) {
			int kLv = permLevels.getLevel(killerUuid);
			int vLv = permLevels.getLevel(victimUuid);
			if (Math.abs(kLv - vLv) > MAX_PVP_LEVEL_GAP) {
				return new PvpKillOutcome(false, "영구 레벨 차이가 " + MAX_PVP_LEVEL_GAP + "을 초과하여 명성/현상금이 변동되지 않습니다. (Lv." + kLv + " vs Lv." + vLv + ")",
					0, 0, 0, 0, false, 0, "");
			}
		}

		long now = System.currentTimeMillis();
		String pairKey = killerUuid + ":" + victimUuid;
		Long cdUntil = pvpPairCooldowns.get(pairKey);
		if (cdUntil != null && cdUntil > now) {
			long sec = (cdUntil - now + 999) / 1000;
			return new PvpKillOutcome(false, "동일 대상 PvP 명성/현상금 쿨타임이 남아 있습니다. (" + sec + "초)", 0, 0, 0, 0, false, 0, "");
		}
		pvpPairCooldowns.put(pairKey, now + PVP_PAIR_COOLDOWN_MS);

		long killerFame = getFame(killerUuid);
		long victimFame = getFame(victimUuid);
		double denom = Math.max(100_000.0, (double) Math.max(killerFame, victimFame));
		double norm = Math.max(-1.0, Math.min(1.0, (victimFame - killerFame) / denom));

		double gainMult = norm >= 0.0 ? (1.0 + 1.5 * norm) : (1.0 + 0.5 * norm);
		double lossMult = norm >= 0.0 ? (1.0 + 0.5 * norm) : (1.0 + 0.7 * norm);

		long gain = Math.max(1L, Math.round(BASE_FAME_GAIN * gainMult));
		long baseLoss = victimFame >= FAME_SWORD_EMPEROR ? 30_000L : 10_000L;
		long loss = Math.max(1L, Math.round(baseLoss * lossMult));

		long newKillerFame = killerFame + gain;
		long newVictimFame = Math.max(0L, victimFame - loss);
		long actualLost = victimFame - newVictimFame;

		setFame(killerUuid, killerName, newKillerFame);
		setFame(victimUuid, victimName, newVictimFame);

		ClaimResult claim = claimOnKillInternal(killerUuid, killerName, victimUuid, victimName);
		return new PvpKillOutcome(
			true, "", gain, actualLost, newKillerFame, newVictimFame,
			claim.claimed(), claim.amount(), claim.message()
		);
	}

	public PlaceResult placeBounty(UUID issuerUuid, String issuerName, UUID targetUuid, String targetName, long amount) {
		if (issuerUuid == null || targetUuid == null) {
			return new PlaceResult(false, "잘못된 플레이어 정보입니다.", 0L, 0L);
		}
		if (issuerUuid.equals(targetUuid)) {
			return new PlaceResult(false, "자기 자신에게는 현상금을 걸 수 없습니다.", 0L, 0L);
		}
		if (guilds.getGuildByPlayer(issuerUuid).isEmpty()) return new PlaceResult(false, "길드 가입자만 현상금을 등록할 수 있습니다.",0L,0L);
		if (amount < MIN_BOUNTY) {
			return new PlaceResult(false, "최소 현상금은 " + EconomyService.formatMoney(MIN_BOUNTY) + "입니다.", 0L, 0L);
		}
		if (amount > MAX_TOTAL_BOUNTY) {
			return new PlaceResult(false, "대상 플레이어의 최대 누적 현상금(" + EconomyService.formatMoney(MAX_TOTAL_BOUNTY) + ")을 초과합니다.", 0L, 0L);
		}
		long now = System.currentTimeMillis();
		Long cdUntil = placeCooldowns.get(issuerUuid);
		if (cdUntil != null && cdUntil > now) {
			long sec = (cdUntil - now + 999) / 1000;
			return new PlaceResult(false, "현상금 등록 쿨타임이 남아 있습니다. (" + sec + "초)", 0L, 0L);
		}

		long fee = Math.round(amount * FEE_RATE);
		long totalCost = amount + fee;

		PlaceResult result = db.inTransaction(conn -> {
			long current = 0L;
			try (PreparedStatement ps = conn.prepareStatement("SELECT total_amount FROM bounties WHERE target_uuid = ?")) {
				ps.setString(1, targetUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) current = rs.getLong(1);
				}
			}
			if (amount > MAX_TOTAL_BOUNTY - current) {
				return new PlaceResult(false, "대상 플레이어의 최대 누적 현상금(" + EconomyService.formatMoney(MAX_TOTAL_BOUNTY) + ")을 초과합니다.", current, 0L);
			}

			economy.ensureAccountInternal(conn, issuerUuid, issuerName);
			long bal = economy.getBalanceInternal(conn, issuerUuid);
			if (bal < totalCost) {
				return new PlaceResult(false, "잔액이 부족합니다. (현상금 " + EconomyService.formatMoney(amount)
					+ " + 수수료 5% " + EconomyService.formatMoney(fee) + " = " + EconomyService.formatMoney(totalCost) + ")", current, fee);
			}

			economy.updateBalanceInternal(conn, issuerUuid, bal - totalCost);
			economy.auditInternal(conn, issuerUuid.toString(), targetUuid.toString(), "BOUNTY_PLACE", -totalCost,
				targetName + " +" + amount + " (fee=" + fee + ")");

			long newTotal = current + amount;
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO bounties (target_uuid, target_name, total_amount, updated_at)
				VALUES (?, ?, ?, ?)
				ON CONFLICT(target_uuid) DO UPDATE SET
					target_name = excluded.target_name,
					total_amount = bounties.total_amount + ?,
					updated_at = excluded.updated_at
			""")) {
				ps.setString(1, targetUuid.toString());
				ps.setString(2, targetName);
				ps.setLong(3, amount);
				ps.setLong(4, now);
				ps.setLong(5, amount);
				ps.executeUpdate();
			}

			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO bounty_contributions (target_uuid, issuer_uuid, issuer_name, amount, created_at, issuer_guild)
				VALUES (?, ?, ?, ?, ?, (SELECT g.name FROM guilds g JOIN guild_members m ON g.id=m.guild_id WHERE m.uuid=?))
			""")) {
				ps.setString(1, targetUuid.toString());
				ps.setString(2, issuerUuid.toString());
				ps.setString(3, issuerName);
				ps.setLong(4, amount);
				ps.setLong(5, now);
				ps.setString(6, issuerUuid.toString());
				ps.executeUpdate();
			}

			return new PlaceResult(true, targetName + "님에게 " + EconomyService.formatMoney(amount)
				+ "의 현상금을 걸었습니다! (수수료 " + EconomyService.formatMoney(fee) + ", 누적 " + EconomyService.formatMoney(newTotal) + ")", newTotal, fee);
		});

		if (result.success()) {
			placeCooldowns.put(issuerUuid, now + PLACE_COOLDOWN_MS);
		}
		return result;
	}

	public record Contribution(String issuerName,String guildName,long amount) {}
	public List<Contribution> getContributions(UUID target) {
		return db.inTransaction(conn -> {
			List<Contribution> result = new ArrayList<>();
			try(PreparedStatement ps=conn.prepareStatement("SELECT issuer_name, COALESCE(issuer_guild,'이전 기록'), amount FROM bounty_contributions WHERE target_uuid=? ORDER BY created_at DESC")){
				ps.setString(1,target.toString());
				try(ResultSet rs=ps.executeQuery()){while(rs.next())result.add(new Contribution(rs.getString(1),rs.getString(2),rs.getLong(3)));}
			}
			return result;
		});
	}

	public Optional<BountyEntry> getBounty(UUID targetUuid) {
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT target_uuid, target_name, total_amount, updated_at FROM bounties WHERE target_uuid = ? AND total_amount > 0")) {
				ps.setString(1, targetUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						return Optional.of(new BountyEntry(
							UUID.fromString(rs.getString(1)),
							rs.getString(2),
							rs.getLong(3),
							rs.getLong(4)
						));
					}
				}
			}
			return Optional.empty();
		});
	}

	public List<BountyEntry> getTopBounties(int limit) {
		return db.inTransaction(conn -> {
			List<BountyEntry> out = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement("""
				SELECT target_uuid, target_name, total_amount, updated_at
				FROM bounties
				WHERE total_amount > 0
				ORDER BY total_amount DESC, updated_at ASC
				LIMIT ?
			""")) {
				ps.setInt(1, Math.max(1, limit));
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						out.add(new BountyEntry(
							UUID.fromString(rs.getString(1)),
							rs.getString(2),
							rs.getLong(3),
							rs.getLong(4)
						));
					}
				}
			}
			return out;
		});
	}

	/**
	 * Attempts to claim an active bounty on victimUuid when slain by killerUuid.
	 * Blocks self-kills, teammates, guildmates, and friends to prevent boosting/farming.
	 * Uses atomic DELETE check before crediting payout to guarantee zero double-claims.
	 */
	public ClaimResult claimOnKill(UUID killerUuid, String killerName, UUID victimUuid, String victimName) {
		if (killerUuid == null || victimUuid == null || killerUuid.equals(victimUuid)) {
			return new ClaimResult(false, "", 0L);
		}
		if (teams.areTeammates(killerUuid, victimUuid)) {
			return new ClaimResult(false, "팀원의 현상금은 수령할 수 없습니다.", 0L);
		}
		if (guilds.areSameGuild(killerUuid, victimUuid)) {
			return new ClaimResult(false, "같은 길드원의 현상금은 수령할 수 없습니다.", 0L);
		}
		if (friends.areFriends(killerUuid, victimUuid)) {
			return new ClaimResult(false, "친구의 현상금은 수령할 수 없습니다.", 0L);
		}
		return claimOnKillInternal(killerUuid, killerName, victimUuid, victimName);
	}

	private ClaimResult claimOnKillInternal(UUID killerUuid, String killerName, UUID victimUuid, String victimName) {
		return db.inTransaction(conn -> {
			long amount = 0L;
			try (PreparedStatement ps = conn.prepareStatement("SELECT total_amount FROM bounties WHERE target_uuid = ?")) {
				ps.setString(1, victimUuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) amount = rs.getLong(1);
				}
			}
			if (amount <= 0L) {
				return new ClaimResult(false, "", 0L);
			}

			// Atomic DELETE check before payout
			try (PreparedStatement del = conn.prepareStatement("DELETE FROM bounties WHERE target_uuid = ?")) {
				del.setString(1, victimUuid.toString());
				if (del.executeUpdate() == 0) {
					return new ClaimResult(false, "", 0L);
				}
			}
			try (PreparedStatement delC = conn.prepareStatement("DELETE FROM bounty_contributions WHERE target_uuid = ?")) {
				delC.setString(1, victimUuid.toString());
				delC.executeUpdate();
			}

			economy.ensureAccountInternal(conn, killerUuid, killerName);
			long killerBal = economy.getBalanceInternal(conn, killerUuid);
			economy.updateBalanceInternal(conn, killerUuid, killerBal + amount);
			economy.auditInternal(conn, killerUuid.toString(), victimUuid.toString(), "BOUNTY_CLAIM", amount,
				"claimed bounty on " + victimName);

			return new ClaimResult(true, killerName + "님이 " + victimName + "님의 현상금 " + EconomyService.formatMoney(amount) + "을(를) 획득했습니다!", amount);
		});
	}
}


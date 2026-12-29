package kr.dalmarket.social;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks player combat state (20s tag) and last PvP attacker to prevent mid-fight teleport/summon abuse,
 * enforce combat-logging death & item-drop penalty, and attribute bounty kills accurately.
 */
public final class CombatTagService {
	public static volatile CombatTagService INSTANCE;
	public static final long COMBAT_DURATION_MS = 20_000L;

	private static final java.util.Set<String> BLOCKED_COMBAT_COMMANDS = java.util.Set.of(
		"tpa", "tpaccept", "tpahere", "tpaall", "back", "home", "홈", "집", "rtp", "야생"
	);

	public CombatTagService() {
		INSTANCE = this;
	}

	/**
	 * Returns true if the given command string is a teleport/escape command blocked during PvP combat.
	 * General commands (/메뉴, /돈, /채팅, /친구, etc.) remain allowed.
	 */
	public static boolean isCommandBlockedInCombat(String rawCommand) {
		if (rawCommand == null) return false;
		String trimmed = rawCommand.trim();
		if (trimmed.startsWith("/")) trimmed = trimmed.substring(1).trim();
		if (trimmed.isEmpty()) return false;
		int space = trimmed.indexOf(' ');
		String label = (space >= 0 ? trimmed.substring(0, space) : trimmed).toLowerCase(java.util.Locale.ROOT);
		int colon = label.indexOf(':');
		if (colon >= 0) label = label.substring(colon + 1);
		return BLOCKED_COMBAT_COMMANDS.contains(label);
	}

	public record AttackerRecord(UUID attackerUuid, String attackerName, long taggedAt) {}

	private final Map<UUID, Long> combatUntil = new ConcurrentHashMap<>();
	private final Map<UUID, AttackerRecord> lastAttacker = new ConcurrentHashMap<>();

	/**
	 * Marks player as in combat for 20 seconds.
	 * @return true if the player newly entered combat (was not already tagged).
	 */
	public boolean tag(UUID playerUuid) {
		long now = System.currentTimeMillis();
		Long prev = combatUntil.put(playerUuid, now + COMBAT_DURATION_MS);
		return prev == null || prev <= now;
	}

	/**
	 * Marks victim as in combat and records the last PvP attacker (valid for 20s).
	 * @return true if the victim newly entered combat.
	 */
	public boolean tag(UUID victimUuid, UUID attackerUuid, String attackerName) {
		long now = System.currentTimeMillis();
		if (attackerUuid != null && !attackerUuid.equals(victimUuid)) {
			lastAttacker.put(victimUuid, new AttackerRecord(attackerUuid, attackerName == null ? "Unknown" : attackerName, now));
		}
		Long prev = combatUntil.put(victimUuid, now + COMBAT_DURATION_MS);
		return prev == null || prev <= now;
	}

	public Optional<AttackerRecord> getLastAttacker(UUID victimUuid) {
		AttackerRecord rec = lastAttacker.get(victimUuid);
		if (rec == null) return Optional.empty();
		if (System.currentTimeMillis() - rec.taggedAt() > COMBAT_DURATION_MS) {
			lastAttacker.remove(victimUuid, rec);
			return Optional.empty();
		}
		return Optional.of(rec);
	}

	public boolean isInCombat(UUID playerUuid) {
		Long until = combatUntil.get(playerUuid);
		if (until == null) return false;
		if (until <= System.currentTimeMillis()) {
			combatUntil.remove(playerUuid);
			return false;
		}
		return true;
	}

	public long remainingSeconds(UUID playerUuid) {
		Long until = combatUntil.get(playerUuid);
		if (until == null) return 0;
		long rem = until - System.currentTimeMillis();
		return rem <= 0 ? 0 : (rem + 999) / 1000;
	}

	public void clear(UUID playerUuid) {
		combatUntil.remove(playerUuid);
		lastAttacker.remove(playerUuid);
	}
}

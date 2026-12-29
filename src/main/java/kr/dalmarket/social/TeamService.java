package kr.dalmarket.social;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ephemeral party/team system: max 8 members, coordinate sharing, team chat,
 * and automatic leader handoff on leave or disconnect.
 */
public final class TeamService {
	public static final int MAX_MEMBERS = 8;
	public static final long INVITE_EXPIRE_MS = 60_000L;

	public static final class Team {
		private final UUID id;
		private UUID leaderUuid;
		private final Set<UUID> members = new LinkedHashSet<>();

		public Team(UUID leaderUuid) {
			this.id = UUID.randomUUID();
			this.leaderUuid = leaderUuid;
			this.members.add(leaderUuid);
		}

		public UUID id() { return id; }
		public UUID leaderUuid() { return leaderUuid; }
		public List<UUID> members() { return new ArrayList<>(members); }
		public int size() { return members.size(); }
		public boolean contains(UUID uuid) { return members.contains(uuid); }
	}

	public record TeamInvite(UUID teamId, UUID inviterUuid, String inviterName, long expiresAt) {}

	public record Result(boolean success, String message, UUID newLeaderUuid) {
		public static Result ok(String msg) { return new Result(true, msg, null); }
		public static Result fail(String msg) { return new Result(false, msg, null); }
	}

	private final Map<UUID, Team> teamsById = new ConcurrentHashMap<>();
	private final Map<UUID, UUID> playerToTeam = new ConcurrentHashMap<>();
	private final Map<UUID, TeamInvite> invites = new ConcurrentHashMap<>();

	public synchronized Result createTeam(UUID leaderUuid) {
		if (playerToTeam.containsKey(leaderUuid)) {
			return Result.fail("이미 팀에 소속되어 있습니다.");
		}
		Team team = new Team(leaderUuid);
		teamsById.put(team.id(), team);
		playerToTeam.put(leaderUuid, team.id());
		return Result.ok("새 팀을 생성했습니다! (최대 " + MAX_MEMBERS + "명)");
	}

	public synchronized Optional<Team> getTeam(UUID playerUuid) {
		UUID tid = playerToTeam.get(playerUuid);
		return tid == null ? Optional.empty() : Optional.ofNullable(teamsById.get(tid));
	}

	public synchronized boolean areTeammates(UUID a, UUID b) {
		if (a == null || b == null || a.equals(b)) return false;
		UUID ta = playerToTeam.get(a);
		return ta != null && ta.equals(playerToTeam.get(b));
	}

	public synchronized Result invite(UUID inviterUuid, String inviterName, UUID targetUuid) {
		Team team = getTeam(inviterUuid).orElse(null);
		if (team == null) {
			createTeam(inviterUuid);
			team = getTeam(inviterUuid).orElseThrow();
		}
		if (!team.leaderUuid().equals(inviterUuid)) {
			return Result.fail("팀장만 플레이어를 초대할 수 있습니다.");
		}
		if (team.size() >= MAX_MEMBERS) {
			return Result.fail("팀 최대 인원(" + MAX_MEMBERS + "명)에 도달했습니다.");
		}
		if (playerToTeam.containsKey(targetUuid)) {
			return Result.fail("대상 플레이어는 이미 다른 팀에 소속되어 있습니다.");
		}
		invites.put(targetUuid, new TeamInvite(team.id(), inviterUuid, inviterName, System.currentTimeMillis() + INVITE_EXPIRE_MS));
		return Result.ok("팀 초대를 보냈습니다.");
	}

	public synchronized Result acceptInvite(UUID playerUuid) {
		TeamInvite inv = invites.get(playerUuid);
		if (inv == null || inv.expiresAt() < System.currentTimeMillis()) {
			invites.remove(playerUuid);
			return Result.fail("유효한 팀 초대가 없습니다.");
		}
		Team team = teamsById.get(inv.teamId());
		if (team == null) {
			invites.remove(playerUuid);
			return Result.fail("해당 팀이 이미 해산되었습니다.");
		}
		if (team.size() >= MAX_MEMBERS) {
			return Result.fail("팀 인원이 가득 찼습니다.");
		}
		if (playerToTeam.containsKey(playerUuid)) {
			return Result.fail("이미 팀에 소속되어 있습니다.");
		}
		team.members.add(playerUuid);
		playerToTeam.put(playerUuid, team.id());
		invites.remove(playerUuid);
		return Result.ok(inv.inviterName() + "님의 팀에 합류했습니다!");
	}

	public synchronized Result leaveOrDisconnect(UUID playerUuid) {
		UUID tid = playerToTeam.remove(playerUuid);
		if (tid == null) return Result.fail("소속된 팀이 없습니다.");
		Team team = teamsById.get(tid);
		if (team == null) return Result.ok("팀에서 나갔습니다.");

		team.members.remove(playerUuid);
		if (team.members.isEmpty()) {
			teamsById.remove(tid);
			return Result.ok("팀원이 모두 나가 팀이 해산되었습니다.");
		}
		UUID newLeader = null;
		if (team.leaderUuid.equals(playerUuid)) {
			newLeader = team.members.iterator().next();
			team.leaderUuid = newLeader;
		}
		return new Result(true, "팀에서 나갔습니다.", newLeader);
	}
}

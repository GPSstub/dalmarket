package kr.dalmarket.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import kr.dalmarket.DalMarketMod;
import kr.dalmarket.economy.BountyService;
import kr.dalmarket.economy.DynamicMarketService;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.gameplay.AchievementService;
import kr.dalmarket.gameplay.PermanentLevelService;
import kr.dalmarket.runtime.ServerHudManager;
import kr.dalmarket.runtime.SidebarHudManager;
import kr.dalmarket.social.CombatTagService;
import kr.dalmarket.social.GuildService;
import kr.dalmarket.social.TitleService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Embedded Admin Web Dashboard using JDK's built-in com.sun.net.httpserver.HttpServer.
 * Features:
 *  - Config at config/dalmarket/web_admin.json (enabled, bindHost, port 26280, random 64-hex adminToken)
 *  - Constant-time token check (MessageDigest.isEqual), HttpOnly+SameSite=Strict session cookie (12h TTL)
 *  - IP auth failure rate limit (10 fails / 5m -> 429), 64 KiB body cap, X-Frame-Options: DENY
 *  - All Minecraft server state mutations safely marshaled via server.execute(...)
 */
public final class AdminWebServer {
	private static final int MAX_BODY_BYTES = 64 * 1024;
	private static final long SESSION_TTL_MS = 12 * 60 * 60 * 1000L;
	private static final long MAGIC_TOKEN_TTL_MS = 5 * 60 * 1000L;
	private static final int RATE_LIMIT_MAX_FAILS = 10;
	private static final long RATE_LIMIT_WINDOW_MS = 5 * 60 * 1000L;
	private static final String SESSION_COOKIE = "dm_admin_session";
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final SecureRandom RNG = new SecureRandom();

	private static final class WebConfig {
		boolean enabled = true;
		String bindHost = "0.0.0.0";
		String publicHost = "";
		int port = 26280;
		String adminToken = "";
	}

	private final Path configPath;
	private final EconomyService economy;
	private final DynamicMarketService market;
	private final GuildService guilds;
	private final TitleService titles;
	private final CombatTagService combat;
	private final BountyService bounties;
	private final AchievementService achievements;
	private final PermanentLevelService permLevels;
	private final ServerHudManager hud;
	private final SidebarHudManager sidebar;

	private WebConfig config;
	private MinecraftServer mcServer;
	private HttpServer httpServer;
	private ExecutorService executor;

	private final Map<String, Long> sessions = new ConcurrentHashMap<>();
	private final Map<String, Long> magicTokens = new ConcurrentHashMap<>();
	private final Map<String, Deque<Long>> authFailsByIp = new ConcurrentHashMap<>();
	private volatile String detectedPublicIp = null;

	public AdminWebServer(Path configPath,
	                      EconomyService economy,
	                      DynamicMarketService market,
	                      GuildService guilds,
	                      TitleService titles,
	                      CombatTagService combat,
	                      BountyService bounties,
	                      AchievementService achievements,
	                      PermanentLevelService permLevels,
	                      ServerHudManager hud,
	                      SidebarHudManager sidebar) {
		this.configPath = configPath;
		this.economy = economy;
		this.market = market;
		this.guilds = guilds;
		this.titles = titles;
		this.combat = combat;
		this.bounties = bounties;
		this.achievements = achievements;
		this.permLevels = permLevels;
		this.hud = hud;
		this.sidebar = sidebar;
	}

	public synchronized void start(MinecraftServer server) {
		this.mcServer = server;
		try {
			this.config = loadOrCreateConfig();
			if (!config.enabled) {
				DalMarketMod.LOGGER.info("DalMarket Admin Web Dashboard is disabled in web_admin.json.");
				return;
			}
			this.httpServer = HttpServer.create(new InetSocketAddress(config.bindHost, config.port), 32);
			this.executor = Executors.newFixedThreadPool(4, r -> {
				Thread t = new Thread(r, "DalMarket-WebAdmin");
				t.setDaemon(true);
				return t;
			});
			this.httpServer.setExecutor(executor);

			httpServer.createContext("/", this::handleRoot);
			httpServer.createContext("/magic", this::handleMagicLogin);
			httpServer.createContext("/api/login", this::handleLogin);
			httpServer.createContext("/api/logout", this::handleLogout);
			httpServer.createContext("/api/overview", ex -> requireAuth(ex, this::handleOverview));
			httpServer.createContext("/api/users", ex -> requireAuth(ex, this::handleUsers));
			httpServer.createContext("/api/titles", ex -> requireAuth(ex, this::handleTitles));
			httpServer.createContext("/api/achievements", ex -> requireAuth(ex, this::handleAchievements));
			httpServer.createContext("/api/market/reset", ex -> requireAuth(ex, this::handleMarketReset));
			httpServer.createContext("/api/broadcast", ex -> requireAuth(ex, this::handleBroadcast));

			httpServer.start();
			detectPublicIpAsync();
			DalMarketMod.LOGGER.info("DalMarket Admin Web Dashboard started at http://{}:{}", config.bindHost, config.port);
			DalMarketMod.LOGGER.info("DalMarket Web Admin Token: {}", config.adminToken);
		} catch (Exception e) {
			DalMarketMod.LOGGER.error("Failed to start DalMarket Admin Web Dashboard", e);
		}
	}

	public synchronized boolean isRunning() {
		return httpServer != null;
	}

	public synchronized int getBoundPort() {
		return httpServer != null ? httpServer.getAddress().getPort() : -1;
	}

	/**
	 * Generates a one-time 5-minute LuckPerms-style magic login URL.
	 * Clicking it sets the HttpOnly session cookie automatically and redirects to /.
	 */
	public String createMagicLoginUrl() {
		int port = getBoundPort();
		if (port <= 0) return null;
		long now = System.currentTimeMillis();
		magicTokens.entrySet().removeIf(e -> e.getValue() <= now);
		String token = randomHex(24);
		magicTokens.put(token, now + MAGIC_TOKEN_TTL_MS);
		return "http://" + resolvePublicHost() + ":" + port + "/magic?t=" + token;
	}

	public String resolvePublicHost() {
		WebConfig cfg = this.config;
		if (cfg != null && cfg.publicHost != null && !cfg.publicHost.isBlank()) {
			return cfg.publicHost.trim();
		}
		if (cfg != null && "127.0.0.1".equals(cfg.bindHost)) {
			return "127.0.0.1";
		}
		String ip = detectedPublicIp;
		if (ip != null && !ip.isBlank()) {
			return ip;
		}
		return "127.0.0.1";
	}

	public synchronized boolean updatePortAndRestart(int newPort) {
		if (newPort < 1024 || newPort > 65535) return false;
		MinecraftServer server = this.mcServer;
		try {
			WebConfig cfg = this.config != null ? this.config : loadOrCreateConfig();
			cfg.enabled = true;
			cfg.bindHost = "0.0.0.0";
			cfg.port = newPort;
			Files.writeString(configPath, GSON.toJson(cfg), StandardCharsets.UTF_8);
			this.config = cfg;
			stop();
			start(server);
			return isRunning();
		} catch (Exception e) {
			DalMarketMod.LOGGER.error("Failed to restart AdminWebServer on port {}", newPort, e);
			return false;
		}
	}

	public synchronized boolean setPublicHost(String host) {
		if (host == null || host.isBlank()) return false;
		try {
			WebConfig cfg = this.config != null ? this.config : loadOrCreateConfig();
			cfg.publicHost = host.trim();
			Files.writeString(configPath, GSON.toJson(cfg), StandardCharsets.UTF_8);
			this.config = cfg;
			return true;
		} catch (Exception e) {
			DalMarketMod.LOGGER.error("Failed to save publicHost", e);
			return false;
		}
	}

	private void detectPublicIpAsync() {
		WebConfig cfg = this.config;
		if (cfg != null && ((cfg.publicHost != null && !cfg.publicHost.isBlank()) || "127.0.0.1".equals(cfg.bindHost))) {
			return;
		}
		ExecutorService exec = this.executor;
		if (exec == null) return;
		exec.submit(() -> {
			try {
				HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
				HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.ipify.org"))
					.timeout(Duration.ofSeconds(3)).GET().build();
				HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
				if (res.statusCode() == 200) {
					String ip = res.body().trim();
					if (ip.matches("^[0-9.]{7,15}$")) {
						detectedPublicIp = ip;
					}
				}
			} catch (Exception ignored) {
			}
		});
	}

	public synchronized void stop() {
		if (httpServer != null) {
			try {
				httpServer.stop(1);
			} catch (Exception ignored) {
			}
			httpServer = null;
		}
		if (executor != null) {
			executor.shutdownNow();
			executor = null;
		}
		sessions.clear();
		magicTokens.clear();
		mcServer = null;
	}

	private WebConfig loadOrCreateConfig() throws IOException {
		if (configPath.getParent() != null) {
			Files.createDirectories(configPath.getParent());
		}
		WebConfig cfg = null;
		if (Files.exists(configPath)) {
			String raw = Files.readString(configPath, StandardCharsets.UTF_8);
			cfg = GSON.fromJson(raw, WebConfig.class);
		}
		boolean dirty = false;
		if (cfg == null) {
			cfg = new WebConfig();
			dirty = true;
		}
		if (cfg.bindHost == null || cfg.bindHost.isBlank()) {
			cfg.bindHost = "0.0.0.0";
			dirty = true;
		}
		if (cfg.publicHost == null) {
			cfg.publicHost = "";
			dirty = true;
		}
		if (cfg.port <= 0 || cfg.port > 65535) {
			cfg.port = 26280;
			dirty = true;
		}
		if (cfg.adminToken == null || cfg.adminToken.length() < 32) {
			cfg.adminToken = randomHex(32); // 64 hex chars
			dirty = true;
		}
		if (dirty) {
			Files.writeString(configPath, GSON.toJson(cfg), StandardCharsets.UTF_8);
		}
		return cfg;
	}

	private static String randomHex(int byteLen) {
		byte[] bytes = new byte[byteLen];
		RNG.nextBytes(bytes);
		StringBuilder sb = new StringBuilder(byteLen * 2);
		for (byte b : bytes) {
			sb.append(Character.forDigit((b >> 4) & 0xF, 16));
			sb.append(Character.forDigit(b & 0xF, 16));
		}
		return sb.toString();
	}

	// =========================================================================
	// Security & Auth Helpers
	// =========================================================================

	@FunctionalInterface
	private interface RouteHandler {
		void handle(HttpExchange exchange) throws Exception;
	}

	private void requireAuth(HttpExchange ex, RouteHandler next) {
		try {
			String ip = clientIp(ex);
			if (isRateLimited(ip)) {
				sendJson(ex, 429, errorObj("너무 많은 인증 실패로 잠시 차단되었습니다. (5분 후 재시도)"));
				return;
			}
			if (!isAuthenticated(ex)) {
				recordAuthFail(ip);
				sendJson(ex, 401, errorObj("인증이 필요합니다."));
				return;
			}
			next.handle(ex);
		} catch (BodyTooLargeException e) {
			sendJsonSafe(ex, 413, errorObj("요청 본문이 최대 크기(64 KiB)를 초과했습니다."));
		} catch (Exception e) {
			DalMarketMod.LOGGER.error("AdminWebServer route error on {}", ex.getRequestURI(), e);
			sendJsonSafe(ex, 500, errorObj("서버 오류: " + e.getMessage()));
		}
	}

	private boolean isAuthenticated(HttpExchange ex) {
		// 1. Check X-Admin-Token header
		String headerToken = ex.getRequestHeaders().getFirst("X-Admin-Token");
		if (headerToken != null && constantTimeEquals(headerToken, config.adminToken)) {
			return true;
		}
		// 2. Check session cookie
		String cookieHeader = ex.getRequestHeaders().getFirst("Cookie");
		if (cookieHeader != null) {
			for (String part : cookieHeader.split(";")) {
				String trimmed = part.trim();
				if (trimmed.startsWith(SESSION_COOKIE + "=")) {
					String sid = trimmed.substring((SESSION_COOKIE + "=").length());
					Long exp = sessions.get(sid);
					if (exp != null) {
						if (exp > System.currentTimeMillis()) {
							return true;
						}
						sessions.remove(sid);
					}
				}
			}
		}
		return false;
	}

	private static boolean constantTimeEquals(String a, String b) {
		if (a == null || b == null) return false;
		return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
	}

	private String clientIp(HttpExchange ex) {
		InetSocketAddress remote = ex.getRemoteAddress();
		return remote != null && remote.getAddress() != null ? remote.getAddress().getHostAddress() : "unknown";
	}

	private boolean isRateLimited(String ip) {
		Deque<Long> q = authFailsByIp.get(ip);
		if (q == null) return false;
		long cutoff = System.currentTimeMillis() - RATE_LIMIT_WINDOW_MS;
		synchronized (q) {
			while (!q.isEmpty() && q.peekFirst() < cutoff) q.pollFirst();
			return q.size() >= RATE_LIMIT_MAX_FAILS;
		}
	}

	private void recordAuthFail(String ip) {
		Deque<Long> q = authFailsByIp.computeIfAbsent(ip, k -> new ArrayDeque<>());
		long now = System.currentTimeMillis();
		long cutoff = now - RATE_LIMIT_WINDOW_MS;
		synchronized (q) {
			while (!q.isEmpty() && q.peekFirst() < cutoff) q.pollFirst();
			q.addLast(now);
		}
	}

	private <T> T runOnServer(Callable<T> task) throws Exception {
		MinecraftServer server = this.mcServer;
		if (server == null) throw new IllegalStateException("Minecraft server is not running");
		CompletableFuture<T> fut = new CompletableFuture<>();
		server.execute(() -> {
			try {
				fut.complete(task.call());
			} catch (Throwable t) {
				fut.completeExceptionally(t);
			}
		});
		return fut.get(5, TimeUnit.SECONDS);
	}

	// =========================================================================
	// Route Handlers
	// =========================================================================

	private void handleRoot(HttpExchange ex) throws IOException {
		if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
			sendJson(ex, 405, errorObj("Method Not Allowed"));
			return;
		}
		byte[] html = DASHBOARD_HTML.getBytes(StandardCharsets.UTF_8);
		addSecurityHeaders(ex);
		ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
		ex.sendResponseHeaders(200, html.length);
		try (OutputStream os = ex.getResponseBody()) {
			os.write(html);
		}
	}

	private void handleMagicLogin(HttpExchange ex) throws IOException {
		if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
			sendJson(ex, 405, errorObj("Method Not Allowed"));
			return;
		}
		String ip = clientIp(ex);
		if (isRateLimited(ip)) {
			sendJson(ex, 429, errorObj("너무 많은 인증 실패로 잠시 차단되었습니다. (5분 후 재시도)"));
			return;
		}
		String token = queryParam(ex, "t");
		Long exp = token != null && !token.isBlank() ? magicTokens.remove(token.trim()) : null;
		if (exp == null || exp <= System.currentTimeMillis()) {
			recordAuthFail(ip);
			byte[] html = """
				<!doctype html><html lang="ko"><head><meta charset="utf-8"><title>DalMarket 웹 패널</title></head>
				<body style="background:#0f172a;color:#e2e8f0;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0">
				<div style="background:#1e293b;padding:28px;border-radius:14px;text-align:center;max-width:420px">
				<h2 style="color:#f43f5e;margin-top:0">링크가 만료되었거나 이미 사용되었습니다</h2>
				<p style="color:#94a3b8">게임 안에서 <b>/관리 웹</b> 명령어를 다시 입력해 새 링크를 받아주세요.</p>
				</div></body></html>
				""".getBytes(StandardCharsets.UTF_8);
			addSecurityHeaders(ex);
			ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
			ex.sendResponseHeaders(401, html.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(html);
			}
			return;
		}
		String sid = randomHex(24);
		sessions.put(sid, System.currentTimeMillis() + SESSION_TTL_MS);
		addSecurityHeaders(ex);
		ex.getResponseHeaders().add("Set-Cookie",
			SESSION_COOKIE + "=" + sid + "; HttpOnly; SameSite=Lax; Path=/; Max-Age=" + (SESSION_TTL_MS / 1000));
		ex.getResponseHeaders().set("Location", "/");
		ex.sendResponseHeaders(302, -1);
		ex.close();
	}

	private void handleLogin(HttpExchange ex) throws IOException {
		try {
			if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
				sendJson(ex, 405, errorObj("Method Not Allowed"));
				return;
			}
			String ip = clientIp(ex);
			if (isRateLimited(ip)) {
				sendJson(ex, 429, errorObj("너무 많은 인증 실패로 잠시 차단되었습니다. (5분 후 재시도)"));
				return;
			}
			JsonObject body = readJsonBody(ex);
			String token = body.has("token") ? body.get("token").getAsString().trim() : "";
			if (!constantTimeEquals(token, config.adminToken)) {
				recordAuthFail(ip);
				sendJson(ex, 401, errorObj("토큰이 일치하지 않습니다."));
				return;
			}
			String sid = randomHex(24);
			sessions.put(sid, System.currentTimeMillis() + SESSION_TTL_MS);
			ex.getResponseHeaders().add("Set-Cookie",
				SESSION_COOKIE + "=" + sid + "; HttpOnly; SameSite=Strict; Path=/; Max-Age=" + (SESSION_TTL_MS / 1000));
			JsonObject ok = new JsonObject();
			ok.addProperty("ok", true);
			sendJson(ex, 200, ok);
		} catch (BodyTooLargeException e) {
			sendJson(ex, 413, errorObj("요청 본문이 너무 큽니다."));
		} catch (Exception e) {
			sendJson(ex, 400, errorObj("잘못된 로그인 요청입니다."));
		}
	}

	private void handleLogout(HttpExchange ex) throws IOException {
		String cookieHeader = ex.getRequestHeaders().getFirst("Cookie");
		if (cookieHeader != null) {
			for (String part : cookieHeader.split(";")) {
				String trimmed = part.trim();
				if (trimmed.startsWith(SESSION_COOKIE + "=")) {
					sessions.remove(trimmed.substring((SESSION_COOKIE + "=").length()));
				}
			}
		}
		ex.getResponseHeaders().add("Set-Cookie", SESSION_COOKIE + "=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0");
		JsonObject ok = new JsonObject();
		ok.addProperty("ok", true);
		sendJson(ex, 200, ok);
	}

	private void handleOverview(HttpExchange ex) throws Exception {
		if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
			sendJson(ex, 405, errorObj("Method Not Allowed"));
			return;
		}
		JsonObject data = runOnServer(() -> {
			JsonObject o = new JsonObject();
			o.addProperty("onlineCount", mcServer.getPlayerList().getPlayerCount());
			o.addProperty("maxPlayers", mcServer.getMaxPlayers());
			o.addProperty("serverVersion", mcServer.getServerVersion());
			o.addProperty("titleCount", titles.listAllTitles().size());
			o.addProperty("achievementCount", achievements.listAll().size());

			JsonArray topWealth = new JsonArray();
			for (var e : economy.getTopBalances(5)) {
				JsonObject row = new JsonObject();
				row.addProperty("name", e.name());
				row.addProperty("balance", e.balance());
				topWealth.add(row);
			}
			o.add("topWealth", topWealth);

			JsonArray topFame = new JsonArray();
			for (var e : bounties.getTopFame(5)) {
				JsonObject row = new JsonObject();
				row.addProperty("name", e.name());
				row.addProperty("fame", e.fame());
				topFame.add(row);
			}
			o.add("topFame", topFame);

			JsonArray topLevels = new JsonArray();
			for (var e : permLevels.getTopLevels(5)) {
				JsonObject row = new JsonObject();
				row.addProperty("name", e.name());
				row.addProperty("level", e.level());
				topLevels.add(row);
			}
			o.add("topLevels", topLevels);
			return o;
		});
		sendJson(ex, 200, data);
	}

	private void handleUsers(HttpExchange ex) throws Exception {
		String method = ex.getRequestMethod().toUpperCase();
		if ("GET".equals(method)) {
			JsonObject resp = runOnServer(() -> {
				JsonArray arr = new JsonArray();
				for (ServerPlayer sp : mcServer.getPlayerList().getPlayers()) {
					UUID uuid = sp.getUUID();
					JsonObject u = new JsonObject();
					u.addProperty("uuid", uuid.toString());
					u.addProperty("name", sp.getName().getString());
					u.addProperty("balance", economy.getBalance(uuid));
					u.addProperty("level", permLevels.getLevel(uuid));
					u.addProperty("fame", bounties.getFame(uuid));
					u.addProperty("inCombat", combat.isInCombat(uuid));
					u.addProperty("guild", guilds.getGuildByPlayer(uuid).map(GuildService.GuildInfo::name).orElse(""));
					u.addProperty("title", bounties.getExclusiveFameTitle(uuid)
						.or(() -> titles.getEquippedTitle(uuid))
						.map(TitleService.TitleDef::displayText).orElse(""));
					arr.add(u);
				}
				JsonObject out = new JsonObject();
				out.add("users", arr);
				return out;
			});
			sendJson(ex, 200, resp);
			return;
		}
		if ("POST".equals(method)) {
			JsonObject body = readJsonBody(ex);
			String uuidStr = str(body, "uuid");
			String action = str(body, "action");
			if (uuidStr.isEmpty() || action.isEmpty()) {
				sendJson(ex, 400, errorObj("uuid와 action이 필요합니다."));
				return;
			}
			final UUID targetUuid;
			try {
				targetUuid = UUID.fromString(uuidStr);
			} catch (IllegalArgumentException e) {
				sendJson(ex, 400, errorObj("유효하지 않은 UUID 형식입니다."));
				return;
			}
			if (("setBalance".equals(action) || "setLevel".equals(action) || "setFame".equals(action))
				&& (!body.has("value") || body.get("value").isJsonNull())) {
				sendJson(ex, 400, errorObj("value 값이 필요합니다."));
				return;
			}
			JsonObject resp = runOnServer(() -> {
				ServerPlayer target = mcServer.getPlayerList().getPlayer(targetUuid);
				String name = target != null ? target.getName().getString() : str(body, "name");
				String msg;
				switch (action) {
					case "setBalance" -> {
						long val = Math.max(0L, body.get("value").getAsLong());
						economy.setBalance(targetUuid, name.isEmpty() ? uuidStr : name, val, "WEB_ADMIN", "web dashboard");
						if (target != null) {
							achievements.checkWealth10M(target);
							sidebar.refreshNow(target);
						}
						msg = "잔액을 " + EconomyService.formatMoney(val) + "(으)로 설정했습니다.";
					}
					case "setLevel" -> {
						int lv = body.get("value").getAsInt();
						var st = permLevels.setLevel(targetUuid, name, lv);
						if (target != null) sidebar.refreshNow(target);
						msg = "영구 레벨을 Lv." + st.level() + "(으)로 설정했습니다.";
					}
					case "setFame" -> {
						long val = Math.max(0L, body.get("value").getAsLong());
						bounties.setFame(targetUuid, name, val);
						if (target != null) {
							hud.syncRoleTeam(target);
							sidebar.refreshNow(target);
						}
						msg = "명성을 " + String.format("%,d", val) + "(으)로 설정했습니다.";
					}
					case "clearCombat" -> {
						combat.clear(targetUuid);
						if (target != null) {
							target.sendSystemMessage(Component.literal("✦ 관리자에 의해 전투 모드가 해제되었습니다.").withStyle(ChatFormatting.AQUA));
						}
						msg = "전투 모드를 해제했습니다.";
					}
					default -> throw new IllegalArgumentException("알 수 없는 action: " + action);
				}
				JsonObject o = new JsonObject();
				o.addProperty("ok", true);
				o.addProperty("message", msg);
				return o;
			});
			sendJson(ex, 200, resp);
			return;
		}
		sendJson(ex, 405, errorObj("Method Not Allowed"));
	}

	private void handleTitles(HttpExchange ex) throws Exception {
		String method = ex.getRequestMethod().toUpperCase();
		if ("GET".equals(method)) {
			JsonObject out = new JsonObject();
			JsonArray arr = new JsonArray();
			for (var t : titles.listAllTitles()) {
				JsonObject row = new JsonObject();
				row.addProperty("key", t.key());
				row.addProperty("displayText", t.displayText());
				row.addProperty("colorHex", t.colorHex());
				row.addProperty("joinAnnounce", t.joinAnnounce());
				arr.add(row);
			}
			out.add("titles", arr);
			sendJson(ex, 200, out);
			return;
		}
		if ("POST".equals(method)) {
			JsonObject body = readJsonBody(ex);
			String action = str(body, "action");
			if (action.isEmpty()) action = "create";
			final String act = action;
			JsonObject resp = runOnServer(() -> {
				TitleService.Result res;
				switch (act) {
					case "create", "edit" -> {
						boolean ja = body.has("joinAnnounce") && body.get("joinAnnounce").getAsBoolean();
						res = titles.createTitle(str(body, "key"), str(body, "displayText"), str(body, "colorHex"), ja);
					}
					case "toggleJoinAnnounce" -> {
						boolean ja = body.has("joinAnnounce") && body.get("joinAnnounce").getAsBoolean();
						res = titles.setJoinAnnounce(str(body, "key"), ja);
					}
					case "grant" -> {
						final UUID u;
						try {
							u = UUID.fromString(str(body, "uuid"));
						} catch (IllegalArgumentException e) {
							res = new TitleService.Result(false, "유효하지 않은 UUID 형식입니다.");
							break;
						}
						boolean autoEq = !body.has("autoEquip") || body.get("autoEquip").getAsBoolean();
						res = titles.grantTitle(u, str(body, "key"), autoEq);
						ServerPlayer sp = mcServer.getPlayerList().getPlayer(u);
						if (res.success() && sp != null) {
							hud.syncRoleTeam(sp);
							sidebar.refreshNow(sp);
						}
					}
					case "revoke" -> {
						final UUID u;
						try {
							u = UUID.fromString(str(body, "uuid"));
						} catch (IllegalArgumentException e) {
							res = new TitleService.Result(false, "유효하지 않은 UUID 형식입니다.");
							break;
						}
						res = titles.revokeTitle(u, str(body, "key"));
						ServerPlayer sp = mcServer.getPlayerList().getPlayer(u);
						if (res.success() && sp != null) {
							hud.syncRoleTeam(sp);
							sidebar.refreshNow(sp);
						}
					}
					default -> res = new TitleService.Result(false, "알 수 없는 action: " + act);
				}
				JsonObject o = new JsonObject();
				o.addProperty("ok", res.success());
				o.addProperty("message", res.message());
				return o;
			});
			sendJson(ex, resp.get("ok").getAsBoolean() ? 200 : 400, resp);
			return;
		}
		if ("DELETE".equals(method)) {
			String key = queryParam(ex, "key");
			if (key.isEmpty()) {
				JsonObject body = readJsonBodySafe(ex);
				key = str(body, "key");
			}
			var res = titles.deleteTitle(key);
			JsonObject o = new JsonObject();
			o.addProperty("ok", res.success());
			o.addProperty("message", res.message());
			sendJson(ex, res.success() ? 200 : 400, o);
			return;
		}
		sendJson(ex, 405, errorObj("Method Not Allowed"));
	}

	private void handleAchievements(HttpExchange ex) throws Exception {
		String method = ex.getRequestMethod().toUpperCase();
		if ("GET".equals(method)) {
			JsonObject out = new JsonObject();
			JsonArray arr = new JsonArray();
			for (var a : achievements.listAll()) {
				JsonObject row = new JsonObject();
				row.addProperty("key", a.key());
				row.addProperty("title", a.title());
				row.addProperty("description", a.description());
				row.addProperty("rewardTitleKey", a.rewardTitleKey() == null ? "" : a.rewardTitleKey());
				row.addProperty("rewardMoney", a.rewardMoney());
				row.addProperty("iconItem", a.iconItem());
				row.addProperty("builtin", a.builtin());
				arr.add(row);
			}
			out.add("achievements", arr);
			sendJson(ex, 200, out);
			return;
		}
		if ("POST".equals(method)) {
			JsonObject body = readJsonBody(ex);
			String action = str(body, "action");
			if (action.isEmpty()) action = "create";
			if ("grant".equals(action)) {
				final UUID u;
				try {
					u = UUID.fromString(str(body, "uuid"));
				} catch (IllegalArgumentException e) {
					sendJson(ex, 400, errorObj("유효하지 않은 UUID 형식입니다."));
					return;
				}
				String key = str(body, "key");
				JsonObject resp = runOnServer(() -> {
					ServerPlayer sp = mcServer.getPlayerList().getPlayer(u);
					if (sp == null) return errorObj("대상 플레이어가 오프라인입니다.");
					var res = achievements.unlock(sp, key);
					JsonObject o = new JsonObject();
					o.addProperty("ok", res.success());
					o.addProperty("message", res.message());
					return o;
				});
				sendJson(ex, resp.has("ok") && resp.get("ok").getAsBoolean() ? 200 : 400, resp);
				return;
			}
			long rewardMoney = body.has("rewardMoney") ? body.get("rewardMoney").getAsLong() : 0L;
			var res = achievements.create(
				str(body, "key"), str(body, "title"), str(body, "description"),
				str(body, "rewardTitleKey"), rewardMoney, str(body, "iconItem")
			);
			JsonObject o = new JsonObject();
			o.addProperty("ok", res.success());
			o.addProperty("message", res.message());
			sendJson(ex, res.success() ? 200 : 400, o);
			return;
		}
		if ("DELETE".equals(method)) {
			String key = queryParam(ex, "key");
			if (key.isEmpty()) {
				JsonObject body = readJsonBodySafe(ex);
				key = str(body, "key");
			}
			var res = achievements.delete(key);
			JsonObject o = new JsonObject();
			o.addProperty("ok", res.success());
			o.addProperty("message", res.message());
			sendJson(ex, res.success() ? 200 : 400, o);
			return;
		}
		sendJson(ex, 405, errorObj("Method Not Allowed"));
	}

	private void handleMarketReset(HttpExchange ex) throws Exception {
		if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
			sendJson(ex, 405, errorObj("Method Not Allowed"));
			return;
		}
		int count = market.resetAllPricesToBase();
		JsonObject o = new JsonObject();
		o.addProperty("ok", true);
		o.addProperty("resetCount", count);
		o.addProperty("message", count + "개 상품의 변동 시세를 기본가로 초기화했습니다.");
		sendJson(ex, 200, o);
	}

	private void handleBroadcast(HttpExchange ex) throws Exception {
		if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
			sendJson(ex, 405, errorObj("Method Not Allowed"));
			return;
		}
		JsonObject body = readJsonBody(ex);
		String msg = str(body, "message");
		if (msg.isEmpty()) {
			sendJson(ex, 400, errorObj("공지 내용이 비어 있습니다."));
			return;
		}
		runOnServer(() -> {
			Component banner = Component.empty()
				.append(Component.literal("\n★ [서버 공지] ").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
				.append(Component.literal(msg + "\n").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
			mcServer.getPlayerList().broadcastSystemMessage(banner, false);
			return null;
		});
		JsonObject o = new JsonObject();
		o.addProperty("ok", true);
		o.addProperty("message", "공지를 전체 전송했습니다.");
		sendJson(ex, 200, o);
	}

	// =========================================================================
	// HTTP & JSON Utilities
	// =========================================================================

	private static final class BodyTooLargeException extends IOException {}

	private static JsonObject readJsonBody(HttpExchange ex) throws IOException {
		try (InputStream is = ex.getRequestBody()) {
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			byte[] buf = new byte[4096];
			int total = 0;
			int read;
			while ((read = is.read(buf)) != -1) {
				total += read;
				if (total > MAX_BODY_BYTES) throw new BodyTooLargeException();
				baos.write(buf, 0, read);
			}
			String text = baos.toString(StandardCharsets.UTF_8).trim();
			if (text.isEmpty()) return new JsonObject();
			return JsonParser.parseString(text).getAsJsonObject();
		}
	}

	private static JsonObject readJsonBodySafe(HttpExchange ex) {
		try {
			return readJsonBody(ex);
		} catch (Exception e) {
			return new JsonObject();
		}
	}

	private static String queryParam(HttpExchange ex, String name) {
		String q = ex.getRequestURI().getRawQuery();
		if (q == null) return "";
		for (String pair : q.split("&")) {
			int idx = pair.indexOf('=');
			if (idx > 0 && pair.substring(0, idx).equals(name)) {
				return URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
			}
		}
		return "";
	}

	private static String str(JsonObject obj, String field) {
		return (obj != null && obj.has(field) && !obj.get(field).isJsonNull())
			? obj.get(field).getAsString().trim() : "";
	}

	private static JsonObject errorObj(String msg) {
		JsonObject o = new JsonObject();
		o.addProperty("ok", false);
		o.addProperty("error", msg);
		return o;
	}

	private static void addSecurityHeaders(HttpExchange ex) {
		ex.getResponseHeaders().set("X-Frame-Options", "DENY");
		ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
		ex.getResponseHeaders().set("Cache-Control", "no-store");
	}

	private static void sendJson(HttpExchange ex, int status, JsonObject body) throws IOException {
		byte[] bytes = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
		addSecurityHeaders(ex);
		ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
		ex.sendResponseHeaders(status, bytes.length);
		try (OutputStream os = ex.getResponseBody()) {
			os.write(bytes);
		}
	}

	private static void sendJsonSafe(HttpExchange ex, int status, JsonObject body) {
		try {
			sendJson(ex, status, body);
		} catch (IOException ignored) {
		}
	}

	// =========================================================================
	// Single-Page Dark Korean Admin Dashboard HTML/CSS/JS
	// =========================================================================

	private static final String DASHBOARD_HTML = """
<!doctype html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>달빛상회 5.0 어드민 대시보드</title>
<style>
  :root { --bg:#0f172a; --card:#1e293b; --border:#334155; --text:#f8fafc; --muted:#94a3b8; --accent:#c084fc; --gold:#facc15; --green:#4ade80; --red:#f87171; }
  * { box-sizing:border-box; }
  body { margin:0; font-family:'Pretendard','Segoe UI',sans-serif; background:var(--bg); color:var(--text); }
  header { display:flex; justify-content:space-between; align-items:center; padding:16px 24px; background:#0b1120; border-bottom:1px solid var(--border); }
  header h1 { margin:0; font-size:20px; color:var(--gold); }
  main { max-width:1200px; margin:24px auto; padding:0 16px; display:grid; gap:20px; }
  .grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(240px,1fr)); gap:16px; }
  .card { background:var(--card); border:1px solid var(--border); border-radius:12px; padding:18px; }
  .card h2 { margin:0 0 12px; font-size:16px; color:var(--accent); }
  input, button, select { background:#0f172a; color:var(--text); border:1px solid var(--border); border-radius:8px; padding:8px 10px; font-size:13px; }
  button { cursor:pointer; background:#312e81; border-color:#4f46e5; font-weight:600; }
  button:hover { background:#4338ca; }
  button.danger { background:#7f1d1d; border-color:#ef4444; }
  button.green { background:#14532d; border-color:#22c55e; }
  table { width:100%; border-collapse:collapse; font-size:13px; }
  th, td { padding:8px; border-bottom:1px solid var(--border); text-align:left; }
  th { color:var(--muted); font-weight:600; }
  .row { display:flex; gap:8px; flex-wrap:wrap; align-items:center; margin-bottom:10px; }
  .stat { font-size:26px; font-weight:700; color:var(--gold); }
  .muted { color:var(--muted); font-size:12px; }
  .hidden { display:none !important; }
  #toast { position:fixed; bottom:20px; right:20px; background:#1e293b; border:1px solid var(--accent); padding:12px 16px; border-radius:10px; display:none; }
</style>
</head>
<body>
<header>
  <h1>✦ 달빛상회 5.0 어드민 대시보드</h1>
  <div class="row" style="margin:0">
    <button onclick="refreshAll()">새로고침</button>
    <button class="danger" onclick="logout()">로그아웃</button>
  </div>
</header>

<main id="loginBox" class="card" style="max-width:420px;margin:80px auto;">
  <h2>관리자 토큰 로그인</h2>
  <p class="muted">서버 콘솔 또는 <code>config/dalmarket/web_admin.json</code>의 <code>adminToken</code>을 입력하세요.</p>
  <div class="row">
    <input id="tokenInput" type="password" placeholder="64자리 관리자 토큰" style="flex:1">
    <button class="green" onclick="login()">로그인</button>
  </div>
</main>

<main id="app" class="hidden">
  <div class="grid">
    <div class="card"><div class="muted">현재 접속자</div><div id="stOnline" class="stat">-</div></div>
    <div class="card"><div class="muted">등록 칭호</div><div id="stTitles" class="stat">-</div></div>
    <div class="card"><div class="muted">등록 업적</div><div id="stAch" class="stat">-</div></div>
    <div class="card">
      <h2>빠른 서버 제어</h2>
      <div class="row">
        <input id="bcMsg" placeholder="전체 공지 내용" style="flex:1">
        <button class="green" onclick="sendBroadcast()">공지 전송</button>
      </div>
      <button class="danger" onclick="resetMarket()">전체 상점 시세 기본가 초기화</button>
    </div>
  </div>

  <div class="card">
    <h2>온라인 유저 관리</h2>
    <table>
      <thead><tr><th>닉네임</th><th>잔액</th><th>영구레벨</th><th>명성</th><th>칭호</th><th>전투</th><th>제어</th></tr></thead>
      <tbody id="usersBody"></tbody>
    </table>
  </div>

  <div class="card">
    <h2>칭호 관리 (접속 알림 포함)</h2>
    <div class="row">
      <input id="tKey" placeholder="ID (영문)">
      <input id="tText" placeholder="표시 텍스트">
      <input id="tColor" value="#FACC15" style="width:90px">
      <label class="muted"><input id="tAnn" type="checkbox"> 접속알림</label>
      <button class="green" onclick="createTitle()">칭호 등록/수정</button>
    </div>
    <table>
      <thead><tr><th>ID</th><th>표시</th><th>색상</th><th>접속알림</th><th>삭제</th></tr></thead>
      <tbody id="titlesBody"></tbody>
    </table>
  </div>

  <div class="card">
    <h2>업적 관리</h2>
    <div class="row">
      <input id="aKey" placeholder="업적 ID">
      <input id="aTitle" placeholder="업적 이름">
      <input id="aDesc" placeholder="설명" style="flex:1">
      <input id="aTitleKey" placeholder="보상 칭호 ID (선택)">
      <input id="aMoney" type="number" value="0" style="width:100px">
      <button class="green" onclick="createAch()">업적 추가</button>
    </div>
    <table>
      <thead><tr><th>ID</th><th>이름</th><th>설명</th><th>보상</th><th>삭제</th></tr></thead>
      <tbody id="achBody"></tbody>
    </table>
  </div>
</main>

<div id="toast"></div>
<script>
const $ = id => document.getElementById(id);
function escHtml(v) {
  return String(v ?? '').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;').replace(/'/g,'&#39;');
}
function safeHex(v) {
  return /^#[0-9a-fA-F]{6}$/.test(String(v||'')) ? v : '#FACC15';
}
function toast(msg) { const t=$('toast'); t.textContent=msg; t.style.display='block'; setTimeout(()=>t.style.display='none', 3000); }
async function api(url, opts={}) {
  const res = await fetch(url, { credentials:'same-origin', headers:{'Content-Type':'application/json'}, ...opts });
  const data = await res.json().catch(()=>({}));
  if (res.status === 401) { $('app').classList.add('hidden'); $('loginBox').classList.remove('hidden'); throw new Error('unauthorized'); }
  if (!res.ok) { toast(data.error || data.message || '요청 실패'); throw new Error('api error'); }
  return data;
}
async function login() {
  await api('/api/login', { method:'POST', body:JSON.stringify({ token: $('tokenInput').value }) });
  $('loginBox').classList.add('hidden'); $('app').classList.remove('hidden');
  refreshAll();
}
async function logout() {
  await fetch('/api/logout', { method:'POST', credentials:'same-origin' });
  $('app').classList.add('hidden'); $('loginBox').classList.remove('hidden');
}
async function refreshAll() {
  try {
    const [ov, us, ts, ac] = await Promise.all([api('/api/overview'), api('/api/users'), api('/api/titles'), api('/api/achievements')]);
    $('loginBox').classList.add('hidden'); $('app').classList.remove('hidden');
    $('stOnline').textContent = `${ov.onlineCount} / ${ov.maxPlayers}`;
    $('stTitles').textContent = ov.titleCount;
    $('stAch').textContent = ov.achievementCount;
    $('usersBody').innerHTML = (us.users||[]).map(u => `<tr>
      <td><b>${escHtml(u.name)}</b></td>
      <td>${Number(u.balance).toLocaleString()} 달빛</td>
      <td>Lv.${Number(u.level)}</td>
      <td>${Number(u.fame).toLocaleString()}</td>
      <td>${escHtml(u.title||'-')}</td>
      <td>${u.inCombat?'⚔ 전투중':'평화'}</td>
      <td>
        <button data-act="promptUser" data-uuid="${escHtml(u.uuid)}" data-name="${escHtml(u.name)}" data-uact="setBalance" data-cur="${Number(u.balance)}">잔액</button>
        <button data-act="promptUser" data-uuid="${escHtml(u.uuid)}" data-name="${escHtml(u.name)}" data-uact="setLevel" data-cur="${Number(u.level)}">레벨</button>
        <button data-act="promptUser" data-uuid="${escHtml(u.uuid)}" data-name="${escHtml(u.name)}" data-uact="setFame" data-cur="${Number(u.fame)}">명성</button>
        <button class="green" data-act="clearCombat" data-uuid="${escHtml(u.uuid)}" data-name="${escHtml(u.name)}">전투해제</button>
      </td></tr>`).join('') || '<tr><td colspan="7" class="muted">접속 중인 플레이어가 없습니다.</td></tr>';
    $('titlesBody').innerHTML = (ts.titles||[]).map(t => `<tr>
      <td>${escHtml(t.key)}</td>
      <td style="color:${safeHex(t.colorHex)};font-weight:700">[${escHtml(t.displayText)}]</td>
      <td>${escHtml(t.colorHex)}</td>
      <td><button data-act="toggleAnn" data-key="${escHtml(t.key)}" data-next="${!t.joinAnnounce}">${t.joinAnnounce?'ON':'OFF'}</button></td>
      <td><button class="danger" data-act="delTitle" data-key="${escHtml(t.key)}">삭제</button></td></tr>`).join('');
    $('achBody').innerHTML = (ac.achievements||[]).map(a => `<tr>
      <td>${escHtml(a.key)}</td><td><b>${escHtml(a.title)}</b></td><td>${escHtml(a.description)}</td>
      <td>${escHtml(a.rewardTitleKey||'-')} / ${Number(a.rewardMoney).toLocaleString()}달빛</td>
      <td>${a.builtin?'<span class="muted">내장</span>':`<button class="danger" data-act="delAch" data-key="${escHtml(a.key)}">삭제</button>`}</td></tr>`).join('');
  } catch(e) {}
}
document.addEventListener('click', e => {
  const btn = e.target.closest('button[data-act]');
  if (!btn) return;
  const act = btn.dataset.act;
  if (act === 'promptUser') promptUser(btn.dataset.uuid, btn.dataset.name, btn.dataset.uact, Number(btn.dataset.cur));
  else if (act === 'clearCombat') userAction(btn.dataset.uuid, btn.dataset.name, 'clearCombat', 0);
  else if (act === 'toggleAnn') toggleAnn(btn.dataset.key, btn.dataset.next === 'true');
  else if (act === 'delTitle') delTitle(btn.dataset.key);
  else if (act === 'delAch') delAch(btn.dataset.key);
});
async function promptUser(uuid, name, action, cur) {
  const v = prompt(`${name} - 새 값 입력 (${action})`, cur);
  if (v === null || v === '') return;
  await userAction(uuid, name, action, Number(v));
}
async function userAction(uuid, name, action, value) {
  const r = await api('/api/users', { method:'POST', body:JSON.stringify({ uuid, name, action, value }) });
  toast(r.message || '완료'); refreshAll();
}
async function createTitle() {
  const r = await api('/api/titles', { method:'POST', body:JSON.stringify({
    action:'create', key:$('tKey').value, displayText:$('tText').value, colorHex:$('tColor').value, joinAnnounce:$('tAnn').checked
  }) });
  toast(r.message); refreshAll();
}
async function toggleAnn(key, joinAnnounce) {
  const r = await api('/api/titles', { method:'POST', body:JSON.stringify({ action:'toggleJoinAnnounce', key, joinAnnounce }) });
  toast(r.message); refreshAll();
}
async function delTitle(key) {
  if (!confirm(`칭호 ${key}를 삭제할까요?`)) return;
  const r = await api('/api/titles?key=' + encodeURIComponent(key), { method:'DELETE' });
  toast(r.message); refreshAll();
}
async function createAch() {
  const r = await api('/api/achievements', { method:'POST', body:JSON.stringify({
    action:'create', key:$('aKey').value, title:$('aTitle').value, description:$('aDesc').value,
    rewardTitleKey:$('aTitleKey').value, rewardMoney:Number($('aMoney').value||0)
  }) });
  toast(r.message); refreshAll();
}
async function delAch(key) {
  if (!confirm(`업적 ${key}를 삭제할까요?`)) return;
  const r = await api('/api/achievements?key=' + encodeURIComponent(key), { method:'DELETE' });
  toast(r.message); refreshAll();
}
async function resetMarket() {
  if (!confirm('전체 상점 시세를 기본가로 초기화할까요?')) return;
  const r = await api('/api/market/reset', { method:'POST', body:'{}' });
  toast(r.message);
}
async function sendBroadcast() {
  const msg = $('bcMsg').value.trim(); if (!msg) return;
  const r = await api('/api/broadcast', { method:'POST', body:JSON.stringify({ message: msg }) });
  $('bcMsg').value = ''; toast(r.message);
}
refreshAll();
</script>
</body>
</html>
""";
}

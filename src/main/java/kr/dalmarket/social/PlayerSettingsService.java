package kr.dalmarket.social;

import kr.dalmarket.db.DatabaseManager;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persistent per-player UI & gameplay preferences.
 * Resource pack UI theme is ON by default so players immediately see the custom pixel-art UI.
 */
public final class PlayerSettingsService {
	public enum ChatChannel {
		ALL("전체"),
		GUILD("길드"),
		TEAM("팀");

		public final String label;

		ChatChannel(String label) {
			this.label = label;
		}
	}

	public record Settings(boolean hpBarEnabled, boolean resourcePackUi, ChatChannel chatChannel, boolean tradeNotify, boolean sidebarEnabled) {
		public static final Settings DEFAULT = new Settings(true, true, ChatChannel.ALL, true, true);
	}

	private final DatabaseManager db;
	private final Map<UUID, Settings> cache = new ConcurrentHashMap<>();

	public PlayerSettingsService(DatabaseManager db) {
		this.db = db;
	}

	public Settings get(UUID uuid) {
		return cache.computeIfAbsent(uuid, this::loadFromDb);
	}

	private Settings loadFromDb(UUID uuid) {
		return db.inTransaction(conn -> {
			try (PreparedStatement ps = conn.prepareStatement(
				"SELECT hp_bar_enabled, resource_pack_ui, chat_channel, trade_notify, sidebar_enabled FROM player_settings WHERE uuid = ?")) {
				ps.setString(1, uuid.toString());
				try (ResultSet rs = ps.executeQuery()) {
					if (rs.next()) {
						ChatChannel ch;
						try {
							ch = ChatChannel.valueOf(rs.getString(3));
						} catch (Exception e) {
							ch = ChatChannel.ALL;
						}
						return new Settings(
							rs.getInt(1) != 0,
							rs.getInt(2) != 0,
							ch,
							rs.getInt(4) != 0,
							rs.getInt(5) != 0
						);
					}
				}
			}
			return Settings.DEFAULT;
		});
	}

	public Settings update(UUID uuid, Settings next) {
		cache.put(uuid, next);
		db.inTransactionVoid(conn -> {
			try (PreparedStatement ps = conn.prepareStatement("""
				INSERT INTO player_settings (uuid, hp_bar_enabled, resource_pack_ui, chat_channel, trade_notify, sidebar_enabled)
				VALUES (?, ?, ?, ?, ?, ?)
				ON CONFLICT(uuid) DO UPDATE SET
					hp_bar_enabled = excluded.hp_bar_enabled,
					resource_pack_ui = excluded.resource_pack_ui,
					chat_channel = excluded.chat_channel,
					trade_notify = excluded.trade_notify,
					sidebar_enabled = excluded.sidebar_enabled
			""")) {
				ps.setString(1, uuid.toString());
				ps.setInt(2, next.hpBarEnabled() ? 1 : 0);
				ps.setInt(3, next.resourcePackUi() ? 1 : 0);
				ps.setString(4, next.chatChannel().name());
				ps.setInt(5, next.tradeNotify() ? 1 : 0);
				ps.setInt(6, next.sidebarEnabled() ? 1 : 0);
				ps.executeUpdate();
			}
		});
		return next;
	}

	public Settings toggleHpBar(UUID uuid) {
		Settings s = get(uuid);
		return update(uuid, new Settings(!s.hpBarEnabled(), s.resourcePackUi(), s.chatChannel(), s.tradeNotify(), s.sidebarEnabled()));
	}

	public Settings toggleResourcePackUi(UUID uuid) {
		Settings s = get(uuid);
		return update(uuid, new Settings(s.hpBarEnabled(), !s.resourcePackUi(), s.chatChannel(), s.tradeNotify(), s.sidebarEnabled()));
	}

	public Settings setChatChannel(UUID uuid, ChatChannel ch) {
		Settings s = get(uuid);
		return update(uuid, new Settings(s.hpBarEnabled(), s.resourcePackUi(), ch, s.tradeNotify(), s.sidebarEnabled()));
	}

	public Settings toggleTradeNotify(UUID uuid) {
		Settings s = get(uuid);
		return update(uuid, new Settings(s.hpBarEnabled(), s.resourcePackUi(), s.chatChannel(), !s.tradeNotify(), s.sidebarEnabled()));
	}

	public Settings toggleSidebar(UUID uuid) {
		Settings s = get(uuid);
		return update(uuid, new Settings(s.hpBarEnabled(), s.resourcePackUi(), s.chatChannel(), s.tradeNotify(), !s.sidebarEnabled()));
	}
}

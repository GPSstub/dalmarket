package kr.dalmarket.db;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Thread-safe SQLite database manager using WAL mode and explicit transactions.
 * Eliminates full-JSON rewrite lag and guarantees atomic economy/market/guild operations.
 */
public final class DatabaseManager implements AutoCloseable {
	private final Connection connection;
	private final ReentrantLock txLock = new ReentrantLock(true);

	@FunctionalInterface
	public interface SqlFunction<T> {
		T apply(Connection conn) throws SQLException;
	}

	@FunctionalInterface
	public interface SqlConsumer {
		void accept(Connection conn) throws SQLException;
	}

	public DatabaseManager(Path dbFile) throws SQLException {
		try {
			if (dbFile.getParent() != null) {
				Files.createDirectories(dbFile.getParent());
			}
		} catch (Exception e) {
			throw new SQLException("Failed to create database directory: " + dbFile.getParent(), e);
		}
		this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.toAbsolutePath());
		configurePragmas();
		initSchema();
	}

	private void configurePragmas() throws SQLException {
		try (Statement st = connection.createStatement()) {
			st.execute("PRAGMA journal_mode=WAL;");
			st.execute("PRAGMA synchronous=NORMAL;");
			st.execute("PRAGMA foreign_keys=ON;");
			st.execute("PRAGMA busy_timeout=5000;");
		}
	}

	private void initSchema() throws SQLException {
		try (Statement st = connection.createStatement()) {
			st.execute("""
				CREATE TABLE IF NOT EXISTS accounts (
					uuid TEXT PRIMARY KEY,
					name TEXT NOT NULL,
					balance INTEGER NOT NULL DEFAULT 1000,
					updated_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS tx_audit_log (
					id INTEGER PRIMARY KEY AUTOINCREMENT,
					actor_uuid TEXT NOT NULL,
					target_uuid TEXT,
					tx_type TEXT NOT NULL,
					amount INTEGER NOT NULL,
					detail TEXT,
					created_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS market_state (
					item_key TEXT PRIMARY KEY,
					current_price REAL NOT NULL,
					total_bought INTEGER NOT NULL DEFAULT 0,
					total_sold INTEGER NOT NULL DEFAULT 0,
					last_updated INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS market_daily_limits (
					uuid TEXT NOT NULL,
					item_key TEXT NOT NULL,
					day_key TEXT NOT NULL,
					sold_count INTEGER NOT NULL DEFAULT 0,
					PRIMARY KEY (uuid, item_key, day_key)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS listings (
					id INTEGER PRIMARY KEY AUTOINCREMENT,
					listing_type TEXT NOT NULL, -- 'AUCTION' or 'USER_SHOP'
					seller_uuid TEXT NOT NULL,
					seller_name TEXT NOT NULL,
					item_id TEXT NOT NULL,
					item_name TEXT NOT NULL,
					item_count INTEGER NOT NULL,
					item_snbt TEXT NOT NULL,
					price INTEGER NOT NULL,
					highest_bid INTEGER NOT NULL DEFAULT 0,
					highest_bidder_uuid TEXT,
					highest_bidder_name TEXT,
					created_at INTEGER NOT NULL,
					expires_at INTEGER NOT NULL,
					status TEXT NOT NULL DEFAULT 'ACTIVE' -- ACTIVE, SOLD, CANCELLED, EXPIRED
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS mail_box (
					id INTEGER PRIMARY KEY AUTOINCREMENT,
					owner_uuid TEXT NOT NULL,
					item_id TEXT NOT NULL,
					item_name TEXT NOT NULL,
					item_count INTEGER NOT NULL,
					item_snbt TEXT NOT NULL,
					reason TEXT NOT NULL,
					created_at INTEGER NOT NULL,
					claimed INTEGER NOT NULL DEFAULT 0
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS guilds (
					id INTEGER PRIMARY KEY AUTOINCREMENT,
					name TEXT UNIQUE NOT NULL,
					tag TEXT NOT NULL,
					leader_uuid TEXT NOT NULL,
					vault_balance INTEGER NOT NULL DEFAULT 0,
					level INTEGER NOT NULL DEFAULT 1,
					contribution INTEGER NOT NULL DEFAULT 0,
					created_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS guild_members (
					uuid TEXT PRIMARY KEY,
					name TEXT NOT NULL,
					guild_id INTEGER NOT NULL,
					role TEXT NOT NULL, -- LEADER, KNIGHT, MEMBER
					contribution INTEGER NOT NULL DEFAULT 0,
					joined_at INTEGER NOT NULL,
					FOREIGN KEY (guild_id) REFERENCES guilds(id) ON DELETE CASCADE
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS homes (
					uuid TEXT NOT NULL,
					home_name TEXT NOT NULL,
					dimension TEXT NOT NULL,
					x REAL NOT NULL,
					y REAL NOT NULL,
					z REAL NOT NULL,
					yaw REAL NOT NULL,
					pitch REAL NOT NULL,
					updated_at INTEGER NOT NULL,
					PRIMARY KEY (uuid, home_name)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_settings (
					uuid TEXT PRIMARY KEY,
					hp_bar_enabled INTEGER NOT NULL DEFAULT 1,
					resource_pack_ui INTEGER NOT NULL DEFAULT 1,
					chat_channel TEXT NOT NULL DEFAULT 'ALL',
					trade_notify INTEGER NOT NULL DEFAULT 1,
					sidebar_enabled INTEGER NOT NULL DEFAULT 1
				);
			""");

			// Idempotent migration for existing databases
			try {
				st.execute("ALTER TABLE player_settings ADD COLUMN sidebar_enabled INTEGER NOT NULL DEFAULT 1;");
			} catch (SQLException ignored) {
				// Column already exists
			}

			st.execute("""
				CREATE TABLE IF NOT EXISTS friends (
					player_uuid TEXT NOT NULL,
					friend_uuid TEXT NOT NULL,
					friend_name TEXT NOT NULL,
					created_at INTEGER NOT NULL,
					PRIMARY KEY (player_uuid, friend_uuid)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS friend_requests (
					sender_uuid TEXT NOT NULL,
					sender_name TEXT NOT NULL,
					target_uuid TEXT NOT NULL,
					created_at INTEGER NOT NULL,
					PRIMARY KEY (sender_uuid, target_uuid)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS titles (
					title_key TEXT PRIMARY KEY,
					display_text TEXT NOT NULL,
					color_hex TEXT NOT NULL DEFAULT '#FACC15',
					join_announce INTEGER NOT NULL DEFAULT 0,
					created_at INTEGER NOT NULL
				);
			""");

			// Idempotent migration for existing databases
			try {
				st.execute("ALTER TABLE titles ADD COLUMN join_announce INTEGER NOT NULL DEFAULT 0;");
			} catch (SQLException ignored) {
				// Column already exists
			}

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_titles (
					player_uuid TEXT NOT NULL,
					title_key TEXT NOT NULL,
					equipped INTEGER NOT NULL DEFAULT 0,
					granted_at INTEGER NOT NULL,
					PRIMARY KEY (player_uuid, title_key),
					FOREIGN KEY (title_key) REFERENCES titles(title_key) ON DELETE CASCADE
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS bounties (
					target_uuid TEXT PRIMARY KEY,
					target_name TEXT NOT NULL,
					total_amount INTEGER NOT NULL DEFAULT 0,
					updated_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS bounty_contributions (
					id INTEGER PRIMARY KEY AUTOINCREMENT,
					target_uuid TEXT NOT NULL,
					issuer_uuid TEXT NOT NULL,
					issuer_name TEXT NOT NULL,
					amount INTEGER NOT NULL,
					created_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS guild_active_buffs (
					guild_id INTEGER NOT NULL,
					buff_type TEXT NOT NULL,
					expires_at INTEGER NOT NULL,
					activated_by TEXT NOT NULL,
					PRIMARY KEY (guild_id, buff_type),
					FOREIGN KEY (guild_id) REFERENCES guilds(id) ON DELETE CASCADE
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS guild_buff_cooldowns (
					guild_id INTEGER PRIMARY KEY,
					cooldown_until INTEGER NOT NULL,
					FOREIGN KEY (guild_id) REFERENCES guilds(id) ON DELETE CASCADE
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_checkin (
					uuid TEXT PRIMARY KEY,
					last_day_key TEXT NOT NULL,
					streak INTEGER NOT NULL DEFAULT 0,
					total_days INTEGER NOT NULL DEFAULT 0,
					updated_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_daily_quests (
					uuid TEXT NOT NULL,
					day_key TEXT NOT NULL,
					slot INTEGER NOT NULL,
					quest_type TEXT NOT NULL,
					target INTEGER NOT NULL,
					progress INTEGER NOT NULL DEFAULT 0,
					reward_money INTEGER NOT NULL,
					claimed INTEGER NOT NULL DEFAULT 0,
					PRIMARY KEY (uuid, day_key, slot)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_gacha_stats (
					uuid TEXT PRIMARY KEY,
					pity_count INTEGER NOT NULL DEFAULT 0,
					total_pulls INTEGER NOT NULL DEFAULT 0,
					free_tickets INTEGER NOT NULL DEFAULT 0,
					updated_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS gacha_history (
					id INTEGER PRIMARY KEY AUTOINCREMENT,
					uuid TEXT NOT NULL,
					rarity TEXT NOT NULL,
					reward_key TEXT NOT NULL,
					reward_label TEXT NOT NULL,
					created_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_vault_meta (
					uuid TEXT PRIMARY KEY,
					unlocked_pages INTEGER NOT NULL DEFAULT 1,
					updated_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_vault_slots (
					uuid TEXT NOT NULL,
					page INTEGER NOT NULL,
					slot INTEGER NOT NULL,
					item_id TEXT NOT NULL,
					item_count INTEGER NOT NULL,
					item_snbt TEXT NOT NULL,
					PRIMARY KEY (uuid, page, slot)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_rtp_stats (
					uuid TEXT PRIMARY KEY,
					uses INTEGER NOT NULL DEFAULT 0,
					last_used_at INTEGER NOT NULL DEFAULT 0
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_welcome (
					uuid TEXT PRIMARY KEY,
					granted_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_skills (
					uuid TEXT NOT NULL,
					skill_type TEXT NOT NULL,
					level INTEGER NOT NULL DEFAULT 1,
					xp INTEGER NOT NULL DEFAULT 0,
					total_xp INTEGER NOT NULL DEFAULT 0,
					updated_at INTEGER NOT NULL,
					PRIMARY KEY (uuid, skill_type)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_skill_daily_cap (
					uuid TEXT NOT NULL,
					day_key TEXT NOT NULL,
					bonus_earned INTEGER NOT NULL DEFAULT 0,
					PRIMARY KEY (uuid, day_key)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS achievements (
					ach_key TEXT PRIMARY KEY,
					title TEXT NOT NULL,
					description TEXT NOT NULL,
					reward_title_key TEXT,
					reward_money INTEGER NOT NULL DEFAULT 0,
					icon_item TEXT NOT NULL DEFAULT 'minecraft:nether_star',
					is_builtin INTEGER NOT NULL DEFAULT 0,
					created_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_achievements (
					player_uuid TEXT NOT NULL,
					ach_key TEXT NOT NULL,
					unlocked_at INTEGER NOT NULL,
					PRIMARY KEY (player_uuid, ach_key),
					FOREIGN KEY (ach_key) REFERENCES achievements(ach_key) ON DELETE CASCADE
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_ach_stats (
					player_uuid TEXT NOT NULL,
					stat_key TEXT NOT NULL,
					value INTEGER NOT NULL DEFAULT 0,
					PRIMARY KEY (player_uuid, stat_key)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_netherite_trims (
					player_uuid TEXT NOT NULL,
					trim_slot TEXT NOT NULL,
					PRIMARY KEY (player_uuid, trim_slot)
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_angel_hearts (
					uuid TEXT PRIMARY KEY,
					bonus_hearts INTEGER NOT NULL DEFAULT 0,
					updated_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_perm_levels (
					uuid TEXT PRIMARY KEY,
					name TEXT NOT NULL,
					level INTEGER NOT NULL DEFAULT 1,
					xp INTEGER NOT NULL DEFAULT 0,
					total_xp INTEGER NOT NULL DEFAULT 0,
					updated_at INTEGER NOT NULL
				);
			""");

			st.execute("""
				CREATE TABLE IF NOT EXISTS player_fame (
					uuid TEXT PRIMARY KEY,
					name TEXT NOT NULL,
					fame INTEGER NOT NULL DEFAULT 0,
					updated_at INTEGER NOT NULL
				);
			""");

			try { st.execute("ALTER TABLE bounty_contributions ADD COLUMN issuer_guild TEXT"); } catch (SQLException ignored) {}
			st.execute("""
				CREATE TABLE IF NOT EXISTS luna_pvp_history (
				  id INTEGER PRIMARY KEY AUTOINCREMENT, player_uuid TEXT NOT NULL, opponent TEXT NOT NULL, won INTEGER NOT NULL, fame_delta INTEGER NOT NULL, at INTEGER NOT NULL
				)
			""");
			st.execute("""
				CREATE TABLE IF NOT EXISTS luna_guild_options (
				  guild_id INTEGER PRIMARY KEY, open_join INTEGER NOT NULL DEFAULT 0, withdraw_role TEXT NOT NULL DEFAULT 'MEMBER',
				  FOREIGN KEY(guild_id) REFERENCES guilds(id) ON DELETE CASCADE
				)
			""");
			st.execute("""
				CREATE TABLE IF NOT EXISTS luna_guild_requests (
				  guild_id INTEGER NOT NULL, player_uuid TEXT NOT NULL, player_name TEXT NOT NULL, at INTEGER NOT NULL,
				  PRIMARY KEY(guild_id,player_uuid), FOREIGN KEY(guild_id) REFERENCES guilds(id) ON DELETE CASCADE
				)
			""");
			st.execute("""
				CREATE TABLE IF NOT EXISTS luna_guild_items (
				  guild_id INTEGER NOT NULL, slot INTEGER NOT NULL, item_id TEXT NOT NULL, item_name TEXT NOT NULL, item_count INTEGER NOT NULL, snbt TEXT NOT NULL,
				  PRIMARY KEY(guild_id,slot), FOREIGN KEY(guild_id) REFERENCES guilds(id) ON DELETE CASCADE
				)
			""");
			st.execute("""
				CREATE TABLE IF NOT EXISTS luna_guild_item_log(
				  id INTEGER PRIMARY KEY AUTOINCREMENT, guild_id INTEGER NOT NULL, actor TEXT NOT NULL, action TEXT NOT NULL, item_name TEXT NOT NULL, item_count INTEGER NOT NULL, at INTEGER NOT NULL
				)
			""");
			st.execute("CREATE INDEX IF NOT EXISTS idx_luna_pvp_owner ON luna_pvp_history(player_uuid, id DESC)");
			st.execute("CREATE INDEX IF NOT EXISTS idx_listings_status ON listings(status, listing_type);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_mail_owner ON mail_box(owner_uuid, claimed);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_guild_members_gid ON guild_members(guild_id);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_friend_req_target ON friend_requests(target_uuid);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_player_titles_uuid ON player_titles(player_uuid);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_bounties_amount ON bounties(total_amount DESC);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_bounty_contrib_target ON bounty_contributions(target_uuid);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_guild_buffs_exp ON guild_active_buffs(expires_at);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_daily_quests_day ON player_daily_quests(day_key);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_gacha_history_uuid ON gacha_history(uuid, created_at DESC);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_vault_slots_owner_page ON player_vault_slots(uuid, page);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_skills_rank ON player_skills(skill_type, level DESC, xp DESC);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_skills_uuid ON player_skills(uuid);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_skill_daily_day ON player_skill_daily_cap(day_key);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_player_ach_uuid ON player_achievements(player_uuid);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_perm_levels_rank ON player_perm_levels(level DESC, xp DESC);");
			st.execute("CREATE INDEX IF NOT EXISTS idx_player_fame_rank ON player_fame(fame DESC, updated_at ASC);");
		}
	}

	public <T> T inTransaction(SqlFunction<T> action) {
		txLock.lock();
		try {
			boolean prevAutoCommit = connection.getAutoCommit();
			connection.setAutoCommit(false);
			try {
				T result = action.apply(connection);
				connection.commit();
				return result;
			} catch (Throwable t) {
				try {
					connection.rollback();
				} catch (SQLException ignored) {
				}
				if (t instanceof RuntimeException re) {
					throw re;
				}
				throw new RuntimeException("SQLite transaction failed", t);
			} finally {
				try {
					connection.setAutoCommit(prevAutoCommit);
				} catch (SQLException ignored) {
				}
			}
		} catch (SQLException e) {
			throw new RuntimeException("SQLite connection error", e);
		} finally {
			txLock.unlock();
		}
	}

	public void inTransactionVoid(SqlConsumer action) {
		inTransaction(conn -> {
			action.accept(conn);
			return null;
		});
	}

	@Override
	public void close() throws SQLException {
		txLock.lock();
		try {
			if (!connection.isClosed()) {
				connection.close();
			}
		} finally {
			txLock.unlock();
		}
	}
}


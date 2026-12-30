package kr.dalmarket.gameplay;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.economy.EconomyService;
import kr.dalmarket.social.TitleService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class AchievementRegressionTest {
	@TempDir Path tempDir;

	@Test
	void firstTrimOnColdCacheDoesNotRecursivelyUpdateAndPersists() throws Exception {
		UUID player = UUID.randomUUID();
		Path file = tempDir.resolve("trims.db");
		try (DatabaseManager db = new DatabaseManager(file)) {
			TitleService titles = new TitleService(db);
			AchievementService service = new AchievementService(db, new EconomyService(db), titles);
			assertEquals(1, service.recordNetheriteTrim(player, "sentry:head"));
			assertEquals(1, service.recordNetheriteTrim(player, "sentry:head"));
			assertEquals(2, service.recordNetheriteTrim(player, "sentry:chest"));
			assertEquals(Set.of("sentry:head", "sentry:chest"), service.getCollectedNetheriteTrims(player));
		}
		try (DatabaseManager db = new DatabaseManager(file)) {
			AchievementService service = new AchievementService(db, new EconomyService(db), new TitleService(db));
			assertEquals(3, service.recordNetheriteTrim(player, "sentry:legs"));
			assertEquals(Set.of("sentry:head", "sentry:chest", "sentry:legs"), service.getCollectedNetheriteTrims(player));
		}
	}

	@Test
	void angelHeartTitleUnlocksOnlyAtPermanentCapAndOnlyOnce() throws Exception {
		UUID player = UUID.randomUUID();
		Path file = tempDir.resolve("hearts.db");
		try (DatabaseManager db = new DatabaseManager(file)) {
			TitleService titles = new TitleService(db);
			AchievementService service = new AchievementService(db, new EconomyService(db), titles);
			service.checkAngelHeartMaxCore(player, "tester");
			assertTrue(titles.getOwnedTitles(player).isEmpty());
			writeHeartCount(db, player, AngelHeartService.MAX_BONUS_HEARTS - 1);
			service.checkAngelHeartMaxCore(player, "tester");
			assertFalse(service.getUnlockedKeys(player).contains(AchievementService.ACH_ANGEL_HEART_MAX));
			assertTrue(titles.getOwnedTitles(player).isEmpty());
			writeHeartCount(db, player, AngelHeartService.MAX_BONUS_HEARTS);
			service.checkAngelHeartMaxCore(player, "tester");
			service.checkAngelHeartMaxCore(player, "tester");
			assertTrue(service.getUnlockedKeys(player).contains(AchievementService.ACH_ANGEL_HEART_MAX));
			assertEquals(1, titles.getOwnedTitles(player).stream()
				.filter(t -> t.def().key().equals(AchievementService.TITLE_RAPHAEL_DESCENT)).count());
			assertEquals("라파엘의 강림", titles.getTitleDef(AchievementService.TITLE_RAPHAEL_DESCENT).orElseThrow().displayText());
			assertFalse(AchievementService.REQUIRED_FOR_LEGEND.contains(AchievementService.ACH_ANGEL_HEART_MAX));
		}
		try (DatabaseManager db = new DatabaseManager(file)) {
			TitleService titles = new TitleService(db);
			AchievementService service = new AchievementService(db, new EconomyService(db), titles);
			service.checkAngelHeartMaxCore(player, "tester");
			assertTrue(service.getUnlockedKeys(player).contains(AchievementService.ACH_ANGEL_HEART_MAX));
			assertEquals(1, titles.getOwnedTitles(player).size());
		}
	}

	private void writeHeartCount(DatabaseManager db, UUID player, int count) {
		db.inTransactionVoid(conn -> {
			try (var ps = conn.prepareStatement("""
				INSERT INTO player_angel_hearts (uuid, bonus_hearts, updated_at) VALUES (?, ?, 0)
				ON CONFLICT(uuid) DO UPDATE SET bonus_hearts = excluded.bonus_hearts
				""")) {
				ps.setString(1, player.toString());
				ps.setInt(2, count);
				ps.executeUpdate();
			}
		});
	}
}

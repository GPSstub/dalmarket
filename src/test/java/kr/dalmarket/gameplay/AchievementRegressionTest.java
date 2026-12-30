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

	@Test
	void wardenNemesisTitleAndSoloBarehandTrackerAndDropRates() throws Exception {
		Path file = tempDir.resolve("warden.db");
		try (DatabaseManager db = new DatabaseManager(file)) {
			TitleService titles = new TitleService(db);
			AchievementService service = new AchievementService(db, new EconomyService(db), titles);

			// 1. [워든 대항마] title seeded & equipped passive check
			var def = titles.getTitleDef(AchievementService.TITLE_WARDEN_NEMESIS).orElseThrow();
			assertEquals("워든 대항마", def.displayText());
			UUID p1 = UUID.randomUUID();
			UUID p2 = UUID.randomUUID();
			assertFalse(service.hasWardenNemesisEquipped(p1));
			assertTrue(titles.grantTitle(p1, AchievementService.TITLE_WARDEN_NEMESIS, true).success());
			assertTrue(service.hasWardenNemesisEquipped(p1));
			assertTrue(AchievementService.isWardenNemesisEquipped(p1));
            assertFalse(service.tryGrantWardenNemesisCore(p2,0.10));
            assertTrue(service.tryGrantWardenNemesisCore(p2,0.09999));
            assertFalse(service.tryGrantWardenNemesisCore(p2,0.0));
            assertFalse(service.hasWardenNemesisEquipped(p2)); // earned, not auto-equipped
            assertTrue(titles.equipTitle(p2,AchievementService.TITLE_WARDEN_NEMESIS).success());
            assertTrue(service.hasWardenNemesisEquipped(p2));

			// 2. Solo barehand Warden fight tracker: pure solo barehand passes
			UUID warden1 = UUID.randomUUID();
			service.recordWardenDamageCore(warden1, p1, true);
			service.recordWardenDamageCore(warden1, p1, true);
			assertTrue(service.isWardenEligibleForBarehand(warden1, p1));

			// 3. Weapon / non-direct hit disqualifies the Warden fight
			UUID warden2 = UUID.randomUUID();
			service.recordWardenDamageCore(warden2, p1, true);
			service.recordWardenDamageCore(warden2, p1, false);
			assertFalse(service.isWardenEligibleForBarehand(warden2, p1));

			// 4. Second player intervening disqualifies solo barehand credit
			UUID warden3 = UUID.randomUUID();
			service.recordWardenDamageCore(warden3, p1, true);
			service.recordWardenDamageCore(warden3, p2, true);
			assertFalse(service.isWardenEligibleForBarehand(warden3, p1));
			assertFalse(service.isWardenEligibleForBarehand(warden3, p2));

			// 5. Drop rate constants match exact specification
			assertEquals(0.03f, AngelHeartService.DESERT_PYRAMID_CHEST_CHANCE, 1e-6f);
			assertEquals(0.01f, AngelHeartService.ANCIENT_CITY_CHEST_CHANCE, 1e-6f);
			assertEquals(0.005f, AngelHeartService.END_CITY_CHEST_CHANCE, 1e-6f);
			assertEquals(0.02, AngelHeartService.WARDEN_KILL_DROP_CHANCE, 1e-9);
			assertEquals(0.005, AngelHeartService.WITHER_KILL_DROP_CHANCE, 1e-9);
			assertEquals(0.03, AngelHeartService.DRAGON_KILL_DROP_CHANCE, 1e-9);
			assertEquals(0.003, AngelHeartService.DAILY_ALL_QUEST_DROP_CHANCE, 1e-9);
			assertEquals(0.01, AngelHeartService.CHECKIN_7DAY_DROP_CHANCE, 1e-9);
			assertEquals(0.10, AchievementService.WARDEN_NEMESIS_WITHER_DROP_CHANCE, 1e-9);
			assertEquals(5.0f, AchievementService.WARDEN_NEMESIS_DAMAGE_MULT, 1e-6f);
		}
	}

    @Test
    void progressionTitlesCannotBeRemovedAndInvalidAchievementRewardIsRejected() throws Exception {
        try (DatabaseManager db = new DatabaseManager(tempDir.resolve("titles.db"))) {
            TitleService titles = new TitleService(db);
            AchievementService service = new AchievementService(db,new EconomyService(db),titles);
            assertFalse(titles.deleteTitle(AchievementService.TITLE_WARDEN_NEMESIS).success());
            assertFalse(titles.deleteTitle("warden_barehand").success());
            assertFalse(service.create("missing", "missing reward", "", "not_a_title", 0, "minecraft:paper").success());
            UUID p=UUID.randomUUID();
            assertTrue(service.unlockCore(p,"tester",AchievementService.ACH_WARDEN_BAREHAND).isPresent());
            assertTrue(service.unlockCore(p,"tester",AchievementService.ACH_WARDEN_BAREHAND).isEmpty());
            assertEquals(1,titles.getOwnedTitles(p).stream().filter(t->t.def().key().equals("warden_barehand")).count());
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

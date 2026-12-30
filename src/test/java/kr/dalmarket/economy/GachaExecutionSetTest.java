package kr.dalmarket.economy;

import kr.dalmarket.db.DatabaseManager;
import kr.dalmarket.social.TitleService;
import kr.dalmarket.ui.ItemCodecHelper;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

final class GachaExecutionSetTest {
    @TempDir Path temp;
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }
    @Test void exactOddsAndAllFourEnchantedPiecesArePersistedAndClaimableOnce() throws Exception {
        assertEquals(1, IntStream.range(0, 10000).filter(GachaService::isExecutionSetRoll).count());
        try (DatabaseManager db = new DatabaseManager(temp.resolve("gacha.db"))) {
            EconomyService economy=new EconomyService(db);
            AuctionService auction=new AuctionService(db,economy);
            TitleService titles=new TitleService(db);
            var market=new DynamicMarketService(db,economy);
            assertEquals(800,market.findByKey("obsidian").orElseThrow().basePrice());
            assertEquals(3500,market.findByKey("end_crystal").orElseThrow().basePrice());
            UUID player=UUID.randomUUID();
            economy.deposit(player,"test",GachaService.SINGLE_COST,"TEST","seed");
            var lookup=VanillaRegistries.createWorldLookup();
            net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(pending->pending.apply());
            var gacha=new GachaService(db,economy,auction,titles,bound->0);
            var result=gacha.pull(player,"test",1,false,lookup);
            assertTrue(result.success());
            var entry=result.entries().getFirst();
            assertEquals("execution_set",entry.key());
            assertEquals(GachaService.Rarity.SSR,entry.rarity());
            assertEquals(4,entry.mailIds().size());
            assertEquals(4,auction.getUnclaimedMail(player).size());
            for(long id:entry.mailIds()) {
                var mail=auction.claimMail(id,player);
                assertNotNull(mail);
                var stack=ItemCodecHelper.decode(mail.itemSnbt(),mail.itemId(),1,lookup);
                assertTrue(stack.has(DataComponents.UNBREAKABLE));
                assertEquals(mail.itemId(),ItemCodecHelper.itemIdOf(stack));
                assertTrue(mail.itemId().startsWith("minecraft:netherite_"));
                for(var key:List.of(Enchantments.PROTECTION,Enchantments.FIRE_PROTECTION,Enchantments.BLAST_PROTECTION,Enchantments.PROJECTILE_PROTECTION)) {
                    assertEquals(10,EnchantmentHelper.getItemEnchantmentLevel(lookup.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key),stack));
                }
                assertNull(auction.claimMail(id,player));
            }
        }
    }
    @Test void pityDoesNotIncreaseExecutionSetProbabilityAndNetherStarIsGone() throws Exception {
        try (DatabaseManager db=new DatabaseManager(temp.resolve("pity.db"))) {
            EconomyService economy=new EconomyService(db);
            AuctionService auction=new AuctionService(db,economy);
            TitleService titles=new TitleService(db);
            for(int i=0;i<5;i++) {
                UUID player=UUID.randomUUID();
                economy.deposit(player,"test",GachaService.SINGLE_COST,"TEST","seed");
                db.inTransactionVoid(c->{try(var ps=c.prepareStatement("INSERT INTO player_gacha_stats(uuid,pity_count,total_pulls,free_tickets,updated_at) VALUES (?,89,89,0,0)")){ps.setString(1,player.toString());ps.executeUpdate();}});
                final int index=i;
                var result=new GachaService(db,economy,auction,titles,bound->bound==10000?9999:index).pull(player,"test",1,false);
                assertTrue(result.success());
                var e=result.entries().getFirst();
                assertTrue(e.pityTriggered());
                assertEquals(GachaService.Rarity.SSR,e.rarity());
                assertNotEquals("execution_set",e.key());
                assertNotEquals("nether_star_1",e.key());
            }
        }
    }
}

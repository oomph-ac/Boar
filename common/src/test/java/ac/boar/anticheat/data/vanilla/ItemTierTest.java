package ac.boar.anticheat.data.vanilla;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ItemTierTest {
    // The client's VanillaItemTiers: DiggerItem::canDestroySpecial reads the level at offset 0 of a tier, and DiggerItem::getDestroySpeed the speed at offset 8.
    @Test
    void levelsAndSpeedsAreTheClients() {
        assertTier(ItemTier.WOOD, 0, 2);
        assertTier(ItemTier.STONE, 1, 4);
        assertTier(ItemTier.COPPER, 1, 5);
        assertTier(ItemTier.IRON, 2, 6);
        assertTier(ItemTier.DIAMOND, 3, 8);
        assertTier(ItemTier.NETHERITE, 4, 9);
        assertTier(ItemTier.GOLD, 0, 12);
        assertEquals(7, ItemTier.values().length);
    }

    private static void assertTier(ItemTier tier, int level, float speed) {
        assertEquals(level, tier.level(), tier.name());
        assertEquals(speed, tier.speed(), tier.name());
    }
}

package ac.boar.anticheat.validator.blockbreak;

import ac.boar.anticheat.content.ItemComponents;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlayerDestroyTest {
    private static final List<String> STONE_TAGS = List.of("minecraft:stone", "minecraft:is_pickaxe_item_destructible");
    private static final PlayerDestroy.Target STONE = new PlayerDestroy.Target(1.5F, "minecraft:stone", STONE_TAGS, true);
    private static final PlayerDestroy.Target OBSIDIAN = new PlayerDestroy.Target(35, "minecraft:obsidian",
            List.of("minecraft:is_pickaxe_item_destructible", "minecraft:diamond_tier_destructible"), true);
    private static final PlayerDestroy.Target IRON_ORE = new PlayerDestroy.Target(3, "minecraft:iron_ore",
            List.of("minecraft:is_pickaxe_item_destructible", "minecraft:stone_tier_destructible"), true);
    private static final PlayerDestroy.Target DIRT = new PlayerDestroy.Target(0.5F, "minecraft:dirt", List.of("minecraft:is_shovel_item_destructible"), false);

    private static PlayerDestroy.Miner holding(String item) {
        return new PlayerDestroy.Miner(item, null, 0, 0, 0, false, false);
    }

    private static float rate(PlayerDestroy.Target target, PlayerDestroy.Miner miner) {
        return PlayerDestroy.getDestroyRate(target, miner);
    }

    @Test
    void breaksByTheTierSpeedWithTheRightTool() {
        assertEquals(8 / 1.5F / 30, rate(STONE, holding("minecraft:diamond_pickaxe")), 1.0E-7F);
        assertEquals(2 / 1.5F / 30, rate(STONE, holding("minecraft:wooden_pickaxe")), 1.0E-7F);
        assertEquals(12 / 1.5F / 30, rate(STONE, holding("minecraft:golden_pickaxe")), 1.0E-7F);
    }

    // A break of a block that needs a tool divides by 100 instead of 30 without one that can harvest it: obsidian by hand is 35 x 100 ticks.
    @Test
    void breaksAtAThirdWithoutAToolThatHarvests() {
        assertEquals(1 / 35F / 100, rate(OBSIDIAN, holding(null)), 1.0E-9F);
        assertEquals(8 / 35F / 30, rate(OBSIDIAN, holding("minecraft:diamond_pickaxe")), 1.0E-7F);
        assertEquals(6 / 35F / 100, rate(OBSIDIAN, holding("minecraft:iron_pickaxe")), 1.0E-8F);
        assertEquals(2 / 3F / 100, rate(IRON_ORE, holding("minecraft:wooden_pickaxe")), 1.0E-7F);
        assertEquals(4 / 3F / 30, rate(IRON_ORE, holding("minecraft:stone_pickaxe")), 1.0E-7F);
        assertEquals(1 / 1.5F / 100, rate(STONE, holding("minecraft:diamond_shovel")), 1.0E-7F);
    }

    @Test
    void breaksABlockOfNoHardnessInOneTick() {
        assertEquals(1, rate(new PlayerDestroy.Target(0, "minecraft:short_grass", List.of(), false), holding(null)));
        assertEquals(0, rate(new PlayerDestroy.Target(-1, "minecraft:bedrock", List.of(), false), holding("minecraft:netherite_pickaxe")));
    }

    // Item::destroySpeedBonus: level squared plus 1
    @Test
    void addsTheEfficiencyBonusToATool() {
        PlayerDestroy.Miner efficiency3 = new PlayerDestroy.Miner("minecraft:diamond_pickaxe", null, 3, 0, 0, false, false);
        assertEquals((8 + 10) / 1.5F / 30, rate(STONE, efficiency3), 1.0E-6F);
        PlayerDestroy.Miner swordEfficiency = new PlayerDestroy.Miner("minecraft:diamond_sword", null, 5, 0, 0, false, false);
        assertEquals(15 / 4F / 30, rate(new PlayerDestroy.Target(4, "minecraft:web", List.of(), true), swordEfficiency), 1.0E-6F);
    }

    // Haste and Conduit Power: x (1 + 0.2 level) on the speed and x 1.2^level on the rate. Mining Fatigue: x 0.3^level on the speed and x 0.7^level on the rate.
    @Test
    void appliesTheEffectsTwice() {
        PlayerDestroy.Miner haste2 = new PlayerDestroy.Miner("minecraft:wooden_pickaxe", null, 0, 2, 0, false, false);
        assertEquals(2 * 1.4F / 1.5F / 30 * 1.44F, rate(STONE, haste2), 1.0E-6F);
        PlayerDestroy.Miner fatigue1 = new PlayerDestroy.Miner(null, null, 0, 0, 1, false, false);
        assertEquals(0.3F / 0.5F / 30 * 0.7F, rate(DIRT, fatigue1), 1.0E-7F);
    }

    // The client applies Mining Fatigue whenever the player has it, so a level below 1 speeds the break up.
    @Test
    void appliesMiningFatigueOfANegativeLevel() {
        PlayerDestroy.Miner fatigue = new PlayerDestroy.Miner(null, null, 0, 0, -1, false, false);
        assertEquals(1 / 0.3F / 0.5F / 30 / 0.7F, rate(DIRT, fatigue), 1.0E-6F);
    }

    @Test
    void dividesBy5OffTheGroundAndUnderWater() {
        assertEquals(1 / 0.5F / 30 / 5, rate(DIRT, new PlayerDestroy.Miner(null, null, 0, 0, 0, true, false)), 1.0E-7F);
        assertEquals(1 / 0.5F / 30 / 25, rate(DIRT, new PlayerDestroy.Miner(null, null, 0, 0, 0, true, true)), 1.0E-7F);
    }

    @Test
    void givesShearsAndSwordsTheirOwnBlocks() {
        assertEquals(5 / 0.8F / 30, rate(new PlayerDestroy.Target(0.8F, "minecraft:white_wool", List.of(), false), holding("minecraft:shears")), 1.0E-6F);
        assertEquals(15 / 0.2F / 30, rate(new PlayerDestroy.Target(0.2F, "minecraft:oak_leaves", List.of(), false), holding("minecraft:shears")), 1.0E-5F);
        assertEquals(1.5F / 1 / 30, rate(new PlayerDestroy.Target(1, "minecraft:melon_block", List.of(), false), holding("minecraft:iron_sword")), 1.0E-7F);
        assertEquals(1 / 1.5F / 100, rate(STONE, holding("minecraft:mace")), 1.0E-7F);
    }

    // A custom digger item breaks a named block at its speed, and harvests it.
    @Test
    void usesTheSpeedOfACustomDigger() {
        ItemComponents.Digger digger = new ItemComponents.Digger(true, List.of(new ItemComponents.DestroySpeed("minecraft:obsidian", 20), new ItemComponents.DestroySpeed("stone", 6)));
        ItemComponents components = new ItemComponents(null, null, digger);
        assertEquals(20 / 35F / 30, rate(OBSIDIAN, new PlayerDestroy.Miner("custom:drill", components, 0, 0, 0, false, false)), 1.0E-7F);
        assertEquals((6 + 2) / 1.5F / 30, rate(STONE, new PlayerDestroy.Miner("custom:drill", components, 1, 0, 0, false, false)), 1.0E-6F);
        assertEquals(1 / 0.5F / 30, rate(DIRT, new PlayerDestroy.Miner("custom:drill", components, 0, 0, 0, false, false)), 1.0E-7F);
    }

    // A block whose name and tags Boar does not know gets the fastest the held item can break.
    @Test
    void takesTheFastestForAnUnknownBlock() {
        PlayerDestroy.Target unknown = new PlayerDestroy.Target(1.5F, null, null, null);
        assertEquals(8 / 1.5F / 30, rate(unknown, holding("minecraft:diamond_pickaxe")), 1.0E-7F);
        assertEquals(30 / 1.5F / 30, rate(unknown, holding("minecraft:diamond_sword")), 1.0E-6F);
    }
}

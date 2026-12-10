package ac.oomph.boarium.boar.blocks;

import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.BlockPropertyData;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomComponentsTest {
    // A minecraft:friction or minecraft:destructible_by_mining as Geyser 2.12 (CustomBlockRegistryPopulator.convertComponents) and dragonfly write it
    private static NbtMap value(float value) {
        return NbtMap.builder().putFloat("value", value).build();
    }

    private static NbtMap components(Object... pairs) {
        NbtMapBuilder components = NbtMap.builder();
        for (int i = 0; i < pairs.length; i += 2) {
            components.put((String) pairs[i], pairs[i + 1]);
        }
        return components.build();
    }

    private static NbtMap permutation(String condition, NbtMap components) {
        return NbtMap.builder().putString("condition", condition).putCompound("components", components).build();
    }

    // A block with an open (bool) and age (int 0 to 2) property, these base components and these permutations. Its state is open + 2 * age.
    private static CustomComponents block(NbtMap components, NbtMap... permutations) {
        return customBlock(components, permutations).components();
    }

    private static CustomBlock customBlock(NbtMap components, NbtMap... permutations) {
        NbtMap open = NbtMap.builder().putString("name", "open").putList("enum", NbtType.BYTE, (byte) 0, (byte) 1).build();
        NbtMap age = NbtMap.builder().putString("name", "age").putList("enum", NbtType.INT, 0, 1, 2).build();
        NbtMap properties = NbtMap.builder()
                .putList("properties", NbtType.COMPOUND, open, age)
                .putCompound("components", components)
                .putList("permutations", NbtType.COMPOUND, permutations)
                .build();
        return CustomBlock.of(new BlockPropertyData("cubecraft:test", properties));
    }

    @Test
    void aBlockWithoutTheComponentsIsLikeABlockBoarDoesNotKnow() {
        CustomComponents components = block(NbtMap.EMPTY);
        for (int s = 0; s < 6; s++) {
            assertEquals(0.6F, components.friction(s));
            assertFalse(components.replaceable(s));
        }
        for (int s = 0; s < 6; s++) {
            assertEquals(0, components.destroyTime(s));
            assertEquals(List.of(), components.itemDestroyTimes(s));
            assertEquals(List.of(), components.tags(s));
        }
        assertFalse(components.interactOverride());
        assertFalse(components.placingOverride());
        assertNull(components.guess());
    }

    // The client's friction is 1 minus the value sent.
    @Test
    void readsFrictionAsOneMinusTheValue() {
        assertEquals(1 - 0.02F, block(components("minecraft:friction", value(0.02F))).friction(0));
        // dragonfly sends Java's 0.6, which the client turns into 0.4.
        assertEquals(1 - 0.6F, block(components("minecraft:friction", value(0.6F))).friction(3));
        // The client reads the value only from a float tag, and takes 0 otherwise.
        assertEquals(1, block(components("minecraft:friction", NbtMap.EMPTY)).friction(0));
        assertEquals(1, block(components("minecraft:friction", NbtMap.builder().putDouble("value", 0.02).build())).friction(0));
        // A component that is not a compound is no component.
        assertEquals(0.6F, block(components("minecraft:friction", 0.02F)).friction(0));
        assertNull(block(components("minecraft:friction", NbtMap.EMPTY)).guess());
    }

    // An empty compound is enough, since the client reads nothing from it.
    @Test
    void readsReplaceableFromTheComponentBeingThere() {
        CustomComponents grass = block(components("minecraft:replaceable", NbtMap.EMPTY));
        for (int s = 0; s < 6; s++) {
            assertTrue(grass.replaceable(s));
        }
        assertFalse(block(components("minecraft:replaceable", (byte) 1)).replaceable(0));
    }

    // The client keeps the seconds as they are sent.
    @Test
    void readsTheDestroyTimeOfEachState() {
        assertEquals(-1, block(components("minecraft:destructible_by_mining", value(-1))).destroyTime(5));
        assertEquals(2.5F, block(components("minecraft:destructible_by_mining", value(2.5F))).destroyTime(0));
        assertEquals(3, block(components("minecraft:destructible_by_mining", value(3))).destroyTime(3));
        // false is not a float, so the client reads 0 seconds.
        assertEquals(0, block(components("minecraft:destructible_by_mining", NbtMap.builder().putBoolean("value", false).build())).destroyTime(0));
        assertEquals(0, block(components("minecraft:destructible_by_mining", NbtMap.builder().putDouble("value", 2.5).build())).destroyTime(0));
        assertEquals(0, block(components("minecraft:destructible_by_mining", NbtMap.builder().putInt("value", 3).build())).destroyTime(0));
        // A permutation sets the seconds of the states it applies to only.
        CustomComponents some = block(components("minecraft:destructible_by_mining", value(2.5F)), permutation("q.block_state('open')", components("minecraft:destructible_by_mining", value(-1))));
        for (int s = 0; s < 6; s++) {
            assertEquals(s % 2 == 1 ? -1 : 2.5F, some.destroyTime(s), "state " + s);
        }
        assertNull(some.guess());
        CustomComponents all = block(components("minecraft:destructible_by_mining", value(-1)), permutation("q.block_state('age') == 2", components("minecraft:destructible_by_mining", value(1))));
        assertEquals(-1, all.destroyTime(3));
        assertEquals(1, all.destroyTime(4));
        assertEquals(1, all.destroyTime(5));
        // Of two permutations that apply to a state, the last one's seconds win.
        CustomComponents both = block(components("minecraft:destructible_by_mining", value(2.5F)),
                permutation("q.block_state('open')", components("minecraft:destructible_by_mining", value(4))),
                permutation("q.block_state('age') == 2", components("minecraft:destructible_by_mining", value(1))));
        assertEquals(List.of(2.5F, 4F, 2.5F, 4F, 1F, 1F), IntStream.range(0, 6).mapToObj(both::destroyTime).toList());
    }

    // Each item_specific_speeds entry gives the seconds with the items its descriptor names, and a permutation's destructible_by_mining replaces them with its own.
    @Test
    void readsTheDestroyTimeOfEachItem() {
        NbtMap pickaxe = NbtMap.builder().putCompound("item", NbtMap.builder().putString("Name", "minecraft:iron_pickaxe").build()).putFloat("destroy_speed", 0.5F).build();
        NbtMap shears = NbtMap.builder().putCompound("item", NbtMap.builder().putString("Name", "minecraft:shears").putShort("Aux", (short) 3).build()).putFloat("destroy_speed", 0.25F).build();
        NbtMap tagged = NbtMap.builder().putCompound("item", NbtMap.builder().putString("ItemTag", "minecraft:is_pickaxe").build()).putInt("destroy_speed", 7).build();
        NbtMap molang = NbtMap.builder().putCompound("item", NbtMap.builder().putString("Tags", "q.any_tag('minecraft:is_axe')").putShort("MolangVersion", (short) 12).build()).putFloat("destroy_speed", 1).build();
        NbtMap mining = NbtMap.builder().putFloat("value", 4).putList("item_specific_speeds", NbtType.COMPOUND, pickaxe, shears, tagged, molang).build();
        CustomComponents ore = block(components("minecraft:destructible_by_mining", mining), permutation("q.block_state('open')", components("minecraft:destructible_by_mining", value(2))));
        assertEquals(List.of(
                new CustomComponents.ItemDestroyTime(new CustomComponents.ItemDescriptor("minecraft:iron_pickaxe", CustomComponents.ItemDescriptor.ANY_AUX, null, null, (short) 0), 0.5F),
                new CustomComponents.ItemDestroyTime(new CustomComponents.ItemDescriptor("minecraft:shears", (short) 3, null, null, (short) 0), 0.25F),
                // The client reads destroy_speed only from a float tag.
                new CustomComponents.ItemDestroyTime(new CustomComponents.ItemDescriptor(null, (short) 0, "minecraft:is_pickaxe", null, (short) 0), 0),
                new CustomComponents.ItemDestroyTime(new CustomComponents.ItemDescriptor(null, (short) 0, null, "q.any_tag('minecraft:is_axe')", (short) 12), 1)), ore.itemDestroyTimes(0));
        assertEquals(4, ore.destroyTime(0));
        assertEquals(2, ore.destroyTime(1));
        assertEquals(List.of(), ore.itemDestroyTimes(1));
        assertNull(ore.guess());
    }

    private static NbtMap speed(NbtMap item, float seconds) {
        return NbtMap.builder().putCompound("item", item).putFloat("destroy_speed", seconds).build();
    }

    private static NbtMap named(String name) {
        return NbtMap.builder().putString("Name", name).build();
    }

    private static CustomComponents.Mining mining(float value, NbtMap... speeds) {
        NbtMap component = NbtMap.builder().putFloat("value", value).putList("item_specific_speeds", NbtType.COMPOUND, speeds).build();
        return block(components("minecraft:destructible_by_mining", component)).mining(0);
    }

    // The client mines with the seconds of the first entry that names the held item, else the state's, and only seconds of 0 or more.
    @Test
    void minesWithTheSecondsOfTheHeldItem() {
        CustomComponents.Mining pickaxeOnly = mining(-1, speed(named("cubecraft:pickaxe"), 1));
        assertTrue(pickaxeOnly.canBeMinedWith("cubecraft:pickaxe"));
        assertFalse(pickaxeOnly.canBeMinedWith("minecraft:stone"));
        assertFalse(pickaxeOnly.canBeMinedWith("minecraft:air"));
        CustomComponents.Mining notWithPickaxe = mining(2.5F, speed(named("cubecraft:pickaxe"), -1));
        assertFalse(notWithPickaxe.canBeMinedWith("cubecraft:pickaxe"));
        assertTrue(notWithPickaxe.canBeMinedWith("minecraft:stone"));
        // The first entry that names the item wins.
        assertFalse(mining(2.5F, speed(named("cubecraft:pickaxe"), -1), speed(named("cubecraft:pickaxe"), 1)).canBeMinedWith("cubecraft:pickaxe"));
        // NaN and every value below 0 give no progress.
        assertFalse(mining(Float.NaN).canBeMinedWith("minecraft:stone"));
        assertFalse(mining(-2).canBeMinedWith("minecraft:stone"));
        assertFalse(mining(Float.NEGATIVE_INFINITY).canBeMinedWith("minecraft:stone"));
        assertTrue(mining(0).canBeMinedWith("minecraft:stone"));
        assertTrue(mining(1e30F).canBeMinedWith("minecraft:stone"));
        // A NaN item time gives no progress either.
        assertFalse(mining(2.5F, speed(named("cubecraft:pickaxe"), Float.NaN)).canBeMinedWith("cubecraft:pickaxe"));
    }

    // Boar cannot tell whether an item tag, a Molang expression, a name without a namespace or an aux value names the held item, so such an entry lets the player mine the state when its seconds would.
    @Test
    void anEntryBoarCannotMatchCountsOnlyWhenItWouldLetThePlayerMine() {
        NbtMap tag = NbtMap.builder().putString("ItemTag", "minecraft:is_pickaxe").build();
        assertTrue(mining(-1, speed(tag, 1)).canBeMinedWith("minecraft:stone"));
        assertFalse(mining(-1, speed(tag, -1)).canBeMinedWith("minecraft:stone"));
        NbtMap molang = NbtMap.builder().putString("Tags", "q.any_tag('minecraft:is_pickaxe')").putShort("MolangVersion", (short) 12).build();
        assertTrue(mining(-1, speed(molang, 1)).canBeMinedWith("minecraft:stone"));
        assertTrue(mining(-1, speed(named("pickaxe"), 1)).canBeMinedWith("minecraft:stone"));
        NbtMap withAux = NbtMap.builder().putString("Name", "cubecraft:pickaxe").putShort("Aux", (short) 3).build();
        assertTrue(mining(-1, speed(withAux, 1)).canBeMinedWith("cubecraft:pickaxe"));
        assertFalse(mining(-1, speed(withAux, 1)).canBeMinedWith("minecraft:stone"));
        // An entry before the one that names the item can still be the client's.
        assertTrue(mining(-1, speed(tag, 1), speed(named("cubecraft:pickaxe"), -1)).canBeMinedWith("cubecraft:pickaxe"));
    }

    // A block of 2 properties of 2048 values each has 65536 states, as the client makes them only for the lowest 16 bits. Each state's values are hashed with its item times, so 3000 of them cost 3000 times its states, and Boar guesses instead of stalling the login.
    @Test
    void manyItemTimesOnManyStatesSpendTheBudget() {
        List<Integer> values = new ArrayList<>();
        for (int i = 0; i < 2048; i++) {
            values.add(i);
        }
        NbtMap a = NbtMap.builder().putString("name", "a").putList("enum", NbtType.INT, values).build();
        NbtMap b = NbtMap.builder().putString("name", "b").putList("enum", NbtType.INT, values).build();
        List<NbtMap> speeds = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            speeds.add(speed(named("cubecraft:item_" + i), i));
        }
        NbtMap mining = NbtMap.builder().putFloat("value", 1).putList("item_specific_speeds", NbtType.COMPOUND, speeds).build();
        NbtMap permutation = permutation("q.block_state('a') == 1", components("minecraft:destructible_by_mining", mining));
        for (NbtMap properties : List.of(
                NbtMap.builder().putList("properties", NbtType.COMPOUND, a, b).putCompound("components", components("minecraft:destructible_by_mining", mining)).build(),
                NbtMap.builder().putList("properties", NbtType.COMPOUND, a, b).putList("permutations", NbtType.COMPOUND, permutation).build())) {
            CustomComponents components = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> CustomBlock.of(new BlockPropertyData("cubecraft:big", properties)).components());
            assertEquals("Boar has spent its time on the custom blocks of this StartGame", components.guess());
            assertEquals(0, components.destroyTime(65535));
        }
    }

    // The client throws on an item it cannot read, so Boar keeps the other entries and says that it guessed.
    @Test
    void skipsAnItemTheClientCannotRead() {
        NbtMap noName = NbtMap.builder().putCompound("item", NbtMap.builder().putString("Name", "").build()).putFloat("destroy_speed", 1).build();
        NbtMap noItem = NbtMap.builder().putFloat("destroy_speed", 1).build();
        NbtMap stringItem = NbtMap.builder().putString("item", "minecraft:shears").putFloat("destroy_speed", 1).build();
        // A MolangVersion that is not a short leaves an ItemTag, then a Name, to be read.
        NbtMap intVersion = NbtMap.builder().putCompound("item", NbtMap.builder().putString("Tags", "1").putInt("MolangVersion", 12).putString("Name", "minecraft:shears").build()).putFloat("destroy_speed", 2).build();
        NbtMap mining = NbtMap.builder().putFloat("value", 4).putList("item_specific_speeds", NbtType.COMPOUND, noName, noItem, stringItem, intVersion).build();
        CustomComponents components = block(components("minecraft:destructible_by_mining", mining));
        assertEquals(List.of(new CustomComponents.ItemDestroyTime(new CustomComponents.ItemDescriptor("minecraft:shears", CustomComponents.ItemDescriptor.ANY_AUX, null, null, (short) 0), 2)), components.itemDestroyTimes(0));
        assertEquals("a minecraft:destructible_by_mining has an item_specific_speeds item that the client cannot read", components.guess());
        // The client reads item_specific_speeds only from a list of compounds.
        NbtMap notCompounds = NbtMap.builder().putFloat("value", 4).putList("item_specific_speeds", NbtType.STRING, "minecraft:shears").build();
        assertEquals(List.of(), block(components("minecraft:destructible_by_mining", notCompounds)).itemDestroyTimes(0));
    }

    // A state has its block's tags, then those of each permutation that applies to it.
    @Test
    void readsTheTagsOfEachState() {
        NbtMap open = permutation("q.block_state('open')", NbtMap.EMPTY).toBuilder().putList("blockTags", NbtType.STRING, "cubecraft:open", "minecraft:is_pickaxe_item_destructible").build();
        NbtMap old = NbtMap.builder().putString("condition", "q.block_state('age') == 2").putList("blockTags", NbtType.STRING, "cubecraft:old").build();
        CustomComponents components = CustomBlock.of(new BlockPropertyData("cubecraft:test", withTags(open, old))).components();
        assertEquals(List.of("minecraft:stone_tier_destructible"), components.tags(0));
        assertEquals(List.of("minecraft:stone_tier_destructible", "cubecraft:open", "minecraft:is_pickaxe_item_destructible"), components.tags(1));
        assertEquals(List.of("minecraft:stone_tier_destructible", "cubecraft:old"), components.tags(4));
        assertEquals(List.of("minecraft:stone_tier_destructible", "cubecraft:open", "minecraft:is_pickaxe_item_destructible", "cubecraft:old"), components.tags(5));
        assertNull(components.guess());
        // An element that is not a string is an empty tag, and a tag is kept once.
        NbtMap mixed = NbtMap.builder().putList("blockTags", NbtType.INT, 1, 2).build();
        assertEquals(List.of(""), CustomBlock.of(new BlockPropertyData("cubecraft:test", mixed)).components().tags(0));
        // A permutation whose condition Boar cannot read adds no tags, and Boar says that it guessed.
        NbtMap unread = NbtMap.builder().putString("condition", "math.random(0, 1) > 0.5").putList("blockTags", NbtType.STRING, "cubecraft:random").build();
        CustomComponents random = CustomBlock.of(new BlockPropertyData("cubecraft:test", withTags(unread))).components();
        assertEquals(List.of("minecraft:stone_tier_destructible"), random.tags(1));
        assertEquals("Boar cannot read the permutation condition \"math.random(0, 1) > 0.5\"", random.guess());
    }

    // The test block, with the block tag minecraft:stone_tier_destructible and these permutations
    private static NbtMap withTags(NbtMap... permutations) {
        NbtMap open = NbtMap.builder().putString("name", "open").putList("enum", NbtType.BYTE, (byte) 0, (byte) 1).build();
        NbtMap age = NbtMap.builder().putString("name", "age").putList("enum", NbtType.INT, 0, 1, 2).build();
        return NbtMap.builder()
                .putList("properties", NbtType.COMPOUND, open, age)
                .putList("blockTags", NbtType.STRING, "minecraft:stone_tier_destructible")
                .putList("permutations", NbtType.COMPOUND, permutations)
                .build();
    }

    // minecraft:on_interact or a custom component with a player interaction makes the client wait for the server, and so does one in a permutation.
    @Test
    void readsThePredictionOverrides() {
        assertTrue(block(components("minecraft:on_interact", NbtMap.EMPTY)).interactOverride());
        assertFalse(block(components("minecraft:on_interact", NbtMap.EMPTY)).placingOverride());
        assertTrue(block(components("minecraft:on_player_placing", NbtMap.EMPTY)).placingOverride());
        assertFalse(block(components("minecraft:on_player_placing", NbtMap.EMPTY)).interactOverride());
        NbtMap interacts = NbtMap.builder().putBoolean("hasPlayerInteract", true).putBoolean("hasPlayerPlacing", false).build();
        assertTrue(block(components("minecraft:custom_components", interacts)).interactOverride());
        assertFalse(block(components("minecraft:custom_components", interacts)).placingOverride());
        // A version 1 component sets both.
        CustomComponents v1 = block(components("minecraft:custom_components", NbtMap.builder().putBoolean("isV1Component", true).build()));
        assertTrue(v1.interactOverride());
        assertTrue(v1.placingOverride());
        // The client reads the flags only from byte tags.
        assertFalse(block(components("minecraft:custom_components", NbtMap.builder().putInt("hasPlayerInteract", 1).build())).interactOverride());
        assertFalse(block(components("minecraft:custom_components", NbtMap.EMPTY)).interactOverride());
        // A permutation that applies to some state sets the block's override.
        assertTrue(block(NbtMap.EMPTY, permutation("q.block_state('age') == 2", components("minecraft:on_interact", NbtMap.EMPTY))).interactOverride());
        assertFalse(block(NbtMap.EMPTY, permutation("q.block_state('age') == 3", components("minecraft:on_interact", NbtMap.EMPTY))).interactOverride());
        // Blocks that differ only in their overrides do not share custom IDs.
        assertNotEquals(customBlock(NbtMap.EMPTY), customBlock(components("minecraft:on_interact", NbtMap.EMPTY)));
    }

    // A server can send more tags or item speeds than Boar has time for.
    @Test
    void longListsSpendTheBudget() {
        List<String> tags = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tags.add("cubecraft:tag_" + i);
        }
        NbtMap properties = NbtMap.builder().putList("blockTags", NbtType.STRING, tags).build();
        CustomBlock spent = CustomBlock.of(new BlockPropertyData("cubecraft:tagged", properties), new CustomCollision.Budget(), new CustomCollision.Budget(50));
        assertEquals(List.of(), spent.components().tags(0));
        assertEquals("Boar has spent its time on the custom blocks of this StartGame", spent.components().guess());
        assertEquals(tags, CustomBlock.of(new BlockPropertyData("cubecraft:tagged", properties)).components().tags(0));
        List<NbtMap> speeds = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            speeds.add(NbtMap.builder().putCompound("item", NbtMap.builder().putString("Name", "cubecraft:item_" + i).build()).putFloat("destroy_speed", i).build());
        }
        NbtMap mining = NbtMap.builder().putFloat("value", 4).putList("item_specific_speeds", NbtType.COMPOUND, speeds).build();
        CustomBlock slow = CustomBlock.of(new BlockPropertyData("cubecraft:slow", NbtMap.builder().putCompound("components", components("minecraft:destructible_by_mining", mining)).build()), new CustomCollision.Budget(), new CustomCollision.Budget(50));
        assertEquals(0, slow.components().destroyTime(0));
        assertEquals("Boar has spent its time on the custom blocks of this StartGame", slow.components().guess());
    }

    // Each permutation that applies replaces the friction the state has, in list order, and adds replaceable.
    @Test
    void theLastPermutationThatAppliesWins() {
        CustomComponents components = block(components("minecraft:friction", value(0.4F)),
                permutation("q.block_state('open')", components("minecraft:friction", value(0.02F), "minecraft:replaceable", NbtMap.EMPTY)),
                permutation("q.block_state('age') == 2", components("minecraft:friction", value(0.1F))));
        assertEquals(1 - 0.4F, components.friction(0));
        assertFalse(components.replaceable(0));
        assertEquals(1 - 0.02F, components.friction(1));
        assertTrue(components.replaceable(1));
        assertEquals(1 - 0.1F, components.friction(4));
        assertEquals(1 - 0.1F, components.friction(5));
        assertTrue(components.replaceable(5));
        assertNull(components.guess());

        // A permutation cannot take replaceable away, since the client asks whether the state or the block has it.
        CustomComponents grass = block(components("minecraft:replaceable", NbtMap.EMPTY), permutation("q.block_state('open')", components("minecraft:friction", value(0.4F))));
        assertTrue(grass.replaceable(1));
    }

    // Boar cannot tell which states a condition it cannot read applies to, so each state gets the values of a block Boar does not know for the components the permutation has.
    @Test
    void anUnreadConditionGivesTheDefaults() {
        CustomComponents components = block(components("minecraft:friction", value(0.02F), "minecraft:destructible_by_mining", value(-1)),
                permutation("q.block_state('open') && math.random(0, 1) > 0.5", components("minecraft:friction", value(0.4F), "minecraft:replaceable", NbtMap.EMPTY)));
        assertEquals(0.6F, components.friction(0));
        assertEquals(0.6F, components.friction(1));
        // The permutation has no destructible_by_mining, so the block's stays.
        assertEquals(-1, components.destroyTime(1));
        assertFalse(components.replaceable(1));
        assertEquals("Boar cannot read the permutation condition \"q.block_state('open') && math.random(0, 1) > 0.5\"", components.guess());
    }

    // The client's speed takes friction outside 0 to 1 as it is, so Boar keeps it, and says that the client may slow the player down otherwise.
    @Test
    void keepsAFrictionOutsideZeroToOne() {
        CustomComponents sticky = block(components("minecraft:friction", value(-0.5F)));
        assertEquals(1.5F, sticky.friction(0));
        assertEquals("a minecraft:friction value is outside 0 to 1, where the client slows a player without USES_LEGACY_FRICTION more than Boar does", sticky.guess());
        assertNull(block(components("minecraft:friction", value(1))).guess());
        assertEquals(0, block(components("minecraft:friction", value(1))).friction(0));
    }

    @Test
    void aValueThatIsNotANumberGivesTheDefaults() {
        CustomComponents components = block(components("minecraft:friction", value(Float.NaN), "minecraft:destructible_by_mining", value(Float.NEGATIVE_INFINITY)));
        assertEquals(0.6F, components.friction(0));
        // The client keeps a destroy time as it is, which no value below 0 lets a player mine.
        assertEquals(Float.NEGATIVE_INFINITY, components.destroyTime(0));
        assertEquals("a minecraft:friction value is not a finite number", components.guess());
    }

    @Test
    void theComponentsHaveABudgetOfTheirOwn() {
        NbtMap properties = NbtMap.builder().putCompound("components", components("minecraft:friction", value(0.02F))).build();
        CustomBlock spent = CustomBlock.of(new BlockPropertyData("cubecraft:ice", properties), new CustomCollision.Budget(), new CustomCollision.Budget(0));
        assertEquals(0.6F, spent.components().friction(0));
        assertEquals("Boar has spent its time on the custom blocks of this StartGame", spent.components().guess());
        // Boar takes the overrides of a block it cannot read as set.
        assertTrue(spent.components().interactOverride());
        assertTrue(spent.components().placingOverride());
        assertNull(spent.collision().guess());
        assertEquals(1 - 0.02F, CustomBlock.of(new BlockPropertyData("cubecraft:ice", properties), new CustomCollision.Budget(1), new CustomCollision.Budget(1)).components().friction(0));
    }

    // A block whose permutations set both its collision and its friction does not spend the collision's budget twice, so a later block keeps its boxes.
    @Test
    void theComponentsDoNotSpendTheCollisionsBudget() {
        List<Integer> values = new ArrayList<>();
        for (int i = 0; i < 1 << 16; i++) {
            values.add(i);
        }
        NbtMap n = NbtMap.builder().putString("name", "n").putList("enum", NbtType.INT, values).build();
        NbtMap both = components("minecraft:collision_box", NbtMap.builder().putBoolean("enabled", false).build(), "minecraft:friction", value(0.02F));
        NbtMap[] permutations = new NbtMap[60];
        for (int i = 0; i < permutations.length; i++) {
            permutations[i] = permutation("q.block_state('n') == " + i, both);
        }
        BlockPropertyData big = new BlockPropertyData("cubecraft:big", NbtMap.builder().putList("properties", NbtType.COMPOUND, n).putList("permutations", NbtType.COMPOUND, permutations).build());
        NbtMap box = NbtMap.builder().putFloat("minX", 0).putFloat("minY", 0).putFloat("minZ", 0).putFloat("maxX", 16).putFloat("maxY", 8).putFloat("maxZ", 16).build();
        NbtMap halfSlab = components("minecraft:collision_box", NbtMap.builder().putBoolean("enabled", true).putList("boxes", NbtType.COMPOUND, box).build());
        BlockPropertyData slab = new BlockPropertyData("cubecraft:slab", NbtMap.builder().putCompound("components", halfSlab).build());

        CustomCollision.Budget collision = new CustomCollision.Budget();
        CustomCollision.Budget components = new CustomCollision.Budget();
        CustomBlock first = CustomBlock.of(big, collision, components);
        assertNull(first.collision().guess());
        assertEquals(1 - 0.02F, first.components().friction(1));
        CustomBlock second = CustomBlock.of(slab, collision, components);
        assertNull(second.collision().guess());
        assertEquals(0.5F, second.collision().boxes(0).getFirst().maxY);
    }

    // Blocks share custom IDs only when they have the same components.
    @Test
    void componentsArePartOfTheBlock() {
        assertEquals(customBlock(components("minecraft:friction", value(0.02F))), customBlock(components("minecraft:friction", value(0.02F))));
        assertNotEquals(customBlock(components("minecraft:friction", value(0.02F))), customBlock(components("minecraft:friction", value(0.1F))));
        assertNotEquals(customBlock(NbtMap.EMPTY), customBlock(components("minecraft:replaceable", NbtMap.EMPTY)));
        assertEquals(customBlock(components("minecraft:destructible_by_mining", value(3))), customBlock(components("minecraft:destructible_by_mining", value(3))));
        assertNotEquals(customBlock(components("minecraft:destructible_by_mining", value(3))), customBlock(components("minecraft:destructible_by_mining", value(5))));
        assertNotEquals(customBlock(components("minecraft:destructible_by_mining", value(3))), customBlock(components("minecraft:destructible_by_mining", value(-1))));
        // The same values from another form are the same block.
        assertEquals(customBlock(components("minecraft:replaceable", NbtMap.EMPTY)), customBlock(components("minecraft:replaceable", NbtMap.builder().putBoolean("value", true).build())));
    }
}

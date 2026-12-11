package ac.boar.anticheat.validator.blockbreak;

import ac.boar.anticheat.data.block.BoarBlockStateDelegate;
import ac.boar.anticheat.data.block.VanillaBoarBlockState;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BlockBreakTest {
    private static final ItemData DIAMOND_PICKAXE = ItemData.builder().definition(new SimpleItemDefinition("minecraft:diamond_pickaxe", 318, false)).count(1).build();

    // Geyser and CubeCraft states give the Java hardness, 50 for obsidian where the client reads 35, so Boar takes a full step for a block whose Bedrock mining it does not have.
    @Test
    void takesAFullStepForABlockWithoutBedrockMining() {
        VanillaBoarBlockState obsidian = new VanillaBoarBlockState((BoarBlockStateDelegate) Proxy.newProxyInstance(BlockBreakTest.class.getClassLoader(),
                new Class<?>[]{BoarBlockStateDelegate.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "destroyTime" -> 50F;
                    case "hasBedrockMining", "isVanilla" -> false;
                    default -> null;
                }));
        BlockBreak.Tool pickaxe = new BlockBreak.Tool(DIAMOND_PICKAXE, false, "minecraft:diamond_pickaxe", null, 0);
        BlockBreak.Miner miner = new BlockBreak.Miner(new Vec3(0.5F, 1.62F, -0.5F), List.of(pickaxe), 0, 0, false, false);
        assertEquals(1, BlockBreak.rate(null, obsidian, Vector3i.from(0, 0, 0), miner));
    }

    // The client reads Efficiency by its Bedrock ID (EnchantUtils::getEnchantLevel 0x1096c6304), which a platform's own enchantment names may lack.
    @Test
    void readsEfficiencyByItsBedrockId() {
        assertEquals(5, BlockBreak.enchantLevel(enchanted(15, 5), 15));
        assertEquals(0, BlockBreak.enchantLevel(enchanted(16, 5), 15));
    }

    // Of two Efficiency entries, the higher one, which breaks the fastest
    @Test
    void readsTheHighestOfTwoEfficiencyEntries() {
        assertEquals(5, BlockBreak.enchantLevel(enchanted(15, 5, 15, 2), 15));
    }

    private static ItemData enchanted(int... idsAndLevels) {
        NbtMap[] enchantments = new NbtMap[idsAndLevels.length / 2];
        for (int i = 0; i < enchantments.length; i++) {
            enchantments[i] = NbtMap.builder().putShort("id", (short) idsAndLevels[2 * i]).putShort("lvl", (short) idsAndLevels[2 * i + 1]).build();
        }
        return DIAMOND_PICKAXE.toBuilder().tag(NbtMap.builder().putList("ench", NbtType.COMPOUND, enchantments).build()).build();
    }
}

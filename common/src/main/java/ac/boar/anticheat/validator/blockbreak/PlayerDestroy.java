package ac.boar.anticheat.validator.blockbreak;

import ac.boar.anticheat.content.ItemComponents;
import ac.boar.anticheat.data.vanilla.ItemTier;
import org.cloudburstmc.nbt.NbtMap;

import java.util.List;
import java.util.Map;
import java.util.Set;

// The progress of one tick of a break, as GameMode::getDestroyRate gives it from PlayerDestroy::getDestroyProgress and getDestroySpeed.
// Where Boar does not know a value the client reads, it takes the one that breaks the block the fastest.
public final class PlayerDestroy {
    private static final Map<String, ItemTier> TIERS = Map.of("wooden", ItemTier.WOOD, "stone", ItemTier.STONE, "copper", ItemTier.COPPER, "iron", ItemTier.IRON,
            "golden", ItemTier.GOLD, "diamond", ItemTier.DIAMOND, "netherite", ItemTier.NETHERITE);
    private static final List<String> DIGGERS = List.of("pickaxe", "axe", "shovel", "hoe");
    // The tags of the blocks that need a tier above level 0, 1, 2 and 3
    private static final List<String> TIER_TAGS = List.of("minecraft:stone_tier_destructible", "minecraft:iron_tier_destructible", "minecraft:diamond_tier_destructible",
            "minecraft:netherite_tier_destructible");
    private static final String SWORD_TAG = "minecraft:is_sword_item_destructible";
    private static final String SHEARS_TAG = "minecraft:is_shears_item_destructible";
    private static final String MACE_TAG = "minecraft:is_mace_item_destructible";
    // The blocks besides the leaves that a sword mines at 1.5
    private static final Set<String> SWORD_PLANTS = Set.of("minecraft:pumpkin", "minecraft:lit_pumpkin", "minecraft:carved_pumpkin", "minecraft:big_dripleaf", "minecraft:chorus_flower",
            "minecraft:chorus_plant", "minecraft:cocoa", "minecraft:glow_lichen", "minecraft:melon_block", "minecraft:moss_carpet", "minecraft:vine");
    private static final String COBWEB = "minecraft:web";

    private PlayerDestroy() {
    }

    /**
     * What the client reads of a block for a break. A null value is one Boar does not know.
     *
     * @param destroyTime the seconds of the block, or of its time for the held item
     * @param requiresCorrectTool whether the break divides by 100 instead of 30 without a tool that can harvest the block
     */
    public record Target(float destroyTime, String name, List<String> tags, Boolean requiresCorrectTool) {
    }

    /**
     * What the client reads of the player for a break.
     *
     * @param item the name of the held item, null for an empty hand
     * @param components the components of the held item when the server added it
     * @param efficiency the Efficiency level of the held item
     * @param speedEffect the larger of the Haste and Conduit Power levels, each the amplifier plus 1
     * @param fatigue the Mining Fatigue level, the amplifier plus 1
     * @param slowedOffGround riding, or neither on the ground nor flying
     * @param underWater whether the head is in water, which Aqua Affinity on any armor piece cancels
     */
    public record Miner(String item, ItemComponents components, int efficiency, int speedEffect, int fatigue, boolean slowedOffGround, boolean underWater) {
    }

    // GameMode::getDestroyRate (0x10935392c): the progress with both effects applied again
    public static float getDestroyRate(final Target target, final Miner miner) {
        float progress = getDestroyProgress(target, miner);
        if (miner.speedEffect > 0) {
            progress = (float) (progress * Math.pow(1.2F, miner.speedEffect));
        }
        // The client applies Mining Fatigue whenever the player has it, also at a level below 1.
        if (miner.fatigue != 0) {
            progress = (float) (progress * Math.pow(0.7F, miner.fatigue));
        }
        return progress;
    }

    // PlayerDestroy::getDestroyProgress (0x1094bc23c)
    static float getDestroyProgress(final Target target, final Miner miner) {
        final float time = target.destroyTime;
        if (!(time >= 0)) {
            return 0;
        }
        if (time == 0) {
            return 1;
        }
        final boolean harvests = !Boolean.TRUE.equals(target.requiresCorrectTool) || canDestroySpecial(target, miner);
        return getDestroySpeed(target, miner) / time / (harvests ? 30 : 100);
    }

    // PlayerDestroy::getDestroySpeed (0x1094bc544)
    static float getDestroySpeed(final Target target, final Miner miner) {
        float speed = itemDestroySpeed(target, miner);
        if (miner.speedEffect > 0) {
            speed *= miner.speedEffect * 0.2F + 1;
        }
        if (miner.fatigue != 0) {
            speed = (float) (speed * Math.pow(0.3F, miner.fatigue));
        }
        if (miner.slowedOffGround) {
            speed /= 5;
        }
        if (miner.underWater) {
            speed /= 5;
        }
        return speed;
    }

    // ItemStack::getDestroySpeed, by the kind of the held item
    private static float itemDestroySpeed(final Target target, final Miner miner) {
        if (miner.item == null) {
            return 1;
        }
        if (miner.components != null && miner.components.digger() != null) {
            return diggerSpeed(target, miner.components.digger(), bonus(miner.efficiency));
        }
        final String type = toolType(miner.item);
        if (type == null) {
            return 1;
        }
        return switch (type) {
            case "sword" -> swordSpeed(target);
            case "mace" -> 1;
            // ShearsItem::getDestroySpeed (0x109939590): its 3 block groups of 15, 5 and 2
            case "shears" -> {
                if (target.name == null) {
                    yield 15 + bonus(miner.efficiency);
                }
                if (isLeaves(target.name) || target.name.equals(COBWEB)) {
                    yield 15 + bonus(miner.efficiency);
                }
                if (target.name.endsWith("_wool")) {
                    yield 5 + bonus(miner.efficiency);
                }
                if (target.name.equals("minecraft:vine") || target.name.equals("minecraft:glow_lichen")) {
                    yield 2 + bonus(miner.efficiency);
                }
                yield 1;
            }
            // DiggerItem::getDestroySpeed (0x10986ed4c): the tier's speed on a block with the tool's tag
            default -> hasTag(target, "minecraft:is_" + type + "_item_destructible") ? tier(miner.item).speed() + bonus(miner.efficiency) : 1;
        };
    }

    // WeaponItem::getDestroySpeed (0x1099d3af0), which adds no Efficiency
    private static float swordSpeed(final Target target) {
        if (target.name == null) {
            return 30;
        }
        if (target.name.equals(COBWEB)) {
            return 15;
        }
        if (target.name.equals("minecraft:bamboo") || target.name.equals("minecraft:bamboo_sapling")) {
            return 30;
        }
        return isLeaves(target.name) || SWORD_PLANTS.contains(target.name) ? 1.5F : 1;
    }

    // ComponentItem::getDestroySpeed (0x109a3e034): the speed of the first destroy_speeds entry that names the block, else 1
    private static float diggerSpeed(final Target target, final ItemComponents.Digger digger, final float bonus) {
        float fastest = 1;
        for (final ItemComponents.DestroySpeed entry : digger.destroySpeeds()) {
            final Boolean matches = matches(entry.block(), target);
            if (matches == Boolean.FALSE) {
                continue;
            }
            fastest = Math.max(fastest, entry.speed() + (digger.useEfficiency() ? bonus : 0));
            if (matches == Boolean.TRUE) {
                break;
            }
        }
        return fastest;
    }

    // Whether a destroy_speeds block names the target, or null when Boar cannot tell: for a compound with states or tags, or a target whose name Boar does not know
    private static Boolean matches(final Object block, final Target target) {
        final String name = block instanceof NbtMap map ? map.get("name") instanceof String value ? value : null : (String) block;
        if (name == null || target.name == null) {
            return null;
        }
        final String full = name.indexOf(':') < 0 ? "minecraft:" + name : name;
        if (!full.equals(target.name)) {
            return false;
        }
        if (block instanceof NbtMap map && (map.get("states") instanceof NbtMap states && !states.isEmpty() || map.get("tags") instanceof String)) {
            return null;
        }
        return true;
    }

    // Item::canDestroySpecial, for a block that needs a tool
    private static boolean canDestroySpecial(final Target target, final Miner miner) {
        if (miner.item == null) {
            return false;
        }
        if (miner.components != null && miner.components.digger() != null) {
            // ComponentItem::canDestroySpecial (0x109a3e160): any destroy_speeds entry that names the block
            return miner.components.digger().destroySpeeds().stream().anyMatch(entry -> matches(entry.block(), target) != Boolean.FALSE);
        }
        final String type = toolType(miner.item);
        if (type == null) {
            return false;
        }
        return switch (type) {
            case "sword" -> target.name == null || target.name.equals(COBWEB) || hasTag(target, SWORD_TAG);
            case "shears" -> target.name == null || target.name.equals(COBWEB) || hasTag(target, SHEARS_TAG);
            case "mace" -> hasTag(target, MACE_TAG);
            default -> {
                if (!hasTag(target, "minecraft:is_" + type + "_item_destructible")) {
                    yield false;
                }
                if (target.tags == null) {
                    yield true;
                }
                // DiggerItem::canDestroySpecial (0x10986ec90) reads the first tier tag the block has.
                for (int required = 0; required < TIER_TAGS.size(); required++) {
                    if (target.tags.contains(TIER_TAGS.get(required))) {
                        yield required < tier(miner.item).level();
                    }
                }
                yield true;
            }
        };
    }

    // Item::destroySpeedBonus (0x109895244)
    static float bonus(final int efficiency) {
        return efficiency < 1 ? 0 : efficiency * efficiency + 1;
    }

    // A block without tags in Boar has every tag.
    private static boolean hasTag(final Target target, final String tag) {
        return target.tags == null || target.tags.contains(tag);
    }

    private static boolean isLeaves(final String name) {
        return name.endsWith("_leaves") || name.equals("minecraft:azalea_leaves_flowered");
    }

    // "pickaxe", "axe", "shovel", "hoe", "sword", "shears" or "mace" for a vanilla tool, else null
    static String toolType(final String item) {
        if (item.equals("minecraft:shears") || item.equals("minecraft:mace")) {
            return item.substring("minecraft:".length());
        }
        if (!item.startsWith("minecraft:")) {
            return null;
        }
        final int split = item.lastIndexOf('_');
        if (split < 0 || !TIERS.containsKey(item.substring("minecraft:".length(), split))) {
            return null;
        }
        final String type = item.substring(split + 1);
        return DIGGERS.contains(type) || type.equals("sword") ? type : null;
    }

    private static ItemTier tier(final String item) {
        return TIERS.get(item.substring("minecraft:".length(), item.lastIndexOf('_')));
    }
}

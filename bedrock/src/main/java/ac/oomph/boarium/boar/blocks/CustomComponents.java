package ac.oomph.boarium.boar.blocks;

import ac.boar.anticheat.collision.BlockRandomOffset;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The friction, replaceability, mining values, tags and random offset of each state of a custom block, and the client's prediction overrides of the block, as the 1.26.30 client reads the minecraft:friction, minecraft:replaceable, minecraft:destructible_by_mining,
 * minecraft:random_offset, minecraft:on_interact, minecraft:on_player_placing and minecraft:custom_components components and the blockTags in StartGame's block properties.
 * A state whose value Boar cannot tell gets the value of a block Boar does not know, and {@link #guess()} says why Boar may not predict some states. A random offset Boar cannot read says why in {@link RandomOffset#unread()}.
 */
final class CustomComponents {
    // A custom block without minecraft:friction keeps its BlockType's friction (BlockComponentDirectData::_finalizeInit), which BlockType::BlockType sets to 0.6.
    static final float DEFAULT_FRICTION = 0.6F;
    private static final String FRICTION = "minecraft:friction";
    private static final String REPLACEABLE = "minecraft:replaceable";
    private static final String MINING = "minecraft:destructible_by_mining";
    private static final String RANDOM_OFFSET = "minecraft:random_offset";
    private static final String ON_INTERACT = "minecraft:on_interact";
    private static final String ON_PLAYER_PLACING = "minecraft:on_player_placing";
    private static final String CUSTOM_COMPONENTS = "minecraft:custom_components";
    private static final String TAGS = "blockTags";
    // 1024 blocks, in 1/16 of a block
    private static final float MAX_OFFSET = 16 * 1024;
    // A block without destructible_by_mining can be mined at once, since registerBlockFromDefinition gives every block type one of 0 seconds.
    static final Mining DEFAULT_MINING = new Mining(0, List.of());
    private static final Values DEFAULT = new Values(DEFAULT_FRICTION, false, DEFAULT_MINING, List.of(), null);

    private final List<Values> values;
    // Each state's index in values, or null when every state has the first
    private final char[] stateValues;
    private final boolean interactOverride;
    private final boolean placingOverride;
    private final String guess;

    private CustomComponents(List<Values> values, char[] stateValues, boolean interactOverride, boolean placingOverride, String guess) {
        this.values = values;
        this.stateValues = stateValues;
        this.interactOverride = interactOverride;
        this.placingOverride = placingOverride;
        this.guess = guess;
    }

    /**
     * The components of each state of a custom block. Each permutation whose condition holds replaces the friction, destructible_by_mining and random_offset it has, in list order, as for minecraft:collision_box, and adds its blockTags.
     * BlockType::addCollisionShapes (0x109e5a450) also takes the random offset from the state's components first, then from the block's.
     *
     * @param keys the block's keys, as {@link CustomBlock} has them
     * @param values each key's values
     * @param radices how many permutations each key spans in the block's states, as {@link CustomBlock#radices(List)} gives them
     */
    static CustomComponents of(List<String> keys, List<NbtList<?>> values, int[] radices, int stateCount, NbtMap properties, CustomCollision.Budget budget) {
        boolean offsets = hasOffset(properties);
        if (!budget.take(stateCount)) {
            return guessed(CustomCollision.SPENT, offsets);
        }
        Reader reader = new Reader(budget);
        NbtMap components = properties.get("components") instanceof NbtMap map ? map : NbtMap.EMPTY;
        float baseFriction = reader.friction(components.get(FRICTION), DEFAULT_FRICTION);
        boolean baseReplaceable = components.get(REPLACEABLE) instanceof NbtMap;
        Mining baseMining = reader.mining(components.get(MINING));
        RandomOffset baseOffset = reader.offset(components.get(RANDOM_OFFSET));
        List<String> baseTags = reader.tags(properties.get(TAGS));
        // Each state's values are hashed with its item times and tags, so both cost as much again for each state.
        if (!budget.take((long) stateCount * (baseMining.itemDestroyTimes().size() + baseTags.size()))) {
            return guessed(CustomCollision.SPENT, offsets);
        }
        // BlockDefinitionGroup::initializeBlockFromDefinition (0x10a4dd144) sets the block's overrides from its own components, and initBlockFromDefinition (0x10a4ddcb8) from those of each state a permutation applies to.
        boolean interactOverride = interactOverride(components);
        boolean placingOverride = placingOverride(components);
        int molangVersion = properties.get("molangVersion") instanceof Integer version && version >= 0 && version <= 13 ? version : 0;
        List<Permutation> permutations = new ArrayList<>();
        if (properties.get("permutations") instanceof NbtList<?> list && list.getType() == NbtType.COMPOUND) {
            for (Object element : list) {
                if (!budget.take(1)) {
                    return guessed(CustomCollision.SPENT, offsets);
                }
                NbtMap permutation = ((NbtMap) element).get("components") instanceof NbtMap map ? map : NbtMap.EMPTY;
                Object friction = permutation.get(FRICTION);
                boolean replaceable = permutation.get(REPLACEABLE) instanceof NbtMap;
                Object mining = permutation.get(MINING);
                Object offset = permutation.get(RANDOM_OFFSET);
                List<String> tags = reader.tags(((NbtMap) element).get(TAGS));
                boolean interacts = interactOverride(permutation);
                boolean places = placingOverride(permutation);
                if (!(friction instanceof NbtMap) && !replaceable && !(mining instanceof NbtMap) && !(offset instanceof NbtMap) && tags.isEmpty() && !interacts && !places) {
                    continue;
                }
                if (permutations.size() == CustomCollision.MAX_PERMUTATIONS) {
                    return guessed("more than " + CustomCollision.MAX_PERMUTATIONS + " of its permutations set its friction, replaceable, destructible_by_mining, random_offset, tags or interaction", offsets);
                }
                String text = ((NbtMap) element).get("condition") instanceof String string ? string : "";
                if (!budget.take(text.length())) {
                    return guessed(CustomCollision.SPENT, offsets);
                }
                BlockCondition condition = BlockCondition.parse(text, keys, molangVersion);
                Mining ownMining = mining instanceof NbtMap ? reader.mining(mining) : null;
                int itemTimes = ownMining == null ? 0 : ownMining.itemDestroyTimes().size();
                if (!budget.take((long) stateCount * (condition == null ? 1 : condition.size + tags.size() + itemTimes))) {
                    return guessed(CustomCollision.SPENT, offsets);
                }
                String unread = "Boar cannot read the permutation condition \"" + (text.length() > 64 ? text.substring(0, 64) + "..." : text) + "\"";
                Float ownFriction = friction instanceof NbtMap ? reader.friction(friction, DEFAULT_FRICTION) : null;
                boolean ownValues = ownFriction != null || replaceable || ownMining != null || !tags.isEmpty() || interacts || places;
                permutations.add(new Permutation(condition, ownFriction, replaceable, ownMining, reader.offset(offset), tags, interacts, places, ownValues, unread));
            }
        }
        if (reader.spent) {
            return guessed(CustomCollision.SPENT, offsets);
        }

        List<Values> distinct = new ArrayList<>();
        Map<Values, Integer> indices = new HashMap<>();
        char[] stateValues = new char[stateCount];
        String guess = reader.guess;
        Object[] state = new Object[keys.size()];
        for (int s = 0; s < stateCount; s++) {
            int rest = s;
            for (int p = 0; p < state.length; p++) {
                state[p] = CustomBlock.value(values.get(p), rest % radices[p]);
                rest /= radices[p];
            }
            float friction = baseFriction;
            boolean replaceable = baseReplaceable;
            Mining mining = baseMining;
            RandomOffset offset = baseOffset;
            Set<String> tags = null;
            for (Permutation permutation : permutations) {
                Boolean applies = permutation.condition() == null ? null : permutation.condition().test(state);
                if (Boolean.FALSE.equals(applies)) {
                    continue;
                }
                if (applies == null && guess == null && permutation.ownValues()) {
                    guess = permutation.unread();
                }
                if (permutation.friction() != null) {
                    friction = applies == null ? DEFAULT.friction() : permutation.friction();
                }
                // BlockType::canBeBuiltOver asks whether the state's own components or the block's have minecraft:replaceable, so a permutation can add it but not take it away.
                if (permutation.replaceable() && applies != null) {
                    replaceable = true;
                }
                if (permutation.mining() != null) {
                    mining = applies == null ? DEFAULT.mining() : permutation.mining();
                }
                if (permutation.offset() != null) {
                    offset = applies == null ? RandomOffset.unread(permutation.unread()) : permutation.offset();
                }
                // initBlockFromDefinition adds a permutation's tags to each state it applies to (Block::addTag), after the block's own (BlockType::addTag).
                if (!permutation.tags().isEmpty() && applies != null) {
                    tags = tags == null ? new LinkedHashSet<>(baseTags) : tags;
                    tags.addAll(permutation.tags());
                }
                // Boar cannot tell whether a permutation it cannot read applies to some state, so it takes its overrides as set.
                interactOverride |= permutation.interactOverride();
                placingOverride |= permutation.placingOverride();
            }
            stateValues[s] = (char) (int) indices.computeIfAbsent(new Values(friction, replaceable, mining, tags == null ? baseTags : List.copyOf(tags), offset), added -> {
                distinct.add(added);
                return distinct.size() - 1;
            });
        }
        return new CustomComponents(List.copyOf(distinct), distinct.size() == 1 ? null : stateValues, interactOverride, placingOverride, guess);
    }

    // Every state a block Boar does not know, for this reason. When the block has a random_offset, Boar does not know any state's offset either. Boar takes the overrides as set, as for a permutation it cannot read.
    private static CustomComponents guessed(String why, boolean offsets) {
        Values values = offsets ? new Values(DEFAULT.friction(), DEFAULT.replaceable(), DEFAULT.mining(), DEFAULT.tags(), RandomOffset.unread(why)) : DEFAULT;
        return new CustomComponents(List.of(values), null, true, true, why);
    }

    /**
     * Whether these components make the client wait for the server when a player interacts with the block: they have minecraft:on_interact, or a minecraft:custom_components that is a version 1 component or has a player interaction.
     * BlockCustomComponentsComponentDescription::initializeFromNetwork (0x10a2fd6c8) reads isV1Component, hasPlayerInteract and hasPlayerPlacing only from byte tags, and initializeComponent (0x10a2fc4d0) sets both overrides for a version 1 component.
     */
    private static boolean interactOverride(NbtMap components) {
        return components.get(ON_INTERACT) instanceof NbtMap || components.get(CUSTOM_COMPONENTS) instanceof NbtMap custom && (flag(custom, "isV1Component") || flag(custom, "hasPlayerInteract"));
    }

    // Whether these components make the client wait for the server when a player places the block: minecraft:on_player_placing, or a minecraft:custom_components that is a version 1 component or has a player placing.
    private static boolean placingOverride(NbtMap components) {
        return components.get(ON_PLAYER_PLACING) instanceof NbtMap || components.get(CUSTOM_COMPONENTS) instanceof NbtMap custom && (flag(custom, "isV1Component") || flag(custom, "hasPlayerPlacing"));
    }

    private static boolean flag(NbtMap map, String name) {
        return map.get(name) instanceof Byte value && value != 0;
    }

    private static boolean hasOffset(NbtMap properties) {
        if (properties.get("components") instanceof NbtMap components && components.get(RANDOM_OFFSET) instanceof NbtMap) {
            return true;
        }
        if (properties.get("permutations") instanceof NbtList<?> permutations) {
            for (Object permutation : permutations) {
                if (permutation instanceof NbtMap map && map.get("components") instanceof NbtMap components && components.get(RANDOM_OFFSET) instanceof NbtMap) {
                    return true;
                }
            }
        }
        return false;
    }

    // The state's friction
    float friction(int state) {
        return this.values(state).friction();
    }

    // Whether a block placed against this state replaces it
    boolean replaceable(int state) {
        return this.values(state).replaceable();
    }

    // The state's seconds to mine it, as the client's BlockDestructibleByMiningComponent has them, where a value below 0 is a state that cannot be mined
    float destroyTime(int state) {
        return this.values(state).mining().destroyTime();
    }

    // The state's seconds to mine it with each item that has seconds of its own
    List<ItemDestroyTime> itemDestroyTimes(int state) {
        return this.values(state).mining().itemDestroyTimes();
    }

    // The state's destroy time and item times
    Mining mining(int state) {
        return this.values(state).mining();
    }

    // The state's tags, those of its block first
    List<String> tags(int state) {
        return this.values(state).tags();
    }

    // Whether the client waits for the server when a player interacts with the block, the interaction prediction override of BlockClientPredictionOverrides
    boolean interactOverride() {
        return this.interactOverride;
    }

    // Whether the client waits for the server when a player places the block
    boolean placingOverride() {
        return this.placingOverride;
    }

    // The state's random offset, or null when it has none
    RandomOffset offset(int state) {
        return this.values(state).offset();
    }

    // Why Boar may not predict some states' values, or null when it knows every state's values
    String guess() {
        return this.guess;
    }

    private Values values(int state) {
        return this.values.get(this.stateValues == null ? 0 : this.stateValues[state]);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CustomComponents components && components.values.equals(this.values) && Arrays.equals(components.stateValues, this.stateValues)
                && components.interactOverride == this.interactOverride && components.placingOverride == this.placingOverride;
    }

    @Override
    public int hashCode() {
        return (this.values.hashCode() * 31 + Arrays.hashCode(this.stateValues)) * 4 + (this.interactOverride ? 2 : 0) + (this.placingOverride ? 1 : 0);
    }

    @Override
    public String toString() {
        return this.values.size() + " sets of friction, replaceable, mining values, tags and random offset" + (this.guess == null ? "" : ", guessed: " + this.guess);
    }

    // Reads the components, keeping the first reason Boar cannot use a friction or destructible_by_mining value. A random offset keeps its own reason.
    private static final class Reader {
        private final CustomCollision.Budget budget;
        private String guess;
        // Whether a list was longer than the budget left
        private boolean spent;

        Reader(CustomCollision.Budget budget) {
            this.budget = budget;
        }

        // The friction of a minecraft:friction compound. BlockFrictionDescription::initializeFromNetwork reads "value" only from a float tag, else 0, and initializeComponent makes the friction 1 minus it.
        float friction(Object tag, float otherwise) {
            if (!(tag instanceof NbtMap map)) {
                return otherwise;
            }
            float friction = 1 - (map.get("value") instanceof Float value ? value : 0);
            if (!Float.isFinite(friction)) {
                this.guess = this.guess == null ? "a minecraft:friction value is not a finite number" : this.guess;
                return DEFAULT.friction();
            }
            // The client's speed on the block takes any friction (GroundTravelTypeSystemImpl::_calcGroundFrictionV2), and so does Boar.
            // Its slowdown takes any friction only for an actor with USES_LEGACY_FRICTION, and else one clamped to 0 to 1 (MobMovementFriction::tickNormalFriction), while Boar always uses it unclamped.
            if (friction < 0 || friction > 1) {
                this.guess = this.guess == null ? "a minecraft:friction value is outside 0 to 1, where the client slows a player without USES_LEGACY_FRICTION more than Boar does" : this.guess;
            }
            return friction;
        }

        /**
         * A minecraft:destructible_by_mining compound, or the default when it is not a compound. BlockDestructibleByMiningDescription::initializeFromNetwork (0x10a300b08) reads "value" only from a float tag, else 0, and keeps it as it is.
         * It reads item_specific_speeds only from a list, and of it only the compounds, each an "item" compound and a "destroy_speed" from a float tag, else 0.
         */
        Mining mining(Object tag) {
            if (!(tag instanceof NbtMap map)) {
                return DEFAULT_MINING;
            }
            float destroyTime = map.get("value") instanceof Float value ? value : 0;
            if (!(map.get("item_specific_speeds") instanceof NbtList<?> list) || list.getType() != NbtType.COMPOUND) {
                return new Mining(destroyTime, List.of());
            }
            if (!this.budget.take(list.size())) {
                this.spent = true;
                return DEFAULT_MINING;
            }
            List<ItemDestroyTime> items = new ArrayList<>();
            for (Object element : list) {
                NbtMap speed = (NbtMap) element;
                ItemDescriptor item = speed.get("item") instanceof NbtMap descriptor ? ItemDescriptor.of(descriptor) : null;
                // The client's ItemDescriptor::fromTag gives no descriptor for such an item, and the client then throws.
                if (item == null) {
                    this.guess = this.guess == null ? "a minecraft:destructible_by_mining has an item_specific_speeds item that the client cannot read" : this.guess;
                    continue;
                }
                items.add(new ItemDestroyTime(item, speed.get("destroy_speed") instanceof Float seconds ? seconds : 0));
            }
            return new Mining(destroyTime, List.copyOf(items));
        }

        // A blockTags list. digestServerBlockProperties (0x10a4d7bb4) reads it only from a list, and takes an element that is not a string as an empty tag.
        List<String> tags(Object tag) {
            if (!(tag instanceof NbtList<?> list) || list.isEmpty()) {
                return List.of();
            }
            if (!this.budget.take(list.size())) {
                this.spent = true;
                return List.of();
            }
            Set<String> tags = new LinkedHashSet<>();
            for (Object element : list) {
                tags.add(element instanceof String name ? name : "");
            }
            return List.copyOf(tags);
        }

        /**
         * A minecraft:random_offset compound, or null when it is not a compound. BlockRandomOffsetDescription's schema (bindType 0x10a430a80) reads x, y and z, each {range: {min, max}, steps}, and its NBT reader takes min and max only from float tags and steps only from an int tag (NBTSchemaReader::asFloat, asUInt32).
         * Boar reads only that whole form, since it has not followed what the client does with the rest, and only the values where the client and Boar's BlockRandomOffset agree.
         */
        RandomOffset offset(Object tag) {
            if (!(tag instanceof NbtMap map)) {
                return null;
            }
            BlockRandomOffset.Axis[] axes = new BlockRandomOffset.Axis[3];
            String[] names = {"x", "y", "z"};
            for (int i = 0; i < axes.length; i++) {
                if (!(map.get(names[i]) instanceof NbtMap axis && axis.get("range") instanceof NbtMap range && range.get("min") instanceof Float min && range.get("max") instanceof Float max && axis.get("steps") instanceof Integer steps)) {
                    return RandomOffset.unread("a minecraft:random_offset is not x, y and z, each a float range and int steps");
                }
                // The client reads steps as unsigned, and BlockRandomOffset takes them as signed.
                if (steps < 0) {
                    return RandomOffset.unread("a minecraft:random_offset has steps of 2^31 or more");
                }
                // So that a moved position stays well inside an int
                if (Math.abs(min) > MAX_OFFSET || Math.abs(max) > MAX_OFFSET) {
                    return RandomOffset.unread("a minecraft:random_offset reaches past 1024 blocks");
                }
                // Else a min not below max gives min in both (0x10a430544), and a NaN min gives NaN, which both round to 0 (the arm64 client's fcvtms, and Java's cast). With a NaN max, the client's min < max is unordered, which takes the branch that gives NaN, where BlockRandomOffset gives min.
                if (Float.isNaN(max) && !Float.isNaN(min)) {
                    return RandomOffset.unread("a minecraft:random_offset has a range whose max is NaN");
                }
                // BlockRandomOffsetDescription::initializeComponent (0x10a430700) turns min and max from 1/16 of a block into blocks.
                axes[i] = new BlockRandomOffset.Axis(min * 0.0625F, max * 0.0625F, steps);
            }
            return new RandomOffset(axes[0], axes[1], axes[2], null);
        }
    }

    /**
     * A minecraft:random_offset, in blocks, or no axes and why Boar cannot read it. BlockRandomOffsetComponent::getRandomOffset (0x10a430474) gives the offset of a block position, which Boar's BlockRandomOffset computes the same way, with a separate multiply and add.
     */
    record RandomOffset(BlockRandomOffset.Axis x, BlockRandomOffset.Axis y, BlockRandomOffset.Axis z, String unread) {
        static RandomOffset unread(String why) {
            return new RandomOffset(null, null, null, why);
        }

        // BlockType::addCollisionShapes (0x109e5a450) rounds the offset down to a BlockPos, and adds that to the block's position, so a collision_box moves by whole blocks.
        Vector3i blocks(int x, int z, boolean wideSeed) {
            float[] offset = BlockRandomOffset.get(x, z, wideSeed, this.x, this.y, this.z);
            return Vector3i.from((int) Math.floor(offset[0]), (int) Math.floor(offset[1]), (int) Math.floor(offset[2]));
        }
    }

    // The seconds to mine a state, and to mine it with each of some items
    record Mining(float destroyTime, List<ItemDestroyTime> itemDestroyTimes) {
        /**
         * Whether a player holding the item of this name can mine the state. PlayerDestroy::getDestroyProgress (0x1094bc23c) takes the seconds of the first item_specific_speeds entry that names the held item, else the state's,
         * and gives a progress above 0 only for seconds of 0 or more. An entry Boar cannot match counts when its seconds would let the player mine the state.
         */
        boolean canBeMinedWith(String held) {
            boolean maybe = false;
            for (ItemDestroyTime item : this.itemDestroyTimes) {
                Boolean matches = item.item().matches(held);
                if (matches == null) {
                    maybe |= item.destroyTime() >= 0;
                } else if (matches) {
                    return maybe || item.destroyTime() >= 0;
                }
            }
            return maybe || this.destroyTime >= 0;
        }

        /**
         * The seconds PlayerDestroy::getDestroyProgress (0x1094bc23c) takes with the held item of this name: those of the first item_specific_speeds entry that names it, else the state's.
         * Where Boar cannot tell whether an entry names the item, or for a null name, the least seconds of 0 or more that the client may take, else the state's.
         */
        float destroyTimeWith(String held) {
            float least = Float.NaN;
            for (ItemDestroyTime item : this.itemDestroyTimes) {
                Boolean matches = held == null ? null : item.item().matches(held);
                if (matches == null) {
                    least = leastMineable(least, item.destroyTime());
                } else if (matches) {
                    return orElse(leastMineable(least, item.destroyTime()), item.destroyTime());
                }
            }
            return orElse(leastMineable(least, this.destroyTime), this.destroyTime);
        }

        private static float orElse(float mineable, float own) {
            return Float.isNaN(mineable) ? own : mineable;
        }

        // The lesser of two seconds of 0 or more, NaN when neither is
        private static float leastMineable(float a, float b) {
            boolean aMineable = a >= 0, bMineable = b >= 0;
            return aMineable && bMineable ? Math.min(a, b) : aMineable ? a : bMineable ? b : Float.NaN;
        }
    }

    // The seconds to mine a state with an item
    record ItemDestroyTime(ItemDescriptor item, float destroyTime) {
    }

    /**
     * The items an item_specific_speeds entry names: those of a name and aux value, where an aux value of 0x7FFF is any, those of an item tag, or those a Molang expression of a version matches.
     * Exactly one of name, itemTag and molang is set.
     */
    record ItemDescriptor(String name, short aux, String itemTag, String molang, short molangVersion) {
        // Any aux value
        static final short ANY_AUX = 0x7FFF;

        // ItemDescriptor::fromTag (0x1098af730): a string Tags with a short MolangVersion, else a string ItemTag, else a non-empty string Name with a short Aux, or any aux without one. Null for any other compound.
        static ItemDescriptor of(NbtMap tag) {
            if (tag.get("Tags") instanceof String molang && tag.get("MolangVersion") instanceof Short version) {
                return new ItemDescriptor(null, (short) 0, null, molang, version);
            }
            if (tag.get("ItemTag") instanceof String itemTag) {
                return new ItemDescriptor(null, (short) 0, itemTag, null, (short) 0);
            }
            if (tag.get("Name") instanceof String name && !name.isEmpty()) {
                return new ItemDescriptor(name, tag.get("Aux") instanceof Short aux ? aux : ANY_AUX, null, null, (short) 0);
            }
            return null;
        }

        // Whether this names the held item, or null when Boar cannot tell: for an item tag or a Molang expression, which need the held item's tags, a name without a namespace, and an aux value other than any.
        Boolean matches(String held) {
            if (this.name == null || this.name.indexOf(':') < 0) {
                return null;
            }
            if (!this.name.equals(held)) {
                return false;
            }
            return this.aux == ANY_AUX ? true : null;
        }
    }

    // One state's values
    private record Values(float friction, boolean replaceable, Mining mining, List<String> tags, RandomOffset offset) {
    }

    // A permutation's components, each null, false or empty when it does not have it. ownValues says whether it has any but a random offset.
    private record Permutation(BlockCondition condition, Float friction, boolean replaceable, Mining mining, RandomOffset offset, List<String> tags, boolean interactOverride, boolean placingOverride, boolean ownValues, String unread) {
    }
}

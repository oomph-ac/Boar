package ac.oomph.boarium.boar;

import ac.boar.anticheat.content.ItemComponents;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.util.Reference;
import ac.boar.anticheat.util.ReferencePopulator;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.item.Item;
import ac.boar.mappings.item.ItemMappings;
import ac.boar.mappings.item.Items;
import ac.oomph.boarium.boar.blocks.BedrockBlock;
import ac.oomph.boarium.boar.blocks.BedrockBlockTable;
import ac.oomph.boarium.boar.blocks.BedrockPalette;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.common.DefinitionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Boar's items by Bedrock name, as in an ItemDefinition. A block item is named after the Bedrock block it places, except the signs and the items in PLACES.
 * A server's own item places a custom block when the client's does.
 * Boar names its item references by Java identifier, and each of those is also the item's Bedrock name.
 */
final class BedrockItems implements ItemMappings {
    private static final Logger LOG = LoggerFactory.getLogger(BedrockItems.class);
    private static final List<String> NAMES = readNames("26_30");
    // The items that place a block of another name, besides the signs
    private static final Map<String, String> PLACES = Map.ofEntries(
            Map.entry("minecraft:banner", "minecraft:standing_banner"),
            Map.entry("minecraft:beetroot_seeds", "minecraft:beetroot"),
            Map.entry("minecraft:carrot", "minecraft:carrots"),
            Map.entry("minecraft:cocoa_beans", "minecraft:cocoa"),
            Map.entry("minecraft:comparator", "minecraft:unpowered_comparator"),
            Map.entry("minecraft:dark_oak_sign", "minecraft:darkoak_standing_sign"),
            Map.entry("minecraft:glow_berries", "minecraft:cave_vines"),
            Map.entry("minecraft:light_block", "minecraft:light_block_15"),
            Map.entry("minecraft:melon_seeds", "minecraft:melon_stem"),
            Map.entry("minecraft:oak_sign", "minecraft:standing_sign"),
            Map.entry("minecraft:pitcher_pod", "minecraft:pitcher_crop"),
            Map.entry("minecraft:potato", "minecraft:potatoes"),
            Map.entry("minecraft:powder_snow_bucket", "minecraft:powder_snow"),
            Map.entry("minecraft:pumpkin_seeds", "minecraft:pumpkin_stem"),
            Map.entry("minecraft:redstone", "minecraft:redstone_wire"),
            Map.entry("minecraft:repeater", "minecraft:unpowered_repeater"),
            Map.entry("minecraft:string", "minecraft:trip_wire"),
            Map.entry("minecraft:sugar_cane", "minecraft:reeds"),
            Map.entry("minecraft:sweet_berries", "minecraft:sweet_berry_bush"),
            Map.entry("minecraft:torchflower_seeds", "minecraft:torchflower_crop"),
            Map.entry("minecraft:wheat_seeds", "minecraft:wheat"));
    // Items named after a block that do not place it: the beetroot and wheat a player eats or crafts with (the crops' own block items are minecraft:item.beetroot and minecraft:item.wheat), and air and the camera, which Geyser's Java mapping gives no block either.
    private static final Set<String> NOT_BLOCKS = Set.of("minecraft:air", "minecraft:beetroot", "minecraft:wheat", "minecraft:camera");
    // One item for each 1.26.30 name, made at start, so items compare by identity.
    private static final Map<String, BedrockItem> ITEMS = NAMES.stream().collect(Collectors.toUnmodifiableMap(name -> name, name -> {
        BedrockBlock block = block(name);
        return new BedrockItem(name, block, block != null);
    }));
    // The block of every item. Only the 1.26.30 block items are its entries: the blocks of a server's own items differ by session, and the other versions' items load later.
    static final Map<Item, Block> ITEM_TO_BLOCK = new ItemToBlock(itemToBlock());
    static final BedrockItem AIR = ITEMS.get("minecraft:air");
    // The item of every name past a session's limit of its server's own items
    static final BedrockItem UNKNOWN = new BedrockItem("boarium:unknown", null, false);
    static final List<String> REFERENCES = referenceNames();
    static final BedrockItems INSTANCE = new BedrockItems();
    private static final Map<String, Version> LOADED = new ConcurrentHashMap<>();
    // The items of the other versions' names that are not 1.26.30 items
    private static final Map<String, BedrockItem> OTHER_ITEMS = new ConcurrentHashMap<>();

    private final List<Item> bundles = matching(name -> name.equals("minecraft:bundle") || name.endsWith("_bundle"));
    private final List<Item> candles = matching(name -> name.equals("minecraft:candle") || name.endsWith("_candle"));
    private final List<Item> heads = matching(name -> name.equals("minecraft:skeleton_skull") || name.equals("minecraft:wither_skeleton_skull") || name.endsWith("_head"));

    private BedrockItems() {
    }

    static void populate(ReferencePopulator<Item> references) {
        Set<String> unmatched = new TreeSet<>();
        references.populate((key, reference) -> {
            BedrockItem item = ITEMS.get(key);
            if (item != null) {
                reference.populate(item);
            } else {
                unmatched.add(key);
            }
        });
        references.ensurePopulated(false);
        if (!unmatched.isEmpty()) {
            LOG.warn("Boar's item references with no Bedrock 1.26.30 item, left empty: {}", unmatched);
        }
    }

    // The names of Boar's item references that are not in a server's item list
    static List<String> missingReferences(DefinitionRegistry<ItemDefinition> definitions) {
        return REFERENCES.stream().filter(name -> definitions.getDefinition(name) == null).toList();
    }

    // How the items of a server differ from the item list the client keeps, as text, or null when every runtime ID of the server's is the same item to the client
    static String itemDifference(DefinitionRegistry<ItemDefinition> client, List<ItemDefinition> server) {
        List<String> names = new ArrayList<>();
        for (ItemDefinition definition : server) {
            ItemDefinition own = client.getDefinition(definition.getRuntimeId());
            if (own == null || !own.getIdentifier().equals(definition.getIdentifier())) {
                names.add(definition.getIdentifier());
            }
        }
        if (names.isEmpty()) {
            return null;
        }
        return names.size() + " of its items are not the client's items at their runtime IDs (" + BedrockPalette.examples(names) + "), so the client reads them as other items or as none";
    }

    @Override
    public List<Item> getBundleItems() {
        return this.bundles;
    }

    @Override
    public List<Item> getCandleItems() {
        return this.candles;
    }

    @Override
    public List<Item> getHeadItems() {
        return this.heads;
    }

    // The items of a protocol's clients, loaded once on first use, or null for a protocol with none
    static Version forProtocol(int protocol) {
        String version = BedrockBlockTable.version(protocol);
        return version == null ? null : LOADED.computeIfAbsent(version, v -> new Version(v, BedrockBlockTable.forProtocol(protocol)));
    }

    // The block an item places, or null
    private static BedrockBlock block(String name) {
        String block = placedBlock(name, BedrockBlockTable.get());
        return block == null ? null : BedrockBlock.named(block);
    }

    // The name of the block an item places, or null when the item places none or the table has no such block
    private static String placedBlock(String name, BedrockBlockTable table) {
        String block = name;
        // A double slab item places a full block, but its block is the slab, whose default is the bottom half.
        if (NOT_BLOCKS.contains(name) || name.endsWith("_slab") && name.contains("double")) {
            return null;
        } else if (PLACES.containsKey(name)) {
            block = PLACES.get(name);
        } else if (name.endsWith("_sign") && table.firstIndex(name) < 0) {
            // A sign item places the standing sign; the wall sign is another block.
            block = name.replace("_sign", "_standing_sign");
        }
        return table.firstIndex(block) >= 0 ? block : null;
    }

    private static Map<Item, Block> itemToBlock() {
        Map<Item, Block> blocks = new HashMap<>();
        for (BedrockItem item : ITEMS.values()) {
            if (item.block != null) {
                blocks.put(item, item.block);
            }
        }
        return Map.copyOf(blocks);
    }

    private static List<Item> matching(Predicate<String> name) {
        return NAMES.stream().filter(name).<Item>map(ITEMS::get).toList();
    }

    private static List<String> readNames(String version) {
        String resource = "item_names." + version + ".txt";
        try (InputStream in = BedrockItems.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException(resource + " is not on the classpath");
            }
            return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines().filter(line -> !line.startsWith("#")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> referenceNames() {
        List<String> names = new ArrayList<>();
        for (Field field : Items.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == Reference.class) {
                try {
                    names.add(((Reference.Deferred<?>) field.get(null)).key());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return List.copyOf(names);
    }

    private static final class ItemToBlock extends AbstractMap<Item, Block> {
        private final Map<Item, Block> vanilla;

        ItemToBlock(Map<Item, Block> vanilla) {
            this.vanilla = vanilla;
        }

        @Override
        public Block get(Object key) {
            return key instanceof BedrockItem item ? item.block : null;
        }

        @Override
        public boolean containsKey(Object key) {
            return this.get(key) != null;
        }

        @Override
        public Set<Entry<Item, Block>> entrySet() {
            return this.vanilla.entrySet();
        }
    }

    /**
     * The items of one version's item names, and the name of the block each block item places in that version's block table.
     * Every version shares one item per name, and so one block per block item, since Boar fills its item references once and compares items by identity.
     */
    static final class Version {
        final List<String> names;
        final Map<String, BedrockItem> items;
        // The name of the block each block item places
        final Map<BedrockItem, String> blocks;

        private Version(String version, BedrockBlockTable table) {
            this.names = readNames(version);
            Map<String, BedrockItem> items = new HashMap<>();
            Map<BedrockItem, String> blocks = new HashMap<>();
            for (String name : this.names) {
                String block = placedBlock(name, table);
                BedrockBlock shared = block == null ? null : BedrockBlock.named(block);
                BedrockItem item = ITEMS.containsKey(name) ? ITEMS.get(name) : OTHER_ITEMS.computeIfAbsent(name, n -> new BedrockItem(n, shared, shared != null));
                if (item.block != shared) {
                    throw new IllegalStateException(name + " places a different block in " + version + " than in an earlier version");
                }
                items.put(name, item);
                if (block != null) {
                    blocks.put(item, block);
                }
            }
            this.items = Map.copyOf(items);
            this.blocks = Map.copyOf(blocks);
        }

        // The names of Boar's item references that have no item in this version
        List<String> missingReferences() {
            return REFERENCES.stream().filter(name -> !this.items.containsKey(name)).toList();
        }
    }

    static final class BedrockItem implements Item {
        final String name;
        // The block Boar places with it, or null
        private final Block block;
        private final boolean placesBlock;
        // What a server's definition of its own item says about it, or null
        final ItemComponents components;
        final Stack stack;

        BedrockItem(String name, Block block, boolean placesBlock) {
            this(name, block, placesBlock, null);
        }

        BedrockItem(String name, Block block, boolean placesBlock, ItemComponents components) {
            this.name = name;
            this.block = block;
            this.placesBlock = placesBlock;
            this.components = components;
            this.stack = new Stack(this);
        }

        @Override
        public boolean is(Item value) {
            return value == this;
        }

        @Override
        public boolean is(Reference<Item> reference) {
            return reference.find().orElse(null) == this;
        }

        @Override
        public boolean isBlock() {
            return this.placesBlock;
        }

        @Override
        public String toString() {
            return this.name;
        }
    }

    record Stack(BedrockItem item) implements BoarItemStack {
        @Override
        public boolean is(Item item) {
            return item == this.item;
        }

        @Override
        public boolean is(Reference<Item> reference) {
            return this.item.is(reference);
        }

        @Override
        public boolean isEmpty() {
            return this.item == AIR;
        }
    }
}

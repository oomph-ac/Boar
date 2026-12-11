package ac.oomph.boarium.boar.blocks;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Expected indices and values were read with a separate script from the vendored blockdata/data/bedrock/1.26.30/block_states.json.gz and block_palette.nbt.
class BedrockBlockTableTest {
    private static final Path DUMP = Path.of("../blockdata/data/bedrock/1.26.30/block_states.json.gz");

    private static final int TRAPDOOR_TOP = 1286;
    private static final int PITCHER_CROP_LOWER = 1315;
    private static final int STONE = 2706;
    private static final int UNKNOWN = 7361;
    private static final int BORDER_BLOCK = 8713;
    private static final int AIR = 13094;
    private static final int BED = 13095;
    private static final int LECTERN = 13559;
    private static final int FLOWING_LAVA = 14549;
    private static final int CAULDRON = 15044;
    private static final int SMOOTH_STONE_SLAB_BOTTOM = 15124;
    private static final int POINTED_DRIPSTONE_MIDDLE = 14962;
    private static final int TURTLE_EGG = 15873;

    private static BedrockBlockTable table;

    @BeforeAll
    static void load() {
        table = BedrockBlockTable.load();
    }

    @Test
    void header() {
        assertEquals(16913, table.paletteSize());
        assertEquals(1001, table.protocol());
        assertEquals("1.26.33.1", table.sourceVersion());
        assertEquals(18168865, table.blockVersion());
        assertSame(BedrockBlockTable.get(), BedrockBlockTable.get());
    }

    // A protocol's table has the tags of its version: oak leaves get minecraft:leaves, and the straw bed minecraft:is_hoe_item_destructible, in 1.26.50.
    @Test
    void tags() {
        assertEquals(List.of("minecraft:is_pickaxe_item_destructible", "minecraft:stone"), table.tags(table.firstIndex("minecraft:stone")));
        assertEquals(List.of("minecraft:is_pickaxe_item_destructible", "minecraft:diamond_tier_destructible", "minecraft:diamond_pick_diggable"), table.tags(table.firstIndex("minecraft:obsidian")));
        assertEquals(List.of(), table.tags(table.firstIndex("minecraft:air")));
        assertEquals(List.of("minecraft:is_hoe_item_destructible"), table.tags(table.firstIndex("minecraft:oak_leaves")));
        assertEquals(List.of("minecraft:leaves", "minecraft:is_hoe_item_destructible"), tags(2193, "minecraft:oak_leaves"));
        assertEquals(List.of(), tags(2168, "minecraft:straw_bed"));
        assertEquals(List.of("minecraft:is_hoe_item_destructible"), tags(2193, "minecraft:straw_bed"));

        BedrockBlockTable shared = BedrockBlockUnion.get().table();
        assertThrows(IllegalStateException.class, () -> shared.tags(shared.firstIndex("minecraft:oak_leaves")));
    }

    // Every block's tags in each protocol's table are those of its version's block types.
    @Test
    void tagsAreTheBlockTypes() throws IOException {
        for (Map.Entry<Integer, String> version : BedrockBlockTable.VERSIONS.entrySet()) {
            BedrockBlockTable table = BedrockBlockTable.forProtocol(version.getKey());
            Path path = Path.of("../blockdata/data/bedrock/1." + version.getValue().replace('_', '.') + "/block_types.json.gz");
            JsonObject types;
            try (Reader in = new InputStreamReader(new GZIPInputStream(Files.newInputStream(path)), StandardCharsets.UTF_8)) {
                types = new JsonParser().parse(in).getAsJsonObject();
            }
            int blocks = 0;
            for (int i = 0; i < table.paletteSize(); i += table.stateCount(table.name(i))) {
                // A block type with no tags has no tags list.
                JsonElement listed = types.getAsJsonObject(table.name(i)).get("tags");
                List<String> expected = new ArrayList<>();
                if (listed != null) {
                    listed.getAsJsonArray().forEach(tag -> expected.add(tag.getAsString()));
                }
                assertEquals(expected, table.tags(i), version.getValue() + " " + table.name(i));
                blocks++;
            }
            assertEquals(types.entrySet().size(), blocks, version.getValue());
        }
    }

    private static List<String> tags(int protocol, String name) {
        BedrockBlockTable table = BedrockBlockTable.forProtocol(protocol);
        return table.tags(table.firstIndex(name));
    }

    @Test
    void everyIndexHasData() {
        for (int i = 0; i < table.paletteSize(); i++) {
            String name = table.name(i);
            NbtMap states = table.states(i);
            assertTrue(name.startsWith("minecraft:"), name);
            assertEquals(0, table.collision(i).length % 6);
            assertTrue(Float.isFinite(table.hardness(i)) && Float.isFinite(table.friction(i)), name);
            assertEquals(name.equals("minecraft:unknown") ? -2 : CustomBlock.networkHash(name, states), table.networkHash(i));
            assertEquals(i, table.indexOfHash(table.networkHash(i)));
            assertEquals(i, table.index(name, states));
        }
    }

    @Test
    void stoneIsAFullSolidCube() {
        assertEquals(STONE, table.index("minecraft:stone", NbtMap.EMPTY));
        assertArrayEquals(new float[]{0, 0, 0, 1, 1, 1}, table.collision(STONE));
        assertTrue(table.isSolid(STONE));
        assertFalse(table.canContainLiquidSource(STONE));
        assertEquals(1.5f, table.hardness(STONE));
        assertEquals(0.6f, table.friction(STONE));
    }

    @Test
    void airHasNoBoxes() {
        assertEquals(AIR, table.index("minecraft:air", NbtMap.EMPTY));
        assertEquals(0, table.collision(AIR).length);
        assertFalse(table.isSolid(AIR));
        assertTrue(table.canContainLiquidSource(AIR));
        assertEquals(-1f, table.hardness(AIR));
        assertEquals(0.9f, table.friction(AIR));
    }

    @Test
    void shapes() {
        assertEquals("minecraft:bed", table.name(BED));
        assertEquals(NbtMap.builder().putInt("direction", 0).putByte("head_piece_bit", (byte) 0).putByte("occupied_bit", (byte) 0).build(), table.states(BED));
        assertArrayEquals(new float[]{0, 0, 0, 1, 0.5625f, 1}, table.collision(BED));

        assertEquals("minecraft:lectern", table.name(LECTERN));
        assertArrayEquals(new float[]{0, 0, 0, 1, 0.9f, 1}, table.collision(LECTERN));

        assertEquals("minecraft:cauldron", table.name(CAULDRON));
        assertArrayEquals(new float[]{
                0, 0, 0, 1, 0.3125f, 1,
                0, 0, 0, 0.125f, 1, 1,
                0, 0, 0, 1, 1, 0.125f,
                0.875f, 0, 0, 1, 1, 1,
                0, 0, 0.875f, 1, 1, 1}, table.collision(CAULDRON));

        assertEquals(SMOOTH_STONE_SLAB_BOTTOM, table.index("minecraft:smooth_stone_slab", NbtMap.builder().putString("minecraft:vertical_half", "bottom").build()));
        assertArrayEquals(new float[]{0, 0, 0, 1, 0.5f, 1}, table.collision(SMOOTH_STONE_SLAB_BOTTOM));
        assertArrayEquals(new float[]{0, 0.5f, 0, 1, 1, 1}, table.collision(SMOOTH_STONE_SLAB_BOTTOM + 1));

        assertEquals("minecraft:flowing_lava", table.name(FLOWING_LAVA));
        assertEquals(0, table.collision(FLOWING_LAVA).length);
        assertEquals(100f, table.hardness(FLOWING_LAVA));

        assertEquals("minecraft:border_block", table.name(BORDER_BLOCK));
        assertArrayEquals(new float[]{0, 0, 0, 1, 1.5f, 1}, table.collision(BORDER_BLOCK));
        assertTrue(table.canContainLiquidSource(BORDER_BLOCK));

        // Bedrock's pitcher crop reaches below its block.
        assertEquals("minecraft:pitcher_crop", table.name(PITCHER_CROP_LOWER));
        assertArrayEquals(new float[]{0.3125f, -0.0625f, 0.3125f, 0.6875f, 0.1875f, 0.6875f}, table.collision(PITCHER_CROP_LOWER));
    }

    // The dump prints these as 0.817499, 0.899999, 1.799999, 0.754166 and 0.199999.
    @Test
    void cutDecimals() {
        assertEquals("minecraft:trapdoor", table.name(TRAPDOOR_TOP));
        assertArrayEquals(new float[]{0, 0.8175f, 0, 1, 1, 1}, table.collision(TRAPDOOR_TOP));
        assertEquals(0.9f, table.collision(LECTERN)[4]);
        assertEquals(1.8f, table.hardness(table.firstIndex("minecraft:white_concrete")));

        assertEquals("minecraft:pointed_dripstone", table.name(POINTED_DRIPSTONE_MIDDLE));
        assertEquals(0.754166f, table.collision(POINTED_DRIPSTONE_MIDDLE)[5]);
        assertEquals("minecraft:turtle_egg", table.name(TURTLE_EGG));
        assertEquals(0.199999f, table.collision(TURTLE_EGG)[0]);
    }

    @Test
    void entriesByName() {
        assertEquals(STONE, table.firstIndex("minecraft:stone"));
        assertEquals(1, table.stateCount("minecraft:stone"));
        assertEquals(BED, table.firstIndex("minecraft:bed"));
        assertEquals(16, table.stateCount("minecraft:bed"));
        assertEquals(-1, table.firstIndex("minecraft:cave_air"));
        assertEquals(0, table.stateCount("minecraft:cave_air"));

        int total = 0;
        for (int i = 0; i < table.paletteSize(); i++) {
            int first = table.firstIndex(table.name(i));
            assertTrue(first <= i && i < first + table.stateCount(table.name(i)), table.name(i));
            if (first == i) {
                total += table.stateCount(table.name(i));
            }
        }
        assertEquals(table.paletteSize(), total);
    }

    // BDS's default is the block's first palette entry for all but 26 blocks.
    @Test
    void defaultStates() {
        assertEquals(STONE, table.defaultIndex("minecraft:stone"));
        assertEquals(-1, table.defaultIndex("minecraft:cave_air"));
        int notFirst = 0;
        for (int i = 0; i < table.paletteSize(); i += table.stateCount(table.name(i))) {
            int index = table.defaultIndex(table.name(i));
            assertTrue(i <= index && index < i + table.stateCount(table.name(i)), table.name(i));
            if (index != i) {
                notFirst++;
            }
        }
        assertEquals(26, notFirst);
    }

    @Test
    void unknownHasHashMinusTwo() {
        assertEquals("minecraft:unknown", table.name(UNKNOWN));
        assertEquals(-2, table.networkHash(UNKNOWN));
        assertEquals(UNKNOWN, table.indexOfHash(-2));
        assertEquals(-1, table.indexOfHash(12345));
        assertEquals(-1, table.index("minecraft:stone", NbtMap.builder().putInt("stone_type", 0).build()));
    }

    // Every state in the dump has a palette entry with its hash and name, and no two share one.
    @Test
    void hashJoinIsComplete() throws IOException {
        String dump;
        try (InputStream in = new GZIPInputStream(Files.newInputStream(DUMP))) {
            dump = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Matcher state = Pattern.compile("\"blockStateHash\":(\\d+),.*?\"name\":\"([^\"]+)\"").matcher(dump);
        BitSet seen = new BitSet();
        int count = 0;
        while (state.find()) {
            int index = table.indexOfHash((int) Long.parseLong(state.group(1)));
            assertTrue(index >= 0, state.group(0));
            assertEquals(state.group(2), table.name(index));
            assertFalse(seen.get(index), state.group(0));
            seen.set(index);
            count++;
        }
        assertEquals(table.paletteSize(), count);
        assertEquals(table.paletteSize(), seen.cardinality());
    }

    // The client sorts the palette by the hash of the block name, so a palette index is its runtime ID.
    @Test
    void indexIsTheSortedRuntimeId() {
        for (int i = 1; i < table.paletteSize(); i++) {
            assertTrue(Long.compareUnsigned(BedrockPalette.nameHash(table.name(i - 1)), BedrockPalette.nameHash(table.name(i))) <= 0, table.name(i));
        }
    }

    // The 1.26.30 palette in Geyser 2.11.3-b1248's jar had this fingerprint and these hashes, read at commit c200cbe from boarium's old Java block table, which held a copy of it.
    @Test
    void paletteIsGeysers() throws NoSuchAlgorithmException {
        assertEquals("966564b76e8d97da64e7bae92473b79c7c435924659a76c38a341fb0d6bc49ea", fingerprint(table.paletteSize(), table::name, table::states, table::networkHash),
                "pins Geyser 2.11.3-b1248's 1.26.30 palette; with new Bedrock data, rebuild it from a Geyser build with that palette, or drop this check");
        assertEquals(-2144268767, table.networkHash(STONE));
        assertEquals(-604749536, table.networkHash(AIR));
    }

    // The fingerprint of Geyser's block_palette.<version>.nbt: 1.26.0 to 1.26.30 from Geyser 2.11.0-SNAPSHOT's core jar, 1.26.40 to 1.26.60 from 2.12.1-SNAPSHOT's
    @ParameterizedTest
    @CsvSource({
            "924, 707f83339b775bbcfbb3b68f4cc6a05332f6700c53882fdf90d99dbd82d81b03",
            "944, 1a2f804173003f00c8c5c2e3722812adbb0189ba7f62f00e7c0460676aace48d",
            "975, fca5d0dcf1d4a439aa04acbb80e889397632c851a0fe4e39be6f6cd1a571e79c",
            "1001, 966564b76e8d97da64e7bae92473b79c7c435924659a76c38a341fb0d6bc49ea",
            "2168, 42aa612a5fce3723e23e98820a80b84a97595c6599a5eb91b0509677719c0db3",
            "2193, 066dbc28219ef2ccc8c7cf47bcfa090c52cc8e6f317c7163dcb2fe5faa13aab3",
            "2225, 85d576052589510e387b55b038165ae272d3fc49248549c5c9728af13a5e0eb2"
    })
    void everyTableIsGeysers(int protocol, String fingerprint) throws NoSuchAlgorithmException {
        BedrockBlockTable table = BedrockBlockTable.forProtocol(protocol);
        assertEquals(fingerprint, fingerprint(table.paletteSize(), table::name, table::states, table::networkHash));
    }

    // The dump's requiresCorrectToolForDrops, which the client reads from the block type for a break
    @Test
    void readsWhichBlocksNeedATool() {
        BedrockBlockTable table = BedrockBlockTable.load();
        assertTrue(table.requiresCorrectToolForDrops(table.firstIndex("minecraft:stone")));
        assertTrue(table.requiresCorrectToolForDrops(table.firstIndex("minecraft:obsidian")));
        assertTrue(table.requiresCorrectToolForDrops(table.firstIndex("minecraft:web")));
        assertFalse(table.requiresCorrectToolForDrops(table.firstIndex("minecraft:dirt")));
        assertFalse(table.requiresCorrectToolForDrops(table.firstIndex("minecraft:oak_planks")));
    }

    // A block that needs a tool breaks at full speed only with a tool whose tag it has, so each such block that mining breaks has one of the tags the break reads.
    @Test
    void givesEachBlockThatNeedsAToolAToolTag() {
        List<String> toolTags = List.of("minecraft:is_pickaxe_item_destructible", "minecraft:is_axe_item_destructible", "minecraft:is_shovel_item_destructible",
                "minecraft:is_hoe_item_destructible", "minecraft:is_sword_item_destructible", "minecraft:is_shears_item_destructible", "minecraft:is_mace_item_destructible");
        for (int protocol : BedrockBlockTable.VERSIONS.keySet()) {
            BedrockBlockTable table = BedrockBlockTable.forProtocol(protocol);
            for (int i = 0; i < table.paletteSize(); i++) {
                if (table.requiresCorrectToolForDrops(i) && table.hardness(i) >= 0) {
                    assertTrue(table.tags(i).stream().anyMatch(toolTags::contains), BedrockBlockTable.version(protocol) + " " + table.name(i));
                }
            }
        }
    }

    @Test
    void rejectsOtherData() throws IOException {
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream("not a table".getBytes(StandardCharsets.UTF_8))));
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip("not a table, but long enough".getBytes(StandardCharsets.UTF_8)))));

        byte[] gzip;
        try (InputStream in = BedrockBlockTable.class.getResourceAsStream(BedrockBlockTable.RESOURCE)) {
            gzip = in.readAllBytes();
        }
        byte[] data;
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(gzip))) {
            data = in.readAllBytes();
        }
        BedrockBlockTable loaded = BedrockBlockTable.load(new ByteArrayInputStream(gzip(data)));

        byte[] newerFormat = data.clone();
        newerFormat[7] = 4;
        IOException format = assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(newerFormat))));
        assertTrue(format.getMessage().contains("format 4"), format.getMessage());

        // The table ends with the default states (a count, then a u16 per block name) and the tags (a count, then per block name a u8 count and a u16 per tag), after the last entry's shape, flags, hardness and friction.
        int blocks = 0;
        int tags = 4;
        for (int i = 0; i < loaded.paletteSize(); i += loaded.stateCount(loaded.name(i))) {
            blocks++;
            tags += 1 + 2 * loaded.tags(i).size();
        }
        int defaults = 4 + 2 * blocks;
        byte[] unknownFlag = data.clone();
        unknownFlag[data.length - tags - defaults - 9] = 8;
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(unknownFlag))));

        // The last block's default set to palette entry 0, which is another block's
        byte[] foreignDefault = data.clone();
        foreignDefault[data.length - tags - 2] = 0;
        foreignDefault[data.length - tags - 1] = 0;
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(foreignDefault))));

        byte[] missingDefault = data.clone();
        missingDefault[data.length - tags - defaults + 3]--;
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(missingDefault))));

        byte[] missingTags = data.clone();
        missingTags[data.length - tags + 3]--;
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(missingTags))));

        // A protocol's table must have the tags of every block, and the shared table, which ends with a tag count of 0, must have none.
        byte[] noTags = Arrays.copyOf(data, data.length - tags + 4);
        Arrays.fill(noTags, noTags.length - 4, noTags.length, (byte) 0);
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(noTags))));
        byte[] shared;
        try (InputStream in = new GZIPInputStream(BedrockBlockTable.class.getResourceAsStream(BedrockBlockUnion.RESOURCE))) {
            shared = in.readAllBytes();
        }
        BedrockBlockTable.load(new ByteArrayInputStream(gzip(shared)));
        BedrockBlockTable union = BedrockBlockUnion.get().table();
        int sharedBlocks = 0;
        for (int i = 0; i < union.paletteSize(); i += union.stateCount(union.name(i))) {
            sharedBlocks++;
        }
        byte[] sharedTags = Arrays.copyOf(shared, shared.length + sharedBlocks);
        sharedTags[shared.length - 4] = (byte) (sharedBlocks >>> 24);
        sharedTags[shared.length - 3] = (byte) (sharedBlocks >>> 16);
        sharedTags[shared.length - 2] = (byte) (sharedBlocks >>> 8);
        sharedTags[shared.length - 1] = (byte) sharedBlocks;
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(sharedTags))));

        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(Arrays.copyOf(data, data.length + 1)))));
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(gzip(Arrays.copyOf(data, data.length - 1)))));
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(Arrays.copyOf(gzip, gzip.length / 2))));

        // The gzip trailer is the CRC-32, then the length.
        byte[] badCrc = gzip.clone();
        badCrc[badCrc.length - 8] ^= 1;
        assertThrows(IOException.class, () -> BedrockBlockTable.load(new ByteArrayInputStream(badCrc)));
    }

    // SHA-256 of each palette entry's name, states (by key, with their NBT types) and network hash, in index order
    static String fingerprint(int size, IntFunction<String> names, IntFunction<NbtMap> states, IntUnaryOperator hashes) throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int i = 0; i < size; i++) {
            StringBuilder entry = new StringBuilder(names.apply(i)).append('[');
            new TreeMap<>(states.apply(i)).forEach((key, value) -> entry.append(key).append('=').append(switch (value) {
                case Byte b -> "b";
                case Integer n -> "i";
                default -> "s";
            }).append(value).append(';'));
            entry.append(']').append(hashes.applyAsInt(i)).append('\n');
            digest.update(entry.toString().getBytes(StandardCharsets.UTF_8));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static byte[] gzip(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream zip = new GZIPOutputStream(out)) {
            zip.write(data);
        }
        return out.toByteArray();
    }
}

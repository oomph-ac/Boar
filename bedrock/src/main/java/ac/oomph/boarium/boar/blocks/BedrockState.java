package ac.oomph.boarium.boar.blocks;

import ac.boar.anticheat.data.block.BlockStateFactory;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.block.BoarBlockStateDelegate;
import ac.boar.anticheat.data.block.VanillaBoarBlockState;
import ac.boar.anticheat.data.block.impl.BedBlockState;
import ac.boar.anticheat.data.block.impl.HoneyBlockState;
import ac.boar.anticheat.data.block.impl.SlimeBlockState;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Reference;
import ac.boar.anticheat.util.math.Box;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.block.Property;
import ac.oomph.boarium.boar.blocks.BedrockProperties.BedrockProperty;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A Bedrock block state for Boar, answered from the shared block table of {@link BedrockBlockUnion}.
 * A custom state's block is its custom block's CustomBlockType, and that of any other state past the shared table is UNKNOWN_BLOCK.
 * A custom state has its block's collision boxes, friction and replaceability from {@link BedrockPalette}, and any other ID past the shared table is a full solid 1x1x1 block.
 *
 * @param intermediaryId the shared ID, or an ID past the shared table from {@link BedrockPalette}
 */
public record BedrockState(int intermediaryId, Vector3i getPosition, int getLayer) implements BoarBlockStateDelegate {
    private static final BedrockBlockTable TABLE = BedrockBlockUnion.get().table();
    private static final BedrockProperty<Boolean> WATERLOGGED = BedrockProperties.INSTANCE.get("waterlogged");
    private static final int AIR = TABLE.firstIndex("minecraft:air");
    private static final float[] FULL_CUBE = {0, 0, 0, 1, 1, 1};
    private static final List<Box> FULL_CUBE_BOXES = toBoxes(FULL_CUBE, 0);
    // Boar's checks name no such block, so it is never air.
    static final Block UNKNOWN_BLOCK = new UnknownBlock();
    private static final float FLOOR_BELL_DROP = 0.1875F;
    // The client builds a piston arm's boxes from the piston's block entity, so the BDS data has none. These are the client's boxes for a fully extended arm (PistonArmBlock::_getCollisions in the 1.26.30 client), by facing_direction; a moving arm is not covered.
    private static final float[][] PISTON_ARM = {
            {0.3125F, 0.75F, 0.3125F, 0.6875F, 1.25F, 0.6875F, 0.375F, 0.25F, 0.375F, 0.625F, 0.75F, 0.625F, 0, 0, 0, 1, 0.25F, 1},
            {0.3125F, -0.25F, 0.3125F, 0.6875F, 0.25F, 0.6875F, 0.375F, 0.25F, 0.375F, 0.625F, 0.75F, 0.625F, 0, 0.75F, 0, 1, 1, 1},
            {0.3125F, 0.3125F, -0.25F, 0.6875F, 0.6875F, 0.25F, 0.375F, 0.375F, 0.25F, 0.625F, 0.625F, 0.75F, 0, 0, 0.75F, 1, 1, 1},
            {0.3125F, 0.3125F, 0.75F, 0.6875F, 0.6875F, 1.25F, 0.375F, 0.375F, 0.25F, 0.625F, 0.625F, 0.75F, 0, 0, 0, 1, 1, 0.25F},
            {-0.25F, 0.3125F, 0.3125F, 0.25F, 0.6875F, 0.6875F, 0.25F, 0.375F, 0.375F, 0.75F, 0.625F, 0.625F, 0.75F, 0, 0, 1, 1, 1},
            {0.75F, 0.3125F, 0.3125F, 1.25F, 0.6875F, 0.6875F, 0.25F, 0.375F, 0.375F, 0.75F, 0.625F, 0.625F, 0, 0, 0, 0.25F, 1, 1}};
    private static final Set<String> PISTON_ARMS = Set.of("minecraft:piston_arm_collision", "minecraft:sticky_piston_arm_collision");

    // Bedrock blocks that a placement replaces: Java's minecraft:replaceable blocks through Geyser's mapping (Bedrock's block states, tags and types have no such flag), and red_shrub, from its minecraft:replaceable component.
    private static final Set<String> REPLACEABLE_NAMES = Set.of(
            "minecraft:air", "minecraft:bubble_column", "minecraft:bush", "minecraft:crimson_roots", "minecraft:deadbush", "minecraft:fern", "minecraft:fire",
            "minecraft:flowing_lava", "minecraft:flowing_water", "minecraft:glow_lichen", "minecraft:hanging_roots", "minecraft:large_fern", "minecraft:lava",
            "minecraft:leaf_litter", "minecraft:nether_sprouts", "minecraft:red_shrub", "minecraft:resin_clump", "minecraft:seagrass", "minecraft:short_dry_grass", "minecraft:short_grass",
            "minecraft:soul_fire", "minecraft:structure_void", "minecraft:tall_dry_grass", "minecraft:tall_grass", "minecraft:vine", "minecraft:warped_roots", "minecraft:water");
    private static final List<Box>[] BOXES = boxes();
    private static final BitSet FACE_STURDY = new BitSet();
    // Blocks with Bedrock's isSolid whose material is not solid to BlockSource::isSolidBlockingBlock (109737054)
    private static final Set<String> NOT_SOLID_MATERIAL = Set.of("minecraft:beacon", "minecraft:glowstone", "minecraft:sea_lantern", "minecraft:tnt", "minecraft:underwater_tnt");
    private static final BitSet SOLID_BLOCKING = new BitSet();
    private static final BitSet REPLACEABLE = new BitSet();
    // Which of Boar's state classes each palette entry gets
    private static final byte VANILLA = 0;
    private static final byte HONEY = 1;
    private static final byte SLIME = 2;
    private static final byte BED = 3;
    private static final byte[] CLASSES = new byte[TABLE.paletteSize()];

    public static final BlockStateFactory FACTORY = BedrockState::create;

    static {
        for (int i = 0; i < TABLE.paletteSize(); i++) {
            String name = TABLE.name(i);
            // Sturdy means one full-cube box, not Bedrock's isSolid, which is false for glass, leaves and ice.
            FACE_STURDY.set(i, Arrays.equals(TABLE.collision(i), FULL_CUBE));
            SOLID_BLOCKING.set(i, TABLE.isSolid(i) && !NOT_SOLID_MATERIAL.contains(name));
            // A snow layer of height 0 is Java's single layer.
            boolean replaceable = name.equals("minecraft:snow_layer") ? TABLE.states(i).getInt("height") == 0 : REPLACEABLE_NAMES.contains(name) || name.startsWith("minecraft:light_block_");
            REPLACEABLE.set(i, replaceable);
            CLASSES[i] = switch (name) {
                case "minecraft:honey_block" -> HONEY;
                case "minecraft:slime" -> SLIME;
                case "minecraft:bed" -> BED;
                default -> VANILLA;
            };
        }
    }

    // An ID that BedrockPalette never gives is air.
    public BedrockState {
        intermediaryId = intermediaryId >= 0 && intermediaryId <= BedrockPalette.UNKNOWN_ID ? intermediaryId : AIR;
    }

    // Honey, slime and beds get Boar's own state classes, and a state past the shared table gets its custom block's friction.
    private static BoarBlockState create(int id, Vector3i position, int layer) {
        BedrockState delegate = new BedrockState(id, position, layer);
        if (!delegate.isVanilla()) {
            return new CustomState(delegate);
        }
        return switch (CLASSES[delegate.intermediaryId]) {
            case HONEY -> new HoneyBlockState(delegate);
            case SLIME -> new SlimeBlockState(delegate);
            case BED -> new BedBlockState(delegate);
            default -> new VanillaBoarBlockState(delegate);
        };
    }

    // One list for each palette entry; entries with the same shape share it. The boxes keep Bedrock Dedicated Server's order, since Boar pushes a player out of them one after another.
    @SuppressWarnings("unchecked")
    private static List<Box>[] boxes() {
        BedrockProperty<String> bell = BedrockProperties.INSTANCE.get("bell_attachment");
        List<Box>[] boxes = new List[TABLE.paletteSize()];
        Map<float[], List<Box>> shapes = new IdentityHashMap<>();
        for (int i = 0; i < boxes.length; i++) {
            float[] shape = PISTON_ARMS.contains(TABLE.name(i)) ? PISTON_ARM[TABLE.states(i).getInt("facing_direction")] : TABLE.collision(i);
            // Boar lowers the top of a floor bell by FLOOR_BELL_DROP to turn Java's box into Bedrock's, but the table's box is already Bedrock's, so it is raised by as much.
            boxes[i] = "floor".equals(bell.get(i)) ? toBoxes(shape, FLOOR_BELL_DROP) : shapes.computeIfAbsent(shape, box -> toBoxes(box, 0));
        }
        return boxes;
    }

    private static List<Box> toBoxes(float[] shape, float raise) {
        List<Box> list = new ArrayList<>(shape.length / 6);
        for (int i = 0; i < shape.length; i += 6) {
            list.add(new Box(shape[i], shape[i + 1], shape[i + 2], shape[i + 3], shape[i + 4] + raise, shape[i + 5]));
        }
        return List.copyOf(list);
    }

    @Override
    public boolean isVanilla() {
        return this.intermediaryId < TABLE.paletteSize();
    }

    @Override
    public Block block() {
        if (this.isVanilla()) {
            return BedrockBlock.of(this.intermediaryId);
        }
        Block custom = this.intermediaryId < BedrockPalette.UNKNOWN_ID ? BedrockPalette.customType(this.intermediaryId) : null;
        return custom != null ? custom : UNKNOWN_BLOCK;
    }

    @Override
    public BlockDefinition definition(BoarPlayer player) {
        return BedrockPalette.definition(player, this.intermediaryId);
    }

    @Override
    public boolean is(Block block) {
        return this.block().is(block);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends Comparable<T>> BoarBlockState with(Property<T> property, T value) {
        BedrockProperty<T> bound = (BedrockProperty<T>) property;
        int changed = this.isVanilla() ? bound.with(this.intermediaryId, value) : -1;
        if (changed < 0) {
            throw new IllegalArgumentException(this.block() + " has no " + bound.key() + " " + value);
        }
        return create(changed, this.getPosition, this.getLayer);
    }

    // Null when the block does not have the property.
    @Override
    @SuppressWarnings("unchecked")
    public <T extends Comparable<T>> T get(Property<T> property) {
        return this.isVanilla() ? ((BedrockProperty<T>) property).get(this.intermediaryId) : null;
    }

    @Override
    public boolean isWaterlogged() {
        return this.isVanilla() && Boolean.TRUE.equals(WATERLOGGED.get(this.intermediaryId));
    }

    @Override
    public List<Box> getCollisionBoxes() {
        if (this.isVanilla()) {
            return BOXES[this.intermediaryId];
        }
        return this.intermediaryId < BedrockPalette.UNKNOWN_ID ? BedrockPalette.customBoxes(this.intermediaryId) : FULL_CUBE_BOXES;
    }

    @Override
    public boolean isFaceSturdy(BoarPlayer player) {
        if (this.isVanilla()) {
            return FACE_STURDY.get(this.intermediaryId);
        }
        return this.intermediaryId >= BedrockPalette.UNKNOWN_ID || BedrockPalette.customFaceSturdy(this.intermediaryId);
    }

    @Override
    public boolean isSolidBlocking() {
        return this.isVanilla() ? SOLID_BLOCKING.get(this.intermediaryId) : this.getCollisionBoxes().equals(FULL_CUBE_BOXES);
    }

    @Override
    public float destroyTime() {
        if (this.isVanilla()) {
            return this.block().destroyTime();
        }
        return this.intermediaryId < BedrockPalette.UNKNOWN_ID ? BedrockPalette.customDestroyTime(this.intermediaryId) : UNKNOWN_BLOCK.destroyTime();
    }

    @Override
    public boolean canBeMined(ItemData held) {
        if (this.isVanilla() || this.intermediaryId >= BedrockPalette.UNKNOWN_ID) {
            return this.destroyTime() >= 0;
        }
        // A slot Boar has lost track of may hold any item, and a cheat can lose it on purpose, so Boar takes the state's own seconds.
        if (held == null || held.getDefinition() == null || UnknownItem.is(held)) {
            return this.destroyTime() >= 0;
        }
        return BedrockPalette.customCanBeMined(this.intermediaryId, held.getDefinition().getIdentifier());
    }

    @Override
    public float destroyTime(BoarPlayer player, ItemData held) {
        if (this.isVanilla()) {
            BedrockBlockTable table = BedrockBlockTable.forProtocol(player.getSession().protocolVersion());
            int index = ownIndex(table, this.intermediaryId);
            return index < 0 ? this.destroyTime() : table.hardness(index);
        }
        if (this.intermediaryId >= BedrockPalette.UNKNOWN_ID) {
            return this.destroyTime();
        }
        String name = held == null || held.getDefinition() == null || UnknownItem.is(held) ? null : held.getDefinition().getIdentifier();
        return BedrockPalette.customDestroyTime(this.intermediaryId, name);
    }

    @Override
    public List<String> tags(BoarPlayer player) {
        if (this.isVanilla()) {
            BedrockBlockTable table = BedrockBlockTable.forProtocol(player.getSession().protocolVersion());
            int index = ownIndex(table, this.intermediaryId);
            return index < 0 ? null : table.tags(index);
        }
        return this.intermediaryId < BedrockPalette.UNKNOWN_ID ? BedrockPalette.customTags(this.intermediaryId) : null;
    }

    @Override
    public String name(BoarPlayer player) {
        if (this.isVanilla()) {
            return TABLE.name(this.intermediaryId);
        }
        Block type = this.intermediaryId < BedrockPalette.UNKNOWN_ID ? BedrockPalette.customType(this.intermediaryId) : null;
        return type == null ? null : type.toString();
    }

    @Override
    public Boolean requiresCorrectToolForDrops(BoarPlayer player) {
        if (!this.isVanilla()) {
            return null;
        }
        BedrockBlockTable table = BedrockBlockTable.forProtocol(player.getSession().protocolVersion());
        int index = ownIndex(table, this.intermediaryId);
        return index < 0 ? null : table.requiresCorrectToolForDrops(index);
    }

    @Override
    public boolean hasBedrockMining(BoarPlayer player) {
        if (this.isVanilla()) {
            return ownIndex(BedrockBlockTable.forProtocol(player.getSession().protocolVersion()), this.intermediaryId) >= 0;
        }
        return this.intermediaryId < BedrockPalette.UNKNOWN_ID;
    }

    // The palette index of a shared ID in a protocol's table, or -1 when the player's version has no table or no block of that name
    private static int ownIndex(BedrockBlockTable table, int shared) {
        return table == null ? -1 : BedrockBlockUnion.get().fromShared(table.protocol(), shared);
    }

    @Override
    public boolean isReplaceable(BoarPlayer player) {
        if (this.isVanilla()) {
            return REPLACEABLE.get(this.intermediaryId);
        }
        return this.intermediaryId < BedrockPalette.UNKNOWN_ID && BedrockPalette.customReplaceable(this.intermediaryId);
    }

    @Override
    public List<Box> connectionCollisionOverride(BoarPlayer player, Vector3i pos) {
        return this.isVanilla() ? BedrockConnections.collisionOverride(player, this.intermediaryId, pos.getX(), pos.getY(), pos.getZ()) : null;
    }

    // Boar keeps friction in its state classes, not in the delegate, and asks them for the boxes at a position.
    private static final class CustomState extends VanillaBoarBlockState {
        CustomState(BedrockState delegate) {
            super(delegate);
        }

        @Override
        public float getFriction() {
            return BedrockPalette.customFriction(this.intermediaryId());
        }

        // A random offset moves the boxes as if the block stood that many blocks away.
        @Override
        public List<Box> findCollision(BoarPlayer player, Vector3i pos, Box playerAABB, boolean checkAAB) {
            CustomComponents.RandomOffset offset = BedrockPalette.customOffset(this.intermediaryId());
            if (offset == null) {
                return super.findCollision(player, pos, playerAABB, checkAAB);
            }
            return super.findCollision(player, pos.add(offset.blocks(pos.getX(), pos.getZ(), wideSeed(player))), playerAABB, checkAAB);
        }

        // BlockType::getCollisionShape (0x109e5a164) adds the offset itself, and not the whole blocks.
        @Override
        public Box collisionShape(BoarPlayer player, Vector3i pos) {
            Box around = BedrockPalette.customBoxAround(this.intermediaryId());
            if (around == null) {
                return null;
            }
            CustomComponents.RandomOffset offset = BedrockPalette.customOffset(this.intermediaryId());
            float[] moved = offset == null ? new float[3] : offset.at(pos.getX(), pos.getZ(), wideSeed(player));
            Box shape = around.offset(pos.getX() + moved[0], pos.getY() + moved[1], pos.getZ() + moved[2]);
            // The client skips a box without volume (VehicleUtils::calculateBlockFloorHeight 1089fbe1c).
            return shape.minX < shape.maxX && shape.minY < shape.maxY && shape.minZ < shape.maxZ ? shape : null;
        }

        private static boolean wideSeed(BoarPlayer player) {
            return player == null || player.getSession().wideRandomOffsetSeed();
        }

        // Boar's isSolid asks findCollision for the boxes at position 0, where a random offset would move them, so this asks for them in place.
        @Override
        public boolean isSolid(BoarPlayer player) {
            return new VanillaBoarBlockState(this.delegate()).isSolid(player);
        }
    }

    // The block of every state past the shared table that has no custom ID. Its hardness of 0 only tells Boar that it can be broken.
    private static final class UnknownBlock implements Block {
        @Override
        public boolean is(Block value) {
            return value == this;
        }

        @Override
        public boolean is(Reference<Block> reference) {
            return reference.find().map(this::is).orElse(false);
        }

        @Override
        public float destroyTime() {
            return 0;
        }

        @Override
        public BoarBlockState defaultBlockState(Vector3i position, int layer) {
            return create(BedrockPalette.UNKNOWN_ID, position, layer);
        }

        @Override
        public String toString() {
            return "unknown block";
        }
    }
}

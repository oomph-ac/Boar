package ac.boar.anticheat.compensated.cache.container.impl;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;

import java.util.EnumMap;
import java.util.Map;

// The client's PlayerUIContainer: the cursor and the input slots of every screen that has no container of its own.
public class PlayerUIContainerCache extends ContainerCache {
    public static final int SIZE = 54;
    public static final int CURSOR_SLOT = 0;
    public static final int CRAFTING_2X2_FIRST_SLOT = 28;
    public static final int CRAFTING_3X3_FIRST_SLOT = 32;
    // The client fills this slot itself when it crafts, and takes no server item for it.
    public static final int CREATED_OUTPUT_SLOT = 50;

    public PlayerUIContainerCache(final CompensatedInventory inventory) {
        super(inventory, (byte) ContainerId.UI, ContainerType.INVENTORY, null, -1L, 0, SIZE);
    }

    @Override
    public boolean holdsSlot(final int slot) {
        return slot != CREATED_OUTPUT_SLOT && super.holdsSlot(slot);
    }

    // The first and the last slot of each container type the client keeps here.
    private static final Map<ContainerSlotType, int[]> SLOTS = new EnumMap<>(ContainerSlotType.class);

    static {
        SLOTS.put(ContainerSlotType.CURSOR, new int[]{CURSOR_SLOT, CURSOR_SLOT});
        SLOTS.put(ContainerSlotType.ANVIL_INPUT, new int[]{1, 1});
        SLOTS.put(ContainerSlotType.ANVIL_MATERIAL, new int[]{2, 2});
        SLOTS.put(ContainerSlotType.STONECUTTER_INPUT, new int[]{3, 3});
        SLOTS.put(ContainerSlotType.TRADE2_INGREDIENT_1, new int[]{4, 4});
        SLOTS.put(ContainerSlotType.TRADE2_INGREDIENT_2, new int[]{5, 5});
        SLOTS.put(ContainerSlotType.TRADE_INGREDIENT_1, new int[]{6, 6});
        SLOTS.put(ContainerSlotType.TRADE_INGREDIENT_2, new int[]{7, 7});
        SLOTS.put(ContainerSlotType.MATERIAL_REDUCER_INPUT, new int[]{8, 8});
        SLOTS.put(ContainerSlotType.LOOM_INPUT, new int[]{9, 9});
        SLOTS.put(ContainerSlotType.LOOM_DYE, new int[]{10, 10});
        SLOTS.put(ContainerSlotType.LOOM_MATERIAL, new int[]{11, 11});
        SLOTS.put(ContainerSlotType.CARTOGRAPHY_INPUT, new int[]{12, 12});
        SLOTS.put(ContainerSlotType.CARTOGRAPHY_ADDITIONAL, new int[]{13, 13});
        SLOTS.put(ContainerSlotType.ENCHANTING_INPUT, new int[]{14, 14});
        SLOTS.put(ContainerSlotType.ENCHANTING_MATERIAL, new int[]{15, 15});
        SLOTS.put(ContainerSlotType.GRINDSTONE_INPUT, new int[]{16, 16});
        SLOTS.put(ContainerSlotType.GRINDSTONE_ADDITIONAL, new int[]{17, 17});
        SLOTS.put(ContainerSlotType.COMPOUND_CREATOR_INPUT, new int[]{18, 26});
        SLOTS.put(ContainerSlotType.BEACON_PAYMENT, new int[]{27, 27});
        SLOTS.put(ContainerSlotType.CRAFTING_INPUT, new int[]{CRAFTING_2X2_FIRST_SLOT, CRAFTING_3X3_FIRST_SLOT + 8});
        SLOTS.put(ContainerSlotType.MATERIAL_REDUCER_OUTPUT, new int[]{41, 49});
        SLOTS.put(ContainerSlotType.SMITHING_TABLE_INPUT, new int[]{51, 51});
        SLOTS.put(ContainerSlotType.SMITHING_TABLE_MATERIAL, new int[]{52, 52});
        SLOTS.put(ContainerSlotType.SMITHING_TABLE_TEMPLATE, new int[]{53, 53});
    }

    // Whether the client keeps this container type here.
    public static boolean keeps(final ContainerSlotType type) {
        return SLOTS.containsKey(type);
    }

    // The first slot of this container type here.
    public static int slotOf(final ContainerSlotType type) {
        return SLOTS.get(type)[0];
    }

    // Whether this slot belongs to this container type.
    public static boolean isSlotOf(final ContainerSlotType type, final int slot) {
        final int[] slots = SLOTS.get(type);
        return slots != null && slot >= slots[0] && slot <= slots[1];
    }

    // The number of items the client takes in an InventoryContent for this screen, or -1 when it takes none (the ContainerManagerModel's getItemCopies).
    public static int screenItemCount(final ContainerType type) {
        return switch (type) {
            case BEACON -> 1;
            case ENCHANTMENT, STONECUTTER -> 2;
            case ANVIL, CARTOGRAPHY, GRINDSTONE, SMITHING_TABLE, TRADE -> 3;
            case LOOM -> 4;
            default -> -1;
        };
    }
}

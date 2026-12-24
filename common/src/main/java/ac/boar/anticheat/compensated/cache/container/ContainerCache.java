package ac.boar.anticheat.compensated.cache.container;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.data.inventory.ItemCache;
import lombok.Getter;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

// The server's items of a container, under the items the client predicted for its item stack requests, as the client's SparseContainer.
public class ContainerCache {
    protected final CompensatedInventory inventory;

    @Getter
    private final byte id;
    @Getter
    private final ContainerType type;
    @Getter
    private final Vector3i blockPosition;
    @Getter
    private final long uniqueEntityId;

    private int containerSize;
    @Getter
    private final int offset;

    private ItemCache[] contents;

    // One prediction for each slot: a later request's prediction replaces an earlier one.
    private final Map<Integer, Prediction> predictions = new HashMap<>();

    private record Prediction(int requestId, ItemCache item) {
    }

    public ContainerCache(CompensatedInventory inventory, byte id, ContainerType type, Vector3i blockPosition, long uniqueEntityId) {
        this(inventory, id, type, blockPosition, uniqueEntityId, defaultOffset(type), defaultSize(type));
    }

    public ContainerCache(CompensatedInventory inventory, byte id, ContainerType type, Vector3i blockPosition, long uniqueEntityId, int offset, int containerSize) {
        this.inventory = inventory;
        this.id = id;
        this.type = type;
        this.blockPosition = blockPosition;
        this.uniqueEntityId = uniqueEntityId;
        this.offset = offset;
        this.containerSize = containerSize;

        // The client keeps the slots of a container with an offset in its UI container, at the offset.
        if (this.containerSize > 0 && this.offset == 0) {
            this.contents = new ItemCache[this.containerSize];
            Arrays.fill(this.contents, ItemCache.AIR);
        } else {
            this.contents = null;
        }
    }

    private static int defaultOffset(ContainerType type) {
        return switch (type) {
            case ENCHANTMENT -> 14;
            case LOOM -> 9;
            case WORKBENCH -> 32;
            case BEACON -> 27;
            case ANVIL -> 1;
            case STONECUTTER -> 3;
            case CARTOGRAPHY -> 12;
            case SMITHING_TABLE -> 51;
            case GRINDSTONE -> 16;
            case TRADE -> 4;
            default -> 0;
        };
    }

    private static int defaultSize(ContainerType type) {
        return switch (type) {
            case FURNACE, BLAST_FURNACE, SMOKER, LOOM, SMITHING_TABLE -> 3;
            case BREWING_STAND, HOPPER, MINECART_HOPPER -> 5;
            case DROPPER, DISPENSER, WORKBENCH, CRAFTER -> 9;
            case ENCHANTMENT, ANVIL, HORSE, CARTOGRAPHY, GRINDSTONE -> 2;
            case BEACON, STONECUTTER -> 1;
            case STRUCTURE_EDITOR, COMMAND_BLOCK -> 0;
            case MINECART_CHEST, CHEST_BOAT -> 26;
            case CONTAINER -> 56; // I'm just going to assume this is a 9x6, uhhh sucks for performance?
            case TRADE -> 2; //  Again, assuming this is 2
            default -> 36;
        };
    }

    public int getContainerSize() {
        return this.containerSize;
    }

    public boolean holdsSlot(final int slot) {
        return this.contents != null && slot >= 0 && slot < this.contents.length;
    }

    // Grows the container to hold the slots from 0 to slots - 1.
    public void ensureSlots(final int slots) {
        if (this.contents == null || slots <= this.contents.length) {
            return;
        }

        final ItemCache[] grown = new ItemCache[slots];
        Arrays.fill(grown, ItemCache.AIR);
        System.arraycopy(this.contents, 0, grown, 0, this.contents.length);

        this.contents = grown;
        this.containerSize = slots;
    }

    // The items the client sees, or null when the container has no slots.
    public ItemCache[] getContents() {
        if (this.contents == null) {
            return null;
        }

        final ItemCache[] items = new ItemCache[this.contents.length];
        for (int i = 0; i < items.length; i++) {
            items[i] = this.get(i);
        }
        return items;
    }

    // The client's item: its prediction for the slot if it has one, else the server's item. The returned item is shared: copy it before changing it.
    public ItemCache get(final int slot) {
        final Prediction prediction = this.predictions.get(slot);
        if (prediction != null) {
            return prediction.item();
        }
        return this.getBacking(slot);
    }

    // The server's item, which the client's own inventory and its movement see, since the client's predictions do not reach them.
    public ItemCache getBacking(final int slot) {
        ItemCache cache = this.contents[slot];
        return cache == null ? ItemCache.AIR : cache; // just in case.
    }

    public boolean hasPrediction(final int slot) {
        return this.predictions.containsKey(slot);
    }

    public boolean hasPrediction(final int requestId, final int slot) {
        final Prediction prediction = this.predictions.get(slot);
        return prediction != null && prediction.requestId() == requestId;
    }

    // Sets the server's item.
    public void set(final int slot, final ItemData raw) {
        // A click can name a bundle whose contents the server never sent.
        this.inventory.bundleOf(raw);
        this.set(slot, new ItemCache(raw));
    }

    public void set(final int slot, final ItemCache cache) {
        final ItemCache before = this.getBacking(slot);
        this.contents[slot] = cache;
        this.changed(slot, before, cache);
    }

    public void predict(final int requestId, final int slot, final ItemCache cache) {
        this.predictions.put(slot, new Prediction(requestId, cache));
    }

    // The server accepted the request: its item goes to the server's items, and the slot loses the request's prediction, but not a later request's.
    public void pushSlotPrediction(final int requestId, final int slot, final ItemCache cache) {
        this.set(slot, cache);
        if (this.hasPrediction(requestId, slot)) {
            this.predictions.remove(slot);
        }
    }

    public void clearAllPredictions(final int requestId) {
        this.predictions.values().removeIf(prediction -> prediction.requestId() == requestId);
    }

    // Called when the server's item of a slot changes.
    protected void changed(final int slot, final ItemCache before, final ItemCache after) {
    }
}

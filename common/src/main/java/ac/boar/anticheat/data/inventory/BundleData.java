package ac.boar.anticheat.data.inventory;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import lombok.Getter;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;

public final class BundleData {
    public static final int SIZE = 64;

    @Getter
    private final ContainerCache container;
    @Getter
    private final int bundleId;

    public BundleData(final CompensatedInventory inventory, final int bundleId) {
        this.container = new ContainerCache(inventory, (byte) ContainerId.CONTAINER_ID_REGISTRY, ContainerType.CONTAINER, null, -1L, 0, SIZE);
        this.bundleId = bundleId;
    }

    public ItemCache[] getContents() {
        return this.container.getContents();
    }

    // The item the slot holds once this item is added to it, or null if it cannot be added.
    public ItemCache itemAfterAdding(final int slot, final ItemCache cache) {
        final ItemCache current = this.container.get(slot);
        // Attempt to override an already occupied slot and not it is the same item... invalid!
        if (!current.getData().isNull() && !ItemTransactionValidator.validate(cache.getData(), current.getData())) {
            return null;
        }

        // Exceed the possible size.
        if (this.count() + cache.count() > 64) {
            return null;
        }

        if (current.getData().isNull()) {
            return cache.clone();
        }
        return current.clone().count(current.count() + cache.count());
    }

    public int count() {
        int count = 0;
        for (final ItemCache item : this.getContents()) {
            if (!item.isEmpty()) {
                count += item.count();
            }
        }
        return count;
    }
}

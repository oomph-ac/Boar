package ac.boar.anticheat.compensated.cache.container.impl;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.ItemCache;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

public class PlayerContainerCache extends ContainerCache {
    // For each slot whose item the client changed in a transaction since Boar last set it, the item the client changed it to.
    private final ItemData[] changedByClient = new ItemData[this.getContainerSize()];
    // The slots that a request Boar did not check may have changed since Boar last set their item.
    private final boolean[] unknownToBoar = new boolean[this.getContainerSize()];

    public PlayerContainerCache(final CompensatedInventory inventory) {
        super(inventory, (byte) ContainerId.INVENTORY, ContainerType.INVENTORY, null, -1L);
    }

    public ItemCache getHeldItemCache() {
        return this.getItemFromSlot(this.inventory.heldItemSlot);
    }

    public ItemData getHeldItemData() {
        return this.getItemFromSlot(this.inventory.heldItemSlot).getData();
    }

    public BoarItemStack getHeldItem() {
        return BoarItemStack.of(this.inventory.getPlayer().getSession(), this.getHeldItemData());
    }

    // The server's item, as the client's own inventory holds it.
    public ItemCache getItemFromSlot(final int slot) {
        if (slot < 0 || slot >= this.getContainerSize()) {
            return ItemCache.AIR;
        }

        return this.getBacking(slot);
    }

    public void markChangedByClient(final int slot, final ItemData item) {
        if (slot >= 0 && slot < this.changedByClient.length) {
            this.changedByClient[slot] = item;
        }
    }

    public ItemData getChangedByClient(final int slot) {
        return slot >= 0 && slot < this.changedByClient.length ? this.changedByClient[slot] : null;
    }

    public void markUnknownToBoar(final int slot) {
        if (slot >= 0 && slot < this.unknownToBoar.length) {
            this.unknownToBoar[slot] = true;
        }
    }

    public boolean isUnknownToBoar(final int slot) {
        return slot >= 0 && slot < this.unknownToBoar.length && this.unknownToBoar[slot];
    }

    @Override
    protected void changed(final int slot, final ItemCache before, final ItemCache after) {
        if (slot < this.changedByClient.length) {
            this.changedByClient[slot] = null;
            this.unknownToBoar[slot] = false;
        }
    }
}

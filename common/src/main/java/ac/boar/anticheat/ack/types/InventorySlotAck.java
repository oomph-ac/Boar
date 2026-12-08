package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

public record InventorySlotAck(int containerId, int slot, ItemData item, ItemData storageItem) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        player.compensatedInventory.countWrites(this.inventorySlots(), -1);
        PlayerInventoryPackets.applyInventorySlot(player, this);
    }

    @Override
    public void discard(BoarPlayer player) {
        player.compensatedInventory.countWrites(this.inventorySlots(), -1);
    }

    // The slots of the player's inventory that it writes.
    public int[] inventorySlots() {
        return this.containerId == ContainerId.INVENTORY ? new int[]{this.slot} : new int[0];
    }
}

package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

public record InventorySlotAck(int containerId, int slot, ItemData item, ItemData storageItem) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        PlayerInventoryPackets.applyInventorySlot(player, this);
    }
}

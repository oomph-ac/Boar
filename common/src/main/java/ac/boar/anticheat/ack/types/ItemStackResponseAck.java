package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponse;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponseSlot;

import java.util.List;

public record ItemStackResponseAck(List<ItemStackResponse> responses, int[] inventorySlots) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        player.compensatedInventory.countWrites(this.inventorySlots, -1);
        PlayerInventoryPackets.applyItemStackResponse(player, this);
    }

    @Override
    public void discard(BoarPlayer player) {
        player.compensatedInventory.countWrites(this.inventorySlots, -1);
    }

    // The slots of the player's inventory that these responses name.
    public static int[] inventorySlots(final List<ItemStackResponse> responses) {
        return responses.stream().flatMap(response -> response.getContainers().stream()).filter(container -> {
            final ContainerSlotType type = container.getContainerName() != null ? container.getContainerName().getContainer() : container.getContainer();
            return type == ContainerSlotType.HOTBAR || type == ContainerSlotType.INVENTORY || type == ContainerSlotType.HOTBAR_AND_INVENTORY;
        }).flatMap(container -> container.getItems().stream()).mapToInt(ItemStackResponseSlot::getSlot).toArray();
    }
}

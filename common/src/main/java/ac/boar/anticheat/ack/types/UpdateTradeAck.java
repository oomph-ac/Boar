package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;

public record UpdateTradeAck(byte containerId, ContainerType containerType, NbtMap offers, long traderUniqueEntityId) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        PlayerInventoryPackets.applyUpdateTrade(player, this);
    }
}

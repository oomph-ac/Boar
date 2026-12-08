package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.inventory.EnchantOptionData;

import java.util.List;

public record EnchantOptionsAck(List<EnchantOptionData> options) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        PlayerInventoryPackets.applyEnchantOptions(player, this);
    }
}

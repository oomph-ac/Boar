package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.player.BoarPlayer;

import java.util.Map;

// The trim patterns and materials the server sent, each by the name of its item.
public record TrimDataAck(Map<String, String> patterns, Map<String, String> materials) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        player.compensatedInventory.setTrimPatterns(this.patterns);
        player.compensatedInventory.setTrimMaterials(this.materials);
    }
}

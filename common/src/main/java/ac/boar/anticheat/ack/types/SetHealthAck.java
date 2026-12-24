package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.player.BoarPlayer;

public record SetHealthAck(int health) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        player.attributes.get(Attribute.HEALTH).setValue(this.health);
        player.sleep.stopIfDead();
    }
}

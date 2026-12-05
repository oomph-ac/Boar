package ac.boar.anticheat.check.api.impl;

import ac.boar.anticheat.check.api.Check;
import ac.boar.protocol.BoarPacketContext;

public interface PacketCheck extends Check {
    default void onPacketSend(final BoarPacketContext context) {
    }

    default void onPacketReceived(final BoarPacketContext context) {
    }

    default void cancel(final BoarPacketContext context) {
        context.cancel(this.getClass().getSimpleName());
    }
}

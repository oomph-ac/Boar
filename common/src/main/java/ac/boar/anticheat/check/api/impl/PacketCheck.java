package ac.boar.anticheat.check.api.impl;

import ac.boar.anticheat.check.api.Check;
import ac.boar.protocol.BoarPacketContext;

public interface PacketCheck extends Check {
    default void onPacketSend(final BoarPacketContext context) {
    }

    default void onPacketReceived(final BoarPacketContext context) {
    }

    // A check that may write to a packet makes each packet it sees count as modified.
    default boolean readsOnly() {
        return false;
    }

    default void cancel(final BoarPacketContext context) {
        context.cancel(this.getClass().getSimpleName());
    }
}

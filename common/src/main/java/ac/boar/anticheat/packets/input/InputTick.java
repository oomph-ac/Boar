package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.check.impl.reach.Reach;
import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.MovementSnapshotComponent;
import ac.boar.anticheat.prediction.PredictionRunner;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

// What the tick of one input works on.
final class InputTick {
    final BoarPlayer player;
    final PlayerAuthInputPacket packet;
    final Prediction prediction;
    final Reach reach;
    ClientClaim claim;
    // Set when the input takes the path of the ordinary prediction, with the state it starts from.
    MovementSnapshotComponent start;
    PredictionRunner runner;
    Runnable rerun;
    boolean claimedVelocity;

    InputTick(final BoarPlayer player, final PlayerAuthInputPacket packet, final Prediction prediction, final Reach reach) {
        this.player = player;
        this.packet = packet;
        this.prediction = prediction;
        this.reach = reach;
    }

    // The server does not get a start or a stop that the client could not make.
    void refuse(final PlayerAuthInputData flag) {
        if (!this.player.disableMitigations()) {
            this.packet.getInputData().remove(flag);
        }
    }
}

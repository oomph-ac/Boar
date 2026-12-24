package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.check.impl.reach.Reach;
import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.MovementSnapshotComponent;
import ac.boar.anticheat.prediction.PredictionRunner;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

import java.util.EnumSet;
import java.util.Set;

// What the tick of one input works on.
final class InputTick {
    final BoarPlayer player;
    final PlayerAuthInputPacket packet;
    final Prediction prediction;
    final Reach reach;
    ClientClaim claim;
    // The starts and stops of this input that the client could not make. The server does not get them.
    final Set<PlayerAuthInputData> refused = EnumSet.noneOf(PlayerAuthInputData.class);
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

    void refuse(final PlayerAuthInputData flag) {
        if (!this.player.disableMitigations()) {
            this.refused.add(flag);
        }
    }
}

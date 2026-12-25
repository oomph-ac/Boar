package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.check.impl.reach.Reach;
import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.MovementSnapshotComponent;
import ac.boar.anticheat.prediction.PredictionRunner;
import ac.boar.anticheat.prediction.engine.base.PredictionEngine;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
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

    // Whether the player's box touches water, with lava or not.
    boolean waterFound;
    // The move keys after the slowdowns of the tick
    Vec3 moveVector;
    // The FrictionModifierOverrideComponent of this tick, from the vertical flight control, or null
    Float frictionOverride;
    // The player's box and height before it travels
    Box startBox;
    float startY;
    PredictionEngine engine;
    BounceGravityCorrection bounceCorrection;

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

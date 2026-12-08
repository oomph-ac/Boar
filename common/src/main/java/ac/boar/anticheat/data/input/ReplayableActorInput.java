package ac.boar.anticheat.data.input;

import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

// What the client sent for one tick: its input flags, its move vectors and its rotation. Named after History::ReplayableActorInput, of which it holds only the move input (capture 105bc19e0) and the rotation (capture 105bc1aa0).
// moveVector is the raw vector clamped and normalised, before the slowdowns of the tick, or zero when the player cannot move.
public record ReplayableActorInput(Set<PlayerAuthInputData> inputData, Vector2f rawMoveVector, Vec3 moveVector, Vector3f rotation, Vector2f interactRotation, InputMode inputMode) {
    public static final ReplayableActorInput NONE = new ReplayableActorInput(EnumSet.noneOf(PlayerAuthInputData.class), Vector2f.ZERO, Vec3.ZERO, Vector3f.ZERO, Vector2f.ZERO, InputMode.UNDEFINED);

    public ReplayableActorInput {
        inputData = Collections.unmodifiableSet(inputData.isEmpty() ? EnumSet.noneOf(PlayerAuthInputData.class) : EnumSet.copyOf(inputData));
    }

    public boolean has(final PlayerAuthInputData data) {
        return this.inputData.contains(data);
    }

    // Vec3 can be changed in place, so readers get a copy.
    @Override
    public Vec3 moveVector() {
        return this.moveVector.clone();
    }
}

package ac.boar.anticheat.prediction;

import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.input.PredictionData;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.Vector;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

// The fields of the player that the tick writes and that no component holds yet, as part of a MovementSnapshotComponent.
public final class PlayerFieldSnapshot {
    private final float nativeOriginY;
    private final boolean boxFromPosition;

    private final Vec3 lastTickFinalVelocity;
    private final Vector certainVelocity, bestPossibility;
    private final PredictionData predictionResult;
    private final Vec3 beforeCollision, afterCollision;
    private final boolean edgeBackedOffX, edgeBackedOffZ;

    private final Fluid selectedFluid;
    private final Map<Fluid, Float> fluidHeight;

    private final BoarBlockState inBlockState;
    private final Vector3i cachedOnPos;
    private final boolean scaffoldDescend;

    private final int ticksSinceCanSlowdown;
    private final boolean prevUsingItemFlag;
    private final long lastItemUseStateChangeTick;

    private final boolean dirtyRiptide, dirtySpinStop, thisTickSpinAttack;
    private final int autoSpinAttackTicks;
    private final ItemData riptideItem;

    PlayerFieldSnapshot(final BoarPlayer player) {
        this.nativeOriginY = player.nativeOriginY;
        this.boxFromPosition = player.boxFromPosition;

        this.lastTickFinalVelocity = player.lastTickFinalVelocity.clone();
        this.certainVelocity = player.certainVelocity;
        this.bestPossibility = player.bestPossibility;
        this.predictionResult = player.predictionResult;
        this.beforeCollision = player.beforeCollision.clone();
        this.afterCollision = player.afterCollision.clone();
        this.edgeBackedOffX = player.edgeBackedOffX;
        this.edgeBackedOffZ = player.edgeBackedOffZ;

        this.selectedFluid = player.selectedFluid;
        this.fluidHeight = new HashMap<>(player.fluidHeight);

        this.inBlockState = player.inBlockState;
        this.cachedOnPos = player.cachedOnPos;
        this.scaffoldDescend = player.scaffoldDescend;

        this.ticksSinceCanSlowdown = player.ticksSinceCanSlowdown;
        this.prevUsingItemFlag = player.prevUsingItemFlag;
        this.lastItemUseStateChangeTick = player.lastItemUseStateChangeTick;

        this.dirtyRiptide = player.dirtyRiptide;
        this.dirtySpinStop = player.dirtySpinStop;
        this.thisTickSpinAttack = player.thisTickSpinAttack;
        this.autoSpinAttackTicks = player.autoSpinAttackTicks;
        this.riptideItem = player.riptideItem;
    }

    // Copies the vectors and the map again on every call, so the same snapshot can be put back more than once.
    void unpack(final BoarPlayer player) {
        player.nativeOriginY = this.nativeOriginY;
        player.boxFromPosition = this.boxFromPosition;

        player.lastTickFinalVelocity = this.lastTickFinalVelocity.clone();
        player.certainVelocity = this.certainVelocity;
        player.bestPossibility = this.bestPossibility;
        player.predictionResult = this.predictionResult;
        player.beforeCollision = this.beforeCollision.clone();
        player.afterCollision = this.afterCollision.clone();
        player.edgeBackedOffX = this.edgeBackedOffX;
        player.edgeBackedOffZ = this.edgeBackedOffZ;

        player.selectedFluid = this.selectedFluid;
        player.fluidHeight.clear();
        player.fluidHeight.putAll(this.fluidHeight);

        player.inBlockState = this.inBlockState;
        player.cachedOnPos = this.cachedOnPos;
        player.scaffoldDescend = this.scaffoldDescend;

        player.ticksSinceCanSlowdown = this.ticksSinceCanSlowdown;
        player.prevUsingItemFlag = this.prevUsingItemFlag;
        player.lastItemUseStateChangeTick = this.lastItemUseStateChangeTick;

        player.dirtyRiptide = this.dirtyRiptide;
        player.dirtySpinStop = this.dirtySpinStop;
        player.thisTickSpinAttack = this.thisTickSpinAttack;
        player.autoSpinAttackTicks = this.autoSpinAttackTicks;
        player.riptideItem = this.riptideItem;
    }

    public float nativeOriginY() {
        return this.nativeOriginY;
    }

    public Vec3 lastTickFinalVelocity() {
        return this.lastTickFinalVelocity.clone();
    }

    public Vector certainVelocity() {
        return this.certainVelocity;
    }

    public Map<Fluid, Float> fluidHeight() {
        final Map<Fluid, Float> fluidHeight = new EnumMap<>(Fluid.class);
        fluidHeight.putAll(this.fluidHeight);
        return fluidHeight;
    }
}

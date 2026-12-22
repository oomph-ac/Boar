package ac.boar.anticheat.util;

import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.data.input.ReplayableActorInput;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.prediction.MovementSnapshotComponent;
import ac.boar.anticheat.prediction.PlayerFieldSnapshot;
import ac.boar.anticheat.prediction.engine.data.Vector;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.InputMode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Records what the movement prediction does on each tick.
 *
 * <p>The trace collects log lines into a buffer for the current tick. When a new tick starts,
 * the old buffer moves into a small history. The history keeps the last {@link #HISTORY_TICKS}
 * ticks. Nothing is written to the log during normal play.
 *
 * <p>When the prediction fails hard enough to send a correction, {@link #dump(String)} builds
 * one text block with the full history and the failing tick, and {@link #flush(String)} writes
 * that block to the log. This gives the data needed to re-create the failure: the client input,
 * the start state, and each step of the simulation.
 */
public final class MovementTrace {
    private static final int HISTORY_TICKS = 10;

    private final BoarPlayer player;
    // Each entry is a line, or the TickStart that opens a tick.
    private final ArrayDeque<List<Object>> history = new ArrayDeque<>(HISTORY_TICKS);
    private List<Object> current = new ArrayList<>();

    public MovementTrace(final BoarPlayer player) {
        this.player = player;
    }

    /**
     * Starts a new tick. Moves the lines of the previous tick into the history,
     * then keeps a copy of the state the prediction starts from.
     */
    public void begin() {
        if (!this.current.isEmpty()) {
            if (this.history.size() >= HISTORY_TICKS) {
                this.history.removeFirst();
            }
            this.history.addLast(this.current);
            this.current = new ArrayList<>();
        }

        this.current.add(new TickStart(this.player));
    }

    /** Adds one line to the buffer of the current tick. */
    public void log(final String line) {
        this.current.add(line);
    }

    /**
     * Builds the full trace text: the reason, the retained history, and the current tick.
     * Clears the history afterwards. The current tick keeps collecting lines until the next
     * {@link #begin()} call, so steps after the failure still get recorded.
     */
    public String dump(final String reason) {
        final StringBuilder out = new StringBuilder(4096);
        out.append(reason);

        int age = this.history.size();
        for (final List<Object> tickLines : this.history) {
            out.append("\n--- tick history (-").append(age--).append(") ---");
            for (final Object line : tickLines) {
                out.append("\n  ").append(line);
            }
        }

        out.append("\n--- failing tick ---");
        for (final Object line : this.current) {
            out.append("\n  ").append(line);
        }

        this.history.clear();
        return out.toString();
    }

    /** Writes the trace to the log as one message. */
    public void flush(final String reason) {
        // Write without the debug-mode gate. A flush only happens on a failure, and that is
        // exactly the data we need to re-create the problem.
        Boar.getInstance().getPlatform().logger().warn(
                "[movement-trace] " + player.getSession().name() + ": " + this.dump(reason));
    }

    // The state of the player at the start of a tick, held as copies and numbers, since the tick changes most of these values in place. Written out only when the trace is dumped.
    private static final class TickStart {
        private final long tick, simulationFrame;
        private final ClientClaim claim, prevClaim;
        private final float yaw, pitch;
        private final MovementSnapshotComponent state;
        private final Vec3 position, prevPosition, velocity;
        private final float nativeOriginY;
        private final boolean horizontalCollision, verticalCollision;
        private final ReplayableActorInput input;
        private final InputMode inputMode;
        private final GameType gameType;
        private final boolean flying, wasFlying;
        private final Set<Ability> abilities;
        private final List<EffectCopy> effects = new ArrayList<>();
        // Null when the player has no movement attribute yet, as right after login.
        private final Float speed;
        private final int glideBoostTicks;
        private final float swimAmount;
        private final int ticksSinceCrawling, ticksSinceCanSlowdown, autoSpinAttackTicks, sinceLoadingScreen;
        private final boolean teleporting, pendingCorrection, correctionCooldown, insideUnloadedChunk, inLoadingScreen, dead, riding;

        private TickStart(final BoarPlayer player) {
            this.tick = player.tick;
            this.simulationFrame = player.simulationFrame;
            this.claim = player.claim.copy();
            this.prevClaim = player.prevClaim.copy();
            this.yaw = player.actorRotation.yaw;
            this.pitch = player.actorRotation.pitch;
            this.state = MovementSnapshotComponent.extract(player);
            final MovingBody body = player.judged();
            this.position = body.position().clone();
            this.prevPosition = body.prevPosition().clone();
            this.velocity = body.velocity().clone();
            this.nativeOriginY = body.nativeOriginY();
            this.horizontalCollision = body.hasHorizontalCollision();
            this.verticalCollision = body.hasVerticalCollision();
            this.input = player.input;
            this.inputMode = player.inputMode;
            this.gameType = player.actorGameType.gameType;
            this.flying = player.abilities.isFlying();
            this.wasFlying = player.abilities.isWasFlying();
            this.abilities = player.abilities.abilities.isEmpty() ? EnumSet.noneOf(Ability.class) : EnumSet.copyOf(player.abilities.abilities);
            for (final Map.Entry<Effect, StatusEffect> entry : player.mobEffects.activeEffects.entrySet()) {
                this.effects.add(new EffectCopy(entry.getKey(), entry.getValue().getAmplifier(), entry.getValue().getDuration()));
            }
            this.speed = player.attributes.attributes.get(Attribute.MOVEMENT.getIdentifier()) == null ? null : player.getSpeed();
            this.glideBoostTicks = player.movementEffects.glideBoostTicks;
            this.swimAmount = player.swimAmount.swimAmount;
            this.ticksSinceCrawling = player.ticksSinceCrawling;
            this.ticksSinceCanSlowdown = player.ticksSinceCanSlowdown;
            this.autoSpinAttackTicks = player.autoSpinAttackTicks;
            this.sinceLoadingScreen = player.sinceLoadingScreen;
            this.teleporting = player.getTeleportUtil().isTeleporting();
            this.pendingCorrection = player.getTeleportUtil().hasPendingCorrection();
            this.correctionCooldown = player.getTeleportUtil().isCorrectionCooldown();
            this.insideUnloadedChunk = player.insideUnloadedChunk;
            this.inLoadingScreen = player.inLoadingScreen;
            this.dead = player.dead;
            this.riding = player.getVehicleData() != null;
        }

        @Override
        public String toString() {
            final PlayerFieldSnapshot fields = this.state.fields();
            final Vector certainVelocity = fields.certainVelocity();
            final Box box = this.state.boundingBox();
            return String.join("\n  ",
                    "tick=" + this.tick + " simFrame=" + this.simulationFrame,
                    "client: pos=" + this.claim.position() + " prevPos=" + this.prevClaim.position()
                            + " claimedDelta=" + this.claim.delta() + " analogMotion=" + this.claim.motion()
                            + " yaw=" + this.yaw + " pitch=" + this.pitch,
                    "server: pos=" + this.position + " prevPos=" + this.prevPosition
                            + " nativeOriginY=" + this.nativeOriginY + " claimedNativeOriginY=" + this.claim.nativeOriginY()
                            + " vel=" + this.velocity + " lastTickFinalVel=" + fields.lastTickFinalVelocity()
                            + " certainVel=" + (certainVelocity == null ? "none" : certainVelocity.getType() + ":" + certainVelocity.getVelocity()),
                    "state: onGround=" + this.state.hasFlag(OnGroundFlagComponent.TYPE) + " hColl=" + this.horizontalCollision
                            + " vColl=" + this.verticalCollision + " touchingWater=" + this.state.hasFlag(WasInWaterFlagComponent.TYPE)
                            + " fluidHeights=" + fields.fluidHeight()
                            + " stuckMul=" + this.state.stuckSpeedMultiplier() + " consecutivelyPenetrated=" + this.state.consecutivelyPenetrated(),
                    "input: vec=" + this.input.moveVector() + " data=" + this.input.inputData()
                            + " inputMode=" + this.inputMode + " gameType=" + this.gameType,
                    "flags: " + this.state.actorFlags() + " flying=" + this.flying + " wasFlying=" + this.wasFlying + " abilities=" + this.abilities,
                    "effects: " + (this.effects.isEmpty() ? "none" : this.effects.stream().map(EffectCopy::toString).collect(Collectors.joining(", ")))
                            + " speedAttr=" + (this.speed == null ? "unknown" : String.valueOf(this.speed)),
                    "counters: glideBoost=" + this.glideBoostTicks + " swimAmount=" + this.swimAmount
                            + " sinceCrawl=" + this.ticksSinceCrawling + " sinceCanSlowdown=" + this.ticksSinceCanSlowdown
                            + " autoSpin=" + this.autoSpinAttackTicks + " sinceLoadingScreen=" + this.sinceLoadingScreen,
                    "world: teleporting=" + this.teleporting + " pendingCorrection=" + this.pendingCorrection + " correctionCooldown=" + this.correctionCooldown
                            + " unloadedChunk=" + this.insideUnloadedChunk + " inLoadingScreen=" + this.inLoadingScreen + " dead=" + this.dead
                            + " vehicle=" + this.riding + " box=[" + box.minX + "," + box.minY + "," + box.minZ + " -> " + box.maxX + "," + box.maxY + "," + box.maxZ + "]");
        }
    }

    private record EffectCopy(Effect effect, int amplifier, int duration) {
        @Override
        public String toString() {
            return this.effect + "(amp=" + this.amplifier + ", dur=" + this.duration + ")";
        }
    }
}

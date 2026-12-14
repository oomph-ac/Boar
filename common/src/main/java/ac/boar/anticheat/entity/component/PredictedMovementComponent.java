package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;
import ac.boar.anticheat.prediction.vehicle.FollowerEnvelope;
import ac.boar.anticheat.prediction.vehicle.PositionSet;

// The server moves of a remote actor that is not a player, and the places the client can show the actor at (PredictedMovementComponent::tickNextPosition
// 0x1047ff9f0).
public final class PredictedMovementComponent {
    public static final TypeInfo<PredictedMovementComponent> TYPE = TypeInfo.of(PredictedMovementComponent.class);

    // The sets run on a clock of the player's inputs, a tick apart. The client answers a move after the frame that handled it, on the stream that carries its
    // inputs, so a move whose answer came after input j reached the client at most a frame before tick j, and before tick j + 1. The cap covers that frame
    // and ticks running a frame late; longer frames are not covered.
    public static final long JITTER_CAP_NS = 25_000_000L;
    private static final long TICK_NS = 50_000_000L;
    private static final int LERP_STEPS = 3;
    // Ticks until no lookup can reach a move: the longest delay, the jitter cap, the answer's tick and the 3 lerp steps.
    private static final int HISTORY_TICKS = (int) ((FollowerEnvelope.MAX_DELAY_MS * 1_000_000L + JITTER_CAP_NS) / TICK_NS) + 1 + LERP_STEPS;
    // The longest the late guard keeps the set untrusted while it still reaches back past the guard's place.
    private static final int GUARD_TICKS = 3 * HISTORY_TICKS;
    // An answer that waits longer than this is taken as held, not as latency: the client may show the actor further ahead than its answers say.
    private static final long HELD_ANSWER_NS = 1_000_000_000L;
    // Moves answered after the same input but sent further apart than this: the client may have had the first long before that input.
    private static final long BATCH_SPAN_NS = 2 * TICK_NS + 2 * JITTER_CAP_NS;
    // How far the set may still reach back past a guard's place.
    private static final float GUARD_SLACK = 0.1F;
    // Ticks the set is not trusted after a tick Boar skipped, a clock slip or a late guard's end: the old shown set still weighs (2/3)^n in the blend,
    // and 10 ticks leave less than 2 percent of it.
    private static final int SETTLE_TICKS = 10;
    // An input this much later than the earliest any input came for its tick slips the clock: the client skipped ticks or held its inputs.
    private static final long CLOCK_SLIP_NS = 150_000_000L;
    // A move longer than JUMP_MIN counts as a teleport, with or without the flag: the client glides across it all the same
    // (SpatialActorNetworkData::handleServerData 0x1052a27d8 adds it to the history either way). On the ground the client's target is the move itself, so it
    // glides the whole jump whatever the time since the move before. Off the ground the move must also be longer than JUMP_PER_TICK per tick since the move
    // before, about a knockback's speed.
    private static final float JUMP_PER_TICK = 0.6F, JUMP_MIN = 2.0F;

    private final FollowerEnvelope envelope;
    private float latestX, latestY, latestZ;
    private long latestSentNs;
    // Server moves since the spawn or since the last teleport.
    private int moves;
    private int untrustedTicks;
    // The client blends across a teleport from where the actor was. The set is not trusted while it still reaches back along the jump.
    private final Guard teleport = new Guard();
    // Held answers and answers released together stamp old moves late. The set is not trusted while it still reaches back to those moves.
    private final Guard late = new Guard();
    private boolean holding;
    private float holdFromX, holdFromY, holdFromZ;
    // The input the last move's answer came after, and when we sent the first move answered after it.
    private long batchTick = Long.MIN_VALUE, batchFirstSentNs;
    private float batchFromX, batchFromY, batchFromZ;
    private long lastTick = Long.MIN_VALUE;

    // A place, the direction back from it to where the actor was before, and the ticks it can still matter.
    private static final class Guard {
        float x, y, z, backX, backY, backZ;
        int ticks;
        boolean behind;

        void set(final float x, final float y, final float z, final float fromX, final float fromY, final float fromZ, final int ticks) {
            final float dx = fromX - x, dy = fromY - y, dz = fromZ - z;
            final float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            this.x = x;
            this.y = y;
            this.z = z;
            this.backX = length == 0 ? 0 : dx / length;
            this.backY = length == 0 ? 0 : dy / length;
            this.backZ = length == 0 ? 0 : dz / length;
            this.ticks = ticks;
        }

        boolean reachedBehind(final PositionSet set) {
            final float place = this.x * this.backX + this.y * this.backY + this.z * this.backZ;
            return this.ticks > 0 && set.support(this.backX, this.backY, this.backZ) - place > GUARD_SLACK;
        }

        // True on the tick the guard stops holding the set back: the set no longer reaches back past the place, or the guard's ticks ran out.
        boolean released(final PositionSet set) {
            final boolean behind = this.reachedBehind(set);
            final boolean released = this.behind && !behind;
            this.behind = behind;
            return released;
        }
    }

    // The player's input clock: arrival time minus tick time, least since the last slip.
    public static final class InputClock {
        private long offsetNs = Long.MAX_VALUE;

        // True when this input slips the clock.
        public boolean slipped(final long arrivalNs, final long tick) {
            final long offsetNs = arrivalNs - tick * TICK_NS;
            this.offsetNs = Math.min(this.offsetNs, offsetNs);
            if (offsetNs - this.offsetNs > CLOCK_SLIP_NS) {
                this.offsetNs = offsetNs;
                return true;
            }
            return false;
        }
    }

    public PredictedMovementComponent(final long sentNs, final float x, final float y, final float z, final float yaw) {
        this.envelope = new FollowerEnvelope(sentNs, x, y, z, yaw, true);
        this.latestSentNs = sentNs;
        this.latestX = x;
        this.latestY = y;
        this.latestZ = z;
    }

    public FollowerEnvelope envelope() {
        return this.envelope;
    }

    // sentNs: when we sent the move. answerTick: the input before the client's answer to the latency packet behind it.
    public void addMove(final long sentNs, final long answerTick, final float x, final float y, final float z, final float yaw, final boolean onGround,
            final boolean teleport) {
        if (answerTick != this.batchTick) {
            this.batchTick = answerTick;
            this.batchFirstSentNs = sentNs;
            this.batchFromX = this.latestX;
            this.batchFromY = this.latestY;
            this.batchFromZ = this.latestZ;
        } else if (sentNs - this.batchFirstSentNs > BATCH_SPAN_NS) {
            this.untrustedTicks = Math.max(this.untrustedTicks, HISTORY_TICKS);
            this.late.set(x, y, z, this.batchFromX, this.batchFromY, this.batchFromZ, GUARD_TICKS);
        }
        this.envelope.addMove(sentNs, answerTick * TICK_NS - JITTER_CAP_NS, (answerTick + 1) * TICK_NS + JITTER_CAP_NS, x, y, z, yaw, onGround);
        final float dx = x - this.latestX, dy = y - this.latestY, dz = z - this.latestZ;
        final float jump = onGround ? JUMP_MIN : Math.max(JUMP_MIN, JUMP_PER_TICK * ((sentNs - this.latestSentNs) / TICK_NS));
        if (teleport || dx * dx + dy * dy + dz * dz > jump * jump) {
            this.teleport.set(x, y, z, this.latestX, this.latestY, this.latestZ, HISTORY_TICKS + 1);
            this.moves = 0;
        }
        this.latestX = x;
        this.latestY = y;
        this.latestZ = z;
        this.latestSentNs = sentNs;
        this.moves++;
    }

    public void addMotion(final long sentNs, final long answerTick, final boolean onGround) {
        this.envelope.addMotion(sentNs, answerTick * TICK_NS - JITTER_CAP_NS, (answerTick + 1) * TICK_NS + JITTER_CAP_NS, onGround);
    }

    // The set is not trusted for HISTORY_TICKS from now.
    public void distrust() {
        this.untrustedTicks = Math.max(this.untrustedTicks, HISTORY_TICKS);
    }

    // One client tick, the input's, with how long its oldest unanswered latency packet had waited by then. clockSlipped: the input slipped the clock.
    // A tick Boar skipped makes the set a box around everything since. Held answers leave the set untrusted for HISTORY_TICKS after they
    // end, and then while it still reaches back to the moves from before they ended.
    public void tick(final long answerWaitNs, final long tick, final boolean clockSlipped) {
        final long nowNs = tick * TICK_NS;
        if (this.lastTick != Long.MIN_VALUE && this.lastTick != tick - 1) {
            this.untrustedTicks = Math.max(this.untrustedTicks, SETTLE_TICKS);
        }
        if (clockSlipped) {
            // A move from before the slip can be picked until the longest delay, its answer's tick and the lerp steps have passed.
            final int pickable = (int) ((this.envelope.longestDelayMs() * 1_000_000L + TICK_NS - 1) / TICK_NS) + 1 + LERP_STEPS;
            this.untrustedTicks = Math.max(this.untrustedTicks, Math.max(SETTLE_TICKS, pickable));
        }
        if (this.lastTick != Long.MIN_VALUE && this.lastTick != tick - 1) {
            this.envelope.resync(nowNs, nowNs);
        }
        if (answerWaitNs > HELD_ANSWER_NS) {
            if (!this.holding) {
                this.holding = true;
                this.holdFromX = this.latestX;
                this.holdFromY = this.latestY;
                this.holdFromZ = this.latestZ;
            }
            this.untrustedTicks = Math.max(this.untrustedTicks, HISTORY_TICKS);
        } else if (this.holding) {
            this.holding = false;
            this.late.set(this.latestX, this.latestY, this.latestZ, this.holdFromX, this.holdFromY, this.holdFromZ, GUARD_TICKS);
        }
        if (this.untrustedTicks > 0) {
            this.untrustedTicks--;
        }
        if (this.teleport.ticks > 0) {
            this.teleport.ticks--;
        }
        if (this.late.ticks > 0) {
            this.late.ticks--;
        }
        this.envelope.tick(nowNs, nowNs);
        // The set stopped reaching back past where the actor was when the late answers ended, and for a few ticks after that it still reaches back
        // further than the client's.
        if (this.late.released(this.envelope.shownSet())) {
            this.untrustedTicks = Math.max(this.untrustedTicks, SETTLE_TICKS);
        }
        this.lastTick = tick;
    }

    public float latestMoveDistanceSquared(final float x, final float y, final float z) {
        final float dx = this.latestX - x, dy = this.latestY - y, dz = this.latestZ - z;
        return dx * dx + dy * dy + dz * dz;
    }

    // True when this tick's set is from this input: the component was ticked for it.
    public boolean ticked(final long tick) {
        return this.lastTick == tick;
    }

    // Why the shown set of this tick is no limit, or null when it is one.
    public String untrustedReason(final long tick) {
        if (this.lastTick != tick) {
            return "unticked";
        }
        if (this.moves < 2) {
            return "few-moves";
        }
        if (this.teleport.reachedBehind(this.envelope.shownSet())) {
            return "teleport";
        }
        if (this.untrustedTicks > 0 || this.holding || this.late.reachedBehind(this.envelope.shownSet())) {
            return "settling";
        }
        return null;
    }
}

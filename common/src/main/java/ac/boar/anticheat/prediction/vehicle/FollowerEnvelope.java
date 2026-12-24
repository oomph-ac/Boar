package ac.boar.anticheat.prediction.vehicle;

import ac.boar.anticheat.util.MathUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * Every place (and yaw) the client can be showing an actor the server moves, as a set. Checks use this set as their limit.
 * <p>
 * Why a set: the client shows the actor a little in the past, on a clock we never see. So we run the client's interpolation for every timing our send
 * and arrival times allow.
 * The set can be bigger than what the client shows. It holds every place the client shows while the client's stamps and clock are inside the two
 * windows below and its time between moves is ours, but for the picks not covered below.
 * Downlink jitter changes the client's time between moves.
 * <p>
 * Client model (PredictedMovementComponent::tickNextPosition 0x1047ff9f0, HistoryCache::addHistory 0x1047fef70):
 * - Each server move is an entry, stamped with the client's clock when the packet arrived (LegacyClientNetworkHandler::handle 0x1030d5cc0).
 * - Each tick: delay = 100 ms * clamp(smoothed time between moves / 50 ms, 1, 8). lookup = now - delay, but no earlier than the stamp of its last
 *   lower entry.
 * - The target is the point on the entry line at the lookup time (the newer entry itself when it is on the ground).
 * - The client drops the entries before its last lower entry, and that one too when the pick reached its upper entry. With no entry at or before the
 *   lookup it takes its last lower entry when that one's stamp is before the lookup, or else the two entries it holds when it holds two, or picks
 *   nothing. With no entry after the lower one it takes the first two entries it holds, or picks nothing.
 * - The shown position moves 1/3 of the way to the target (1/remaining when no new target was picked).
 * <p>
 * The two windows, in our own nanoTime (the client's clock is assumed to be ours plus a fixed offset):
 * - An entry's stamp: from when we sent the move, to when the reply to the next latency packet reached us.
 *   The client handles the move before it answers that latency packet.
 * - The client's "now" for input k: from when we sent the newest latency packet whose reply came before input k (LatencyUtil.nowLowerBoundNs),
 *   to when input k reached us. The client handles packets after a frame's ticks (Minecraft::update 0x108ca1f94),
 *   so that reply was handled in an earlier frame.
 * With send periods (sendPeriods), the caller gives both windows on a clock of its own, and the time between moves is the time between our sends.
 * Not covered: the clocks drifting apart over a few seconds, a client that handles packets out of order, and two of the client's picks off the
 * ground after a pick reached its upper entry: the pair again, with the lookup between the two stamps, and the two entries it holds, with the lookup
 * not past the first stamp. Both targets lie behind the reached entry, which the set takes as that client's target, so the client can show the actor
 * outside the set. Also a client under 20 fps, or with a frame stall near its delay: it handles entries after its next frame's ticks, stamped when they
 * came, so it can walk through them and fall behind without limit while entries come faster than one a tick.
 */
public final class FollowerEnvelope {
    public static final long MAX_DELAY_MS = 800;
    private static final long BASE_DELAY_MS = 100;
    // Before any latency reply came back we have no lower limit for the client's "now". We then use 1 second before the input arrived,
    // and mark the result as assumed (assumedNow). Checks do not trust an assumed set.
    private static final long ASSUMED_NOW_SPAN_NS = 1_000_000_000L;

    private static final class Entry {
        long sequence, loNs, hiNs;
        float x, y, z, yaw;
        boolean onGround, validStart, move, first;
    }

    // One pick of the client's entry pair.
    // keeps: the timing picks nothing new and keeps its old target and the steps it had left. Its old target is point, or unknown when point is null.
    // settled: its target is the last entry, and it picks nothing more until a new entry comes.
    // twoHeld: some client picks the last two entries as a pair, the two it holds. ahead: and targets the last one, which is on the ground.
    // pastLast: the lookup is past the last entry.
    private record Pick(Entry lower, Entry upper, float[] point, float alpha, boolean keeps, boolean settled, boolean twoHeld, boolean ahead,
                        boolean pastLast) {
        Pick(final Entry lower, final Entry upper, final float[] point, final float alpha, final boolean keeps, final boolean settled) {
            this(lower, upper, point, alpha, keeps, settled, false, false, false);
        }
    }

    /**
     * A range of yaws in degrees. lo and hi are not wrapped, so hi - lo is the width. A yaw y is inside when wrap(y - lo) is between 0 and the width.
     * full = every yaw. It is used when the range would be 180 degrees or wider: the client always turns the short way, so its blend of two yaws that far
     * apart is no longer between them.
     */
    public record YawRange(float lo, float hi, boolean full) {
        static final YawRange FULL = new YawRange(0, 0, true);

        static YawRange point(final float yaw) {
            return new YawRange(yaw, yaw, false);
        }

        // The yaws along a path of points (x, y, z, yaw). Each step turns the short way, like the client's blend of two entries.
        static YawRange path(final List<float[]> points) {
            float current = points.get(0)[3], lo = current, hi = current;
            for (int i = 1; i < points.size(); i++) {
                current += MathUtil.wrapYaw(points.get(i)[3] - points.get(i - 1)[3]);
                lo = Math.min(lo, current);
                hi = Math.max(hi, current);
            }
            return checked(lo, hi);
        }

        private static YawRange checked(final float lo, final float hi) {
            return hi - lo >= 180.0F || !Float.isFinite(lo) || !Float.isFinite(hi) ? FULL : new YawRange(lo, hi, false);
        }

        // The other range moved by whole turns (360 degrees) so its middle is as close as it can be to this one's.
        private YawRange near(final YawRange other) {
            final float shift = (this.lo + this.hi) * .5F - (other.lo + other.hi) * .5F;
            final float turns = 360.0F * Math.round(shift / 360.0F);
            return new YawRange(other.lo + turns, other.hi + turns, false);
        }

        public YawRange hull(final YawRange other) {
            if (this.full || other.full) {
                return FULL;
            }
            final YawRange o = this.near(other);
            return checked(Math.min(this.lo, o.lo), Math.max(this.hi, o.hi));
        }

        // (1 - w) * this + w * other. The client step is wrap(shown + wrap(target - shown) * w). While all yaws of both ranges are less than
        // 180 degrees apart, the inner wrap changes nothing, so the step is a plain blend and the result lies in the blended range.
        public YawRange mix(final YawRange other, final float w) {
            if (this.full || other.full || this.hull(other).full) {
                return FULL;
            }
            final YawRange o = this.near(other);
            final float keep = 1.0F - w;
            return checked(this.lo * keep + o.lo * w, this.hi * keep + o.hi * w);
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private long nextSequence;
    private Entry latestMove;
    // When the last move could have been stamped (the period counts from it), and when we sent it. Before the first move: the reset time.
    private long lastMoveLoNs, lastMoveHiNs, lastMoveSentNs;
    // The times between moves since the last reset, as ranges in ms, with the tick each came in. Only the last few that can still change the delay are kept.
    private record Period(long loMs, long hiMs, long tick) {}

    // Most periods kept. Without ticks (the actor is far) none finishes its blend, so past this the oldest two are joined into one that covers both.
    private static final int MAX_PERIODS = 8;

    // Ticks a client with no steps left can stay anywhere in the shown set before it is at the target. 3 from measurement: fewer lose honest clients in
    // bursts with jitter, more widen the set.
    private static final int REST_TICKS = 3;
    // Ticks of the timings' history kept: a walk past the last entry, one entry a tick, that is longer than this has passed more entries than we keep.
    private static final int PAST_TICKS = FollowerHistory.MAX_ENTRIES;
    // Blocks of a set that can still come from a tick with beforeKept set, past which checks do not trust the set.
    private static final float STALE_REACH = 0.1F;
    // Oldest the newest answered latency packet gets for an honest client: about two round trips, since in a quiet world Boar sends the next one only after the answer. Older means the client holds its answers.
    private static final long HELD_ANSWER_NS = 2_000_000_000L;
    private final List<Period> periods = new ArrayList<>();
    private long ticks;

    private PositionSet target, shown, render;
    private YawRange targetYaw, shownYaw, renderYaw;
    // Bit r is set when the client may have r interpolation steps left (0 to 3).
    private int remainingMask = 1;
    // Ticks in a row that some client may have had no steps left.
    private int restTicks;
    // While a timing walks past the last entry, a client further on may hold only the last entry and pick nothing, keeping its steps to it. sideMask: the
    // steps it may have left towards sideTarget.
    private PositionSet sideTarget;
    private YawRange sideYaw;
    private int sideMask;
    private boolean assumedNow;
    // True this tick when the earliest timing gives no tight limit on where the client shows the vehicle, so checks do not trust the set.
    private boolean beforeKept;
    // True this tick when the newest latency packet the client answered was sent more than HELD_ANSWER_NS ago.
    private boolean held;
    // True once the cap dropped an entry since the last reset.
    private boolean dropped;
    // How much of the target, shown and render sets can still come from a tick with beforeKept set, and how wide the sets were then.
    private float staleTarget, staleShown, staleRender, staleSize;
    // The lower entry of the last pick, for the earliest and the latest timing. The client never looks up before its last lower entry.
    private Entry earliestFrom, latestFrom;
    // The entry after each timing's last lower entry once a step reached it and the client dropped the lower entry, or null. A later pick of the same
    // pair that stops short of it does not bring the lower entry back.
    private Entry earliestReached, latestReached;
    // True once some timing picked a pair since the last reset. Before that, a history of exactly two entries is picked even when the lookup is
    // before both, and the step then goes below zero (the client moves the vehicle backwards along the line).
    private boolean pickedSinceReset;
    // After each of the last pastCount ticks, a ring from pastStart: the latest timing's lookup, and the sequence of the earliest timing's lower entry
    // (-1 for none).
    private final long[] pastLatestLookupNs = new long[PAST_TICKS], pastEarliestLowerSequence = new long[PAST_TICKS];
    private int pastStart, pastCount;
    private long latestLookupNs, lowNowNs;
    // The next entry number at the last tick. After missed ticks, only entries from here (or from the earliest pick) can have been picked.
    private long tickedSequence;
    // True when every timing has settled and its delay no longer changes, so it picks nothing until a new entry comes.
    private boolean settled;
    // True when the time between moves is the time between our sends, not between the stamp windows.
    private final boolean sendPeriods;

    public FollowerEnvelope(final long nowNs, final float x, final float y, final float z, final float yaw, final boolean sendPeriods) {
        this.sendPeriods = sendPeriods;
        this.reset(nowNs, nowNs, x, y, z, yaw);
    }

    // The client controls the vehicle: nothing is in doubt. The move period starts over from this tick.
    // nowLowerNs and nowNs (here and below): the earliest and the latest the client's "now" can be (the second window above).
    public void reset(final long nowLowerNs, final long nowNs, final float x, final float y, final float z, final float yaw) {
        this.entries.clear();
        this.latestMove = null;
        this.lastMoveLoNs = nowLowerNs;
        this.lastMoveHiNs = nowNs;
        this.lastMoveSentNs = nowLowerNs;
        this.periods.clear();
        this.setPoint(x, y, z, yaw);
        this.remainingMask = 1;
        this.earliestFrom = this.latestFrom = null;
        this.earliestReached = this.latestReached = null;
        this.pickedSinceReset = false;
        this.pastCount = 0;
        this.settled = false;
        this.tickedSequence = this.nextSequence;
        this.dropped = false;
    }

    private void setPoint(final float x, final float y, final float z, final float yaw) {
        this.sideTarget = null;
        this.sideMask = 0;
        this.restTicks = 0;
        this.target = PositionSet.point(x, y, z);
        this.shown = PositionSet.point(x, y, z);
        this.render = PositionSet.point(x, y, z);
        this.targetYaw = this.shownYaw = this.renderYaw = YawRange.point(yaw);
        this.staleTarget = this.staleShown = this.staleRender = this.staleSize = 0;
    }

    // First tick without control: the client adds its own pose as an entry, stamped with its "now"
    // (PredictedMovementSystem::_tickPredictedMovement 0x104bad8c4).
    // Only resumeRemoteTick calls this, and FollowerHistory.resumeRemoteTick runs only for a locally predicted history (BoarPlayer.tickRemoteFollowerHistory).
    private void addControlEndEntry(final long nowLowerNs, final long nowNs, final float x, final float y, final float z, final float yaw,
            final boolean onGround) {
        this.setPoint(x, y, z, yaw);
        this.remainingMask = 1;
        this.addEntry(nowLowerNs, nowNs, nowLowerNs, x, y, z, yaw, true, onGround, false);
    }

    // sentNs: when we sent the move. loNs and hiNs: the earliest and the latest the client's stamp of it can be (the first window above).
    public void addMove(final long sentNs, final long loNs, final long hiNs, final float x, final float y, final float z, final float yaw, final boolean onGround) {
        this.addEntry(loNs, hiNs, sentNs, x, y, z, yaw, true, onGround, true);
    }

    // A motion entry (SetActorMotion and the like) copies the newest move's position and does not change the move period.
    public void addMotion(final long sentNs, final long loNs, final long hiNs, final boolean onGround) {
        final Entry move = this.latestMove;
        this.addEntry(loNs, hiNs, sentNs, move.x, move.y, move.z, move.yaw, false, onGround, false);
    }

    private void addEntry(final long loNs, final long hiNs, final long sentNs, final float x, final float y, final float z, final float yaw, final boolean move,
            final boolean onGround, final boolean updatePeriod) {
        final Entry entry = new Entry();
        entry.sequence = this.nextSequence++;
        entry.loNs = loNs;
        entry.hiNs = Math.max(loNs, hiNs);
        entry.x = x;
        entry.y = y;
        entry.z = z;
        entry.yaw = yaw;
        entry.onGround = onGround;
        entry.move = move;
        // This mirrors FollowerHistory.addMotionEntry: a motion entry before any move is not a valid start.
        // Here it is always true, because addMotion only runs after a move (see addMotion).
        entry.validStart = move || this.latestMove != null;
        entry.first = move && this.latestMove == null;
        if (move) {
            // The client's own control-end entry does not count for the period: the period runs from the reset time to the first server move.
            if (updatePeriod) {
                if (this.sendPeriods) {
                    // The time between our sends. The client's own time between moves also has the downlink jitter in it, which this leaves out.
                    final long gapMs = Math.max(0L, (sentNs - this.lastMoveSentNs) / FollowerHistory.NANOS_PER_MS);
                    this.setPeriod(gapMs, gapMs);
                } else {
                    // Time since the last move: both stamps can be anywhere in their windows.
                    this.setPeriod(Math.max(0L, (loNs - this.lastMoveHiNs) / FollowerHistory.NANOS_PER_MS),
                            Math.max(0L, (hiNs - this.lastMoveLoNs) / FollowerHistory.NANOS_PER_MS));
                }
                this.lastMoveLoNs = loNs;
                this.lastMoveHiNs = entry.hiNs;
                this.lastMoveSentNs = sentNs;
            }
            this.latestMove = entry;
        }
        this.entries.add(entry);
        this.settled = false;
        while (this.entries.size() > FollowerHistory.MAX_ENTRIES) {
            this.entries.remove(0);
            this.dropped = true;
        }
    }

    // The client's smoother restarts a 3-step blend only when the time between moves changes, from the value it was blending to
    // (PredictedMovementSystem::_updateRuntimeData 0x104bad5bc). A period whose range meets the last one may be the same value, so the client may not have restarted.
    private void setPeriod(final long loMs, final long hiMs) {
        this.periods.add(new Period(loMs, hiMs, this.ticks));
        // A period 3 ticks old has finished its blend, so the one before it no longer counts.
        while (this.periods.size() > 2 && this.ticks - this.periods.get(1).tick >= FollowerHistory.SMOOTH_STEPS) {
            this.periods.remove(0);
        }
        if (this.periods.size() > MAX_PERIODS) {
            final Period first = this.periods.remove(0), second = this.periods.get(0);
            this.periods.set(0, new Period(Math.min(first.loMs, second.loMs), Math.max(first.hiMs, second.hiMs), second.tick));
        }
    }

    // The shortest and the longest delay the client can use now.
    private long[] delayRange() {
        long delayLo = Long.MAX_VALUE, delayHi = Long.MIN_VALUE;
        for (final long[] delays : this.delays()) {
            delayLo = Math.min(delayLo, delays[0]);
            delayHi = Math.max(delayHi, delays[1]);
        }
        return new long[]{delayLo, delayHi};
    }

    // The delays the client can use now, as a range for each restart and count. Its last restart can be at any recent period whose range meets every
    // later one; it then blends from the period before (0 before the first), with a count from ticks since that period (the client got it no later than
    // we did) up to finished.
    private List<long[]> delays() {
        if (this.periods.isEmpty()) {
            return List.of(new long[]{BASE_DELAY_MS, BASE_DELAY_MS});
        }
        // The smoother gives old + trunc(count/3 * (target - old)).
        final List<long[]> delays = new ArrayList<>();
        long meetLo = Long.MIN_VALUE, meetHi = Long.MAX_VALUE;
        for (int i = this.periods.size() - 1; i >= 0; i--) {
            final Period period = this.periods.get(i);
            meetLo = Math.max(meetLo, period.loMs);
            meetHi = Math.min(meetHi, period.hiMs);
            if (meetLo > meetHi) {
                break;
            }
            final long oldLo = i > 0 ? this.periods.get(i - 1).loMs : 0, oldHi = i > 0 ? this.periods.get(i - 1).hiMs : 0;
            final long since = Math.min(this.ticks - period.tick, FollowerHistory.SMOOTH_STEPS);
            for (int count = (int) since; count <= FollowerHistory.SMOOTH_STEPS; count++) {
                delays.add(new long[]{delayMs(FollowerHistory.smoothed(count, oldLo, meetLo)), delayMs(FollowerHistory.smoothed(count, oldHi, meetHi))});
            }
            if (since == FollowerHistory.SMOOTH_STEPS) {
                break;
            }
        }
        return delays;
    }

    // The longest delay the client can use now.
    public long longestDelayMs() {
        return this.delayRange()[1];
    }

    private static long delayMs(final long periodMs) {
        return Math.max(BASE_DELAY_MS, Math.min(MAX_DELAY_MS, 2 * periodMs));
    }

    // One client tick: keep the shown set (collision uses it), take the interpolation step, then pick the next target set.
    public void tick(final long nowLowerNs, final long nowNs) {
        // Nothing can move: every timing has settled, no entry came since, and the client has no steps left.
        if (this.settled && this.tickedSequence == this.nextSequence && this.remainingMask == 1 && this.sideTarget == null
                && this.shown.samePoint(this.render)) {
            this.ticks++;
            this.assumedNow = nowLowerNs == Long.MIN_VALUE;
            this.renderYaw = this.shownYaw;
            return;
        }
        this.render = this.shown.copy();
        this.renderYaw = this.shownYaw;
        this.staleRender = this.staleShown;
        this.advance();
        this.selectTarget(nowLowerNs, nowNs);
        this.tickedSequence = this.nextSequence;
    }

    // The step towards the target, for every number of steps the client may have left.
    // remainingMask always has a bit from 0 to LERP_STEPS set (every write sets one), so the loop runs at least once,
    // result is set, and mask is not 0.
    private void advance() {
        PositionSet result = null;
        YawRange yaw = null;
        int mask = 0;
        float stale = 0;
        for (int remaining = 0; remaining <= FollowerHistory.LERP_STEPS; remaining++) {
            if ((this.remainingMask & (1 << remaining)) == 0) {
                continue;
            }
            final PositionSet next;
            final YawRange nextYaw;
            if (remaining == 0 && !this.settled && this.restTicks < REST_TICKS) {
                // A client the two timings do not bound (one that stamped two entries of one window apart, or walks past the last entry) can have no
                // steps left anywhere in the shown set for a few ticks; the others are at the target.
                next = this.shown.hull(this.target);
                nextYaw = this.shownYaw.hull(this.targetYaw);
                stale = Math.max(stale, Math.max(this.staleShown, this.staleTarget));
            } else if (remaining <= 1) {
                stale = Math.max(stale, this.staleTarget);
                // A client with one step left, or none for REST_TICKS ticks, is at its target, which is in the path.
                next = this.target.copy();
                nextYaw = this.targetYaw;
            } else {
                next = this.shown.copy();
                next.mixInPlace(this.target, 1.0F / remaining);
                nextYaw = this.shownYaw.mix(this.targetYaw, 1.0F / remaining);
                stale = Math.max(stale, this.staleShown * (1.0F - 1.0F / remaining) + this.staleTarget / remaining);
            }
            result = result == null ? next : result.hull(next);
            yaw = yaw == null ? nextYaw : yaw.hull(nextYaw);
            mask |= 1 << Math.max(0, remaining - 1);
        }
        if (this.sideTarget != null) {
            int side = 0;
            for (int remaining = 1; remaining <= FollowerHistory.LERP_STEPS; remaining++) {
                if ((this.sideMask & (1 << remaining)) == 0) {
                    continue;
                }
                final PositionSet next;
                final YawRange nextYaw;
                if (remaining == 1) {
                    next = this.sideTarget.copy();
                    nextYaw = this.sideYaw;
                } else {
                    next = this.shown.copy();
                    next.mixInPlace(this.sideTarget, 1.0F / remaining);
                    nextYaw = this.shownYaw.mix(this.sideYaw, 1.0F / remaining);
                    stale = Math.max(stale, this.staleShown * (1.0F - 1.0F / remaining));
                }
                result = result.hull(next);
                yaw = yaw.hull(nextYaw);
                side |= 1 << (remaining - 1);
            }
            this.sideMask = side;
            if (side <= 1) {
                this.sideTarget = null;
                this.sideMask = 0;
            }
        }
        this.restTicks = (mask & 1) != 0 ? this.restTicks + 1 : 0;
        this.shown = result;
        this.shownYaw = yaw;
        this.remainingMask = mask;
        this.staleShown = stale;
    }

    private void selectTarget(final long nowLowerNs, final long nowNs) {
        this.ticks++;
        final List<long[]> delays = this.delays();
        long delayLo = Long.MAX_VALUE, delayHi = Long.MIN_VALUE;
        for (final long[] range : delays) {
            delayLo = Math.min(delayLo, range[0]);
            delayHi = Math.max(delayHi, range[1]);
        }
        this.assumedNow = nowLowerNs == Long.MIN_VALUE;
        final long lowNs = this.assumedNow ? nowNs - ASSUMED_NOW_SPAN_NS : nowLowerNs;
        final long queryLoNs = lowNs - delayHi * FollowerHistory.NANOS_PER_MS, queryHiNs = nowNs - delayLo * FollowerHistory.NANOS_PER_MS;
        // Every lookup a client can have now, one range for each delay range.
        final long[][] lookups = new long[delays.size()][];
        for (int i = 0; i < lookups.length; i++) {
            lookups[i] = new long[]{lowNs - delays.get(i)[1] * FollowerHistory.NANOS_PER_MS, nowNs - delays.get(i)[0] * FollowerHistory.NANOS_PER_MS};
        }

        this.lowNowNs = lowNs;
        this.beforeKept = false;
        this.held = nowNs - lowNs > HELD_ANSWER_NS;
        final Pick earliest = this.pick(queryLoNs, true, this.earliestFrom, this.earliestReached, lookups),
                latest = this.pick(queryHiNs, false, this.latestFrom, this.latestReached, lookups);
        if (earliest != null && !earliest.keeps()) {
            this.earliestReached = reached(earliest, this.earliestFrom, this.earliestReached);
            this.earliestFrom = earliest.lower();
        }
        if (latest != null && !latest.keeps()) {
            this.latestReached = reached(latest, this.latestFrom, this.latestReached);
            this.latestFrom = latest.lower();
        } else if (latest != null && latest.twoHeld()) {
            // The latest timing follows the client furthest on: one that picked the two entries it holds, from the first of them.
            final Entry last = this.entries.getLast();
            this.latestFrom = latest.upper();
            this.latestReached = last.onGround ? last : null;
        }
        if (this.pastCount == PAST_TICKS) {
            this.pastStart = (this.pastStart + 1) % PAST_TICKS;
            this.pastCount--;
        }
        final int newest = this.past(this.pastCount++);
        this.pastLatestLookupNs[newest] = this.latestLookupNs;
        this.pastEarliestLowerSequence[newest] = this.earliestFrom == null ? -1 : this.earliestFrom.sequence;
        if (earliest != null || latest != null) {
            this.pickedSinceReset = true;
        }
        this.settled = earliest != null && earliest.settled() && latest != null && latest.settled()
                && (this.periods.isEmpty() || this.ticks - this.periods.getLast().tick() >= FollowerHistory.SMOOTH_STEPS);
        final boolean ahead = earliest != null && earliest.ahead() || latest != null && latest.ahead();
        if (!ahead && (earliest == null || earliest.keeps()) && (latest == null || latest.keeps())) {
            this.markStale();
            return;
        }
        // No timing picks before its last lower entry again, so the entries before both are done with, as the client drops them.
        final long doneBefore = this.earliestFrom == null || this.latestFrom == null ? Long.MIN_VALUE
                : Math.min(this.earliestFrom.sequence, this.latestFrom.sequence);
        this.entries.removeIf(entry -> entry.sequence < doneBefore);

        // Each timing's lookup grows with "now" and shrinks with every stamp. So the targets this tick can pick are the piece of the entry
        // line between (earliest lookup, latest stamps) and (latest lookup, earliest stamps). A backwards step (alpha < 0) lies before the lower entry.
        // A timing that keeps an unknown target adds no point: its old target is kept in the set.
        final List<float[]> points = new ArrayList<>();
        final long fromSequence, toSequence;
        if (earliest == null) {
            final Entry first = this.firstValidStart();
            points.add(new float[]{first.x, first.y, first.z, first.yaw});
            fromSequence = first.sequence;
        } else if (earliest.point() == null) {
            fromSequence = earliest.lower().sequence + 1;
        } else {
            points.add(earliest.point());
            fromSequence = (earliest.alpha() < 0 ? earliest.lower() : earliest.upper()).sequence;
        }
        toSequence = latest == null ? Long.MAX_VALUE : latest.keeps() && latest.point() != null ? latest.upper().sequence : latest.lower().sequence;
        for (final Entry entry : this.entries) {
            if (entry.sequence >= fromSequence && entry.sequence <= toSequence) {
                points.add(new float[]{entry.x, entry.y, entry.z, entry.yaw});
            }
        }
        if (latest != null && latest.point() != null) {
            points.add(latest.point());
        }
        if (ahead) {
            final Entry last = this.entries.getLast();
            points.add(new float[]{last.x, last.y, last.z, last.yaw});
        }
        PositionSet next = PositionSet.path(points);
        YawRange nextYaw = YawRange.path(points);
        if (earliest == null || earliest.point() == null || latest == null || latest.point() == null) {
            // Some timing still looks up before the first entry, or keeps a target that is not known.
            next = next.hull(this.target);
            nextYaw = nextYaw.hull(this.targetYaw);
            this.remainingMask |= 1 << FollowerHistory.LERP_STEPS;
        } else if (earliest.keeps() || latest.keeps()) {
            // A timing keeps its target, which is in the path, and the steps it had left.
            this.remainingMask |= 1 << FollowerHistory.LERP_STEPS;
            this.staleTarget = 0;
        } else {
            this.staleTarget = 0;
            if (earliest.pastLast() || latest.pastLast()) {
                final Entry last = this.entries.getLast();
                final PositionSet lastPlace = PositionSet.point(last.x, last.y, last.z);
                final boolean fresh = this.sideTarget == null;
                this.sideTarget = fresh ? lastPlace : this.sideTarget.hull(lastPlace);
                this.sideYaw = fresh ? YawRange.point(last.yaw) : this.sideYaw.hull(YawRange.point(last.yaw));
                if (fresh) {
                    this.sideMask = this.remainingMask;
                }
            }
            this.remainingMask = 1 << FollowerHistory.LERP_STEPS;
        }
        this.target = next;
        this.targetYaw = nextYaw;
        this.markStale();
    }

    private void markStale() {
        if (this.beforeKept) {
            this.staleTarget = 1;
            this.staleSize = Math.max(width(this.target), Math.max(width(this.shown), width(this.render)));
        }
    }

    private static float width(final PositionSet set) {
        return Math.max(set.maxX() - set.minX(), Math.max(set.maxY() - set.minY(), set.maxZ() - set.minZ()));
    }

    // The upper entry when the pick's step reached it, or null. The client then drops the lower entry (tickNextPosition 0x1047ff9f0). A pick of the
    // last lower entry, already dropped, and the entry after it keeps that entry.
    private static Entry reached(final Pick pick, final Entry from, final Entry reached) {
        if (pick.alpha() + 1.1920929E-7F >= 1.0F) {
            return pick.upper();
        }
        return pick.lower() == from && pick.upper() == reached ? reached : null;
    }

    private Entry firstValidStart() {
        for (final Entry entry : this.entries) {
            if (entry.validStart) {
                return entry;
            }
        }
        return null;
    }

    /**
     * The client's pair pick (tickNextPosition), with every stamp at the late end (lateStamps) or the early end of its window.
     * - Stamps never go backwards (addHistory keeps the order). So an entry is no earlier than the early end of any entry before it, and no later
     *   than the late end of any entry after it. One slow reply must not push every later stamp late.
     * - prevFrom is this timing's last lower entry, and reached the upper entry its last pick reached, or null. The lookup is no earlier than prevFrom's
     *   stamp.
     * - The step is 1 when the upper entry is on the ground, the two stamps are less than 1 ms apart, or the lookup is past the upper entry.
     *   It is not limited below 0: a new history of two entries with the lookup before both moves the vehicle backwards, as the client does.
     * Returns null when a timing that never picked picks nothing, and a keeping pick when the client picks nothing.
     */
    // lookups: every lookup a client can have now.
    private Pick pick(final long rawQueryNs, final boolean lateStamps, final Entry prevFrom, final Entry reached, final long[][] lookups) {
        final int size = this.entries.size();
        final long[] early = new long[size], late = new long[size];
        long runningEarly = Long.MIN_VALUE;
        for (int i = 0; i < size; i++) {
            runningEarly = Math.max(runningEarly, this.entries.get(i).loNs);
            early[i] = runningEarly;
        }
        long runningLate = Long.MAX_VALUE;
        for (int i = size - 1; i >= 0; i--) {
            runningLate = Math.min(runningLate, this.entries.get(i).hiNs);
            late[i] = Math.max(runningLate, early[i]);
        }
        final long[] stamps = lateStamps ? late : early;
        final int prevIndex = prevFrom == null ? -1 : this.entries.indexOf(prevFrom);
        final long queryNs = prevIndex >= 0 ? Math.max(rawQueryNs, stamps[prevIndex]) : rawQueryNs;
        if (!lateStamps) {
            this.latestLookupNs = queryNs;
        }
        int lowerIndex = -1;
        for (int i = 0; i < size; i++) {
            if (this.entries.get(i).validStart && stamps[i] <= queryNs) {
                lowerIndex = i;
            }
        }
        if (lowerIndex < 0) {
            if (this.pickedSinceReset || size != 2 || !this.entries.get(0).validStart) {
                // The lookup is before every entry kept: the set can miss the client when an entry it needs was dropped, and reaches back over the whole path when answers are held.
                this.beforeKept |= lateStamps && (prevFrom != null || this.dropped || this.held);
                return prevFrom == null ? null : new Pick(prevFrom, prevFrom, null, 1.0F, true, false);
            }
            // A step back from a new history's first two entries goes past the path, so the set can miss the client.
            this.beforeKept |= lateStamps;
            return new Pick(this.entries.get(0), this.entries.get(1), this.point(0, 1, stamps, queryNs), this.alpha(0, 1, stamps, queryNs), false, false);
        }
        int upperIndex = -1;
        for (int i = lowerIndex + 1; i < size; i++) {
            upperIndex = i;
            if (stamps[i] >= queryNs) {
                break;
            }
        }
        if (upperIndex < 0) {
            // Past the last entry the client takes the first entry it holds and the one after it, with 3 new steps (0x10480016c, 0x1048001a4). It holds
            // its last lower entry, or the entry after it once a pick reached that one, or every entry before its first pick. Holding only the last
            // entry, it picks nothing (0x104800334).
            final Entry last = this.entries.get(lowerIndex);
            final Entry held = reached != null && this.entries.contains(reached) ? reached : prevIndex >= 0 ? prevFrom
                    : prevFrom == null ? this.firstValidStart() : null;
            final int heldIndex = held == null ? -1 : this.entries.indexOf(held);
            final long walkFrom = lateStamps || heldIndex < 0 ? -1 : this.walkFrom(early, late);
            if (walkFrom >= 0 && held.sequence < walkFrom) {
                for (int i = heldIndex + 1; i < size - 1; i++) {
                    if (this.entries.get(i).sequence >= walkFrom) {
                        final Entry next = this.entries.get(i + 1);
                        return new Pick(this.entries.get(i), next, new float[]{next.x, next.y, next.z, next.yaw}, 1.0F, false, next == last, false, false, true);
                    }
                }
            }
            if (heldIndex >= 0 && heldIndex < size - 1) {
                final Entry next = this.entries.get(heldIndex + 1);
                return new Pick(held, next, new float[]{next.x, next.y, next.z, next.yaw}, 1.0F, false, next == last, false, false, true);
            }
            return new Pick(last, last, new float[]{last.x, last.y, last.z, last.yaw}, 1.0F, last == prevFrom || last == reached, true, false, false, true);
        }
        final Entry lower = this.entries.get(lowerIndex), upper = this.entries.get(upperIndex);
        // Holding just the two entries after its dropped last lower entry, a client whose lookup is not past that entry's stamp picks the two as a pair
        // (0x1047fff08). With the second on the ground (pair), it targets the second.
        final boolean again = reached != null && lower == prevFrom && upper == reached;
        final boolean two = again && upperIndex == prevIndex + 1 && size == prevIndex + 3, pair = two && this.entries.get(size - 1).onGround;
        boolean takesTwo = false;
        for (final long[] lookup : lookups) {
            takesTwo |= two && lookup[0] <= late[prevIndex];
        }
        if (again && rawQueryNs <= stamps[prevIndex]) {
            // The client dropped its last lower entry, and its lookup is not past that entry's stamp.
            if (keeps(prevIndex, upperIndex, early, late, lookups, pair)) {
                return new Pick(lower, upper, new float[]{upper.x, upper.y, upper.z, upper.yaw}, 1.0F, true, false, takesTwo, pair && takesTwo, false);
            }
            // No client keeps it: every one picks from the reached entry on.
            return this.pickFrom(upperIndex, Math.max(rawQueryNs, stamps[upperIndex]), stamps);
        }
        return new Pick(lower, upper, this.point(lowerIndex, upperIndex, stamps, queryNs), this.alpha(lowerIndex, upperIndex, stamps, queryNs), false, false,
                takesTwo, pair && takesTwo, false);
    }

    // The place in the arrays of the index-th oldest tick kept
    private int past(final int index) {
        return (this.pastStart + index) % PAST_TICKS;
    }

    // The lowest sequence the lower entry of a client past its last entry can have now, or -1 for no limit. Such a client walks on one entry a tick. At 20
    // fps or more, with no frame stall near its delay, it walks only after no entry came for its delay, so it began in a tick whose latest lookup was not
    // before the early stamp of the newest entry it surely holds, at or past the earliest timing's lower entry of the tick before.
    private long walkFrom(final long[] early, final long[] late) {
        int newest = -1;
        for (int i = 0; i < late.length; i++) {
            if (late[i] <= this.lowNowNs) {
                newest = i;
            }
        }
        long from = Long.MAX_VALUE;
        for (int back = 0; back < this.pastCount; back++) {
            if (back > 0 && newest >= 0 && this.pastLatestLookupNs[this.past(this.pastCount - back)] < early[newest]) {
                return from;
            }
            final long lower = this.pastEarliestLowerSequence[this.past(this.pastCount - 1 - back)];
            if (lower < 0) {
                return -1;
            }
            from = Math.min(from, lower + back);
        }
        return -1;
    }

    // True when some client that dropped the entry at prevIndex and reached the one at reachedIndex can have the reached entry as its target now.
    // With its lookup between their stamps, the client picks the two as a pair again (0x1047ffd48 to 0x1047ffda4): on the ground the target is the
    // reached entry, and in the air it lies behind it. With its lookup not past the first stamp, the client picks nothing and keeps its target, unless
    // it holds just the two entries after the first (pair: the second on the ground), which it then picks as a pair. With the second off the ground
    // that target lies behind them.
    private boolean keeps(final int prevIndex, final int reachedIndex, final long[] early, final long[] late, final long[][] lookups, final boolean pair) {
        for (final long[] lookup : lookups) {
            if (lookup[1] > early[prevIndex] && lookup[0] < late[reachedIndex] || lookup[0] <= late[prevIndex] && !pair) {
                return true;
            }
        }
        return false;
    }

    // The pick at this lookup, with the lower entry at fromIndex or later.
    private Pick pickFrom(final int fromIndex, final long queryNs, final long[] stamps) {
        int lowerIndex = fromIndex;
        for (int i = fromIndex; i < this.entries.size(); i++) {
            if (this.entries.get(i).validStart && stamps[i] <= queryNs) {
                lowerIndex = i;
            }
        }
        int upperIndex = -1;
        for (int i = lowerIndex + 1; i < this.entries.size(); i++) {
            upperIndex = i;
            if (stamps[i] >= queryNs) {
                break;
            }
        }
        final Entry lower = this.entries.get(lowerIndex);
        if (upperIndex < 0) {
            return new Pick(lower, lower, new float[]{lower.x, lower.y, lower.z, lower.yaw}, 1.0F, false, true);
        }
        return new Pick(lower, this.entries.get(upperIndex), this.point(lowerIndex, upperIndex, stamps, queryNs),
                this.alpha(lowerIndex, upperIndex, stamps, queryNs), false, false);
    }

    private float alpha(final int lowerIndex, final int upperIndex, final long[] stamps, final long queryNs) {
        final long denominatorMs = (stamps[upperIndex] - stamps[lowerIndex]) / FollowerHistory.NANOS_PER_MS;
        final long numeratorMs = (queryNs - stamps[lowerIndex]) / FollowerHistory.NANOS_PER_MS;
        if (!this.entries.get(upperIndex).onGround && denominatorMs >= 1 && numeratorMs <= denominatorMs) {
            return (float) numeratorMs / (float) denominatorMs;
        }
        return 1.0F;
    }

    // The target on the line from the lower to the upper entry; the upper entry itself when it is on the ground.
    private float[] point(final int lowerIndex, final int upperIndex, final long[] stamps, final long queryNs) {
        final Entry lower = this.entries.get(lowerIndex), upper = this.entries.get(upperIndex);
        if (upper.onGround) {
            return new float[]{upper.x, upper.y, upper.z, upper.yaw};
        }
        final float alpha = this.alpha(lowerIndex, upperIndex, stamps, queryNs);
        return new float[]{
                lower.x + (upper.x - lower.x) * alpha,
                lower.y + (upper.y - lower.y) * alpha,
                lower.z + (upper.z - lower.z) * alpha,
                lower.yaw + MathUtil.wrapYaw(upper.yaw - lower.yaw) * alpha
        };
    }

    /**
     * Boar skipped ticks for this vehicle (it was far from the player). Over those ticks the client blended its shown position towards targets on
     * the entry line, or kept its old target. Every such blend lies in the box around: the old shown set, the old target, every entry since, and the
     * target picked now. So the set stays a true limit.
     */
    public void resync(final long nowLowerNs, final long nowNs) {
        PositionSet box = this.shown.hull(this.target);
        YawRange yaw = this.shownYaw.hull(this.targetYaw);
        final float staleBox = Math.max(this.staleShown, this.staleTarget);
        final long fromSequence = Math.min(this.tickedSequence, this.earliestFrom == null ? Long.MAX_VALUE : this.earliestFrom.sequence);
        final List<float[]> points = new ArrayList<>();
        for (final Entry entry : this.entries) {
            if (entry.sequence >= fromSequence) {
                points.add(new float[]{entry.x, entry.y, entry.z, entry.yaw});
            }
        }
        if (points.size() == 1) {
            box = box.hull(PositionSet.point(points.get(0)[0], points.get(0)[1], points.get(0)[2]));
            yaw = yaw.hull(YawRange.point(points.get(0)[3]));
        } else if (points.size() > 1) {
            box = box.hull(PositionSet.path(points));
            yaw = yaw.hull(YawRange.path(points));
        }
        this.selectTarget(nowLowerNs, nowNs);
        this.shown = box.hull(this.target);
        this.shownYaw = yaw.hull(this.targetYaw);
        this.render = this.shown.copy();
        this.renderYaw = this.shownYaw;
        this.staleShown = this.staleRender = Math.max(staleBox, this.staleTarget);
        this.markStale();
        this.remainingMask = 0b1111;
        this.tickedSequence = this.nextSequence;
    }

    // The ride ended this tick (FollowerHistory.resumeRemoteTick). The client shows the pose from before the interpolation step, adds its own pose
    // as the control-end entry, and keeps any target it was still moving to.
    // The history is always locally predicted here (FollowerHistory.resumeRemoteTick), so addControlEndEntry resets the sets and the step mask.
    public void resumeRemoteTick(final long nowLowerNs, final long nowNs, final float[] before, final float[] after, final boolean afterOnGround,
            final float[] pendingTarget, final int pendingSteps) {
        this.addControlEndEntry(nowLowerNs, nowNs, after[0], after[1], after[2], after[3], afterOnGround);
        this.render = PositionSet.point(before[0], before[1], before[2]);
        this.renderYaw = YawRange.point(before[3]);
        if (pendingTarget != null && pendingSteps > 0) {
            this.target = PositionSet.point(pendingTarget[0], pendingTarget[1], pendingTarget[2]);
            this.targetYaw = YawRange.point(pendingTarget[3]);
            this.remainingMask = 1 << Math.min(FollowerHistory.LERP_STEPS, pendingSteps);
        }
        this.selectTarget(nowLowerNs, nowNs);
    }

    // First tick of local control (FollowerHistory.advanceForControl): finish the step, pick no target. The shown set after it is shownSet/shownYaw.
    public void advanceForControl() {
        this.render = this.shown.copy();
        this.staleRender = this.staleShown;
        this.advance();
    }

    public boolean trusted() {
        return !this.assumedNow && !this.beforeKept && Math.max(this.staleShown, this.staleRender) * this.staleSize <= STALE_REACH;
    }

    // Where the client can show the vehicle at the start of this tick (collision uses this), and after this tick's step.
    public PositionSet renderSet() {
        return this.render;
    }

    public PositionSet shownSet() {
        return this.shown;
    }

    // The place of every entry the client can still pick, or null when a move among them other than the first is off the ground.
    public List<float[]> groundEntries() {
        final List<float[]> places = new ArrayList<>();
        for (final Entry entry : this.entries) {
            if (entry.move && !entry.onGround && !entry.first) {
                return null;
            }
            places.add(new float[]{entry.x, entry.y, entry.z});
        }
        return places;
    }

    public YawRange renderYaw() {
        return this.renderYaw;
    }

    public YawRange shownYaw() {
        return this.shownYaw;
    }
}

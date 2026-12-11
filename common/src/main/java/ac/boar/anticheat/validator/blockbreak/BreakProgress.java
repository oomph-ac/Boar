package ac.boar.anticheat.validator.blockbreak;

/**
 * The progress of one break, as GameMode::continueDestroyBlock adds it up: the rate times the ticks since its last step. The start of a break sets the time of the
 * last step and adds nothing.
 */
public final class BreakProgress {
    // The progress at which the client completes a break
    public static final float COMPLETE = 0.99999F;
    // One tick of tolerance, for the state of the player the client reads in its ticks that Boar does not see exactly
    private static final int TOLERANCE_TICKS = 1;
    // The rate of a break that completes in one step may differ in its last bits from Boar's.
    private static final float ONE_STEP_SLACK = 1.0E-4F;

    private float progress;
    private float maxRate;
    private float lastRate;
    private int steps;
    private int skipped;
    private int ticks;
    // The progress, rates and steps before the last step
    private float progressBeforeStep, maxRateBeforeStep, lastRateBeforeStep;
    private int stepsBeforeStep;
    // The progress and steps at the last start, from which a step that covers the break counts
    private float startProgress;
    private int startSteps;

    // The step of one client tick, which also covers the ticks skipped since the last step, at this tick's rate
    public void step(final float rate) {
        this.step(rate, false);
    }

    // As above, or with coversTheBreak, the larger of that and one step that covers each tick since the last start at this tick's rate, for a client that may have made
    // no step since
    public void step(final float rate, final boolean coversTheBreak) {
        this.progressBeforeStep = this.progress;
        this.maxRateBeforeStep = this.maxRate;
        this.lastRateBeforeStep = this.lastRate;
        this.stepsBeforeStep = this.steps;
        // GameMode::continueDestroyBlock (0x10935305c) counts the ticks on the break's own clock, which GameMode::tick (0x109357a30) moves on by exactly 50 ms each tick
        // (the timer's tick, 0x10937597c).
        final int ticks = this.skipped + 1;
        this.progress = coversTheBreak ? Math.max(this.progress + rate * ticks, this.startProgress + rate * (this.steps - this.startSteps + ticks)) : this.progress + rate * ticks;
        this.maxRate = Math.max(this.maxRate, rate);
        this.lastRate = rate;
        this.steps += this.skipped + 1;
        this.skipped = 0;
        this.ticks++;
    }

    // A client tick with no step, as while the block is air
    public void skip() {
        this.skipped++;
        this.ticks++;
    }

    // A start on the block of the break in this tick, which keeps the progress but sets the time of the last step to the time of this tick
    // (GameMode::startDestroyBlock 0x109352568): the ticks skipped before it no longer count, nor the step of this tick when it made one. At a progress of 0 it returns
    // before that when Block::attack fails, so with attackMayFail a break with no step before this tick keeps its ticks.
    public void restart(final boolean undoStep, final boolean attackMayFail) {
        if (attackMayFail && (undoStep ? this.stepsBeforeStep : this.steps) == 0) {
            return;
        }
        if (undoStep) {
            this.progress = this.progressBeforeStep;
            this.maxRate = this.maxRateBeforeStep;
            this.lastRate = this.lastRateBeforeStep;
            this.steps = this.stepsBeforeStep;
        }
        this.skipped = 0;
        this.startProgress = this.progress;
        this.startSteps = this.steps;
    }

    // The break the client may have had for this many ticks where Boar had none, with this progress and fastest rate. A step that covers the break counts from here.
    public void cover(final float progress, final float maxRate, final int ticks) {
        this.progress = progress;
        this.maxRate = this.lastRate = maxRate;
        this.steps = this.ticks = ticks;
        this.skipped = 0;
        this.startProgress = progress;
        this.startSteps = ticks;
    }

    // Whether the client could have completed the break by its last step
    public boolean completes() {
        if (this.steps <= 1) {
            return this.progress * (1 + ONE_STEP_SLACK) >= COMPLETE;
        }
        return this.progress + TOLERANCE_TICKS * this.maxRate >= COMPLETE;
    }

    // Whether the client could have completed the break by one more step at this rate, for a completion that comes before the input of its tick
    public boolean completesAfterStep(final float rate, final boolean coversTheBreak) {
        final BreakProgress next = new BreakProgress();
        next.progress = this.progress;
        next.maxRate = this.maxRate;
        next.lastRate = this.lastRate;
        next.steps = this.steps;
        next.skipped = this.skipped;
        next.ticks = this.ticks;
        next.startProgress = this.startProgress;
        next.startSteps = this.startSteps;
        next.step(rate, coversTheBreak);
        return next.completes();
    }

    // The rate of the last step
    public float lastRate() {
        return this.lastRate;
    }

    public float maxRate() {
        return this.maxRate;
    }

    public float progress() {
        return this.progress;
    }

    public int steps() {
        return this.steps;
    }

    // The client ticks of the break so far, with a step or not, also those a start took back
    public int ticks() {
        return this.ticks;
    }
}

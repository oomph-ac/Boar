package ac.boar.anticheat.validator.blockbreak;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BreakProgressTest {
    // The tick after the start in which the client, adding the rate in float, completes the break
    private static int clientTicks(float rate) {
        float progress = 0;
        int ticks = 0;
        while (progress < BreakProgress.COMPLETE) {
            progress += rate;
            ticks++;
        }
        return ticks;
    }

    private static BreakProgress steps(float rate, int ticks) {
        BreakProgress progress = new BreakProgress();
        for (int i = 0; i < ticks; i++) {
            progress.step(rate);
        }
        return progress;
    }

    // Every rate from a hundredth of a step to a full step, with the client's own count of ticks
    @Test
    void acceptsTheTickInWhichTheClientCompletes() {
        for (int i = 1; i <= 10_000; i++) {
            float rate = i / 10_000F;
            assertTrue(steps(rate, clientTicks(rate)).completes(), "rate " + rate);
        }
    }

    // One tick of tolerance, for the float sum: a break of 20 ticks passes from 19 on.
    @Test
    void refusesACompletionTwoTicksEarly() {
        assertFalse(steps(1 / 20F, 18).completes());
        assertTrue(steps(1 / 20F, 19).completes());
        assertFalse(steps(1 / 150F, 148).completes());
    }

    // A break that completes in one step needs a full step, and a break with no step does not complete.
    @Test
    void completesInOneStepOnlyAtAFullStep() {
        assertFalse(steps(1, 0).completes());
        assertTrue(steps(1, 1).completes());
        assertTrue(steps(BreakProgress.COMPLETE, 1).completes());
        assertFalse(steps(0.6F, 1).completes());
        assertFalse(steps(0.99F, 1).completes());
    }

    // A step that changes its rate counts each tick at its own rate.
    @Test
    void addsEachTickAtItsOwnRate() {
        BreakProgress progress = new BreakProgress();
        for (int i = 0; i < 10; i++) {
            progress.step(1 / 50F);
        }
        for (int i = 0; i < 6; i++) {
            progress.step(1 / 10F);
        }
        assertFalse(progress.completes());
        progress.step(1 / 10F);
        assertTrue(progress.completes());
    }

    // The step after the ticks the client skips, while the block is air, covers them at its own rate.
    @Test
    void coversTheSkippedTicksAtTheRateOfTheNextStep() {
        BreakProgress progress = new BreakProgress();
        for (int i = 0; i < 12; i++) {
            progress.skip();
        }
        assertFalse(progress.completes());
        progress.step(1 / 15F);
        assertFalse(progress.completes());
        progress.step(1 / 15F);
        assertTrue(progress.completes());
        assertTrue(progress.steps() == 14);
    }

    // A start on the block takes back the step of its tick and the ticks skipped before it, but they still count as ticks of the break.
    @Test
    void aStartTakesBackTheStepOfItsTickAndTheSkippedTicks() {
        BreakProgress progress = new BreakProgress();
        progress.step(1 / 4F);
        for (int i = 0; i < 6; i++) {
            progress.skip();
        }
        progress.step(1 / 4F);
        progress.restart(true, false);
        assertTrue(progress.progress() == 1 / 4F && progress.steps() == 1 && progress.ticks() == 8);
        progress.step(1 / 4F);
        assertFalse(progress.completes());
        progress.skip();
        progress.restart(false, false);
        progress.step(1 / 4F);
        assertTrue(progress.progress() == 3 / 4F);
    }

    // A start on a break with no step before it finds the client at a progress of 0, where it keeps the time of the last step when the block's attack fails, so the
    // progress keeps its ticks. For another block the start takes them back.
    @Test
    void aStartKeepsTheTicksOfABreakWithNoStepBeforeItWhenTheAttackMayFail() {
        BreakProgress kept = new BreakProgress();
        kept.skip();
        kept.skip();
        kept.step(1 / 4F);
        kept.restart(true, true);
        assertTrue(kept.progress() == 3 / 4F && kept.steps() == 3);
        BreakProgress taken = new BreakProgress();
        taken.skip();
        taken.skip();
        taken.step(1 / 4F);
        taken.restart(true, false);
        assertTrue(taken.progress() == 0 && taken.steps() == 0);
    }

    // A break the client may have had for 10 ticks where Boar had none counts their progress at once, and then goes on tick by tick.
    @Test
    void coversTheTicksOfABreakBoarHadNoneOf() {
        BreakProgress progress = new BreakProgress();
        progress.cover(10 / 15F, 1 / 15F, 10);
        assertTrue(progress.steps() == 10 && progress.ticks() == 10);
        assertFalse(progress.completes());
        for (int i = 0; i < 4; i++) {
            progress.step(1 / 15F);
        }
        assertTrue(progress.completes());
    }

    // A step that may cover the break takes the larger of the progress plus this tick's step and every tick of the break at this tick's rate, also after earlier steps.
    @Test
    void coversTheBreakAtTheRateOfThisTickAfterEarlierSteps() {
        BreakProgress landing = new BreakProgress();
        landing.step(1 / 10F);
        landing.step(1 / 10F);
        landing.skip();
        landing.step(3 / 10F, true);
        assertTrue(Math.abs(landing.progress() - 1.2F) < 1.0E-6F && landing.steps() == 4);
        BreakProgress slowing = new BreakProgress();
        slowing.step(4 / 10F);
        slowing.step(4 / 10F);
        slowing.step(1 / 10F, true);
        assertTrue(Math.abs(slowing.progress() - 0.9F) < 1.0E-6F && slowing.steps() == 3);
    }

    // A completion before the input of its tick counts one more step, at the rate of that tick.
    @Test
    void completesAfterTheStepOfTheNextTick() {
        assertTrue(steps(1 / 2F, 1).completesAfterStep(1 / 2F, false));
        assertFalse(steps(1 / 2F, 0).completesAfterStep(1 / 2F, false));
        assertTrue(steps(1 / 20F, 18).completesAfterStep(1 / 20F, false));
        assertFalse(steps(1 / 20F, 17).completesAfterStep(1 / 20F, false));
        assertFalse(steps(1 / 20F, 18).completes());
    }

    // A step that may cover a covered break covers each tick since the cover, at the rate of this tick, not the ticks before it.
    @Test
    void coversACoveredBreakFromTheCover() {
        BreakProgress progress = new BreakProgress();
        progress.cover(1 / 15F, 1 / 15F, 10);
        progress.skip();
        progress.step(1F, true);
        assertTrue(progress.progress() == 1 / 15F + 2F && progress.steps() == 12);
    }

    // After a start, a step that may cover the break covers each tick since the start, not since the break.
    @Test
    void coversFromTheLastStart() {
        BreakProgress progress = new BreakProgress();
        progress.skip();
        progress.skip();
        progress.restart(false, false);
        progress.step(1 / 4F, true);
        assertTrue(progress.progress() == 1 / 4F && progress.steps() == 1);
    }

    // No step adds progress while the block is out of range.
    @Test
    void addsNoProgressOutOfRange() {
        assertFalse(steps(0, 100).completes());
    }
}

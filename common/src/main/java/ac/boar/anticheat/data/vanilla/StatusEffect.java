package ac.boar.anticheat.data.vanilla;

import lombok.Getter;

@Getter
public class StatusEffect {
    private static final int ENDLESS = -1;

    private int amplifier;
    private int duration;
    // The inputs that Timer refused. The client counted them. Here they only count for the server's next effect, so extra inputs do not end one early.
    private int refusedTicks;

    public StatusEffect(final int amplifier, final int duration) {
        this.amplifier = amplifier;
        this.duration = duration;
    }

    // Actor::addEffect (108cefa5c). Only a stronger effect, or a longer one of the same strength, changes the one the player has.
    public void update(final int amplifier, final int duration) {
        if (amplifier > this.amplifier || amplifier == this.amplifier && this.duration != ENDLESS && (duration == ENDLESS || duration > this.duration - this.refusedTicks)) {
            this.amplifier = amplifier;
            this.duration = duration;
            this.refusedTicks = 0;
        }
    }

    // Counts the tick, and says if the effect ends with it. An effect of 0 ticks lasts for one tick too.
    public boolean tick() {
        return this.duration != ENDLESS && this.duration-- <= 1;
    }

    public void refuseTick() {
        this.refusedTicks++;
    }

    public boolean hasEndedInTheClient() {
        return this.duration != ENDLESS && this.refusedTicks > 0 && this.refusedTicks >= this.duration;
    }
}

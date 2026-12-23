package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// The slowdown of a sneaking or crawling player's move input (entt::type_info<SneakingComponent> 101f2e330)
public final class SneakingComponent {
    public static final TypeInfo<SneakingComponent> TYPE = TypeInfo.of(SneakingComponent.class);

    // Whether the keys and flags of this input slow it, and what the slowdown multiplies it by
    public boolean slowsInput;
    public float multiplier = 0.3F;
    private float nextMultiplier = 0.3F;

    // The client makes the move vector of a tick before SneakingSystem (104c6e5a4) sets the multiplier, so each input gets the multiplier of the tick before.
    public void startInput(final boolean slowsInput, final int swiftSneakLevel) {
        this.slowsInput = slowsInput;
        this.multiplier = this.nextMultiplier;
        this.nextMultiplier = Math.min(swiftSneakLevel * 0.15F + 0.3F, 1);
    }
}

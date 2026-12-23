package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// The slowdown of a sneaking or crawling player's move input (entt::type_info<SneakingComponent> 101f2e330)
public final class SneakingComponent {
    public static final TypeInfo<SneakingComponent> TYPE = TypeInfo.of(SneakingComponent.class);

    // The factor of this tick's move input out of water, 1 without a slowdown
    public float multiplier = 1;
    private float nextMultiplier = 0.3F;

    // The client makes the move vector of a tick before SneakingSystem (104c6e5a4) sets the multiplier, so each input gets the multiplier of the tick before.
    public void startInput(final boolean slowsInput, final int swiftSneakLevel) {
        this.multiplier = slowsInput ? this.nextMultiplier : 1;
        this.nextMultiplier = Math.min(swiftSneakLevel * 0.15F + 0.3F, 1);
    }
}

package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.TypeInfo;

// The two paddles of a boat and the tick count that times their strokes (entt::type_info<BoatPaddleComponent> 1050d61c8)
public final class BoatPaddleComponent implements CopyableComponent<BoatPaddleComponent> {
    public static final TypeInfo<BoatPaddleComponent> TYPE = TypeInfo.of(BoatPaddleComponent.class);

    public final Paddle first = new Paddle(), second = new Paddle();
    public int tick;

    public static final class Paddle {
        public int rowStart;
        public int lastRowStart;
        public float speed;

        private void copyFrom(final Paddle source) {
            this.rowStart = source.rowStart;
            this.lastRowStart = source.lastRowStart;
            this.speed = source.speed;
        }
    }

    @Override
    public BoatPaddleComponent copy() {
        final BoatPaddleComponent copy = new BoatPaddleComponent();
        copy.copyFrom(this);
        return copy;
    }

    @Override
    public void copyFrom(final BoatPaddleComponent source) {
        this.first.copyFrom(source.first);
        this.second.copyFrom(source.second);
        this.tick = source.tick;
    }
}

package ac.boar.anticheat.data.vanilla;

/**
 * The vanilla tool tiers, with each tier's base destroy speed on a block that has the tool's tag.
 * A tier's level sets the hardest blocks it can break: a block with the stone, iron, diamond or netherite tier tag needs level 1, 2, 3 or 4.
 */
public enum ItemTier {
    WOOD(0, 2),
    STONE(1, 4),
    COPPER(1, 5),
    IRON(2, 6),
    DIAMOND(3, 8),
    NETHERITE(4, 9),
    GOLD(0, 12);

    private final int level;
    private final float speed;

    ItemTier(int level, float speed) {
        this.level = level;
        this.speed = speed;
    }

    public int level() {
        return this.level;
    }

    public float speed() {
        return this.speed;
    }
}

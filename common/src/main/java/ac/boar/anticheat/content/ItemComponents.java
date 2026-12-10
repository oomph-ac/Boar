package ac.boar.anticheat.content;

import java.util.List;

/**
 * The components of an item the server added, as the client reads them from the item registry. Each is null when the item does not have it, or Boar cannot read it as the client does.
 *
 * @param properties its item_properties
 * @param useModifiers its minecraft:use_modifiers
 * @param digger its minecraft:digger
 */
public record ItemComponents(Properties properties, UseModifiers useModifiers, Digger digger) {
    public static final ItemComponents NONE = new ItemComponents(null, null, null);

    /**
     * The ticks a use of the item lasts, as the client's Item::getMaxUseDuration gives them, or 0 when the item has neither component that sets them.
     * minecraft:use_modifiers is read after item_properties, so its use_duration wins.
     */
    public int maxUseDuration() {
        if (this.useModifiers != null) {
            return this.useModifiers.maxUseDuration();
        }
        return this.properties != null ? this.properties.useDuration() : 0;
    }

    /**
     * The fields of item_properties that the client reads, each with the client's value when the field is missing or of another tag type.
     *
     * @param maxStackSize the most items of a stack, 0 to 255
     * @param useDuration the ticks of a use
     */
    public record Properties(boolean allowOffHand, boolean canDestroyInCreative, int maxStackSize, float miningSpeed, int useDuration) {
    }

    /**
     * A minecraft:use_modifiers.
     *
     * @param useDuration the seconds of a use, or null when Boar cannot read them
     * @param movementModifier how much a use slows the player, or null when Boar cannot read it
     */
    public record UseModifiers(Float useDuration, Float movementModifier) {
        // UseModifiersItemComponent::_initializeComponent (0x1096008b8) sets the ticks to (int) (seconds * 20F). 0 when Boar cannot read the seconds.
        public int maxUseDuration() {
            return this.useDuration == null ? 0 : (int) (this.useDuration * 20F);
        }
    }

    /**
     * A minecraft:digger.
     *
     * @param useEfficiency whether the Efficiency enchantment speeds the digging up
     * @param destroySpeeds the speed with each block it names
     */
    public record Digger(boolean useEfficiency, List<DestroySpeed> destroySpeeds) {
    }

    /**
     * A destroy_speeds entry.
     *
     * @param block the block's name, or its compound of a name, states or tags
     * @param speed the digging speed with that block
     */
    public record DestroySpeed(Object block, int speed) {
    }
}

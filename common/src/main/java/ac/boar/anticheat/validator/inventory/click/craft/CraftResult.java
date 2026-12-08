package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.jetbrains.annotations.Nullable;

// A result of one craft as Boar computes it: the item, or its name, count and data when Boar has no item definition for it.
record CraftResult(@Nullable ItemData item, String identifier, int count, @Nullable NbtMap tag) {
    static CraftResult of(final ItemData item) {
        return new CraftResult(item, item.getDefinition().getIdentifier(), item.getCount(), item.getTag());
    }

    static CraftResult named(final String identifier, final int count, @Nullable final NbtMap tag) {
        return new CraftResult(null, identifier, count, tag);
    }

    // Whether the client names this result's item.
    boolean matches(final ItemData named) {
        return this.item != null ? ItemTransactionValidator.validate(this.item, named) : CraftHandlerBase.isNamed(named, this.identifier);
    }

    // The item the craft makes, with the definition of the item the client names when Boar has none.
    ItemData itemFor(final ItemData claimed) {
        return this.item != null ? this.item : claimed.toBuilder().count(this.count).tag(this.tag).build();
    }

    String describe() {
        return this.identifier + " x" + this.count;
    }
}

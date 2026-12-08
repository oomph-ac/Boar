package ac.boar.anticheat.validator.inventory.click.craft;

import org.jetbrains.annotations.Nullable;

// The outcome of a craft action of a request: checked, not checked for a reason, or failed for a reason.
public record CraftCheck(@Nullable String unchecked, @Nullable String failure) {
    static final CraftCheck CHECKED = new CraftCheck(null, null);

    static CraftCheck unchecked(final String reason) {
        return new CraftCheck(reason, null);
    }

    static CraftCheck failed(final String reason) {
        return new CraftCheck(null, reason);
    }
}

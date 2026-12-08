package ac.boar.anticheat.validator.inventory.click.craft;

import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.jetbrains.annotations.Nullable;

import java.util.List;

// What a craft action makes: the results of one craft and the number of crafts, or why Boar cannot compute the results and the inputs they come from, or why the craft fails.
record Craft(@Nullable List<CraftResult> results, int numCrafts, @Nullable String unknown, List<ItemData> inputs, @Nullable String failure) {
    static Craft made(final List<CraftResult> results, final int numCrafts) {
        return new Craft(List.copyOf(results), Math.max(1, numCrafts), null, List.of(), null);
    }

    static Craft items(final List<ItemData> results, final int numCrafts) {
        return made(results.stream().map(CraftResult::of).toList(), numCrafts);
    }

    static Craft unknown(final String reason, final int numCrafts, final List<ItemData> inputs) {
        return new Craft(null, Math.max(1, numCrafts), reason, List.copyOf(inputs), null);
    }

    static Craft failed(final String reason) {
        return new Craft(null, 1, null, List.of(), reason);
    }
}

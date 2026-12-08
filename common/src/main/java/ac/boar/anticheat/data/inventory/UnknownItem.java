package ac.boar.anticheat.data.inventory;

import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

// An item Boar does not know, in a slot that a request Boar did not check may have changed. It keeps the server's count. Item checks take it as any item, and movement reads no enchantments from it.
public final class UnknownItem implements ItemDefinition {
    private static final UnknownItem DEFINITION = new UnknownItem();

    private UnknownItem() {
    }

    public static ItemData of(final int count) {
        return ItemData.builder().definition(DEFINITION).count(count).build();
    }

    public static boolean is(final ItemData item) {
        return item != null && item.getDefinition() == DEFINITION;
    }

    @Override
    public String getIdentifier() {
        return "boar:unknown";
    }

    @Override
    public int getRuntimeId() {
        return Integer.MIN_VALUE;
    }

    @Override
    public boolean isComponentBased() {
        return false;
    }
}

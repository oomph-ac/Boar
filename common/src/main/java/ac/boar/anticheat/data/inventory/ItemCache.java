package ac.boar.anticheat.data.inventory;

import ac.boar.anticheat.compensated.CompensatedInventory;
import lombok.Getter;
import lombok.Setter;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

@Getter
@Setter
public class ItemCache {
    public final static ItemCache AIR = new ItemCache(ItemData.AIR);

    private ItemData data;

    private ItemCache(final ItemData data) {
        this.data = data;
    }

    public ItemCache count(int count) {
        final ItemData.Builder builder = this.data.toBuilder();
        builder.count(count);
        this.data = builder.build();
        return this;
    }

    public int count() {
        return this.data.getCount();
    }

    public void netId(int netId) {
        final ItemData.Builder builder = this.data.toBuilder();
        builder.usingNetId(true);
        builder.netId(netId);
        this.data = builder.build();
    }

    public boolean isEmpty() {
        return this.data.getCount() <= 0 || this.data.getDefinition().getRuntimeId() == 0 || this.data.getDefinition().getRuntimeId() == -1;
    }

    @Override
    public ItemCache clone() {
        return new ItemCache(data);
    }

    public static ItemCache build(final CompensatedInventory inventory, final ItemData data) {
        // A click can name a bundle that the server sent nothing for but the item.
        inventory.bundleOf(data);
        return new ItemCache(data);
    }
}

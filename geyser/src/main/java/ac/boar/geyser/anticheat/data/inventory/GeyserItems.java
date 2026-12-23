package ac.boar.geyser.anticheat.data.inventory;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.content.GameItems;
import ac.boar.anticheat.content.ItemComponents;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.util.Reference;
import ac.boar.geyser.mappings.item.GeyserItem;
import ac.boar.mappings.item.Item;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.item.ItemTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;

import java.util.Optional;

public record GeyserItems(GeyserSession session) implements GameItems {

    @Override
    public BoarItemStack stack(ItemData data) {
        return new GeyserBoarItemStack(GeyserItemStack.from(this.session, translate(this.session, UnknownItem.is(data) ? ItemData.AIR : data)));
    }

    @Override
    public ItemData data(Reference<Item> item, int amount) {
        int itemId = Items.AIR_ID;
        Optional<Item> opt = item.find();
        if (opt.isPresent()) {
            itemId = ((GeyserItem) opt.get()).handle().javaId();
        }

        return GeyserItemStack.of(this.session, itemId, amount).getItemData(this.session);
    }

    @Override
    public ItemComponents components(String name) {
        return null;
    }

    @Override
    public boolean isServerItem(String name) {
        return false;
    }

    private static ItemStack translate(GeyserSession session, ItemData data) {
        ItemStack javaStack;
        try {
            javaStack = ItemTranslator.translateToJava(session, data);
            if (javaStack == null) {
                javaStack = new ItemStack(Items.AIR_ID);
            }
        } catch (Exception e) {
            // Fall back to air when the item cannot be translated.
            Boar.getInstance().getPlatform().logger().error(session.bedrockUsername() + ": failed to translate item to Java stack", e);
            javaStack = new ItemStack(Items.AIR_ID);
        }

        return javaStack;
    }
}

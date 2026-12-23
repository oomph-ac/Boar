package ac.boar.anticheat.content;

import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.util.Reference;
import ac.boar.mappings.item.Item;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

/**
 * The items of one player's game: the vanilla items of its client, and the ones the server added.
 */
public interface GameItems {
    // An item Boar does not know (UnknownItem) is no item.
    BoarItemStack stack(ItemData data);

    // This many of an item, with the definition the client has for it. ItemData.AIR when the client has no such item.
    ItemData data(Reference<Item> item, int amount);

    // The components of the server's item of this name, or null when the server added no such item or Boar cannot read it
    ItemComponents components(String name);

    // Whether Boar knows that this name is not one of the client's vanilla items
    boolean isServerItem(String name);
}

package ac.boar.anticheat.data.inventory;

import ac.boar.anticheat.util.Reference;
import ac.boar.mappings.item.Item;

public interface BoarItemStack {

    Item item();

    boolean is(Item item);

    boolean is(Reference<Item> item);

    boolean isEmpty();
}

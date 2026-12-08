package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerUIContainerCache;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Reference;
import ac.boar.anticheat.util.StringUtil;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.mappings.item.Item;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.DefaultDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.DeferredDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.InvalidDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// The client's CraftHandlerBase: what the craft action of a screen makes.
public abstract class CraftHandlerBase {
    protected final BoarPlayer player;

    protected CraftHandlerBase(final BoarPlayer player) {
        this.player = player;
    }

    abstract Craft handleCraftAction(ItemStackRequestAction action);

    protected CompensatedInventory inventory() {
        return this.player.compensatedInventory;
    }

    protected ItemData uiItem(final int slot) {
        return this.inventory().playerUIContainer.get(slot).getData();
    }

    protected ItemData uiItem(final ContainerSlotType type) {
        return this.uiItem(PlayerUIContainerCache.slotOf(type));
    }

    // The recipe of CraftingData with this network ID (CraftHandlerBase::_getRecipeFromNetId).
    protected RecipeData recipe(final int netId) {
        return this.inventory().getCraftingData().get(netId);
    }

    // Whether this item fits this ingredient of a recipe. An item Boar does not know fits any ingredient that wants an item.
    static boolean fits(final ItemDescriptor descriptor, final ItemData item) {
        if (UnknownItem.is(item)) {
            return !(descriptor instanceof InvalidDescriptor) && !(descriptor instanceof DefaultDescriptor known && known.getItemId().getRuntimeId() == 0);
        }
        final boolean empty = ItemTransactionValidator.isEmpty(item);
        if (fitsAnyItem(descriptor)) {
            return !empty;
        }
        if (descriptor instanceof DefaultDescriptor known) {
            return known.getItemId().getRuntimeId() == 0 ? empty : !empty && ItemTransactionValidator.validate(known.getItemId(), item.getDefinition());
        }
        if (descriptor instanceof DeferredDescriptor named) {
            return isNamed(item, named.getFullName());
        }
        return empty;
    }

    // Boar has no item tags, so an ingredient named by a tag, an alias or a Molang expression fits any non-empty item.
    static boolean fitsAnyItem(final ItemDescriptor descriptor) {
        return !(descriptor instanceof InvalidDescriptor || descriptor instanceof DefaultDescriptor || descriptor instanceof DeferredDescriptor);
    }

    // Whether the item has this name, for the items a recipe or a trade offer names. An item Boar does not know has any name.
    static boolean isNamed(final ItemData item, final String identifier) {
        return UnknownItem.is(item) || !ItemTransactionValidator.isEmpty(item) && StringUtil.sanitizePrefix(item.getDefinition().getIdentifier()).equalsIgnoreCase(StringUtil.sanitizePrefix(identifier));
    }

    // Whether both are an item Boar knows, and the same item.
    static boolean sameItem(final ItemData a, final ItemData b) {
        return !ItemTransactionValidator.isEmpty(a) && !ItemTransactionValidator.isEmpty(b) && !UnknownItem.is(a) && !UnknownItem.is(b)
                && ItemTransactionValidator.validate(a.getDefinition(), b.getDefinition());
    }

    static boolean anyUnknown(final ItemData... items) {
        return Arrays.stream(items).anyMatch(UnknownItem::is);
    }

    protected boolean is(final ItemData item, final Reference<Item> reference) {
        return !ItemTransactionValidator.isEmpty(item) && BoarItemStack.of(this.player.getSession(), item).is(reference);
    }

    // One of this item, with the definition the client has for it.
    protected ItemData itemOf(final Reference<Item> reference) {
        return BoarItemStack.of(this.player.getSession(), reference, 1).toItemData(this.player.getSession());
    }

    // The enchantments of an item as the client saves them: an ench list of id and lvl.
    static List<NbtMap> enchantments(final ItemData item) {
        return enchantments(item.getTag());
    }

    static List<NbtMap> enchantments(final NbtMap tag) {
        return tag == null ? List.of() : tag.getList("ench", NbtType.COMPOUND, List.of());
    }

    static NbtMap enchantment(final int id, final int level) {
        return NbtMap.builder().putShort("id", (short) id).putShort("lvl", (short) level).build();
    }

    static NbtMap withEnchantments(final NbtMap tag, final List<NbtMap> enchantments) {
        final NbtMapBuilder builder = tag == null ? NbtMap.builder() : tag.toBuilder();
        if (enchantments.isEmpty()) {
            builder.remove("ench");
        } else {
            builder.putList("ench", NbtType.COMPOUND, enchantments);
        }
        final NbtMap built = builder.build();
        return built.isEmpty() ? null : built;
    }

    static ItemData withEnchantments(final ItemData item, final List<NbtMap> enchantments) {
        return item.toBuilder().tag(withEnchantments(item.getTag(), enchantments)).build();
    }

    // The enchantments of a result that its inputs cannot give it: an input of the same item gives its enchantments, merged as the anvil merges them.
    static List<NbtMap> foreignEnchantments(final ItemData result, final List<ItemData> inputs) {
        List<NbtMap> combined = List.of();
        for (final ItemData input : inputs) {
            if (sameItem(input, result)) {
                combined = ItemEnchants.applyEnchant(combined, enchantments(input));
            }
        }
        final Map<Short, Short> allowed = levels(combined);
        return enchantments(result).stream().filter(enchantment -> enchantment.getShort("lvl") > allowed.getOrDefault(enchantment.getShort("id"), (short) 0)).toList();
    }

    static boolean sameEnchantments(final List<NbtMap> a, final List<NbtMap> b) {
        return levels(a).equals(levels(b));
    }

    private static Map<Short, Short> levels(final List<NbtMap> enchantments) {
        final Map<Short, Short> levels = new HashMap<>();
        enchantments.forEach(enchantment -> levels.merge(enchantment.getShort("id"), enchantment.getShort("lvl"), (a, b) -> (short) Math.max(a, b)));
        return levels;
    }

    static String describe(final List<NbtMap> enchantments) {
        return levels(enchantments).toString();
    }
}

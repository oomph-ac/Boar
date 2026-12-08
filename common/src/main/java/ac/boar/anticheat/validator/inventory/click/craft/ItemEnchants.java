package ac.boar.anticheat.validator.inventory.click.craft;

import org.cloudburstmc.nbt.NbtMap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

// The client's ItemEnchants: which enchantments go onto an item, by the enchantment IDs of the "ench" list.
final class ItemEnchants {
    // Enchant::getMaxLevel of each enchantment ID (Enchant::initEnchants).
    private static final int[] MAX_LEVELS = {4, 4, 4, 4, 4, 3, 3, 3, 1, 5, 5, 5, 2, 2, 3, 5, 1, 3, 3, 5, 2, 1, 1, 3, 3, 2, 1, 1, 1, 5, 3, 3, 1, 1, 4, 3, 3, 3, 3, 5, 4, 3};
    // The compatibility group of each enchantment ID, where 0 clashes with nothing.
    private static final int[] GROUPS = {3, 3, 0, 3, 3, 0, 0, 4, 0, 1, 1, 1, 0, 0, 0, 0, 2, 0, 2, 0, 0, 0, 5, 0, 0, 4, 5, 0, 0, 0, 6, 6, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0};
    // The list of the item's enchantments each enchantment ID goes in, by when it acts.
    private static final int[] ACTIVATIONS = {0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 2, 1, 1, 2, 1, 1, 1, 2, 2, 1, 2, 1, 2, 0, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 0, 0, 1, 1, 1, 1};
    private static final int RIPTIDE = 30;
    private static final int CHANNELING = 32;
    private static final int MULTISHOT = 33;
    private static final int PIERCING = 34;

    private ItemEnchants() {
    }

    // EnchantUtils::applyEnchant through ItemEnchants::addEnchant, enchantment by enchantment in the order of the client's lists.
    // ItemEnchants::canEnchant: an enchantment the item has takes the higher level, or one more when both are equal, unless the item's is at the highest level already;
    // a new one goes on unless it clashes with one the item has in the same list, and an ID the client does not know never goes on.
    // Boar does not check which items an enchantment fits.
    static List<NbtMap> applyEnchant(final List<NbtMap> onItem, final List<NbtMap> applied) {
        final List<NbtMap> enchantments = new ArrayList<>(onItem);
        final List<NbtMap> ordered = applied.stream().filter(enchantment -> known(id(enchantment))).sorted(Comparator.comparingInt(enchantment -> ACTIVATIONS[id(enchantment)])).toList();
        for (final NbtMap enchantment : ordered) {
            final int id = id(enchantment);
            final int level = enchantment.getShort("lvl");
            if (canAdd(enchantments, id, level)) {
                enchantments.add(CraftHandlerBase.enchantment(id, level));
            }
        }
        return enchantments;
    }

    // Raises the level of the item's enchantment of this ID, or tells whether a new one goes on.
    private static boolean canAdd(final List<NbtMap> enchantments, final int id, final int level) {
        for (int i = 0; i < enchantments.size(); i++) {
            final int held = id(enchantments.get(i));
            if (!known(held) || ACTIVATIONS[held] != ACTIVATIONS[id]) {
                continue;
            }
            if (held == id) {
                final int heldLevel = enchantments.get(i).getShort("lvl");
                if (heldLevel < MAX_LEVELS[id]) {
                    enchantments.set(i, CraftHandlerBase.enchantment(id, heldLevel == level ? heldLevel + 1 : Math.max(heldLevel, level)));
                }
                return false;
            }
            if (!isCompatibleWith(id, held)) {
                return false;
            }
        }
        return true;
    }

    // Enchant::isCompatibleWith, with TridentRiptideEnchant's and TridentChannelingEnchant's, and CrossbowEnchant's for Multishot and Piercing.
    private static boolean isCompatibleWith(final int id, final int other) {
        if (id == RIPTIDE && other == CHANNELING || id == CHANNELING && other == RIPTIDE || id == MULTISHOT && other == PIERCING || id == PIERCING && other == MULTISHOT) {
            return false;
        }
        return GROUPS[id] == 0 || GROUPS[id] != GROUPS[other];
    }

    private static boolean known(final int id) {
        return id >= 0 && id < MAX_LEVELS.length;
    }

    private static int id(final NbtMap enchantment) {
        return enchantment.getShort("id");
    }
}

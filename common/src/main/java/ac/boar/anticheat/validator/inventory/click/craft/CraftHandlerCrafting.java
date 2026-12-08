package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.compensated.cache.container.impl.PlayerUIContainerCache;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.CraftingDataType;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.CraftingRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.MultiRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapedRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapelessRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.TaggedCraftingData;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptorWithCount;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.AutoCraftRecipeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftCreativeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftRecipeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

// The client's CraftHandlerCrafting: a craft in the crafting grid of the inventory screen (2x2) or of a workbench (3x3), and a creative item.
public final class CraftHandlerCrafting extends CraftHandlerBase {
    // The tags of vanilla recipes for the screens of other blocks. A workbench may be a block of the server's with crafting tags of its own.
    private static final Set<String> OTHER_SCREENS = Set.of("stonecutter", "smithing_table", "cartography_table", "furnace", "blast_furnace", "smoker", "campfire", "soul_campfire", "brewing_stand");

    private final int size;
    private final int firstSlot;

    CraftHandlerCrafting(final BoarPlayer player, final boolean workbench) {
        super(player);
        this.size = workbench ? 3 : 2;
        this.firstSlot = workbench ? PlayerUIContainerCache.CRAFTING_3X3_FIRST_SLOT : PlayerUIContainerCache.CRAFTING_2X2_FIRST_SLOT;
    }

    @Override
    Craft handleCraftAction(final ItemStackRequestAction action) {
        return switch (action) {
            case CraftRecipeAction craft -> this.handleCraftOutput(craft);
            case AutoCraftRecipeAction auto -> this.handleAutoCraft(auto);
            case CraftCreativeAction creative -> this.handleCreative(creative);
            default -> Craft.failed(action.getType() + ": not a craft of the crafting grid");
        };
    }

    // CraftHandlerCrafting::_handleCraftOutput: the recipe must match the grid as it is, and every ingredient stack must hold an item for each requested craft.
    private Craft handleCraftOutput(final CraftRecipeAction craft) {
        final int netId = craft.getRecipeNetworkId();
        final RecipeData recipe = this.recipe(netId);
        if (recipe == null) {
            return Craft.failed("CRAFT_RECIPE: unknown recipe " + netId);
        }
        if (recipe instanceof TaggedCraftingData tagged && !this.showsTag(tagged.getTag())) {
            return Craft.failed("CRAFT_RECIPE: recipe " + netId + " of tag " + tagged.getTag() + " in the crafting grid of " + this.size + "x" + this.size);
        }
        // Older protocols do not send the number of crafts.
        final int numCrafts = Math.max(1, craft.getNumberOfRequestedCrafts());
        final List<ItemData> grid = new ArrayList<>();
        for (int i = 0; i < this.size * this.size; i++) {
            final ItemData item = this.uiItem(this.firstSlot + i);
            grid.add(item);
            if (!ItemTransactionValidator.isEmpty(item) && item.getCount() < numCrafts) {
                return Craft.failed("CRAFT_RECIPE: " + numCrafts + " crafts from a stack of " + item.getCount() + " in grid slot " + i + ", recipeNetId=" + netId);
            }
        }

        return switch (recipe) {
            case ShapedRecipeData shaped -> matchesShaped(shaped, grid, this.size) ? Craft.items(shaped.getResults(), numCrafts)
                    : Craft.failed("CRAFT_RECIPE: the grid does not match shaped recipe " + netId + " (" + shaped.getId() + ")");
            case ShapelessRecipeData shapeless when !matchesShapeless(shapeless.getIngredients(), grid) ->
                    Craft.failed("CRAFT_RECIPE: the grid does not match shapeless recipe " + netId + " (" + shapeless.getId() + ")");
            // The result of a shulker box recipe takes the data of an input.
            case ShapelessRecipeData shapeless when shapeless.getType() == CraftingDataType.SHULKER_BOX && grid.stream().anyMatch(UnknownItem::is) ->
                    Craft.unknown("CRAFT_RECIPE: shulker box recipe " + netId + " from an item Boar does not know", numCrafts, grid);
            case ShapelessRecipeData shapeless -> Craft.items(withUserData(shapeless, grid), numCrafts);
            // The client assembles a multi recipe from the grid items in code of its own for each one.
            case MultiRecipeData multi -> Craft.unknown("CRAFT_RECIPE: multi recipe " + multi.getUuid(), numCrafts, grid);
            default -> Craft.failed("CRAFT_RECIPE: recipe " + netId + " of type " + recipe.getType() + " is not a crafting grid recipe");
        };
    }

    // CraftHandlerCrafting::_handleAutoCraft: the recipe book takes the ingredients from anywhere in the inventory, so only the recipe's results count.
    // CraftingContainerManagerController::autoCraftItem fills the grid from the recipe's ingredients, and a multi recipe has none, so the client never sends one.
    private Craft handleAutoCraft(final AutoCraftRecipeAction auto) {
        final int netId = auto.getRecipeNetworkId();
        final int numCrafts = auto.getTimesCrafted();
        return switch (this.recipe(netId)) {
            case null -> Craft.failed("CRAFT_RECIPE_AUTO: unknown recipe " + netId);
            case CraftingRecipeData crafting when this.showsTag(crafting.getTag()) -> Craft.items(crafting.getResults(), numCrafts);
            default -> Craft.failed("CRAFT_RECIPE_AUTO: recipe " + netId + " is not a crafting grid recipe");
        };
    }

    // Whether the client crafts recipes of this tag in this grid: those of the crafting table, and in a workbench also those of a tag the server made.
    private boolean showsTag(final String tag) {
        return "crafting_table".equals(tag) || this.size == 3 && tag != null && !OTHER_SCREENS.contains(tag);
    }

    // UserDataShapelessRecipe::assemble: a shulker box recipe's result takes the data of the shulker box or storage item it is made of.
    private static List<ItemData> withUserData(final ShapelessRecipeData recipe, final List<ItemData> grid) {
        if (recipe.getType() != CraftingDataType.SHULKER_BOX || recipe.getResults().isEmpty()) {
            return recipe.getResults();
        }
        NbtMap data = null;
        for (final ItemData item : grid) {
            final String identifier = ItemTransactionValidator.isEmpty(item) ? "" : item.getDefinition().getIdentifier();
            if (item.getTag() != null && (identifier.endsWith("shulker_box") || identifier.endsWith("bundle"))) {
                data = item.getTag();
            }
        }
        return data == null ? recipe.getResults() : List.of(recipe.getResults().getFirst().toBuilder().tag(data).build());
    }

    private Craft handleCreative(final CraftCreativeAction creative) {
        if (this.player.actorGameType.gameType != GameType.CREATIVE) {
            return Craft.failed("CRAFT_CREATIVE: not in creative, gameType=" + this.player.actorGameType.gameType);
        }
        final ItemData item = this.inventory().getCreativeData().get(creative.getCreativeItemNetworkId());
        if (item == null) {
            return Craft.failed("CRAFT_CREATIVE: unknown creative item network id " + creative.getCreativeItemNetworkId());
        }
        return Craft.items(List.of(item), creative.getNumberOfRequestedCrafts());
    }

    // ShapedRecipe::matches: the pattern at any place in the grid, as it is or mirrored, with every other grid slot empty.
    static boolean matchesShaped(final ShapedRecipeData recipe, final List<ItemData> grid, final int size) {
        final int width = recipe.getWidth();
        final int height = recipe.getHeight();
        if (width > size || height > size || recipe.getIngredients().size() != width * height) {
            return false;
        }
        for (int left = 0; left + width <= size; left++) {
            for (int top = 0; top + height <= size; top++) {
                if (matchesAt(recipe, grid, size, left, top, false) || matchesAt(recipe, grid, size, left, top, true)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesAt(final ShapedRecipeData recipe, final List<ItemData> grid, final int size, final int left, final int top, final boolean mirrored) {
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < size; y++) {
                final ItemData item = grid.get(y * size + x);
                final int column = x - left;
                final int row = y - top;
                if (column < 0 || row < 0 || column >= recipe.getWidth() || row >= recipe.getHeight()) {
                    if (!ItemTransactionValidator.isEmpty(item)) {
                        return false;
                    }
                    continue;
                }
                final int patternColumn = mirrored ? recipe.getWidth() - 1 - column : column;
                if (!fits(recipe.getIngredients().get(row * recipe.getWidth() + patternColumn).getDescriptor(), item)) {
                    return false;
                }
            }
        }
        return true;
    }

    // ShapelessRecipe::matches: each ingredient takes an item of its own, and no item is left over.
    // The ingredients that name an item go first, so that one that fits any item does not take the item another one needs.
    static boolean matchesShapeless(final List<ItemDescriptorWithCount> ingredients, final List<ItemData> items) {
        final List<ItemData> left = new ArrayList<>(items.stream().filter(item -> !ItemTransactionValidator.isEmpty(item)).toList());
        final List<ItemDescriptorWithCount> ordered = ingredients.stream().sorted(Comparator.comparing(ingredient -> fitsAnyItem(ingredient.getDescriptor()))).toList();
        for (final ItemDescriptorWithCount ingredient : ordered) {
            for (int i = 0; i < Math.max(1, ingredient.getCount()); i++) {
                if (!takeFitting(ingredient.getDescriptor(), left)) {
                    return false;
                }
            }
        }
        return left.isEmpty();
    }

    // An item Boar does not know fits any ingredient, so it goes last.
    private static boolean takeFitting(final ItemDescriptor descriptor, final List<ItemData> items) {
        for (final boolean unknown : new boolean[]{false, true}) {
            for (int i = 0; i < items.size(); i++) {
                if (UnknownItem.is(items.get(i)) == unknown && fits(descriptor, items.get(i))) {
                    items.remove(i);
                    return true;
                }
            }
        }
        return false;
    }
}

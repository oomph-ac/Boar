package ac.boar.anticheat.compensated;

import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.ArmorContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerUIContainerCache;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.SlotPrediction;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.data.inventory.EnchantOptionData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.PotionMixData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RequiredArgsConstructor
public class CompensatedInventory {
    @Getter
    private final BoarPlayer player;

    @Getter
    @Setter
    private Map<Integer, RecipeData> craftingData = new HashMap<>();
    @Getter
    @Setter
    private Map<Integer, ItemData> creativeData = new HashMap<>();
    @Getter
    @Setter
    private List<PotionMixData> potionMixData = new ObjectArrayList<>();
    // The enchanting table's options the server last sent.
    @Getter
    @Setter
    private List<EnchantOptionData> enchantOptions = List.of();

    public int heldItemSlot;

    public final PlayerContainerCache inventoryContainer = new PlayerContainerCache(this);
    // The client's hand container, whose slot 1 is the offhand.
    public final ContainerCache handContainer = new ContainerCache(this, (byte) ContainerId.OFFHAND, ContainerType.INVENTORY, null, -1L, 0, 2);
    public static final int OFFHAND_SLOT = 1;
    public final ContainerCache armorContainer = new ArmorContainerCache(this);
    public final PlayerUIContainerCache playerUIContainer = new PlayerUIContainerCache(this);

    public ContainerCache openContainer = null;

    @Getter
    private final Map<Integer, ItemCache> bundleCache = new HashMap<>();

    // The slots each item stack request predicted, until the server answers it.
    public final Map<Integer, List<SlotPrediction>> pendingRequests = new LinkedHashMap<>();

    public int rejectionStreak;

    // For each slot of the player's inventory, the server's writes to it that went to the client and whose acknowledgment Boar has not had yet.
    private final int[] unansweredWrites = new int[36];

    // The ID of the item stack request of the input whose route runs now, from when Boar starts to check it.
    public Integer inputRequest;

    // The requests with an action Boar skipped or failed, until their answer.
    private final Set<Integer> uncheckedRequests = new LinkedHashSet<>();

    public boolean switchHeldSlot(final int slot) {
        if (slot < 0 || slot > 8) {
            return false;
        }

        // slot is the same, we can forward it to the server but no additional handling needs to happen here
        if (this.heldItemSlot == slot) {
            return true;
        }

        this.heldItemSlot = slot;
        return true;
    }

    public ContainerCache getContainer(byte id) {
        if (id == inventoryContainer.getId()) {
            return inventoryContainer;
        } else if (id == handContainer.getId()) {
            return handContainer;
        } else if (id == armorContainer.getId()) {
            return armorContainer;
        } else if (id == playerUIContainer.getId()) {
            return playerUIContainer;
        } else if (openContainer != null && id == openContainer.getId()) {
            return openContainer;
        }

        return null;
    }

    public void predict(final int requestId, final ContainerCache container, final int slot, final ItemCache item) {
        final List<SlotPrediction> predictions = this.pendingRequests.computeIfAbsent(requestId, id -> new ArrayList<>());
        // Prevent abuse against clients not sending back acknowledgments
        while (this.pendingRequests.size() > 64) {
            this.dropRequest(this.pendingRequests.keySet().iterator().next());
        }
        for (int i = 0; i < predictions.size(); i++) {
            final SlotPrediction prediction = predictions.get(i);
            if (prediction.container() == container && prediction.slot() == slot) {
                predictions.set(i, new SlotPrediction(container, slot, item, prediction.before()));
                container.predict(requestId, slot, item);
                return;
            }
        }

        predictions.add(new SlotPrediction(container, slot, item, container.get(slot)));
        container.predict(requestId, slot, item);
    }

    // Whether the client names another item for this inventory slot than the server's item, or the item the client last changed the slot to.
    // Boar cannot tell while a server write to the slot is unanswered, while a request on the slot waits for its answer, or when a request it did not check may have changed the slot, and the client names an empty slot after it used up or broke the item there.
    public boolean namesOtherItem(final int slot, final ItemData claimed) {
        if (slot < 0 || slot >= this.inventoryContainer.getContainerSize() || this.hasUnansweredWrite(slot) || this.inventoryContainer.hasPrediction(slot)) {
            return false;
        }
        final ItemData held = this.inventoryContainer.getItemFromSlot(slot).getData();
        if (ItemTransactionValidator.isEmpty(held) || ItemTransactionValidator.isEmpty(claimed) || ItemTransactionValidator.validate(held, claimed)) {
            return false;
        }
        final ItemData changedTo = this.inventoryContainer.getChangedByClient(slot);
        return changedTo == null || !ItemTransactionValidator.validate(changedTo, claimed);
    }

    public void countWrites(final int[] slots, final int by) {
        for (final int slot : slots) {
            if (slot >= 0 && slot < this.unansweredWrites.length) {
                this.unansweredWrites[slot] += by;
            }
        }
    }

    public boolean hasUnansweredWrite(final int slot) {
        return slot >= 0 && slot < this.unansweredWrites.length && this.unansweredWrites[slot] > 0;
    }

    public boolean hasUnansweredWrites() {
        return Arrays.stream(this.unansweredWrites).anyMatch(writes -> writes > 0);
    }

    public void markUnchecked(final int requestId) {
        this.uncheckedRequests.add(requestId);
        while (this.uncheckedRequests.size() > 64) {
            this.uncheckedRequests.remove(this.uncheckedRequests.iterator().next());
        }
    }

    public boolean isUnchecked(final int requestId) {
        return this.uncheckedRequests.contains(requestId);
    }

    // Drops the predictions of a request the server will not answer, or whose answer Boar no longer waits for.
    public List<SlotPrediction> dropRequest(final int requestId) {
        this.uncheckedRequests.remove(requestId);
        final List<SlotPrediction> predictions = this.pendingRequests.remove(requestId);
        if (predictions != null) {
            predictions.stream().map(SlotPrediction::container).distinct().forEach(container -> container.clearAllPredictions(requestId));
        }
        return predictions;
    }

    @NonNull
    public static Map<Enchantment, Integer> getEnchantments(final ItemData data) {
        if (data == null || data.getTag() == null || !data.getTag().containsKey("ench")) {
            return Map.of();
        }

        final Map<Enchantment, Integer> enchantmentMap = new HashMap<>();
        final List<NbtMap> enchantments = data.getTag().getList("ench", NbtType.COMPOUND);

        for (NbtMap nbtMap : enchantments) {
            if (!nbtMap.containsKey("id") || !nbtMap.containsKey("lvl")) {
                continue;
            }

            Enchantment bedrockEnchantment = Enchantment.byId(nbtMap.getShort("id"));
            if (bedrockEnchantment == null) {
                continue;
            }

            enchantmentMap.put(bedrockEnchantment, (int) nbtMap.getShort("lvl"));
        }

        return enchantmentMap;
    }
}

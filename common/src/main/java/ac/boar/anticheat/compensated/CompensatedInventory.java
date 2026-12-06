package ac.boar.anticheat.compensated;

import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.ArmorContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerUIContainerCache;
import ac.boar.anticheat.data.ItemUseTracker;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.SlotPrediction;
import ac.boar.anticheat.player.BoarPlayer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.PotionMixData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    public boolean switchHeldSlot(final int slot) {
        if (slot < 0 || slot > 8) {
            return false;
        }

        // slot is the same, we can forward it to the server but no additional handling needs to happen here
        if (this.heldItemSlot == slot) {
            return true;
        }

        this.heldItemSlot = slot;
        if (this.player.getItemUseTracker().getItem() != null || this.player.getFlagTracker().has(EntityFlag.USING_ITEM)) {
            this.player.getItemUseTracker().release();
            this.player.getItemUseTracker().setDirtyUsing(ItemUseTracker.DirtyUsing.NONE);
        }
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

    // Drops the predictions of a request the server will not answer, or whose answer Boar no longer waits for.
    public List<SlotPrediction> dropRequest(final int requestId) {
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

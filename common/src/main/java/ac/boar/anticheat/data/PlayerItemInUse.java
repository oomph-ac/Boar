package ac.boar.anticheat.data;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.content.ItemComponents;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.StringUtil;
import ac.boar.mappings.item.Item;
import ac.boar.mappings.item.Items;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemVersion;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;

import java.util.List;
import java.util.Map;
import java.util.Set;

// The item the client uses: a copy of the stack and its hotbar slot, as the client's PlayerItemInUse, and the ticks left, as its ItemInUseComponent.
@RequiredArgsConstructor
@Getter
@Setter
public class PlayerItemInUse {
    private final BoarPlayer player;

    private ItemData stack = ItemData.AIR;
    private Item item;
    private int slot = -1;
    // A MobEquipment selected a slot since the use started.
    private boolean selectedSinceStart;
    private int duration;
    private float slowdownFactor = DEFAULT_SLOWDOWN_FACTOR;
    // Whether the last tick had the use, so its time runs from the tick after the one it started in.
    private boolean wasUsing;
    // The use started with the item the client claimed, as Boar's held slot was empty or held an item Boar does not know.
    private boolean fromClaim;
    // The server's "using" metadata started the use, not a click, and the tick Boar sent that metadata.
    private boolean fromServer;
    private long serverStartSentTick;

    // The server's metadata says the player uses an item, but the client never started to use one.
    private boolean serverOnlyUse;
    // The tick Boar last stopped the use by the client's own rules.
    private long stopTick = Long.MIN_VALUE;

    // Tick the click-air that started this use arrived, and whether the client has since received the server's "using" metadata.
    private long transactionStartTick = -1;
    private boolean serverConfirmed;
    // Since this use started, the server sent its "using" metadata.
    private boolean serverSentUsing;
    // The slowdown waits for the client's answer to the "using" metadata.
    private boolean waitsForAnswer;
    // Server flags of the player that the client has not answered yet.
    private int unansweredServerFlags;
    // The last server flags the client answered say "using".
    private boolean serverFlagUsing;

    public boolean isUsingSpear() {
        if (this.item == null) {
            return false;
        }
        return this.item.is(Items.WOODEN_SPEAR) || this.item.is(Items.STONE_SPEAR) || this.item.is(Items.COPPER_SPEAR)
                || this.item.is(Items.IRON_SPEAR) || this.item.is(Items.GOLDEN_SPEAR) || this.item.is(Items.DIAMOND_SPEAR) || this.item.is(Items.NETHERITE_SPEAR);
    }

    public void preTick() {
        final boolean using = this.player.actorDataFlag.has(EntityFlag.USING_ITEM);
        if (using && this.wasUsing) {
            this.duration--;
        }
        this.wasUsing = using;

        if (!using) {
            return;
        }

        // Player::normalTick stops the use when the selected slot is another, when its item is not the same item (ItemStackBase::sameItem, without the count or the damage), and when the time runs out.
        if (this.stack != ItemData.AIR && this.item != null) {
            final CompensatedInventory inventory = this.player.compensatedInventory;
            final ItemCache usedSlot = inventory.inventoryContainer.get(this.slot);
            final ItemData held = usedSlot.getData();
            final boolean heldEmpty = usedSlot.isEmpty() || UnknownItem.is(held);
            // Boar's empty or unknown slot under a use of the claimed item is a gap in Boar's inventory, not the client's, so the item rules wait until the slot has an item Boar knows.
            if (this.fromClaim && !heldEmpty) {
                this.fromClaim = false;
                if (held.getDefinition().getRuntimeId() == this.stack.getDefinition().getRuntimeId()) {
                    this.stack = held;
                    this.duration = this.maxDuration() - (NO_LIMIT - this.duration);
                    this.slowdownFactor = this.readSlowdownFactor();
                }
            }
            final boolean sameItem = this.fromClaim || !heldEmpty && held.getDefinition().getRuntimeId() == this.stack.getDefinition().getRuntimeId();
            // The client sends the MobEquipment of a new slot after the click and an input, so the slot counts once it came or 2 inputs passed.
            final boolean slotCounts = this.selectedSinceStart || this.player.tick > this.transactionStartTick + 2;
            if (slotCounts && inventory.heldItemSlot != this.slot || !sameItem || this.duration <= 0) {
                this.stopTick = this.player.tick;
                this.release();
                return;
            }
            if (!this.fromClaim) {
                // PlayerItemInUse::updateItemInUse
                this.stack = held;
            }
        }

        if (this.item != null && this.item.is(Items.TRIDENT)) {
            this.player.sinceTridentUse++;
        }
    }

    // Stops the use on the server with the transaction a real client sends when it lets go of an item.
    public void releaseOnServer() {
        final CompensatedInventory inventory = this.player.compensatedInventory;
        final InventoryTransactionPacket release = new InventoryTransactionPacket();
        release.setTransactionType(InventoryTransactionType.ITEM_RELEASE);
        // Release, not consume
        release.setActionType(0);
        release.setHotbarSlot(inventory.heldItemSlot);
        release.setItemInHand(inventory.inventoryContainer.getHeldItemData());
        // The head position from the client's input before the one Boar is handling
        release.setHeadPosition(Vector3f.from(this.player.claim.position().x, this.player.claim.nativeOriginY(), this.player.claim.position().z));
        this.player.injectClientPacket(release);
    }

    public void selected() {
        this.selectedSinceStart = true;
    }

    public void postTick() {
        if (!this.player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
            if (this.stack != ItemData.AIR || this.item != null) {
                this.release();
            }
        }
    }

    public void release() {
        this.wasUsing = false;
        this.transactionStartTick = -1;
        this.serverConfirmed = false;
        this.serverSentUsing = false;
        this.waitsForAnswer = false;
        this.serverOnlyUse = false;

        this.player.lastItemUseStateChangeTick = this.player.tick;
        this.stack = ItemData.AIR;
        this.item = null;
        this.slot = -1;
        this.selectedSinceStart = false;
        this.fromServer = false;
        this.duration = 0;
        this.slowdownFactor = DEFAULT_SLOWDOWN_FACTOR;
        this.player.sinceTridentUse = 0;
        this.player.actorDataFlag.set(EntityFlag.USING_ITEM, false);
    }

    public boolean startFromTransaction(final ItemData usedItem, final Item item) {
        if (!canBeUsed(usedItem, item)) {
            return false;
        }

        // TridentItem::use: a trident with Riptide only in water or rain, and none that is broken. The client tests no vehicle here.
        if (item.is(Items.TRIDENT) && (usedItem.getTag() != null && (short) usedItem.getTag().getInt("Damage", 0) >= TRIDENT_MAX_DAMAGE
                || CompensatedInventory.getEnchantments(usedItem).containsKey(Enchantment.RIPTIDE) && !this.player.isInWaterOrRain())) {
            return false;
        }

        final String identifier = identifier(usedItem);
        if (identifier != null && CONSUMABLE_IDENTIFIERS.contains(identifier) && !identifier.equals("shield") && !ALWAYS_EDIBLE.contains(identifier) && this.player.hunger >= 20 && this.player.actorGameType.gameType != GameType.CREATIVE) {
            return false;
        }

        // A restart on the last tick of a confirmed use keeps the server's "using" flag as its confirmation.
        final boolean restarted = this.serverConfirmed && this.slot == this.player.compensatedInventory.heldItemSlot && this.isRestartedByClick();
        this.transactionStartTick = this.player.tick;
        this.waitsForAnswer = this.unansweredServerFlags > 0 || this.hasCooldown(usedItem, identifier) || this.lacksAmmo(usedItem, item);
        this.serverConfirmed = restarted && this.serverFlagUsing && !this.waitsForAnswer;
        this.serverSentUsing = this.serverConfirmed;
        this.serverOnlyUse = false;
        // The flag stays "using" on both sides through such a restart, so the client's use state did not change.
        if (!this.serverConfirmed) {
            this.player.lastItemUseStateChangeTick = this.player.tick;
        }
        this.stack = usedItem;
        this.item = item;
        this.slot = this.player.compensatedInventory.heldItemSlot;
        this.selectedSinceStart = false;
        this.fromServer = false;
        final ItemCache held = this.player.compensatedInventory.inventoryContainer.getHeldItemCache();
        this.fromClaim = held.isEmpty() || UnknownItem.is(held.getData());
        // Boar never checked a claimed item, so its use has no time and the default slowdown until Boar's slot has the item.
        this.duration = this.fromClaim ? NO_LIMIT : this.maxDuration();
        this.slowdownFactor = this.fromClaim ? DEFAULT_SLOWDOWN_FACTOR : this.readSlowdownFactor();
        this.wasUsing = false;
        this.player.sinceTridentUse = 0;
        this.player.actorDataFlag.set(EntityFlag.USING_ITEM, true);
        return true;
    }

    /**
     * Starts the use of the held item when the client answered the server's "using" metadata without a use of its own: the client then starts one with the held item and its
     * Item::getMaxUseDuration (ItemInUseComponentRemoveSystem::_tickStartOrStopUsingItemSystem 0x104a9d908), with no click. Boar does so only for an item the server added whose
     * use lasts ticks above 0, and keeps its other rules for the rest.
     */
    public boolean startFromServer(final long sentTick) {
        if (this.stack != ItemData.AIR || this.item != null) {
            return false;
        }
        final ItemCache held = this.player.compensatedInventory.inventoryContainer.getHeldItemCache();
        if (held.isEmpty() || UnknownItem.is(held.getData())) {
            return false;
        }
        final ItemData data = held.getData();
        try {
            // Only an item the server added has components.
            final ItemComponents components = this.player.gameContent.items().components(data.getDefinition().getIdentifier());
            final int ticks = components == null ? 0 : components.maxUseDuration();
            final Item item = BoarItemStack.of(this.player.getSession(), data).item();
            if (ticks <= 0 || item == null) {
                return false;
            }
            this.transactionStartTick = this.player.tick;
            this.serverConfirmed = true;
            this.serverSentUsing = true;
            this.waitsForAnswer = false;
            this.serverOnlyUse = false;
            this.player.lastItemUseStateChangeTick = this.player.tick;
            this.stack = data;
            this.item = item;
            this.slot = this.player.compensatedInventory.heldItemSlot;
            this.selectedSinceStart = false;
            this.fromClaim = false;
            this.fromServer = true;
            this.serverStartSentTick = sentTick;
            this.duration = ticks;
            this.slowdownFactor = this.readSlowdownFactor();
            this.wasUsing = false;
            this.player.sinceTridentUse = 0;
            this.player.actorDataFlag.set(EntityFlag.USING_ITEM, true);
            return true;
        } catch (Exception e) {
            this.player.fault("item components read", e);
            return false;
        }
    }

    // Whether metadata sent at this tick, which the client answered after the metadata that started this use, applies to this use.
    public boolean appliesToServerStartedUse(final long sentTick) {
        return this.fromServer && sentTick >= this.serverStartSentTick;
    }

    // AssignSynchedActorDataSystem writes every flag, and StartOrStopUsingItemSystem (0x104a9d908) then stops a use whose flag is gone.
    public void onServerFlagsSent(final boolean using) {
        this.unansweredServerFlags++;
        if (this.transactionStartTick < 0) {
            return;
        }
        if (using) {
            this.serverSentUsing = true;
        } else {
            this.waitsForAnswer = true;
        }
    }

    public void onServerFlagsApplied(final boolean using) {
        this.serverFlagUsing = using;
    }

    public void onServerFlagsAnswered() {
        this.unansweredServerFlags = Math.max(0, this.unansweredServerFlags - 1);
    }

    // The client slows itself from its own start, so the server's "using" is enough, unless flags without it may reach the client after the start and stop the use.
    public boolean isSlowdownCertain() {
        return this.serverConfirmed || this.serverSentUsing && !this.waitsForAnswer;
    }

    // GameMode::useItem (0x1093568d4) skips Item::use for an item on cooldown, but GameMode::baseUseItem still sends the click, and Boar does not know the cooldowns.
    private boolean hasCooldown(final ItemData usedItem, final String identifier) {
        if (identifier != null && COOLDOWN_IDENTIFIERS.contains(identifier)) {
            return true;
        }
        try {
            final NbtMap data = usedItem.getDefinition().getComponentData();
            return data != null && data.getCompound("components").containsKey("minecraft:cooldown");
        } catch (Exception e) {
            this.player.fault("cooldown read", e);
            return true;
        }
    }

    // A bow or a crossbow starts only with something to shoot, and Boar takes only an arrow or a firework rocket it knows as one.
    private boolean lacksAmmo(final ItemData usedItem, final Item item) {
        if (!item.is(Items.BOW) && !item.is(Items.CROSSBOW) || this.player.actorGameType.gameType == GameType.CREATIVE || CompensatedInventory.getEnchantments(usedItem).containsKey(Enchantment.INFINITY)) {
            return false;
        }
        final CompensatedInventory inventory = this.player.compensatedInventory;
        for (int slot = 0; slot < inventory.inventoryContainer.getContainerSize(); slot++) {
            if (isAmmo(inventory.inventoryContainer.get(slot).getData(), item)) {
                return false;
            }
        }
        return !isAmmo(inventory.handContainer.get(1).getData(), item);
    }

    private static boolean isAmmo(final ItemData data, final Item weapon) {
        if (data == null || data.getDefinition() == null || data.getDefinition().getIdentifier() == null || UnknownItem.is(data)) {
            return false;
        }
        final String identifier = StringUtil.sanitizePrefix(data.getDefinition().getIdentifier());
        return identifier.equals("arrow") || identifier.equals("tipped_arrow") || identifier.equals("spectral_arrow") || weapon.is(Items.CROSSBOW) && identifier.equals("firework_rocket");
    }

    public void onServerUsingAcked(final long sentTick) {
        if (this.transactionStartTick >= 0 && sentTick >= this.transactionStartTick) {
            this.serverConfirmed = true;
        }
    }

    // ItemUseSlowdownSystemImpl::doItemUseSlowdownSystem (0x104ab118c): 0.35, or for a component-based item with minecraft:use_modifiers its movement_modifier, and 1.0 when it has none.
    // The client's schema reader takes the modifier only from a float tag. Boar keeps it as it is: the schema limits it to 0 to 1 (bindType 0x10bc89d5c), but BasicNumericConstraint::validateValue (0x10318d20c) only logs a value past that, and the slowdown does not clamp it.
    private float readSlowdownFactor() {
        try {
            final ItemDefinition definition = this.stack.getDefinition();
            if (definition != null && definition.isComponentBased() && definition.getComponentData() != null
                    && definition.getComponentData().get("components") instanceof NbtMap components
                    && components.get("minecraft:use_modifiers") instanceof NbtMap modifiers) {
                // A modifier that is not a finite number breaks the client's own movement, so Boar takes 1.
                return modifiers.get("movement_modifier") instanceof Float movement && Float.isFinite(movement) ? movement : 1.0F;
            }
        } catch (Exception e) {
            player.fault("use modifiers read", e);
        }
        return DEFAULT_SLOWDOWN_FACTOR;
    }

    public boolean canBeUsed(final ItemData usedItem, Item item) {
        // This way we can support custom item use duration too, also wrap this since I don't trust myself enough.
        try {
            final ItemDefinition definition = usedItem.getDefinition();
            final NbtMap map = definition.getComponentData();
            // The client makes a ComponentItem only of a data-driven item that is not vanilla (ItemRegistry::initClient), and starts its use only from a component's OnUse: minecraft:use_modifiers (0x10968f5cc),
            // minecraft:food (FoodItemComponent::use 0x109bfced4), minecraft:throwable (0x10967e808) or minecraft:shooter (0x1095c85b4). Their values decide whether it starts, which Boar leaves to the server's confirmation.
            if (definition.getVersion() == ItemVersion.DATA_DRIVEN && this.player.gameContent.items().isServerItem(definition.getIdentifier())) {
                return map != null && map.get("components") instanceof NbtMap components && USE_COMPONENTS.stream().anyMatch(name -> components.get(name) instanceof NbtMap);
            }
            if (map != null) {
                NbtMap components = map.getCompound("components");
                if (components == null) {
                    return true;
                }

                if (components.containsKey("minecraft:use_duration")) {
                    return true;
                }

                if (components.getCompound("minecraft:use_modifiers").containsKey("use_duration")) {
                    return true;
                }

                if (components.getCompound("item_properties").containsKey("use_duration")) {
                    return true;
                }
            }
        } catch (Exception e) {
            player.fault("use duration read", e);
        }

        // some items may not always carry a readable use_duration component?
        if (isKnownConsumable(usedItem)) {
            return true;
        }

        return item.is(Items.BOW) || item.is(Items.CROSSBOW) ||
                item.is(Items.TRIDENT) || item.is(Items.ENDER_EYE) ||
                item.is(Items.SPYGLASS) || item.is(Items.OMINOUS_BOTTLE) || item.is(Items.POTION);
    }

    private static final List<String> USE_COMPONENTS = List.of("minecraft:use_modifiers", "minecraft:food", "minecraft:throwable", "minecraft:shooter");

    private static final Set<String> COOLDOWN_IDENTIFIERS = Set.of("chorus_fruit", "ender_pearl", "goat_horn", "shield");

    private static final Map<String, Integer> CONSUME_TICKS = Map.of(
            "dried_kelp", 16,
            "honey_bottle", 40
    );
    private static final int DEFAULT_CONSUME_TICKS = 32;
    private static final float DEFAULT_SLOWDOWN_FACTOR = 0.35F;
    // TridentItem::getMaxDamage of the vanilla trident.
    private static final int TRIDENT_MAX_DAMAGE = 250;
    // The use of an item Boar does not know the time of never runs out.
    private static final int NO_LIMIT = Integer.MAX_VALUE;

    // The click that ends the use of food on its last tick. The client sends none for another item, whose use it ends by itself (Player::completeUsingItem 0x109447eb8).
    public boolean isFinishedConsuming(final ItemData heldItem) {
        if (heldItem == null || !heldItem.equals(this.stack, false, false, false)) {
            return false;
        }
        return this.isPastConsumeDuration() && this.isFood();
    }

    // A click on the last tick of the use of an item that is not food is the client's next use, as it ended this one by itself.
    public boolean isRestartedByClick() {
        return this.isPastConsumeDuration() && !this.isFood();
    }

    private boolean isFood() {
        final String identifier = identifier(this.stack);
        if (identifier != null && !identifier.equals("shield") && (CONSUMABLE_IDENTIFIERS.contains(identifier) || this.item.is(Items.POTION) || this.item.is(Items.OMINOUS_BOTTLE))) {
            return true;
        }
        try {
            final NbtMap data = this.stack.getDefinition().getComponentData();
            return data != null && data.get("components") instanceof NbtMap components && components.get("minecraft:food") instanceof NbtMap;
        } catch (Exception e) {
            this.player.fault("food read", e);
            return true;
        }
    }

    // The last tick of the use.
    public boolean isPastConsumeDuration() {
        if (!this.wasUsing || this.item == null || !this.player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
            return false;
        }

        return this.maxDuration() != NO_LIMIT && this.duration <= 1;
    }

    private int maxDuration() {
        final String identifier = identifier(this.stack);
        final boolean consumable = identifier != null && !identifier.equals("shield") && (CONSUMABLE_IDENTIFIERS.contains(identifier) || this.item.is(Items.POTION) || this.item.is(Items.OMINOUS_BOTTLE));
        if (consumable) {
            return CONSUME_TICKS.getOrDefault(identifier, DEFAULT_CONSUME_TICKS);
        }
        return identifier == null ? NO_LIMIT : this.customDuration();
    }

    /**
     * The ticks of a use of an item the server added, as the client's Item::getMaxUseDuration (0x10989e7fc) gives them, which minecraft:use_modifiers starts the use with (its OnUse at 0x10968f5cc calls Player::startUsingItem at 0x10968f63c).
     * NO_LIMIT when the item has no ticks above 0.
     */
    private int customDuration() {
        try {
            final ItemComponents components = this.player.gameContent.items().components(this.stack.getDefinition().getIdentifier());
            final int ticks = components == null ? 0 : components.maxUseDuration();
            return ticks > 0 ? ticks : NO_LIMIT;
        } catch (Exception e) {
            this.player.fault("item components read", e);
            return NO_LIMIT;
        }
    }

    private String identifier(final ItemData item) {
        try {
            final String identifier = item.getDefinition().getIdentifier();
            return identifier == null ? null : StringUtil.sanitizePrefix(identifier);
        } catch (Exception e) {
            this.player.fault("item identifier read", e);
            return null;
        }
    }

    // Can be eaten/drunk even with full hunger.
    private static final Set<String> ALWAYS_EDIBLE = Set.of(
            "golden_apple", "enchanted_golden_apple", "chorus_fruit", "honey_bottle", "suspicious_stew", "milk_bucket"
    );

    private static final java.util.Set<String> CONSUMABLE_IDENTIFIERS = java.util.Set.of(
            "milk_bucket", "honey_bottle", "suspicious_stew", "mushroom_stew", "rabbit_stew", "beetroot_soup",
            "apple", "golden_apple", "enchanted_golden_apple", "melon_slice", "sweet_berries", "glow_berries",
            "chorus_fruit", "dried_kelp", "cookie", "bread", "carrot", "golden_carrot", "potato", "baked_potato",
            "poisonous_potato", "beetroot", "pumpkin_pie", "spider_eye", "rotten_flesh", "pufferfish",
            "tropical_fish", "cod", "cooked_cod", "salmon", "cooked_salmon", "beef", "cooked_beef", "porkchop",
            "cooked_porkchop", "chicken", "cooked_chicken", "mutton", "cooked_mutton", "rabbit", "cooked_rabbit",
            "shield"
    );

    private boolean isKnownConsumable(final ItemData usedItem) {
        try {
            final String identifier = usedItem.getDefinition().getIdentifier();
            if (identifier == null) {
                return false;
            }
            return CONSUMABLE_IDENTIFIERS.contains(StringUtil.sanitizePrefix(identifier));
        } catch (Exception e) {
            this.player.fault("item identifier read", e);
            return false;
        }
    }
}

package ac.oomph.boarium.boar;

import ac.boar.anticheat.content.GameItems;
import ac.boar.anticheat.content.ItemComponents;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.data.BlockMappingInfo;
import ac.boar.anticheat.util.Reference;
import ac.boar.mappings.item.Item;
import ac.oomph.boarium.boar.BedrockItems.BedrockItem;
import ac.oomph.boarium.boar.blocks.BedrockPalette;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemVersion;
import org.cloudburstmc.protocol.common.DefinitionRegistry;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The items of one player's game: its client version's items, and the ones of its first server's item definitions that the version does not have.
 * Only used on the client's event loop, where Boar runs.
 */
final class BedrockGameItems implements GameItems {
    // Far more than a server has items of its own
    static final int OWN_LIMIT = 1024;
    private static final BlockDefinition NO_BLOCK = () -> 0;

    private final BedrockItems.Version version;
    final DefinitionRegistry<ItemDefinition> definitions;
    // The client's block mapping, whose palette has the server's custom blocks
    private final BlockMappingInfo blocks;
    private final Map<String, BedrockItem> own = new HashMap<>();
    private final Map<String, Optional<ItemComponents>> components = new HashMap<>();

    BedrockGameItems(BedrockItems.Version version, DefinitionRegistry<ItemDefinition> definitions, BlockMappingInfo blocks) {
        this.version = version;
        this.definitions = definitions;
        this.blocks = blocks;
    }

    // Runs for every slot Boar reads, so it gives the item's shared stack, which keeps the item but not the count or NBT.
    @Override
    public BoarItemStack stack(ItemData data) {
        ItemDefinition definition = data.getDefinition();
        if (definition == null || data.getCount() <= 0 || UnknownItem.is(data)) {
            return BedrockItems.AIR.stack;
        }
        return this.item(definition.getIdentifier()).stack;
    }

    @Override
    public ItemData data(Reference<Item> reference, int amount) {
        ItemDefinition definition = reference.find().map(item -> this.definitions.getDefinition(item.toString())).orElse(null);
        if (definition == null || amount <= 0) {
            return ItemData.AIR;
        }
        return ItemData.builder().definition(definition).count(amount).blockDefinition(NO_BLOCK).build();
    }

    @Override
    public boolean isServerItem(String name) {
        return name != null && !this.version.items.containsKey(name);
    }

    // The client also gives a vanilla item the components the server sent for it (ItemRegistry::initClient, Item::initializeFromNetwork 0x109898d30), which Boar does not read yet.
    @Override
    public ItemComponents components(String name) {
        if (!this.isServerItem(name)) {
            return null;
        }
        Optional<ItemComponents> components = this.components.get(name);
        if (components == null) {
            if (this.components.size() >= OWN_LIMIT) {
                return null;
            }
            components = Optional.ofNullable(BedrockItemComponents.read(this.definitions.getDefinition(name)));
            this.components.put(name, components);
        }
        return components.orElse(null);
    }

    private BedrockItem item(String name) {
        BedrockItem item = this.version.items.get(name);
        return item != null ? item : this.own(name);
    }

    private BedrockItem own(String name) {
        BedrockItem item = this.own.get(name);
        if (item == null) {
            if (this.own.size() >= OWN_LIMIT) {
                return BedrockItems.UNKNOWN;
            }
            item = this.ownItem(name);
            this.own.put(name, item);
        }
        return item;
    }

    /**
     * The item of a name the server added. ItemRegistry::initClient makes a ComponentItem of a data-driven item, which places the block its minecraft:block_placer names.
     * It makes no item of version NONE, so ItemRegistry::finishedRegistration makes the block item of a custom block of that name. A legacy item is a plain item of that name, so the block item gets another name.
     * An item that places a block Boar does not place is a block item without a block, which Boar counts down without placing anything.
     */
    private BedrockItem ownItem(String name) {
        ItemDefinition definition = this.definitions.getDefinition(name);
        ItemVersion version = definition == null ? null : definition.getVersion();
        if (version == ItemVersion.NONE && BedrockPalette.hasBlock(this.blocks, name)) {
            return new BedrockItem(name, BedrockPalette.placedBlock(this.blocks, name), true);
        }
        if (version != ItemVersion.DATA_DRIVEN
                || !(blockPlacer(definition.getComponentData()) instanceof NbtMap placer)
                || !(placer.get("block") instanceof String block)
                || !BedrockPalette.hasBlock(this.blocks, block)) {
            return new BedrockItem(name, null, false);
        }
        // PlanterItemComponent::canUseOn allows any clicked block when use_on is empty, and only the blocks it lists otherwise, which Boar does not check.
        boolean anyBlock = !placer.containsKey("use_on") || placer.get("use_on") instanceof NbtList<?> useOn && useOn.isEmpty();
        return new BedrockItem(name, anyBlock ? BedrockPalette.placedBlock(this.blocks, block) : null, true);
    }

    private static Object blockPlacer(NbtMap data) {
        return data != null && data.get("components") instanceof NbtMap components ? components.get("minecraft:block_placer") : null;
    }
}

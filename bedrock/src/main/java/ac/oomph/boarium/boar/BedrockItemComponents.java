package ac.oomph.boarium.boar;

import ac.boar.anticheat.content.GameContent;
import ac.boar.anticheat.content.ItemComponents;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemVersion;
import org.cloudburstmc.protocol.common.DefinitionRegistry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The components of the items a server added, read from the item registry of the client's first server, which the client keeps for its whole game.
 * Each item is read once, the first time Boar asks for it.
 */
final class BedrockItemComponents implements GameContent.CustomItems {
    // As BedrockItems' own items: far more than a server has items of its own
    static final int MAX_ITEMS = BedrockItems.SessionItems.OWN_LIMIT;
    // The client has no cap on a digger's blocks; Boar keeps no more than this many.
    static final int MAX_DESTROY_SPEEDS = 1024;

    private final BedrockItems.Version version;
    private final DefinitionRegistry<ItemDefinition> definitions;
    private final Map<String, Optional<ItemComponents>> read = new HashMap<>();

    BedrockItemComponents(BedrockItems.Version version, DefinitionRegistry<ItemDefinition> definitions) {
        this.version = version;
        this.definitions = definitions;
    }

    // NONE when Boar does not know the client's vanilla items, as it then cannot tell which items the server added
    static GameContent.CustomItems of(int protocol, DefinitionRegistry<ItemDefinition> definitions) {
        BedrockItems.Version version = definitions == null ? null : BedrockItems.forProtocol(protocol);
        return version == null ? GameContent.CustomItems.NONE : new BedrockItemComponents(version, definitions);
    }

    @Override
    public boolean isServerItem(String name) {
        return name != null && !this.version.items.containsKey(name);
    }

    // The client also gives a vanilla item the components the server sent for it (ItemRegistry::initClient, Item::initializeFromNetwork 0x109898d30), which Boar does not read yet.
    @Override
    public synchronized ItemComponents components(String name) {
        if (name == null || this.version.items.containsKey(name)) {
            return null;
        }
        Optional<ItemComponents> components = this.read.get(name);
        if (components == null) {
            if (this.read.size() >= MAX_ITEMS) {
                return null;
            }
            components = Optional.ofNullable(read(this.definitions.getDefinition(name)));
            this.read.put(name, components);
        }
        return components.orElse(null);
    }

    /**
     * The components of a definition, or null when the client makes no ComponentItem of it. ItemRegistry::initClient (0x1096e790c) makes one only of a data-driven item, and gives it the definition's "components" compound.
     * ComponentItem::initializeFromNetwork (0x109a41f38) reads item_properties, then the other components.
     */
    static ItemComponents read(ItemDefinition definition) {
        if (definition == null || definition.getVersion() != ItemVersion.DATA_DRIVEN || definition.getComponentData() == null
                || !(definition.getComponentData().get("components") instanceof NbtMap components)) {
            return null;
        }
        ItemComponents.Properties properties = components.get("item_properties") instanceof NbtMap map ? properties(map) : null;
        ItemComponents.UseModifiers useModifiers = components.get("minecraft:use_modifiers") instanceof NbtMap map ? useModifiers(map) : null;
        ItemComponents.Digger digger = components.get("minecraft:digger") instanceof NbtMap map ? digger(map) : null;
        return new ItemComponents(properties, useModifiers, digger);
    }

    // ComponentItem::initializeFromNetwork reads each field only from its own tag type, else false or 0, and keeps the low byte of max_stack_size (ComponentItem::getMaxStackSize 0x109a3ac94 reads it with ldrb).
    private static ItemComponents.Properties properties(NbtMap map) {
        return new ItemComponents.Properties(
                flag(map, "allow_off_hand"),
                flag(map, "can_destroy_in_creative"),
                map.get("max_stack_size") instanceof Integer size ? size & 0xFF : 0,
                map.get("mining_speed") instanceof Float speed ? speed : 0,
                map.get("use_duration") instanceof Integer duration ? duration : 0);
    }

    // The client's NBT schema reader takes a float only from a float tag (NBTSchemaReader::asFloat). Boar has not followed what it does with another tag, so it reads none.
    private static ItemComponents.UseModifiers useModifiers(NbtMap map) {
        return new ItemComponents.UseModifiers(map.get("use_duration") instanceof Float duration ? duration : null, map.get("movement_modifier") instanceof Float modifier ? modifier : null);
    }

    // DiggerItemComponent's schema (bindType 0x109bee144): use_efficiency, and destroy_speeds, each a block and a speed. Boar keeps only the entries of a string or compound block and an int speed.
    private static ItemComponents.Digger digger(NbtMap map) {
        List<ItemComponents.DestroySpeed> speeds = new ArrayList<>();
        if (map.get("destroy_speeds") instanceof NbtList<?> list && list.getType() == NbtType.COMPOUND) {
            for (Object element : list) {
                if (speeds.size() == MAX_DESTROY_SPEEDS) {
                    break;
                }
                NbtMap entry = (NbtMap) element;
                Object block = entry.get("block");
                if ((block instanceof String || block instanceof NbtMap) && entry.get("speed") instanceof Integer speed) {
                    speeds.add(new ItemComponents.DestroySpeed(block, speed));
                }
            }
        }
        return new ItemComponents.Digger(flag(map, "use_efficiency"), List.copyOf(speeds));
    }

    private static boolean flag(NbtMap map, String name) {
        return map.get(name) instanceof Byte value && value != 0;
    }
}

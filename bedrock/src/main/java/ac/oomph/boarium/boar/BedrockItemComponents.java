package ac.oomph.boarium.boar;

import ac.boar.anticheat.content.ItemComponents;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemVersion;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the components of an item a server added from its definition.
 */
final class BedrockItemComponents {
    // The client has no cap on a digger's blocks; Boar keeps no more than this many.
    static final int MAX_DESTROY_SPEEDS = 1024;

    private BedrockItemComponents() {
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

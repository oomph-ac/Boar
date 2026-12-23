package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.TypeInfo;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

// The actor flags of the entity, such as sprinting or swimming (entt::type_info<ActorDataFlagComponent> 10162afdc)
public final class ActorDataFlagComponent implements CopyableComponent<ActorDataFlagComponent> {
    public static final TypeInfo<ActorDataFlagComponent> TYPE = TypeInfo.of(ActorDataFlagComponent.class);

    private final Set<EntityFlag> flags = EnumSet.noneOf(EntityFlag.class);

    public void clear() {
        this.flags.clear();
    }

    public void set(final EntityFlag flag, boolean value) {
        if (value) {
            this.flags.add(flag);
        } else {
            this.flags.remove(flag);
        }
    }

    public boolean has(final EntityFlag flag) {
        return flags.contains(flag);
    }

    // The flags a packet of the server sets on the client. The client has its flags in three words, takes each word the packet holds as a whole, and keeps the others (AssignSynchedActorDataSystem 1050a0a28). A server that hands Boar its packets before they are encoded can leave out a flag that is off.
    public static Map<EntityFlag, Boolean> completeWords(final Map<EntityFlag, Boolean> flags) {
        final Set<Integer> words = new HashSet<>();
        flags.keySet().forEach(flag -> words.add(word(flag)));
        final Map<EntityFlag, Boolean> complete = new EnumMap<>(EntityFlag.class);
        for (final EntityFlag flag : EntityFlag.values()) {
            if (words.contains(word(flag))) {
                complete.put(flag, Boolean.TRUE.equals(flags.get(flag)));
            }
        }
        return complete;
    }

    // Cloudburst lists the flags in the order of their bits, apart from two.
    private static int word(final EntityFlag flag) {
        return switch (flag) {
            case CAN_DASH -> 0;
            case LAYING_DOWN -> 1;
            default -> flag.ordinal() / Long.SIZE;
        };
    }

    public EnumSet<EntityFlag> cloneFlags() {
        final EnumSet<EntityFlag> flags = EnumSet.noneOf(EntityFlag.class);
        flags.addAll(this.flags);

        return flags;
    }

    public void restoreFlags(final Set<EntityFlag> flags) {
        this.flags.clear();
        this.flags.addAll(flags);
    }

    @Override
    public ActorDataFlagComponent copy() {
        final ActorDataFlagComponent copy = new ActorDataFlagComponent();
        copy.copyFrom(this);
        return copy;
    }

    @Override
    public void copyFrom(final ActorDataFlagComponent source) {
        if (source != this) {
            this.restoreFlags(source.flags);
        }
    }
}

package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.TypeInfo;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.EnumSet;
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

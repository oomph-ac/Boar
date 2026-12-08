package ac.boar.anticheat.entity;

import java.util.List;

// The name of a system, the entities it runs on and the components it uses, as the client's SystemInfo (~SystemInfo 1007676d4).
// include and exclude choose the entities, as the Include and Exclude lists and the required components of a client system's tick function do.
// read and write declare the access, as the Read and Write lists of the client's StrictExecutionContext do. No code checks them.
public final class SystemInfo {
    private final String name;
    private final long includeMask, excludeMask;
    private final List<TypeInfo<?>> read, write;

    public SystemInfo(final String name, final List<TypeInfo<?>> include, final List<TypeInfo<?>> exclude, final List<TypeInfo<?>> read, final List<TypeInfo<?>> write) {
        this.name = name;
        this.includeMask = mask(include);
        this.excludeMask = mask(exclude);
        this.read = List.copyOf(read);
        this.write = List.copyOf(write);
    }

    boolean matches(final EntityContext entity) {
        final long mask = entity.mask();
        return (mask & this.includeMask) == this.includeMask && (mask & this.excludeMask) == 0;
    }

    private static long mask(final List<TypeInfo<?>> types) {
        long mask = 0;
        for (final TypeInfo<?> type : types) {
            mask |= type.bit();
        }
        return mask;
    }

    @Override
    public String toString() {
        return this.name;
    }
}

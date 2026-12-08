package ac.boar.anticheat.entity;

import java.util.ArrayList;
import java.util.List;

// The systems in the order they run, as the client's EntitySystems (EntitySystems::EntitySystems 10514cb68) keeps them in the order of registerTickingSystem (10514df70).
// Boar has one list of systems and no categories, tick modes or threads.
public final class EntitySystems {
    private record Registration(SystemInfo info, ITickingSystem system) {
    }

    private final List<Registration> systems = new ArrayList<>();

    public void registerTickingSystem(final SystemInfo info, final ITickingSystem system) {
        this.systems.add(new Registration(info, system));
    }

    // EntitySystems::tick (10514d6f0)
    public void tick(final EntityRegistry registry) {
        final List<EntityContext> entities = registry.getEntities();
        for (final Registration registration : this.systems) {
            for (int i = 0; i < entities.size(); i++) {
                final EntityContext entity = entities.get(i);
                if (registration.info.matches(entity)) {
                    registration.system.singleTick(registry, entity);
                }
            }
        }
    }
}

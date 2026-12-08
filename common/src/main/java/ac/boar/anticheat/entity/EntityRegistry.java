package ac.boar.anticheat.entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

// The entities of one player. The client's EntityRegistry (~EntityRegistry 10c57fe9c) holds the entities of a level.
public final class EntityRegistry {
    private final List<EntityContext> entities = new ArrayList<>();
    private final List<EntityContext> view = Collections.unmodifiableList(this.entities);

    public EntityContext createEntity() {
        final EntityContext entity = new EntityContext(this);
        this.entities.add(entity);
        return entity;
    }

    public void destroyEntity(final EntityContext entity) {
        if (entity.getRegistry() != this || !this.entities.remove(entity)) {
            throw new IllegalArgumentException("The entity is not in this registry");
        }
        entity.destroy();
    }

    // In the order of creation.
    public List<EntityContext> getEntities() {
        return this.view;
    }
}

package ac.boar.mappings.entity;

import org.cloudburstmc.math.vector.Vector3i;
import org.jetbrains.annotations.Nullable;

public interface Entity {

    EntityDefinition definition();

    @Nullable
    Entity vehicle();

    @Nullable
    Vector3i bedPosition();

    void releaseItem();
}

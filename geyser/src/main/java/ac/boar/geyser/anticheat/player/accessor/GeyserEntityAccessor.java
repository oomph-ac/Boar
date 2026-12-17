package ac.boar.geyser.anticheat.player.accessor;

import ac.boar.anticheat.player.accessor.EntityAccessor;
import ac.boar.geyser.mappings.entity.GeyserEntityDefinition;
import ac.boar.mappings.entity.EntityDefinition;
import org.geysermc.geyser.session.GeyserSession;

public record GeyserEntityAccessor(GeyserSession session) implements EntityAccessor {

    @Override
    public EntityDefinition definitionByRuntimeId(long runtimeId) {
        org.geysermc.geyser.entity.type.Entity entity = this.session.getEntityCache().getEntityByGeyserId(runtimeId);
        if (entity == null || entity.getJavaDefinition() == null) {
            return null;
        }

        return new GeyserEntityDefinition(entity.getJavaDefinition());
    }
}

package ac.boar.geyser.mappings.entity;

import ac.boar.mappings.entity.Entity;
import ac.boar.mappings.entity.EntityDefinition;
import org.cloudburstmc.math.vector.Vector3i;
import org.geysermc.geyser.entity.type.player.PlayerEntity;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;

public record GeyserEntity(org.geysermc.geyser.entity.type.Entity handle) implements Entity {

    @Override
    public EntityDefinition definition() {
        return new GeyserEntityDefinition(this.handle.getJavaDefinition());
    }

    @Override
    public Entity vehicle() {
        org.geysermc.geyser.entity.type.Entity vehicle = this.handle.getVehicle();
        if (vehicle == null) {
            return null;
        }

        return new GeyserEntity(vehicle);
    }

    @Override
    public Vector3i bedPosition() {
        if (!(this.handle instanceof PlayerEntity playerEntity)) {
            return null;
        }

        return playerEntity.getBedPosition();
    }

    @Override
    public void releaseItem() {
        if (this.handle instanceof SessionPlayerEntity sessionEntity) {
            sessionEntity.getSession().releaseItem();
        }
    }
}

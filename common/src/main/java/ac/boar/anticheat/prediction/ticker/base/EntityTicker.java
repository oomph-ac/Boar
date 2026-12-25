package ac.boar.anticheat.prediction.ticker.base;

import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.prediction.LiquidPhysicsSystem;
import ac.boar.anticheat.player.BoarPlayer;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

@RequiredArgsConstructor
public class EntityTicker {
    protected final BoarPlayer player;

    public void tick() {
        this.baseTick();
    }

    public void baseTick() {
        player.inBlockState = null;

        LiquidPhysicsSystem.senseEyes(player, LiquidPhysicsSystem.senseWater(player));
        this.updateSwimming();
    }

    private void updateSwimming() {
        if (player.actorDataFlag.has(EntityFlag.SWIMMING)) {
            player.actorDataFlag.set(EntityFlag.SWIMMING, player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) && player.getVehicleData() == null);
        }
    }
}

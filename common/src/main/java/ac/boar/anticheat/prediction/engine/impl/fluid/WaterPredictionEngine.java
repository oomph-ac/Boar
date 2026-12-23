package ac.boar.anticheat.prediction.engine.impl.fluid;

import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.prediction.engine.base.PredictionEngine;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

import java.util.Map;

public class WaterPredictionEngine extends PredictionEngine {

    private float strideLevel;
    private boolean dolphinBoost;

    public WaterPredictionEngine(final BoarPlayer player, final Vec3 input) {
        super(player, input);
    }

    @Override
    public Vec3 travel(Vec3 vec3) {
        ItemData boostSlot = player.compensatedInventory.armorContainer.getBacking(3).getData();
        Map<Enchantment, Integer> enchantments = CompensatedInventory.getEnchantments(boostSlot);
        Integer depthStrider = enchantments.get(Enchantment.DEPTH_STRIDER);

        // WaterTravelSystem::doTickWaterTravelSystem
        this.strideLevel = depthStrider == null ? 0 : MathUtil.clamp(depthStrider, 0, 3);
        this.dolphinBoost = player.movementEffects.dolphinBoost && player.actorDataFlag.has(EntityFlag.SWIMMING);
        final float level = this.effectiveStrideLevel();
        final float speed;
        if (this.dolphinBoost) {
            speed = 0.02F * 2.0F * (this.strideLevel / 3.0F * 0.3F + 0.7F);
        } else {
            speed = level > 0 ? 0.02F + ((player.getSpeed() - 0.02F) * level) / 3.0F : 0.02F;
        }

        player.getMovementTrace().log("water: depthStrider=" + depthStrider + " accelLevel=" + level + " dolphinBoost=" + this.dolphinBoost + " speed=" + speed);
        return this.moveRelative(vec3, speed);
    }

    @Override
    public void finalizeMovement() {
        this.finalizeMovement(null);
    }

    @Override
    public void finalizeMovement(final BounceGravityCorrection correction) {
        boolean sprinting = player.actorDataFlag.has(EntityFlag.SPRINTING);

        // Yep, on bedrock the player can move fast in water just by sprinting, not swimming, and they can sprint in water yay!
        // This was natively fixed in 1.21.80 but then the fix was removed in 1.21.81 (lol), so if you want to support
        // any version below 1.21.90, and if the version is >= 1.21.80 and < 1.21.90 then you will have to bruteforce to
        // see if player is actually water sprinting or not, since there is no actual way to tell.
        // MobMovementDrag::tickApplyWaterDrag reads the SPRINTING data flag so a sprint-swimming client keeps that flag set
        // for the whole swim, in every stick direction
        boolean fastTickEnd = sprinting || player.input.has(PlayerAuthInputData.STOP_SWIMMING);

        float f = fastTickEnd ? 0.9F : 0.8F;
        if (!this.dolphinBoost) {
            f += (0.54600006f - f) * (this.effectiveStrideLevel() / 3.0F);
        }

        player.stateVector.velocity = player.stateVector.velocity.multiply(f, 0.8F, f);
        final boolean levitating = this.levitate();
        // MobMovementGravity::tickPlayerWaterGravity (inlined at 105b80600), which also pulls a player without gravity down
        if (!levitating && !player.actorDataFlag.has(EntityFlag.SWIMMING)) {
            player.stateVector.velocity.y = BounceGravityCorrection.applyGravity(player.stateVector.velocity.y, -0.005F, correction);
        }
    }

    // ref WaterTravelSystem::doTickWaterTravelSystem and MobMovementDrag::tickApplyWaterDrag
    private float effectiveStrideLevel() {
        return player.entityContext.hasComponent(OnGroundFlagComponent.TYPE) ? this.strideLevel : this.strideLevel * 0.5F;
    }
}

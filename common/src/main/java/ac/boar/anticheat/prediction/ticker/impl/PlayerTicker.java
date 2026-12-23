package ac.boar.anticheat.prediction.ticker.impl;

import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.data.FluidState;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.Map;

public class PlayerTicker extends LivingTicker {
    public PlayerTicker(BoarPlayer player) {
        super(player);
    }

    @Override
    public Vec3 applyInput(final Vec3 moveVector) {
        final float rawInputLen = moveVector.horizontalLength();

        Vec3 input = super.applyInput(moveVector);
        boolean sneaking = player.actorDataFlag.has(EntityFlag.SNEAKING) || player.input.has(PlayerAuthInputData.STOP_SNEAKING);
        final boolean sneakSlowdown = (sneaking || player.ticksSinceCrawling > 0 || player.actorDataFlag.has(EntityFlag.GLIDING)) && !player.isInLava() && !player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE);
        if (sneakSlowdown) {
            player.ticksSinceCanSlowdown++;

            float sneakingMultiplier = 0.3f;

            // Player don't get affected by swift sneak the first 2 ticks.
            if (player.ticksSinceCanSlowdown > 2) {
                final Map<Enchantment, Integer> enchantments = CompensatedInventory.getEnchantments(player.compensatedInventory.armorContainer.getBacking(2).getData());
                if (enchantments.containsKey(Enchantment.SWIFT_SNEAK)) {
                    sneakingMultiplier += player.sneakingAttributeModifier;
                }
            }

            input = input.multiply(MathUtil.clamp(sneakingMultiplier, 0, 1));
            player.getMovementTrace().log("input: sneak slowdown x" + MathUtil.clamp(sneakingMultiplier, 0, 1)
                    + ", input=" + input);
        } else {
            player.ticksSinceCanSlowdown = 0;
        }

        final boolean usingFlag = player.actorDataFlag.has(EntityFlag.USING_ITEM);
        final boolean trackerHasItem = player.getItemInUse().getItem() != null;
        if (usingFlag != player.prevUsingItemFlag) {
            player.lastItemUseStateChangeTick = player.tick;
        }
        player.prevUsingItemFlag = usingFlag;

        final long sinceChange = player.tick - player.lastItemUseStateChangeTick;
        final boolean boarUsing = usingFlag && !player.getItemInUse().isUsingSpear();
        final boolean forced = boarUsing && player.getItemInUse().isSlowdownCertain() && !player.getItemInUse().isPastConsumeDuration();
        boolean applySlowdown = forced;
        final float inputLen = input.horizontalLength();
        final boolean unverifiedUse = usingFlag && !trackerHasItem;
        final float mx = player.claim.motion().getX(), my = player.claim.motion().getY();
        final float clientLen = (float) Math.sqrt(mx * mx + my * my);
        final float factor = player.getItemInUse().getSlowdownFactor();
        final float slowed = factor * factor;
        // The client's vector is slowed when it is nearer the slowed length than the full one.
        final boolean clientSlowed = Math.abs(clientLen * 0.98F - inputLen * slowed) < Math.abs(clientLen * 0.98F - inputLen);
        String reason = "state";
        if ((sinceChange < 5 || unverifiedUse) && inputLen > 1.0E-4F) {
            applySlowdown = clientSlowed;
            reason = "client vector (just changed)";
        } else if (!forced && inputLen > 1.0E-4F) {
            // The client's move vector already has the item use slowdown in it (raw 1.0 -> 0.1225 by default). For leniency, we cap the client instead of re-creating its state here. Until the slowdown is forced, use the client's move vector.
            // A slowed vector is always accepted (delayed server metadata can slow the client after it let go), and an unslowed one is fine while the server hasn't shown the use is real.
            applySlowdown = clientSlowed;
            reason = boarUsing ? "client vector (server hasn't shown the use is real)" : "client vector (slowed by server metadata?)";
        }

        if (applySlowdown) {
            input = input.multiply(slowed);
            player.getMovementTrace().log("input: item use slowdown x" + slowed + " (" + reason + "), input=" + input + " clientVector=" + clientLen + " rawInput=" + rawInputLen);
        }
        return input;
    }

    @Override
    public void aiStep() {
        if (player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) && player.input.has(PlayerAuthInputData.SNEAKING) && !player.abilities.travelsFlying() /*&& this.isAffectedByFluids()*/) {
            player.stateVector.velocity.y -= 0.04F;
            player.getMovementTrace().log("water: sneak sink, y velocity -0.04");
        }

        super.aiStep();
    }

    @Override
    protected void travel(final Vec3 input) {
        if (!player.abilities.travelsFlying()) {
            this.swimControl();
        }
        super.travel(input);
    }

    public void applyInputAfterTeleport() {
        if (player.abilities.travelsFlying()) {
            return;
        }
        final boolean jumping = player.input.has(PlayerAuthInputData.JUMPING) || player.input.has(PlayerAuthInputData.AUTO_JUMPING_IN_WATER);
        if (jumping && (player.selectedFluid == Fluid.WATER || player.climbs(player.stateVector.position))) {
            this.updateHeadInWater();
            player.stateVector.velocity = player.jump(player.stateVector.velocity);
            player.getMovementTrace().log("teleport: jump, vel=" + player.stateVector.velocity);
        } else {
            this.swimControl();
        }
    }

    private void swimControl() {
        final boolean jumping = player.input.has(PlayerAuthInputData.JUMPING) || player.input.has(PlayerAuthInputData.AUTO_JUMPING_IN_WATER);
        if (player.actorDataFlag.has(EntityFlag.SWIMMING) && !jumping) { // SwimControlSystem::tick
            float d = MathUtil.getRotationVector(player.actorRotation.pitch, player.actorRotation.yaw).y;

            // Seems to be the case, on JE they check for fluid state 0.9 blocks up to prevent player from resurfacing when swimming
            // But on BE they seem to be setting the y motion to 0 instead (you can press space to swim up on JE but not on BE when near water surface)
            if (player.compensatedWorld.getFluidState(player.stateVector.position.up(0.4F).toVector3i()).fluid() == Fluid.EMPTY && d > 0 && d < 0.55) {
                player.getMovementTrace().log("swim: at surface, y velocity set to 0 (pitchVecY=" + d + ")");
                player.stateVector.velocity.y = 0;
            } else {
                float e = d < -0.2 ? 0.085F : 0.06F;
                final FluidState state = player.compensatedWorld.getFluidState(player.stateVector.position.toVector3i());
                if (d <= 0.0 || state.fluid() != Fluid.EMPTY) {
                    player.stateVector.velocity = player.stateVector.velocity.add(0, (d - player.stateVector.velocity.y) * e, 0);
                    player.getMovementTrace().log("swim: pitch adjust (pitchVecY=" + d + " e=" + e + "), vel=" + player.stateVector.velocity);
                }
            }
        }
    }
}

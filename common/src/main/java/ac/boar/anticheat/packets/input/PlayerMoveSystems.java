package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.ActorMoveSystem;
import ac.boar.anticheat.prediction.GeyserBoost;
import ac.boar.anticheat.prediction.LiquidPhysicsSystem;
import ac.boar.anticheat.prediction.SwimControlSystem;
import ac.boar.anticheat.prediction.engine.base.PredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.FlyingPredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.GlidingPredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.GroundAndAirPredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.fluid.LavaPredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.fluid.WaterPredictionEngine;
import ac.boar.anticheat.util.InputUtil;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

// The client's systems that move a player on foot by one tick
final class PlayerMoveSystems {
    static void senseWater(final InputTick tick) {
        tick.player.inBlockState = null;
        tick.waterFound = LiquidPhysicsSystem.senseWater(tick.player);
    }

    static void senseEyes(final InputTick tick) {
        LiquidPhysicsSystem.senseEyes(tick.player, tick.waterFound);
    }

    static void endSwimOutOfWater(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.actorDataFlag.has(EntityFlag.SWIMMING)) {
            player.actorDataFlag.set(EntityFlag.SWIMMING, player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) && player.getVehicleData() == null);
        }
    }

    static void slowInput(final InputTick tick) {
        final BoarPlayer player = tick.player;
        tick.moveVector = player.input.moveVector().multiply(InputUtil.WALKING_INPUT);
        if (player.sneaking.multiplier != 1 && !player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE)) {
            tick.moveVector = tick.moveVector.multiply(player.sneaking.multiplier);
            player.getMovementTrace().log("input: sneak slowdown x" + player.sneaking.multiplier + ", input=" + tick.moveVector);
        }
    }

    static void slowInputByItemUse(final InputTick tick) {
        final BoarPlayer player = tick.player;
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
        final float inputLen = tick.moveVector.horizontalLength();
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
            tick.moveVector = tick.moveVector.multiply(slowed);
            player.getMovementTrace().log("input: item use slowdown x" + slowed + " (" + reason + "), input=" + tick.moveVector + " clientVector=" + clientLen + " rawInput=" + player.input.moveVector().horizontalLength());
        }
    }

    // VerticalFlySpeedControlSystem::doFlySpeedControlSystem (105ab9608)
    static void controlVerticalFlySpeed(final InputTick tick) {
        final BoarPlayer player = tick.player;
        tick.frictionOverride = null;
        if (!player.abilities.controlsFlying()) {
            return;
        }
        final Vec3 move = player.input.moveVector();
        final boolean up = player.input.has(PlayerAuthInputData.WANT_UP), down = player.input.has(PlayerAuthInputData.WANT_DOWN);
        final boolean upSlow = player.input.has(PlayerAuthInputData.WANT_UP_SLOW), downSlow = player.input.has(PlayerAuthInputData.WANT_DOWN_SLOW);
        if (Math.max(Math.abs(move.x), Math.abs(move.z)) < 0.01F) {
            final boolean creative = player.actorGameType.gameType == GameType.CREATIVE;
            tick.frictionOverride = creative ? 0.375F : 0.75F;
            if (creative && !up && !down && !upSlow && !downSlow) {
                player.stateVector.velocity.y *= 0.375F;
            }
        }
        if (up && down) {
            player.stateVector.velocity.y = 0;
        } else {
            float factor = up ? 0.15F : 0;
            if (upSlow) {
                factor += 0.05F;
            }
            if (down) {
                factor += -0.22F;
            }
            if (downSlow) {
                factor += -0.15F;
            }
            player.stateVector.velocity.y += player.abilities.getVerticalFlySpeed() * factor;
        }
        player.getMovementTrace().log("flying: vertical control override=" + tick.frictionOverride + " vel=" + player.stateVector.velocity);
    }

    static void sinkInWater(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) && player.input.has(PlayerAuthInputData.SNEAKING) && !player.abilities.travelsFlying()) {
            player.stateVector.velocity.y -= 0.04F;
            player.getMovementTrace().log("water: sneak sink, y velocity -0.04");
        }
    }

    // The jump reads the movement's flight (JumpInputSystemImpl::doJumpInputSystem 104a9f658), so a flying player gets no jump, and no climb either.
    static void jump(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.abilities.travelsFlying()) {
            player.getMovementTrace().log("flying: no jump or climb");
            return;
        }
        final Vec3 beforeJump = player.stateVector.velocity;
        player.stateVector.velocity = player.jump(player.stateVector.velocity);
        if (beforeJump.x != player.stateVector.velocity.x || beforeJump.y != player.stateVector.velocity.y || beforeJump.z != player.stateVector.velocity.z) {
            player.getMovementTrace().log("jump: " + beforeJump + " -> " + player.stateVector.velocity
                    + " (onGround=" + player.entityContext.hasComponent(OnGroundFlagComponent.TYPE) + " jumpPower=" + player.getJumpPower() + ")");
        }
    }

    static void updateOnewayCollisions(final InputTick tick) {
        tick.startBox = tick.player.aabbShape.boundingBox.clone();
        tick.player.depenetration.removeSeparatedOneWayBoxes(tick.startBox);
    }

    static void controlSwim(final InputTick tick) {
        if (!tick.player.abilities.travelsFlying()) {
            SwimControlSystem.tick(tick.player);
        }
    }

    static void travel(final InputTick tick) {
        final BoarPlayer player = tick.player;
        tick.startY = player.stateVector.position.y;
        tick.engine = travelType(tick);
        player.getMovementTrace().log("engine: " + tick.engine.getClass().getSimpleName() + ", velIn=" + player.stateVector.velocity);
        player.stateVector.velocity = tick.engine.travel(player.stateVector.velocity);
        player.getMovementTrace().log("engine: velAfterTravel=" + player.stateVector.velocity);
    }

    // The travel type, in the order of doTravelTypeSensingSystem (105201618): flight, water, lava, gliding, then ground or air.
    private static PredictionEngine travelType(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.abilities.travelsFlying()) {
            return new FlyingPredictionEngine(player, tick.moveVector, tick.frictionOverride);
        }
        if (player.selectedFluid == Fluid.WATER) {
            return new WaterPredictionEngine(player, tick.moveVector);
        }
        if (player.selectedFluid == Fluid.LAVA) {
            return new LavaPredictionEngine(player, tick.moveVector);
        }
        if (player.actorDataFlag.has(EntityFlag.GLIDING)) {
            return new GlidingPredictionEngine(player, tick.moveVector);
        }
        return new GroundAndAirPredictionEngine(player, tick.moveVector, tick.frictionOverride);
    }

    static void move(final InputTick tick) {
        tick.bounceCorrection = ActorMoveSystem.move(tick.player, tick.player.stateVector.velocity.clone());
    }

    static void applyDragAndGravity(final InputTick tick) {
        tick.engine.finalizeMovement(tick.bounceCorrection);
        tick.player.getMovementTrace().log("engine: velAfterFinalize=" + tick.player.stateVector.velocity);
    }

    static void climbOutOfLiquid(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.abilities.travelsFlying() || player.selectedFluid == Fluid.EMPTY) {
            return;
        }
        final Vec3 velocity = player.stateVector.velocity;
        if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) && player.canHopOutInto(velocity.x, velocity.y + 0.6f - player.stateVector.position.y + tick.startY, velocity.z)) {
            player.getMovementTrace().log("fluid: edge hop, y velocity set to 0.3");
            player.stateVector.velocity.y = 0.3F;
        }
    }

    static void boostByGeyser(final InputTick tick) {
        GeyserBoost.push(tick.player, tick.startBox);
    }
}

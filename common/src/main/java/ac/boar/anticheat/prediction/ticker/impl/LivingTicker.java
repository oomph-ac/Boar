package ac.boar.anticheat.prediction.ticker.impl;

import ac.boar.anticheat.entity.component.ActorHeadInWaterFlagComponent;
import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.collision.util.CuboidBlockIterator;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.base.PredictionEngine;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.prediction.engine.impl.FlyingPredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.GlidingPredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.GroundAndAirPredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.fluid.LavaPredictionEngine;
import ac.boar.anticheat.prediction.engine.impl.fluid.WaterPredictionEngine;
import ac.boar.anticheat.prediction.ticker.base.EntityTicker;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

public class LivingTicker extends EntityTicker {
    // The FrictionModifierOverrideComponent of this tick, from the vertical control, or null
    private Float frictionOverride;

    public LivingTicker(BoarPlayer player) {
        super(player);
    }

    // LocalPlayer::aiStep (1037b74fc): a flight that ends the tick on the ground stops in the base layer, unless the player is in creative with MAY_FLY.
    public static void stopFlightOnLanding(final BoarPlayer player, final boolean onGround) {
        if (!onGround || player.abilities.layered(Ability.FLYING) != Boolean.TRUE) {
            return;
        }
        if (player.actorGameType.gameType == GameType.CREATIVE && player.abilities.layered(Ability.MAY_FLY) == Boolean.TRUE) {
            return;
        }
        player.getMovementTrace().log("flying: landed, flight stopped");
        player.abilities.setBase(Ability.FLYING, false);
    }

    // SpinAttackSystem::_tickSpinAttackAction: the length of the riptide launch.
    public static float riptideStrength(final BoarPlayer player) {
        final int level = CompensatedInventory.getEnchantments(player.riptideItem).get(Enchantment.RIPTIDE);
        return ((float) level + 1.0F) * 0.25F * 3.0F;
    }

    @Override
    public void tick() {
        super.tick();

        if (player.startsSpinAttack()) {
            player.startRiptide();

            // SpinAttackSystem::_tickSpinAttackAction
            final float yawIndex = player.actorRotation.yaw * MathUtil.DEGREE_TO_RAD * 10430.378F;
            final float pitchIndex = player.actorRotation.pitch * MathUtil.DEGREE_TO_RAD * 10430.378F;
            final float cosPitch = MathUtil.sin(pitchIndex + 16384.0F);
            final float x = -(MathUtil.sin(yawIndex) * cosPitch);
            final float sinPitch = MathUtil.sin(pitchIndex);
            final float z = cosPitch * MathUtil.sin(yawIndex + 16384.0F);
            final float length = (float) Math.sqrt(x * x + sinPitch * sinPitch + z * z);

            float dirX = 0, dirY = 0, dirZ = 0;
            if (length >= 1.0E-4F) {
                dirX = x / length;
                dirY = -sinPitch / length;
                dirZ = z / length;
            }

            final float strength = riptideStrength(player);
            float pushY = strength * dirY;
            // No 1.2 block lift like Java. On the ground the client only changes the Y push.
            if (player.entityContext.hasComponent(OnGroundFlagComponent.TYPE)) {
                if (player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) && !player.entityContext.hasComponent(ActorHeadInWaterFlagComponent.TYPE)) {
                    pushY = (pushY / 0.8F) * 0.98F;
                } else {
                    pushY = pushY + 0.08F;
                }
            }

            player.stateVector.velocity = player.stateVector.velocity.add(strength * dirX, pushY, strength * dirZ);
            player.getMovementTrace().log("riptide: vel=" + player.stateVector.velocity + " onGround=" + player.entityContext.hasComponent(OnGroundFlagComponent.TYPE));
            player.thisTickSpinAttack = true;
        }

        this.tickSpinAttack();
        this.aiStep();
    }

    // The start and the stop of a spin in an input that gets no prediction
    public static void takeSpinAttack(final BoarPlayer player) {
        if (player.startsSpinAttack()) {
            player.startRiptide();
        }
        if (player.input.has(PlayerAuthInputData.STOP_SPIN_ATTACK)) {
            player.stopRiptide();
        }
        player.spinAttackTicks = player.actorDataFlag.has(EntityFlag.DAMAGE_NEARBY_MOBS) ? player.spinAttackTicks + 1 : 0;
    }

    // SpinAttackSystem::_tickPostDamageNearbyMobs (104c912cc): the spin ends on a hit mob, at a wall the last move ran into, on the ground from its 6th tick, or at its 20th.
    private void tickSpinAttack() {
        if (!player.actorDataFlag.has(EntityFlag.DAMAGE_NEARBY_MOBS)) {
            player.spinAttackTicks = 0;
            return;
        }

        final int ticks = player.spinAttackTicks++;
        if (player.input.has(PlayerAuthInputData.STOP_SPIN_ATTACK)) {
            this.takeSpinHits();
            player.stopRiptide();
        } else if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) || ticks >= 19 || ticks >= 5 && player.entityContext.hasComponent(OnGroundFlagComponent.TYPE)) {
            player.stopRiptide();
        }
    }

    // Each mob within 1 block of the player's box multiplies the velocity by -0.2 (SpinAttackSystem::_fetchEntitiesForSpinAttack 104c7592c).
    private void takeSpinHits() {
        if (player.falseSpinAttack) {
            return;
        }
        if (player.spinHits < 0) {
            final Box reach = player.aabbShape.boundingBox.expand(1);
            player.spinHits = (int) player.compensatedWorld.getEntities().values().stream().filter(entity -> entity.isMob() && entity.getCurrent() != null
                    && entity.getCurrent().getBoundingBox(0).union(entity.getCurrent().getBoundingBox()).intersects(reach)).count();
        }
        for (int i = 0; i < player.spinHits; i++) {
            player.stateVector.velocity = player.stateVector.velocity.multiply(-0.2F);
        }
        if (player.spinHits > 0) {
            player.fallDistance.fallDistance = 0;
        }
        player.getMovementTrace().log("riptide: ended, hits=" + player.spinHits + " vel=" + player.stateVector.velocity);
    }

    public void aiStep() {
        // Note: There is no 0.003 movement limiter on Bedrock, I think.
        // But there seems to be one for extremely small movement.
        player.stateVector.velocity.x = Math.abs(player.stateVector.velocity.x) < 1.0E-8 ? 0 : player.stateVector.velocity.x;
        player.stateVector.velocity.y = Math.abs(player.stateVector.velocity.y) < 1.0E-8 ? 0 : player.stateVector.velocity.y;
        player.stateVector.velocity.z = Math.abs(player.stateVector.velocity.z) < 1.0E-8 ? 0 : player.stateVector.velocity.z;

        this.frictionOverride = player.abilities.controlsFlying() ? this.controlVerticalFlySpeed() : null;
        final boolean flying = player.abilities.travelsFlying();

        final Vec3 input = this.applyInput(player.input.moveVector());

        // Stop invalid grounded gliding before the jump and travel calculations use it.
        final boolean stoppedGroundedGlide = player.actorDataFlag.has(EntityFlag.GLIDING) && player.entityContext.hasComponent(OnGroundFlagComponent.TYPE);
        if (stoppedGroundedGlide) {
            player.getMovementTrace().log("glide: stopped, player is on ground");
            player.actorDataFlag.set(EntityFlag.GLIDING, false);
        }

        boolean inAscendable = player.actorDataFlag.has(EntityFlag.IN_ASCENDABLE_BLOCK) || player.actorDataFlag.has(EntityFlag.IN_SCAFFOLDING);
        boolean onAscendable = player.actorDataFlag.has(EntityFlag.OVER_DESCENDABLE_BLOCK) || player.actorDataFlag.has(EntityFlag.OVER_SCAFFOLDING);
        // ScaffoldingActionSystem, which the client runs before MobJumpSystem (registerMovementInputSystems 1015f4928)
        boolean descending = player.input.has(PlayerAuthInputData.SNEAKING) || player.input.has(PlayerAuthInputData.DESCEND_BLOCK);

        player.scaffoldDescend = false;
        BoarBlockState state = player.compensatedWorld.getBlockState(player.getOnPos(1F), 0);
        if (descending && !flying) {
            if (state.is(Blocks.POWDER_SNOW) ||  player.getInBlockState().is(Blocks.POWDER_SNOW)) {
                player.getMovementTrace().log("descend: powder snow, y velocity set to -0.15");
                player.stateVector.velocity.y = -0.15F;
            }

            // With Levitation the claimed velocity is the one after the levitation: after a sink it is no more than what the levitation adds.
            final StatusEffect levitation = player.getEffect(Effect.LEVITATION);
            if (onAscendable && (levitation == null ? Math.abs(player.claim.delta().y) - 0.15F < 0.01F : player.claim.delta().y <= (levitation.getAmplifier() + 1) * 0.01F)) {
                player.getMovementTrace().log("descend: scaffolding, y velocity set to -0.15");
                player.stateVector.velocity.y = -0.15F;
                player.scaffoldDescend = true;
            }
        }

        // The jump reads the movement's flight (JumpInputSystemImpl::doJumpInputSystem 104a9f658), so a flying player gets no jump, and no climb either. A player that sinks through scaffolding, or whose swim stops the jump, does not rise in it (MobJumpSystem::doMobJumpSystem 104af4e4c).
        if (flying) {
            player.getMovementTrace().log("flying: no jump or climb");
        } else if (inAscendable && !(descending && onAscendable) && !player.swimStopsJump() && player.claim.nativeOriginY() > player.prevClaim.nativeOriginY()) {
            if (player.input.has(PlayerAuthInputData.JUMPING) || player.input.has(PlayerAuthInputData.ASCEND_BLOCK)) {
                player.getMovementTrace().log("ascendable: y velocity set to 0.15");
                player.stateVector.velocity.y = 0.15F;
            }
        } else {
            final Vec3 beforeJump = player.stateVector.velocity;
            player.stateVector.velocity = player.jump(player.stateVector.velocity);
            if (beforeJump.x != player.stateVector.velocity.x || beforeJump.y != player.stateVector.velocity.y || beforeJump.z != player.stateVector.velocity.z) {
                player.getMovementTrace().log("jump: " + beforeJump + " -> " + player.stateVector.velocity
                        + " (onGround=" + player.entityContext.hasComponent(OnGroundFlagComponent.TYPE) + " jumpPower=" + player.getJumpPower() + ")");
            }
        }

        if (player.actorDataFlag.has(EntityFlag.GLIDING) && (player.getVehicleData() != null || player.hasEffect(Effect.LEVITATION))) {
            player.getMovementTrace().log("glide: stopped, player has a vehicle or levitation");
            player.actorDataFlag.set(EntityFlag.GLIDING, false);
        }

        player.cachedOnPos = null;

        Box oldBox = player.aabbShape.boundingBox.clone();

        this.player.depenetration.removeSeparatedOneWayBoxes(oldBox);
        this.travelRidden(input);
        this.applyEffectsFromBlocks();

        // Seems to be the case, even if the server doesn't send the data packet, this will still get determined at the end of the tick.
        player.actorDataFlag.set(EntityFlag.IN_SCAFFOLDING, false);
        player.actorDataFlag.set(EntityFlag.IN_ASCENDABLE_BLOCK, false);
        player.actorDataFlag.set(EntityFlag.OVER_DESCENDABLE_BLOCK, false);
        player.actorDataFlag.set(EntityFlag.OVER_SCAFFOLDING, false);
        final CuboidBlockIterator iterator = CuboidBlockIterator.iterator(player.aabbShape.boundingBox);
        while (iterator.step()) {
            int x = iterator.getX(), y = iterator.getY(), z = iterator.getZ();
            if (player.compensatedWorld.isChunkLoaded(x, z)) {
                int flooredY = GenericMath.floor(player.stateVector.position.y);
                if (player.compensatedWorld.getBlockState(x, y, z, 0).is(Blocks.SCAFFOLDING)) {
                    if (y == flooredY && player.aabbShape.boundingBox.intersects(x, y, z, x + 1, y + 1, z + 1)) {
                        player.actorDataFlag.set(EntityFlag.IN_SCAFFOLDING, true);
                        player.actorDataFlag.set(EntityFlag.IN_ASCENDABLE_BLOCK, true);
                    } else if (y + 1 == flooredY && player.aabbShape.boundingBox.offset(0, -1, 0).intersects(x, y, z, x + 1, y + 1, z + 1)) {
                        player.actorDataFlag.set(EntityFlag.OVER_DESCENDABLE_BLOCK, true);
                    }
                }
            }
        }

        // BlockClimberSystem (1050bf59c)
        if (player.actorDataFlag.has(EntityFlag.IN_SCAFFOLDING) || player.actorDataFlag.has(EntityFlag.OVER_DESCENDABLE_BLOCK)) {
            player.fallDistance.fallDistance = 0;
        }
        player.actorDataFlag.set(EntityFlag.OVER_SCAFFOLDING, player.actorDataFlag.has(EntityFlag.OVER_DESCENDABLE_BLOCK) && player.actorDataFlag.has(EntityFlag.SNEAKING));
    }

    protected void travelRidden(final Vec3 input) {
//        Vec3 vec32 = this.getRiddenInput(player, vec3);
//        this.tickRidden(player, vec32);
//        if (this.canSimulateMovement()) {
//            this.setSpeed(this.getRiddenSpeed(player));
//            this.travel(vec32);
//        } else {
//            this.setDeltaMovement(Vec3.ZERO);
//        }

        this.travel(input);
    }

    public Vec3 applyInput(final Vec3 moveVector) {
        return moveVector.multiply(0.98F);
    }

    // The travel type, in the order of doTravelTypeSensingSystem (105201618): flight, water, lava, gliding, then ground or air.
    protected void travel(final Vec3 input) {
        if (player.abilities.travelsFlying()) {
            player.fallDistance.fallDistance = 0;
            this.travelFlying(input);
        } else if (player.selectedFluid != Fluid.EMPTY) {
            this.travelInFluid(input);
        } else if (player.actorDataFlag.has(EntityFlag.GLIDING)) {
//            if (this.onClimbable()) {
//                this.travelInAir(vec3);
//                this.stopFallFlying();
//                return;
//            }

            // GlideMoveSystem (1051ce3fc)
            if (player.stateVector.velocity.y > -0.5F) {
                player.fallDistance.fallDistance = 1;
            }

            player.getMovementTrace().log("engine: Gliding, velIn=" + player.stateVector.velocity);
            player.stateVector.velocity = new GlidingPredictionEngine(player, input).travel(player.stateVector.velocity);
            player.getMovementTrace().log("engine: Gliding, velAfterTravel=" + player.stateVector.velocity);
            this.doSelfMove(player.stateVector.velocity.clone()); // this.move(MoverType.SELF, this.getDeltaMovement());
        } else {
            travelInAir(input);
        }
    }

    private void travelFlying(final Vec3 input) {
        final FlyingPredictionEngine engine = new FlyingPredictionEngine(player, input, this.frictionOverride);
        player.getMovementTrace().log("engine: Flying, velIn=" + player.stateVector.velocity);
        player.stateVector.velocity = engine.travel(player.stateVector.velocity);
        this.doSelfMove(player.stateVector.velocity.clone());
        engine.finalizeMovement();
        player.getMovementTrace().log("engine: Flying, velAfterFinalize=" + player.stateVector.velocity);
    }

    // VerticalFlySpeedControlSystem::doFlySpeedControlSystem (105ab9608). Returns the FrictionModifierOverrideComponent of a tick without a move key, or null.
    private Float controlVerticalFlySpeed() {
        final Vec3 move = player.input.moveVector();
        final boolean up = player.input.has(PlayerAuthInputData.WANT_UP), down = player.input.has(PlayerAuthInputData.WANT_DOWN);
        final boolean upSlow = player.input.has(PlayerAuthInputData.WANT_UP_SLOW), downSlow = player.input.has(PlayerAuthInputData.WANT_DOWN_SLOW);
        Float override = null;
        if (Math.max(Math.abs(move.x), Math.abs(move.z)) < 0.01F) {
            final boolean creative = player.actorGameType.gameType == GameType.CREATIVE;
            override = creative ? 0.375F : 0.75F;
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
        player.getMovementTrace().log("flying: vertical control override=" + override + " vel=" + player.stateVector.velocity);
        return override;
    }

    private void travelInAir(final Vec3 input) {
        final PredictionEngine engine = new GroundAndAirPredictionEngine(player, input, this.frictionOverride);
        player.getMovementTrace().log("engine: GroundAndAir, velIn=" + player.stateVector.velocity);
        player.stateVector.velocity = engine.travel(player.stateVector.velocity);
        player.getMovementTrace().log("engine: GroundAndAir, velAfterTravel=" + player.stateVector.velocity);
        final BounceGravityCorrection correction = this.doSelfMove(player.stateVector.velocity.clone());
        engine.finalizeMovement(correction);
        player.getMovementTrace().log("engine: GroundAndAir, velAfterFinalize=" + player.stateVector.velocity);
    }

    private void travelInFluid(final Vec3 input) {
        float d = player.stateVector.position.y;
        final PredictionEngine engine;
        // LiquidPhysicsSystem::_liquidBlockFetch
        if (player.selectedFluid == Fluid.LAVA) {
            engine = new LavaPredictionEngine(player, input);
        } else {
            engine = new WaterPredictionEngine(player, input);
        }
        player.getMovementTrace().log("engine: " + engine.getClass().getSimpleName() + ", velIn=" + player.stateVector.velocity);
        player.stateVector.velocity = engine.travel(player.stateVector.velocity);
        player.getMovementTrace().log("engine: " + engine.getClass().getSimpleName() + ", velAfterTravel=" + player.stateVector.velocity);
        final BounceGravityCorrection correction = this.doSelfMove(player.stateVector.velocity.clone());
        engine.finalizeMovement(correction);
        player.getMovementTrace().log("engine: " + engine.getClass().getSimpleName() + ", velAfterFinalize=" + player.stateVector.velocity);

        Vec3 vec33 = player.stateVector.velocity;
        if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) && player.canHopOutInto(vec33.x, vec33.y + 0.6f - player.stateVector.position.y + d, vec33.z)) {
            player.getMovementTrace().log("fluid: edge hop, y velocity set to 0.3");
            player.stateVector.velocity.y = 0.3F;
        }
    }
}

package ac.boar.anticheat.prediction.ticker.base;

import ac.boar.anticheat.entity.component.ActorHeadInWaterFlagComponent;
import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.MoveTowardsClosestSpaceFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.collision.Collider;
import ac.boar.anticheat.collision.MovementCollision;
import ac.boar.anticheat.collision.OneWayCollision;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.data.FluidState;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Direction;
import ac.boar.anticheat.util.math.Mutable;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Properties;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.codec.v975.Bedrock_v975;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

@RequiredArgsConstructor
public class EntityTicker {
    private static final float COLLISION_EPSILON = 1.0E-5f;
    private static final float FLT_EPSILON = 1.1920929E-7f;
    private static final float MIN_BOUNCE_SPEED = 0.08f + FLT_EPSILON;

    protected final BoarPlayer player;

    public void tick() {
        this.baseTick();
    }

    public void baseTick() {
        player.inBlockState = null;

        this.updateWaterState();
        this.updateHeadInWater();
        this.updateSwimming();
    }

    protected void updateHeadInWater() {
        player.entityContext.addOrRemoveComponent(ActorHeadInWaterFlagComponent.TYPE, false);
        // ref from LiquidPhysicsSystem::_liquidBlockFetch and UnderWaterSensingSystem::doUnderWaterSensing
        if (!player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE)) {
            player.getMovementTrace().log("head water: body contact=false, headInWater=false");
            return;
        }

        final float headY = this.headY();
        final Vector3i cell = this.headCell();
        final BoarBlockState block = player.compensatedWorld.getLiquidBlockState(cell.getX(), cell.getY(), cell.getZ());
        if (!block.is(Blocks.WATER)) {
            player.getMovementTrace().log("head water: sample=[" + player.stateVector.position.x + "," + headY + "," + player.stateVector.position.z
                    + "] cell=" + cell + " layer=" + block.getLayer()
                    + " block=" + block.block() + " sampleOffset=" + player.headSampleOffsetY + " headInWater=false");
            return;
        }

        // UnderWaterSensingSystem::doUnderWaterSensing
        final int rawDepth = block.get(Properties.LEVEL);
        final int n = rawDepth < 8 ? rawDepth + 1 : 1;
        final float surfaceY = (float) (cell.getY() + 1) - ((float) n / 9.0F - 0.11111111F);
        player.entityContext.addOrRemoveComponent(ActorHeadInWaterFlagComponent.TYPE, headY < surfaceY);
        player.getMovementTrace().log("head water: sample=[" + player.stateVector.position.x + "," + headY + "," + player.stateVector.position.z
                + "] cell=" + cell + " layer=" + block.getLayer()
                + " rawDepth=" + rawDepth + " surfaceY=" + surfaceY + " sampleOffset=" + player.headSampleOffsetY
                + " currentOffset=" + player.vanillaOffset.vanillaOffsetY + " previousOffset=" + player.vanillaOffset.previousVanillaOffsetY
                + " headInWater=" + player.entityContext.hasComponent(ActorHeadInWaterFlagComponent.TYPE));
    }

    // The height of the client's eyes
    private float headY() {
        return player.nativeOriginY - player.headSampleOffsetY;
    }

    // The cell of the client's eyes
    protected final Vector3i headCell() {
        return Vector3i.from(GenericMath.floor(player.stateVector.position.x), GenericMath.floor(this.headY()), GenericMath.floor(player.stateVector.position.z));
    }

    private void updateSwimming() {
        if (player.actorDataFlag.has(EntityFlag.SWIMMING)) {
            player.actorDataFlag.set(EntityFlag.SWIMMING, player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) && player.getVehicleData() == null);
        }
    }

    private record FluidFlowEntry(FluidState state, Vector3i position, int boundaryFaces) {
    }

    private record FluidContact(boolean found, float height) {
    }

    private void updateWaterState() {
        player.fluidHeight.clear();
        player.selectedFluid = Fluid.EMPTY;
        player.entityContext.addOrRemoveComponent(WasInWaterFlagComponent.TYPE, false);
        if (player.isRegionUnloaded()) {
            return;
        }

        // LiquidPhysicsSystem::_liquidBlockFetch
        final List<FluidFlowEntry> entries = new ArrayList<>();
        final FluidContact lava = this.gatherFluid(this.player.aabbShape.boundingBox, Fluid.LAVA, entries, true);
        final FluidContact water = this.gatherFluid(this.player.aabbShape.boundingBox, Fluid.WATER, lava.found() ? null : entries, true);
        player.entityContext.addOrRemoveComponent(WasInWaterFlagComponent.TYPE, water.found());
        player.fluidHeight.put(Fluid.LAVA, lava.height());
        player.fluidHeight.put(Fluid.WATER, water.height());
        player.selectedFluid = lava.found() ? Fluid.LAVA : water.found() ? Fluid.WATER : Fluid.EMPTY;
        if (water.found()) {
            player.fallDistance.fallDistance = 0;
        } else if (lava.found()) {
            // LavaResetFallDistanceSystem (104acb4e4)
            player.fallDistance.fallDistance *= 0.5F;
        }
        this.applyFluidPush(entries);
    }

    // Returns false when the push is skipped since the fluid state is not updated in that case
    public boolean applyWaterPushAfterTeleport() {
        if (this.player.getVehicleData() != null || this.player.isRegionUnloaded()
                || this.gatherFluid(this.player.aabbShape.boundingBox, Fluid.LAVA, null, true).found()) {
            return false;
        }
        this.updateWaterState();
        return true;
    }

    private FluidContact gatherFluid(final Box bounds, final Fluid tag, final List<FluidFlowEntry> entries, final boolean trace) {
        // LiquidPhysicsSystem::_liquidBlockFetch
        final Box box = tag == Fluid.LAVA ? contractForFluidScan(bounds, 0.1F, 0.4F, 0.1F) : contractForFluidScan(bounds, 0.001F, 0.401F, 0.001F);
        final int minX = GenericMath.floor(box.minX), endX = GenericMath.floor(box.maxX + 1.0F);
        final int minY = GenericMath.floor(box.minY), endY = GenericMath.floor(box.maxY + 1.0F);
        final int minZ = GenericMath.floor(box.minZ), endZ = GenericMath.floor(box.maxZ + 1.0F);
        boolean found = false;
        float height = Float.MIN_VALUE;
        final StringBuilder hits = trace && Boar.getConfig().debugMode() ? new StringBuilder() : null;

        for (int y = minY; y < endY; y++) {
            for (int z = minZ; z < endZ; z++) {
                for (int x = minX; x < endX; x++) {
                    final FluidState state = player.compensatedWorld.getLiquidBlockState(x, y, z).getFluidState(0);
                    if (state.fluid() != tag) {
                        continue;
                    }
                    if (entries != null) {
                        int faces = 0;
                        if (z == minZ) faces |= 1 << Direction.NORTH.ordinal();
                        if (z == endZ - 1) faces |= 1 << Direction.SOUTH.ordinal();
                        if (x == minX) faces |= 1 << Direction.WEST.ordinal();
                        if (x == endX - 1) faces |= 1 << Direction.EAST.ordinal();
                        entries.add(new FluidFlowEntry(state, Vector3i.from(x, y, z), faces)); // (??????)::LiquidPhysicsSystemAnon::_gatherInAABB
                    }

                    final boolean contact = (float) x <= box.maxX && (float) y <= box.maxY && (float) z <= box.maxZ;
                    if (contact) {
                        found = true;
                        height = Math.max(height, y + 1 - state.height());
                    }
                    if (hits != null) {
                        final BoarBlockState extra = player.compensatedWorld.getBlockState(x, y, z, 1);
                        hits.append(" [").append(x).append(',').append(y).append(',').append(z)
                                .append(" layer=").append(extra.isAir() ? 0 : 1)
                                .append(" usedLevel=").append(state.level()).append(" height=").append(state.height())
                                .append(" accepted=").append(contact).append(']');
                    }
                }
            }
        }
        if (hits != null) {
            player.getMovementTrace().log("fluid scan: " + tag + " box=[" + box.minX + "," + box.minY + "," + box.minZ
                    + " -> " + box.maxX + "," + box.maxY + "," + box.maxZ + "] found=" + found
                    + " collectFlow=" + (entries != null) + " hits=" + (hits.length() == 0 ? "none" : hits));
        }
        return new FluidContact(found, found ? height : 0);
    }

    /**
     * The client's WasInWaterFlag for a box (LiquidPhysicsSystem::_liquidBlockFetch 0x104aa22d8 -> doInWaterSensing 0x104a53828), with the same contact scan as updateWaterState.
     * A box touching lava is never in water. Read-only: no fluid state change, no push.
     */
    public boolean touchesWater(final Box bounds) {
        if (this.player.isRegionUnloaded(bounds) || gatherFluid(bounds, Fluid.LAVA, null, false).found()) {
            return false;
        }
        return gatherFluid(bounds, Fluid.WATER, null, false).found();
    }

    private void applyFluidPush(final List<FluidFlowEntry> entries) {
        final Vec3 push = this.fluidPush(this.player.selectedFluid, entries, true);
        if (push.lengthSquared() > 0) {
            this.player.stateVector.velocity = this.player.stateVector.velocity.add(push);
        }
    }

    /**
     * The flow push that LiquidPhysicsSystem::_liquidBlockFetch (0x104aa22d8) gives a box, or zero. Read-only.
     * Used for a driven boat (BoatTicker.simulate) and a steered horse (HorseTicker).
     * The client pushes them with the same code and speed as a player, at the start of their tick.
     */
    public Vec3 fluidPushFor(final Box bounds) {
        if (this.player.isRegionUnloaded(bounds)) {
            return new Vec3(0, 0, 0);
        }
        final List<FluidFlowEntry> entries = new ArrayList<>();
        final FluidContact lava = this.gatherFluid(bounds, Fluid.LAVA, entries, false);
        final FluidContact water = this.gatherFluid(bounds, Fluid.WATER, lava.found() ? null : entries, false);
        return this.fluidPush(lava.found() ? Fluid.LAVA : water.found() ? Fluid.WATER : Fluid.EMPTY, entries, false);
    }

    private Vec3 fluidPush(final Fluid selected, final List<FluidFlowEntry> entries, final boolean trace) {
        if (selected == Fluid.EMPTY) {
            return new Vec3(0, 0, 0);
        }
        boolean insideFlowing = false;
        for (FluidFlowEntry entry : entries) {
            insideFlowing |= entry.state().level() > 0;
        }
        boolean sideFlowing = false;
        if (!insideFlowing) {
            for (FluidFlowEntry entry : entries) {
                for (Direction direction : Direction.HORIZONTAL) {
                    if ((entry.boundaryFaces() & (1 << direction.ordinal())) == 0) {
                        continue;
                    }
                    final Vector3i side = entry.position().add(direction.getUnitVector());
                    final FluidState state = player.compensatedWorld.getLiquidBlockState(side.getX(), side.getY(), side.getZ()).getFluidState(0);
                    // LiquidPhysicsSystem::_liquidBlockFetch
                    sideFlowing |= state.fluid() == selected && state.level() > 0;
                }
            }
        }

        Vec3 flowSum = new Vec3(0, 0, 0);
        Vec3 push = new Vec3(0, 0, 0);
        if (insideFlowing || sideFlowing) {
            // LiquidPhysicsSystem::_liquidBlockFetch
            for (FluidFlowEntry entry : entries) {
                flowSum = flowSum.add(entry.state().getFlow(player, entry.position()));
            }
            if (flowSum.length() > 0.0F) {
                final float speed = selected == Fluid.LAVA ? 0.0035F : 0.014F;
                push = FluidState.normalizeFlow(flowSum).multiply(speed);
            }
        }
        if (trace) {
            this.player.getMovementTrace().log("liquid push: selected=" + selected + " entries=" + entries.size()
                    + " flowNeeded=" + (insideFlowing || sideFlowing) + " insideFlowing=" + insideFlowing
                    + " sideFlowing=" + sideFlowing + " flowSum=" + flowSum + " push=" + push);
        }
        return push;
    }

    // LiquidPhysicsSystem::_liquidBlockFetch
    private static Box contractForFluidScan(final Box box, final float x, final float y, final float z) {
        float minX = box.minX + x, maxX = box.maxX - x;
        float minY = box.minY + y, maxY = box.maxY - y;
        float minZ = box.minZ + z, maxZ = box.maxZ - z;
        if (minX > maxX) {
            minX = maxX = (box.minX + box.maxX) * 0.5F;
        }
        if (minY > maxY) {
            minY = maxY = (box.minY + box.maxY) * 0.5F;
        }
        if (minZ > maxZ) {
            minZ = maxZ = (box.minZ + box.maxZ) * 0.5F;
        }
        return new Box(minX, minY, minZ, maxX, maxY, maxZ);
    }

    protected void applyEffectsFromBlocks() {
        if (player.entityContext.hasComponent(OnGroundFlagComponent.TYPE)) {
            final Vector3i lv = player.getOnPos(0.2F);
            player.compensatedWorld.getBlockState(lv, 0).onSteppedOn(player, lv);
        }

        Vector3i min = Vector3i.from(player.aabbShape.boundingBox.minX + 0.001D, player.aabbShape.boundingBox.minY + 0.001D, player.aabbShape.boundingBox.minZ + 0.001D);
        Vector3i max = Vector3i.from(player.aabbShape.boundingBox.maxX - 0.001D, player.aabbShape.boundingBox.maxY - 0.001D, player.aabbShape.boundingBox.maxZ - 0.001D);

        final Mutable mutable = new Mutable();
        for (int i = min.getX(); i <= max.getX(); ++i) {for (int j = min.getY(); j <= max.getY(); ++j) {for (int k = min.getZ(); k <= max.getZ(); ++k) {
            mutable.set(i, j, k);

            player.compensatedWorld.getBlockState(i, j, k, 0).entityInside(player, mutable);
        }}}
        OneWayCollision.collectInsideActor(this.player, this.player.depenetration, this.player.aabbShape.boundingBox);
    }

    public final BounceGravityCorrection doSelfMove(Vec3 vec3) {
        if (player.abilities.abilities.contains(Ability.NO_CLIP)) {
            player.getMovementTrace().log("move: noclip, no collision applied");
            player.setPos(player.stateVector.position.add(vec3));
            player.boxFromPosition = false;
            return null;
        }

        if (player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier.lengthSquared() > 1.0E-7) {
            player.getMovementTrace().log("move: stuck multiplier " + player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier
                    + " applied, velocity zeroed");
            vec3 = vec3.multiply(player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier);
            player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier = Vec3.ZERO;
            player.stateVector.velocity = Vec3.ZERO.clone();
        }

        Vec3 oldVec3 = vec3.clone();
        boolean wasOnGround = player.entityContext.hasComponent(OnGroundFlagComponent.TYPE);
        // Where Boar took its position from the client's eyes, it can sit up to one float step of the eyes' Y inside the floor the client's box stands on (0.000015 at Y 256), so a move that asks for no Y and only lifts the box out of that step is no vertical collision.
        // After a server position the client's box is rounded the same way (boxFromPosition), so there the lift is a vertical collision.
        final float eyesUlp = player.boxFromPosition ? 0 : Math.ulp(Math.abs(player.stateVector.position.y) + player.getPlayerYOffset());
        final boolean pushTowardsClosestSpace = this.player.actorDataFlag.has(EntityFlag.PUSH_TOWARDS_CLOSEST_SPACE);
        final Collider.MoveResult moveResult = Collider.collideMove(player, Collider.maybeBackOffFromEdge(player, vec3), this.player.depenetration, pushTowardsClosestSpace);
        // ActorMoveSystemImpl::updateDepenetration 105071694
        player.entityContext.addOrRemoveComponent(MoveTowardsClosestSpaceFlagComponent.TYPE, pushTowardsClosestSpace && this.player.depenetration.penetratedLastMove());
        vec3 = moveResult.requestedMovement();
        final Vec3 vec32 = moveResult.clippedMovement();
        player.setPos(player.stateVector.position.add(vec32));

        player.getMovementTrace().log("move: input=" + oldVec3 + " afterEdgeBackoff=" + vec3
                + " afterCollide=" + vec32 + " penetrationSum=" + this.player.depenetration.lastPenetrationSum()
                + " depenetrationFlags=" + this.player.depenetration.flags() + " newPos=" + this.player.stateVector.position);

        boolean collidedX = Math.abs(vec3.x - vec32.x) >= COLLISION_EPSILON;
        boolean collidedZ = Math.abs(vec3.z - vec32.z) >= COLLISION_EPSILON;
        player.setHorizontalCollision(collidedX, collidedZ);
        // FinalizeMoveSystemImpl::tickFinalizeMoveSystem
        final float lift = vec32.y - vec3.y;
        final boolean eyesRoundingLift = vec3.y == 0 && lift > 0 && lift <= eyesUlp;
        player.boxFromPosition = false;
        player.entityContext.addOrRemoveComponent(VerticalCollisionFlagComponent.TYPE, Math.abs(vec3.y - vec32.y) > FLT_EPSILON && !eyesRoundingLift);
        player.entityContext.addOrRemoveComponent(OnGroundFlagComponent.TYPE, (player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE) && vec3.y < 0.0F) || (wasOnGround && !player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE) && Math.abs(vec3.y) <= COLLISION_EPSILON));
        player.fallDistance.move(vec32.y, player.entityContext.hasComponent(OnGroundFlagComponent.TYPE));

        // Vanilla zeroes the velocity on each axis that the sneak edge guard reduced to zero
        // (SneakMovementSystem::tickSneakMovementSystem, 1.26.30, FLT_EPSILON test).
        final boolean edgeBackedOffX = oldVec3.x != vec3.x, edgeBackedOffZ = oldVec3.z != vec3.z;
        if (edgeBackedOffX || edgeBackedOffZ) {
            player.stateVector.velocity = new Vec3(
                    Math.abs(vec3.x) <= FLT_EPSILON ? 0 : player.stateVector.velocity.x,
                    player.stateVector.velocity.y,
                    Math.abs(vec3.z) <= FLT_EPSILON ? 0 : player.stateVector.velocity.z
            );
            player.getMovementTrace().log("move: edge backoff velocity, vel=" + player.stateVector.velocity);
        }

        final MovementCollision.StandingBlock standing = MovementCollision.selectStandingBlock(moveResult.finalBox(), moveResult.records());
        final boolean stopsHorizontal = (collidedX || collidedZ) && moveResult.stopsHorizontalVelocity(), stopsX = collidedX && stopsHorizontal, stopsZ = collidedZ && stopsHorizontal;
        final BounceGravityCorrection bounceCorrection;
        if (player.getSession().protocolVersion() >= Bedrock_v975.CODEC.getProtocolVersion()) {
            bounceCorrection = restituteMovementAfterCollisions(standing, stopsX, stopsZ, moveResult);
        } else {
            bounceCorrection = null;
            if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE)) {
                player.stateVector.velocity = new Vec3(stopsX ? 0 : player.stateVector.velocity.x, player.stateVector.velocity.y, stopsZ ? 0 : player.stateVector.velocity.z);
            }
            if (player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE)) {
                if (standing == null) { // mainly can happen with teleports
                    player.stateVector.velocity.y = 0.0F;
                } else {
                    standing.state().updateEntityMovementAfterFallOn(player, true);
                }
            }
        }

        player.beforeCollision = vec3.clone();
        player.afterCollision = vec32.clone();
        player.edgeBackedOffX = edgeBackedOffX;
        player.edgeBackedOffZ = edgeBackedOffZ;

        player.getMovementTrace().log("move done: hColl=" + player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) + " (x=" + collidedX
                + " z=" + collidedZ + ") vColl=" + player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE) + " onGround=" + player.entityContext.hasComponent(OnGroundFlagComponent.TYPE)
                + " bounceCorrection=" + bounceCorrection + " vel=" + player.stateVector.velocity);
        return bounceCorrection;
    }

    private BounceGravityCorrection restituteMovementAfterCollisions(final MovementCollision.StandingBlock standing, final boolean stopsX, final boolean stopsZ, final Collider.MoveResult moveResult) {
        final Vec3 requested = moveResult.requestedMovement(), actual = moveResult.clippedMovement();
        final Vec3 incoming = player.stateVector.velocity;
        final boolean collidedY = player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE), sneaking = player.actorDataFlag.has(EntityFlag.SNEAKING);
        // ComputeEntityRestitutionSystem::tick (1051240f4)
        float bounciness = player.attributes.get(Attribute.BOUNCINESS).getValue();
        if (Math.abs(bounciness) <= FLT_EPSILON || sneaking || !moveResult.stopsHorizontalVelocity()) {
            bounciness = 0;
        }
        float restitutionY = incoming.y >= 0 || Math.abs(incoming.y) >= MIN_BOUNCE_SPEED ? 0 - incoming.y * bounciness : 0;
        // ComputeBlockRestitutionSystem::tick (1050fe364)
        if (collidedY && incoming.y < 0.0F && Math.abs(incoming.y) >= MIN_BOUNCE_SPEED && !sneaking && standing != null) {
            final float blockBounciness = standing.state().getBlockBounciness();
            if (Math.abs(blockBounciness) > FLT_EPSILON) {
                restitutionY = blockBounciness == -1 && restitutionY > 0 ? 0 : Math.max(restitutionY, -(incoming.y * blockBounciness));
            }
        }
        final BounceGravityCorrection correction = collidedY ? BounceGravityCorrection.fromMove(restitutionY, requested.y, actual.y) : null;
        player.stateVector.velocity = new Vec3(stopsX ? 0 - incoming.x * bounciness : incoming.x, collidedY ? restitutionY : incoming.y, stopsZ ? 0 - incoming.z * bounciness : incoming.z);
        player.getMovementTrace().log("restitution: incoming=" + incoming + " requested=" + requested + " actual=" + actual
                + " block=" + (standing == null ? "none" : standing.state().block() + " at " + standing.position())
                + " restitutionY=" + restitutionY + " correction=" + correction);
        return correction;
    }
}

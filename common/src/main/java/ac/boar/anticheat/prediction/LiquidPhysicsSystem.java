package ac.boar.anticheat.prediction;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.data.FluidState;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.entity.component.ActorHeadInWaterFlagComponent;
import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Direction;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Properties;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3i;

import java.util.ArrayList;
import java.util.List;

// The water and lava around a box, their push, and the player's flags and fluid heights that come from them (LiquidPhysicsSystem::_liquidBlockFetch 104aa22d8)
public final class LiquidPhysicsSystem {
    private LiquidPhysicsSystem() {
    }

    private record FlowEntry(FluidState state, Vector3i position, int boundaryFaces) {
    }

    private record Contact(boolean found, float height) {
    }

    // Returns whether water was found, with lava or not. With lava in the box too the player is only in lava (InWaterSensingSystem::doInWaterSensing 104a53828), but its eyes can still be in the water.
    public static boolean senseWater(final BoarPlayer player) {
        player.fluidHeight.clear();
        player.selectedFluid = Fluid.EMPTY;
        player.entityContext.addOrRemoveComponent(WasInWaterFlagComponent.TYPE, false);
        if (player.isRegionUnloaded()) {
            return false;
        }

        final List<FlowEntry> entries = new ArrayList<>();
        final Contact lava = gather(player, player.aabbShape.boundingBox, Fluid.LAVA, entries, true);
        final Contact water = gather(player, player.aabbShape.boundingBox, Fluid.WATER, lava.found() ? null : entries, true);
        player.fluidHeight.put(Fluid.LAVA, lava.height());
        player.fluidHeight.put(Fluid.WATER, water.height());
        player.selectedFluid = lava.found() ? Fluid.LAVA : water.found() ? Fluid.WATER : Fluid.EMPTY;
        player.entityContext.addOrRemoveComponent(WasInWaterFlagComponent.TYPE, player.selectedFluid == Fluid.WATER);
        if (player.selectedFluid == Fluid.WATER) {
            player.fallDistance.fallDistance = 0;
        } else if (player.selectedFluid == Fluid.LAVA) {
            // LavaResetFallDistanceSystem (104acb4e4)
            player.fallDistance.fallDistance *= 0.5F;
        }
        final Vec3 push = push(player, player.selectedFluid, entries, true);
        if (push.lengthSquared() > 0) {
            player.stateVector.velocity = player.stateVector.velocity.add(push);
        }
        return water.found();
    }

    // Returns false when the push is skipped since the fluid state is not updated in that case
    public static boolean pushAfterTeleport(final BoarPlayer player) {
        if (player.getVehicleData() != null || player.isRegionUnloaded() || gather(player, player.aabbShape.boundingBox, Fluid.LAVA, null, true).found()) {
            return false;
        }
        senseWater(player);
        return true;
    }

    // UnderWaterSensingSystem::doUnderWaterSensing
    public static void senseEyes(final BoarPlayer player, final boolean waterFound) {
        player.entityContext.addOrRemoveComponent(ActorHeadInWaterFlagComponent.TYPE, false);
        if (!waterFound) {
            player.getMovementTrace().log("head water: body contact=false, headInWater=false");
            return;
        }

        final float headY = headY(player);
        final Vector3i cell = headCell(player);
        final BoarBlockState block = player.compensatedWorld.getLiquidBlockState(cell.getX(), cell.getY(), cell.getZ());
        if (!block.is(Blocks.WATER)) {
            player.getMovementTrace().log("head water: sample=[" + player.stateVector.position.x + "," + headY + "," + player.stateVector.position.z
                    + "] cell=" + cell + " layer=" + block.getLayer()
                    + " block=" + block.block() + " sampleOffset=" + player.headSampleOffsetY + " headInWater=false");
            return;
        }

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
    private static float headY(final BoarPlayer player) {
        return player.nativeOriginY - player.headSampleOffsetY;
    }

    // The cell of the client's eyes
    public static Vector3i headCell(final BoarPlayer player) {
        return Vector3i.from(GenericMath.floor(player.stateVector.position.x), GenericMath.floor(headY(player)), GenericMath.floor(player.stateVector.position.z));
    }

    // The client's WasInWaterFlag for a box. A box touching lava is never in water (InWaterSensingSystem::doInWaterSensing 104a53828).
    public static boolean touchesWater(final BoarPlayer player, final Box box) {
        if (player.isRegionUnloaded(box) || gather(player, box, Fluid.LAVA, null, false).found()) {
            return false;
        }
        return gather(player, box, Fluid.WATER, null, false).found();
    }

    // The push that the client gives a boat or a horse with this box at the start of its tick, with the code and the speed of a player, or zero
    public static Vec3 push(final BoarPlayer player, final Box box) {
        if (player.isRegionUnloaded(box)) {
            return new Vec3(0, 0, 0);
        }
        final List<FlowEntry> entries = new ArrayList<>();
        final Contact lava = gather(player, box, Fluid.LAVA, entries, false);
        final Contact water = gather(player, box, Fluid.WATER, lava.found() ? null : entries, false);
        return push(player, lava.found() ? Fluid.LAVA : water.found() ? Fluid.WATER : Fluid.EMPTY, entries, false);
    }

    private static Contact gather(final BoarPlayer player, final Box bounds, final Fluid tag, final List<FlowEntry> entries, final boolean trace) {
        final Box box = tag == Fluid.LAVA ? contractForScan(bounds, 0.1F, 0.4F, 0.1F) : contractForScan(bounds, 0.001F, 0.401F, 0.001F);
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
                        entries.add(new FlowEntry(state, Vector3i.from(x, y, z), faces)); // LiquidPhysicsSystemAnon::_gatherInAABB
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
        return new Contact(found, found ? height : 0);
    }

    private static Vec3 push(final BoarPlayer player, final Fluid selected, final List<FlowEntry> entries, final boolean trace) {
        if (selected == Fluid.EMPTY) {
            return new Vec3(0, 0, 0);
        }
        boolean insideFlowing = false;
        for (FlowEntry entry : entries) {
            insideFlowing |= entry.state().level() > 0;
        }
        boolean sideFlowing = false;
        if (!insideFlowing) {
            for (FlowEntry entry : entries) {
                for (Direction direction : Direction.HORIZONTAL) {
                    if ((entry.boundaryFaces() & (1 << direction.ordinal())) == 0) {
                        continue;
                    }
                    final Vector3i side = entry.position().add(direction.getUnitVector());
                    final FluidState state = player.compensatedWorld.getLiquidBlockState(side.getX(), side.getY(), side.getZ()).getFluidState(0);
                    sideFlowing |= state.fluid() == selected && state.level() > 0;
                }
            }
        }

        Vec3 flowSum = new Vec3(0, 0, 0);
        Vec3 push = new Vec3(0, 0, 0);
        if (insideFlowing || sideFlowing) {
            for (FlowEntry entry : entries) {
                flowSum = flowSum.add(entry.state().getFlow(player, entry.position()));
            }
            if (flowSum.length() > 0.0F) {
                final float speed = selected == Fluid.LAVA ? 0.0035F : 0.014F;
                push = FluidState.normalizeFlow(flowSum).multiply(speed);
            }
        }
        if (trace) {
            player.getMovementTrace().log("liquid push: selected=" + selected + " entries=" + entries.size()
                    + " flowNeeded=" + (insideFlowing || sideFlowing) + " insideFlowing=" + insideFlowing
                    + " sideFlowing=" + sideFlowing + " flowSum=" + flowSum + " push=" + push);
        }
        return push;
    }

    private static Box contractForScan(final Box box, final float x, final float y, final float z) {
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
}

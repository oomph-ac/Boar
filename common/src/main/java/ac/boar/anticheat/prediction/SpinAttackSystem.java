package ac.boar.anticheat.prediction;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.entity.component.ActorHeadInWaterFlagComponent;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Box;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

// The spin of a riptide trident: its launch, the mobs it hits and its end
public final class SpinAttackSystem {
    private SpinAttackSystem() {
    }

    public static boolean starts(final BoarPlayer player) {
        return player.dirtyRiptide && player.input.has(PlayerAuthInputData.START_SPIN_ATTACK);
    }

    // SpinAttackSystem::_tickSpinAttackAction: the length of the riptide launch.
    public static float strength(final BoarPlayer player) {
        final int level = CompensatedInventory.getEnchantments(player.riptideItem).get(Enchantment.RIPTIDE);
        return ((float) level + 1.0F) * 0.25F * 3.0F;
    }

    public static void tick(final BoarPlayer player) {
        if (starts(player)) {
            launch(player);
        }

        // SpinAttackSystem::_tickPostDamageNearbyMobs (104c912cc): the spin ends on a hit mob, at a wall the last move ran into, on the ground from its 6th tick, or at its 20th.
        if (!player.actorDataFlag.has(EntityFlag.DAMAGE_NEARBY_MOBS)) {
            player.spinAttackTicks = 0;
            return;
        }

        final int ticks = player.spinAttackTicks++;
        if (player.input.has(PlayerAuthInputData.STOP_SPIN_ATTACK)) {
            takeHits(player);
            stop(player);
        } else if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) || ticks >= 19 || ticks >= 5 && player.entityContext.hasComponent(OnGroundFlagComponent.TYPE)) {
            stop(player);
        }
    }

    // The start and the stop of a spin in an input that gets no prediction
    public static void tickUnpredicted(final BoarPlayer player) {
        if (starts(player)) {
            start(player);
        }
        if (player.input.has(PlayerAuthInputData.STOP_SPIN_ATTACK)) {
            stop(player);
        }
        player.spinAttackTicks = player.actorDataFlag.has(EntityFlag.DAMAGE_NEARBY_MOBS) ? player.spinAttackTicks + 1 : 0;
    }

    private static void start(final BoarPlayer player) {
        player.spinAttackTicks = 0;
        player.actorDataFlag.set(EntityFlag.DAMAGE_NEARBY_MOBS, true);
    }

    private static void stop(final BoarPlayer player) {
        player.dirtyRiptide = false;
        player.spinAttackTicks = 0;
        player.riptideItem = ItemData.AIR;
        player.actorDataFlag.set(EntityFlag.DAMAGE_NEARBY_MOBS, false);
    }

    // SpinAttackSystem::_tickSpinAttackAction
    private static void launch(final BoarPlayer player) {
        start(player);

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

        final float strength = strength(player);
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

    // Each mob within 1 block of the player's box multiplies the velocity by -0.2 (SpinAttackSystem::_fetchEntitiesForSpinAttack 104c7592c).
    private static void takeHits(final BoarPlayer player) {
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
}

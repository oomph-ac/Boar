package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.collision.Collider;
import ac.boar.anticheat.data.PlayerItemInUse;
import ac.boar.anticheat.data.input.ReplayableActorInput;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.LiquidPhysicsSystem;
import ac.boar.anticheat.prediction.SpinAttackSystem;
import ac.boar.anticheat.util.InputUtil;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

import java.util.EnumSet;
import java.util.Set;

// The client's systems that turn the keys of an input into the player's flags. The packet names the starts and stops that the client made. Boar follows them, and refuses those of a sprint, a swim, a flight, a glide, a riptide spin and the use of an item that the client could not make.
final class MovementInputSystems {
    // The inputs that would move an immobile player up or down, which the client ignores while the player is immobile.
    private static final Set<PlayerAuthInputData> IMMOBILE_IGNORED = EnumSet.of(PlayerAuthInputData.JUMPING, PlayerAuthInputData.START_JUMPING,
            PlayerAuthInputData.AUTO_JUMPING_IN_WATER, PlayerAuthInputData.ASCEND_BLOCK, PlayerAuthInputData.DESCEND_BLOCK, PlayerAuthInputData.WANT_DOWN);

    static boolean readInput(final InputTick tick) {
        final BoarPlayer player = tick.player;
        final PlayerAuthInputPacket packet = tick.packet;
        Set<PlayerAuthInputData> inputData = packet.getInputData();
        if (player.isImmobile()) {
            inputData = EnumSet.noneOf(PlayerAuthInputData.class);
            inputData.addAll(packet.getInputData());
            inputData.removeAll(IMMOBILE_IGNORED);
        }
        player.input = new ReplayableActorInput(inputData, packet.getRawMoveVector(), InputUtil.moveVector(player, packet), packet.getRotation(), packet.getInteractRotation(), packet.getInputMode());
        tick.claim = MovementJudge.claimOf(player, packet);

        player.actorRotation.prevYaw = player.actorRotation.yaw;
        player.actorRotation.prevPitch = player.actorRotation.pitch;
        player.actorRotation.yaw = player.input.rotation().getY();
        player.actorRotation.pitch = player.input.rotation().getX();

        player.prevInteractRotation = player.interactRotation.clone();
        player.interactRotation = player.input.interactRotation().clone();

        player.inputMode = player.input.inputMode();

        player.abilities.startInput();
        player.tickRain();
        if (!player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
            player.sinceTridentUse = 0;
        }
        return true;
    }

    static boolean currentSwimAmount(final InputTick tick) {
        final BoarPlayer player = tick.player;
        final boolean swimming = flagAtTickStart(player, EntityFlag.SWIMMING, PlayerAuthInputData.START_SWIMMING, PlayerAuthInputData.STOP_SWIMMING);
        final boolean crawling = flagAtTickStart(player, EntityFlag.CRAWLING, PlayerAuthInputData.START_CRAWLING, PlayerAuthInputData.STOP_CRAWLING);
        player.swimAmount.swimAmount = swimming || crawling ? Math.min(player.swimAmount.swimAmount + 0.1F, 1.0F) : Math.max(player.swimAmount.swimAmount - 0.1F, 0.0F);
        return true;
    }

    private static boolean flagAtTickStart(final BoarPlayer player, final EntityFlag flag, final PlayerAuthInputData start, final PlayerAuthInputData stop) {
        if (player.input.has(stop)) {
            return true;
        }
        if (player.input.has(start)) {
            return false;
        }
        return player.actorDataFlag.has(flag);
    }

    static boolean sneaking(final InputTick tick) {
        final BoarPlayer player = tick.player;
        // PlayerMovement::calculateMoveVector (105c32640) reads the flags before the triggers of the tick change them.
        final boolean sneaksOrCrawls = player.actorDataFlag.has(EntityFlag.SNEAKING) || player.actorDataFlag.has(EntityFlag.CRAWLING);
        final boolean holdsSneak = player.input.has(PlayerAuthInputData.SNEAK_DOWN) || player.input.has(PlayerAuthInputData.DESCEND);
        final boolean slowsInput = (sneaksOrCrawls || holdsSneak) && !player.abilities.travelsFlying() && !player.actorDataFlag.has(EntityFlag.SWIMMING);
        player.sneaking.startInput(slowsInput, sneaksOrCrawls ? player.swiftSneakLevel : 0);
        return true;
    }

    static boolean spinAttack(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.input.has(PlayerAuthInputData.START_SPIN_ATTACK)) {
            player.falseSpinAttack = !SpinAttackSystem.starts(player);
            if (player.falseSpinAttack && !player.disableMitigations()) {
                tick.refuse(PlayerAuthInputData.START_SPIN_ATTACK);
            } else {
                player.serverSpinAttack = true;
            }
        }
        if (player.input.has(PlayerAuthInputData.STOP_SPIN_ATTACK)) {
            if (!player.serverSpinAttack && !player.actorDataFlag.has(EntityFlag.DAMAGE_NEARBY_MOBS)) {
                tick.refuse(PlayerAuthInputData.STOP_SPIN_ATTACK);
            }
            player.serverSpinAttack = false;
        }
        return true;
    }

    static boolean itemUse(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.input.has(PlayerAuthInputData.START_USING_ITEM) && !canStartUse(player)) {
            tick.refuse(PlayerAuthInputData.START_USING_ITEM);
        }
        if (player.getItemInUse().isServerOnlyUse()) {
            // The server started a use that the client did not, so Boar lets go of the item. Boar does not test whether the client could use the item (a riptide trident needs water, for example), and Bedrock starts some uses that it should not (https://bugs.mojang.com/browse/MCPE/issues/MCPE-178647).
            player.getInventoryAccessor().releaseItem();
            player.getItemInUse().setServerOnlyUse(false);
        }
        return true;
    }

    // START_USING_ITEM can arrive after the client already let go, so it never starts a use.
    private static boolean canStartUse(final BoarPlayer player) {
        final PlayerItemInUse use = player.getItemInUse();
        final boolean usesASlot = player.actorDataFlag.has(EntityFlag.USING_ITEM) && use.getSlot() >= 0;
        // The first input after a click comes before the MobEquipment of the clicked slot, so it is checked against that slot.
        final boolean waitsForMobEquipment = usesASlot && use.getSlot() != player.compensatedInventory.heldItemSlot && !use.isSelectedSinceStart()
                && player.tick <= use.getTransactionStartTick() + 1;
        final ItemData itemData = player.compensatedInventory.inventoryContainer.get(waitsForMobEquipment ? use.getSlot() : player.compensatedInventory.heldItemSlot).getData();
        if (usesASlot && !waitsForMobEquipment && !use.isFromClaim()
                && (itemData.getDefinition() == null || itemData.getDefinition().getRuntimeId() != use.getStack().getDefinition().getRuntimeId())) {
            return false;
        }
        final BoarItemStack itemStack = player.gameContent.items().stack(itemData);
        if (itemStack.isEmpty()) {
            return true;
        }
        // Still keep the server from starting a use with an item that can't be used
        if (!use.canBeUsed(itemData, itemStack.item())) {
            return false;
        }
        if (!player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
            Boar.debug(player.getSession().name() + ": [item-use-debug] tick=" + player.tick + " START_USING_ITEM input ignored, no use transaction (not using)", Boar.DebugMessage.INFO);
        }
        return true;
    }

    static boolean sprintTrigger(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.input.has(PlayerAuthInputData.START_SPRINTING)) {
            // An immobile player gets the client's start test, at least 0.7071 forward.
            final boolean canSprint = (player.isImmobile() ? sprintVector(player).getZ() >= 0.70710677F : player.input.moveVector().getZ() > 0) && canStartSprinting(player);
            player.setSprinting(canSprint);
            player.clientSprintIntent = true;
            player.serverClearedSprint = false;

            // Don't let the player send START_SPRINTING to force the server to send back a sprinting attribute, or to trick it into giving sprinting speed while not moving forward.
            if (!canSprint) {
                tick.refuse(PlayerAuthInputData.START_SPRINTING);
            }
        }
        if (player.input.has(PlayerAuthInputData.STOP_SPRINTING)) {
            player.setSprinting(false);
            player.clientSprintIntent = false;
            player.serverClearedSprint = false;
        }
        return true;
    }

    // The server can stop a sprint that the client started. One tick later the client starts it again by itself if the sprint key is still held and it can sprint, and does not send START_SPRINTING.
    static boolean sprintAfterServerStop(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.serverClearedSprint) {
            if (player.actorDataFlag.has(EntityFlag.SPRINTING)) {
                player.serverClearedSprint = false;
            } else if (player.tick >= player.serverClearedSprintTick + 2
                    && player.input.has(PlayerAuthInputData.SPRINT_DOWN)
                    && sprintVector(player).getZ() >= 0.7071F
                    && canStartSprinting(player)
                    && !isClientItemSlowed(tick)) {
                player.setSprinting(true);
                player.serverClearedSprint = false;
                Boar.debug(player.getSession().name() + ": [sprint-debug] tick=" + player.tick + " silent re-sprint after server stop", Boar.DebugMessage.INFO);
            }
        }
        return true;
    }

    // The vector the client's sprint test reads. An immobile client still holds its keys, and that test reads them (SetMoveSystem::setPlayerInputRequest 104c53040 and SprintTriggerSystem::doIntentTick 104c98224 have no immobile check), while Boar's move vector of an immobile player is zero.
    private static Vec3 sprintVector(final BoarPlayer player) {
        if (player.doingInventoryAction) {
            return Vec3.ZERO.clone();
        }
        return player.isImmobile() ? InputUtil.heldMoveVector(player.input.rawMoveVector()) : player.input.moveVector();
    }

    // SprintTriggerSystem: no sprint start with 6 food or less without MayFly (doSetRequestTick), or while the used item slows the player (doIntentTick).
    private static boolean canStartSprinting(final BoarPlayer player) {
        return (player.hunger > 6 || player.abilities.abilities.contains(Ability.MAY_FLY))
                && !(player.actorDataFlag.has(EntityFlag.USING_ITEM) && player.getItemInUse().getSlowdownFactor() != 1.0F);
    }

    // Whether item use slows the client in this tick, so that it does not start to sprint. That includes a "using" the server's metadata put it in, which we don't track, so go by the client's own vector (raw 1.0 -> 0.1225 by default) and the START_USING_ITEM it echoes back, read from the packet so that a refused one does not count.
    private static boolean isClientItemSlowed(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (tick.packet.getInputData().contains(PlayerAuthInputData.START_USING_ITEM)) {
            return true;
        }
        final float rawLen = player.input.moveVector().horizontalLength();
        final float mx = tick.claim.motion().getX(), my = tick.claim.motion().getY();
        return rawLen > 1.0E-4F && (float) Math.sqrt(mx * mx + my * my) < rawLen * 0.5F;
    }

    static boolean stopSprintWithoutForward(final InputTick tick) {
        final BoarPlayer player = tick.player;
        // A swimmer keeps its sprint without moving forward. The client's test reads the swim of the last tick (SprintTriggerSystem::doIntentTick 104c98224). Out of water the client stops the sprint and sends STOP_SPRINTING.
        final boolean forward = player.isImmobile() ? keepsSprint(sprintVector(player)) : player.input.moveVector().z > 0;
        if (!forward && player.actorDataFlag.has(EntityFlag.SPRINTING) && !player.actorDataFlag.has(EntityFlag.SWIMMING)) {
            // As in the client's own stop (SprintTriggerSystem::setSprinting 104c78de8), the sprint speed goes with the flag.
            player.setSprinting(false);
            if (!player.disableMitigations()) { // tell the server that the player "wants" to stop sprinting.
                tick.packet.getInputData().add(PlayerAuthInputData.STOP_SPRINTING);
            }
        }
        return true;
    }

    // SprintTriggerSystem::doIntentTick keeps a sprint while the vector is at least 0.7071 long, forward, and at most 0.7071 to the side.
    private static boolean keepsSprint(final Vec3 vector) {
        return vector.horizontalLength() >= 0.70710677F && vector.z > 0 && Math.abs(vector.x) <= 0.70710677F;
    }

    static boolean flyTrigger(final InputTick tick) {
        final BoarPlayer player = tick.player;
        // FlyTriggerSystem::doIntentTick (1051a67d4) starts a flight only with MAY_FLY and when the player rides nothing.
        final boolean canStart = player.abilities.abilities.contains(Ability.MAY_FLY) && !player.isPassenger();
        // FlyTriggerSystem::doActionTick (1051a6934) takes a start that is allowed over a stop of the same input. The travel is a flight only from the next input on.
        if (player.input.has(PlayerAuthInputData.START_FLYING) && canStart) {
            player.abilities.toggleFlight(true);
            player.abilities.setBase(Ability.FLYING, true);
            player.fallDistance.fallDistance = 0;
            return true;
        }
        if (player.input.has(PlayerAuthInputData.START_FLYING)) {
            tick.refuse(PlayerAuthInputData.START_FLYING);
        }
        if (player.input.has(PlayerAuthInputData.STOP_FLYING)) {
            player.abilities.toggleFlight(false);
            player.abilities.setBase(Ability.FLYING, false);
        }
        return true;
    }

    static boolean glideTrigger(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (player.input.has(PlayerAuthInputData.START_GLIDING)) {
            final boolean canGlide = player.canGlide();
            player.actorDataFlag.set(EntityFlag.GLIDING, canGlide);
            if (!canGlide) {
                tick.refuse(PlayerAuthInputData.START_GLIDING);
            }
        }
        if (player.input.has(PlayerAuthInputData.STOP_GLIDING)) {
            player.actorDataFlag.set(EntityFlag.GLIDING, false);
        }
        return true;
    }

    static boolean stopGliding(final InputTick tick) {
        final BoarPlayer player = tick.player;
        // StopGlidingIntentSystem (104c7a7fc), also for a glide that the server gives (measured on 1.26.51). An item that Boar does not know may be an elytra.
        if (player.actorDataFlag.has(EntityFlag.GLIDING) && (player.entityContext.hasComponent(OnGroundFlagComponent.TYPE) || player.isPassenger()
                || !player.canGlide() && !UnknownItem.is(player.compensatedInventory.armorContainer.getBacking(1).getData()))) {
            player.getMovementTrace().log("glide: stopped, player is on ground, rides or has no elytra");
            player.actorDataFlag.set(EntityFlag.GLIDING, false);
        }
        return true;
    }

    // SneakTriggerSystem::doActionTick (104c3aee4) sets all three flags, so the steps before this one see those of the last tick.
    static boolean sneakTrigger(final InputTick tick) {
        final BoarPlayer player = tick.player;
        followFlag(player, EntityFlag.SNEAKING, PlayerAuthInputData.START_SNEAKING, PlayerAuthInputData.STOP_SNEAKING);
        followFlag(player, EntityFlag.SWIMMING, PlayerAuthInputData.START_SWIMMING, PlayerAuthInputData.STOP_SWIMMING);
        if (player.input.has(PlayerAuthInputData.START_SWIMMING) && !canStartSwimming(player)) {
            player.actorDataFlag.set(EntityFlag.SWIMMING, false);
            tick.refuse(PlayerAuthInputData.START_SWIMMING);
        }
        // Boar does not validate a crawl: it gives little advantage, since it is slow and easy to get into.
        followFlag(player, EntityFlag.CRAWLING, PlayerAuthInputData.START_CRAWLING, PlayerAuthInputData.STOP_CRAWLING);
        return true;
    }

    // SwimTriggerSystem::doTick (104c7ca00) starts a swim with the eyes in water. SneakTriggerSystem::doIntentTick (104c3aae8) starts one on foot in any water, with the room to crawl but not to sneak.
    private static boolean canStartSwimming(final BoarPlayer player) {
        return LiquidPhysicsSystem.eyesInWater(player)
                || !player.isPassenger() && LiquidPhysicsSystem.touchesWater(player, player.aabbShape.boundingBox) && Collider.canCrawl(player) && !Collider.canSneak(player);
    }

    private static void followFlag(final BoarPlayer player, final EntityFlag flag, final PlayerAuthInputData start, final PlayerAuthInputData stop) {
        if (player.input.has(stop)) {
            player.actorDataFlag.set(flag, false);
        } else if (player.input.has(start)) {
            player.actorDataFlag.set(flag, true);
        }
    }

    static boolean vanillaOffset(final InputTick tick) {
        final BoarPlayer player = tick.player;
        // VanillaOffsetSystemUtil::_clientTick and UnderWaterSensingSystem::doUnderWaterSensing.
        player.headSampleOffsetY = player.vanillaOffset.previousVanillaOffsetY;
        player.vanillaOffset.previousVanillaOffsetY = player.vanillaOffset.vanillaOffsetY;

        // UpdateHorizontalPoseSystem::update, which runs after the spin's start and stop of the same tick.
        final boolean spinning = (player.actorDataFlag.has(EntityFlag.DAMAGE_NEARBY_MOBS) || SpinAttackSystem.starts(player)) && !player.input.has(PlayerAuthInputData.STOP_SPIN_ATTACK);
        final boolean horizontal = player.actorDataFlag.has(EntityFlag.GLIDING)
                || spinning
                || player.actorDataFlag.has(EntityFlag.SWIMMING)
                // The client stops a crawl as soon as it has the room to sneak (SneakTriggerSystem::doIntentTick 104c3aae8), so a crawl that Boar follows in the open does not lower the eyes.
                || player.actorDataFlag.has(EntityFlag.CRAWLING) && !Collider.canSneak(player);
        float targetEyeHeight = 1.62001F;
        if (horizontal) {
            targetEyeHeight = 0.4F;
        } else if (player.actorDataFlag.has(EntityFlag.SNEAKING)) {
            // VanillaOffsetSystem::tick uses the world base game version from StartGame.
            targetEyeHeight = 1.62001F - player.sneakingEyeHeightReduction;
        }
        final float targetOffsetY = 1.62001F - targetEyeHeight; // VanillaOffsetSystemUtil::_clientTick - there's supposed to be an offset here but all paths seem to produce zero
        player.vanillaOffset.vanillaOffsetY += (targetOffsetY - player.vanillaOffset.vanillaOffsetY) * 0.5F;
        return true;
    }

    static boolean takeClaim(final InputTick tick) {
        // The steps before this one see the claim of the last tick.
        MovementJudge.takeClaim(tick.player, tick.claim);
        return true;
    }
}

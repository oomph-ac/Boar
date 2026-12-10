package ac.boar.anticheat.packets.server;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.EntityAttributesAck;
import ac.boar.anticheat.ack.types.EntityMetadataAck;
import ac.boar.anticheat.ack.types.GameTypeAck;
import ac.boar.anticheat.ack.types.PlayerMetadataAck;
import ac.boar.anticheat.ack.types.RainAck;
import ac.boar.anticheat.ack.types.SeatOffsetAck;
import ac.boar.anticheat.ack.types.ServerFlagsAck;
import ac.boar.anticheat.ack.types.UpdateAbilitiesAck;
import ac.boar.anticheat.ack.types.UpdateAttributesAck;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.compensated.world.base.CompensatedWorld.SpawnSource;
import ac.boar.anticheat.data.EntityDimensions;
import ac.boar.anticheat.data.input.PredictionData;
import ac.boar.anticheat.data.vanilla.AttributeInstance;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.DimensionUtil;
import ac.boar.anticheat.util.VanillaOffsetUtil;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.anticheat.validator.blockbreak.BlockBreak;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.AbilityLayer;
import org.cloudburstmc.protocol.bedrock.data.AttributeData;
import org.cloudburstmc.protocol.bedrock.data.AuthoritativeMovementMode;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeModifierData;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeOperation;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.LevelEvent;
import org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetDefaultGameTypePacket;
import org.cloudburstmc.protocol.bedrock.packet.SetPlayerGameTypePacket;
import org.cloudburstmc.protocol.bedrock.packet.SetSpawnPositionPacket;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAbilitiesPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdatePlayerGameTypePacket;

import java.util.*;

import static ac.boar.anticheat.packets.other.VehiclePackets.updateDriver;
import static ac.boar.anticheat.packets.server.ServerEntityPackets.authorizeFollowerDeath;
import static ac.boar.anticheat.packets.server.ServerEntityPackets.authorizeHorseDeath;

public class ServerDataPackets {
    public static void onStartGame(final BoarPlayer player, final BoarPacketContext context, final StartGamePacket start) {
        player.runtimeEntityId = start.getRuntimeEntityId();
        player.uniqueEntityId = start.getUniqueEntityId();
        player.sneakingEyeHeightReduction = VanillaOffsetUtil.sneakingEyeHeightReduction(start.getVanillaVersion());
        player.startGameRain = Math.min(start.getRainLevel(), 1);
        player.rainTarget = player.rainLevel = player.startGameRain;
        player.clientSideGeneration = start.isClientSideGenerationEnabled();

        final Vec3 wirePosition = new Vec3(start.getPlayerPosition());
        final Vec3 playerPosition = wirePosition.down(player.getYOffset());
        player.compensatedWorld.clearChunks();
        player.compensatedWorld.setDimension(DimensionUtil.dimensionFromId(start.getDimensionId()));
        player.compensatedWorld.markSpawn(SpawnSource.START_GAME_POSITION, player.compensatedWorld.getDimension(), playerPosition.x, playerPosition.z);
        if (start.getDefaultSpawn() != null) {
            player.compensatedWorld.markSpawn(SpawnSource.START_GAME_WORLD_SPAWN, player.compensatedWorld.getDimension(), start.getDefaultSpawn().getX(), start.getDefaultSpawn().getZ());
        }
        player.setPos(playerPosition, false);
        player.boxFromPosition = true;
        player.stateVector.prevPosition = playerPosition.clone();
        player.claim = player.claim.withPosition(playerPosition.clone(), player.nativeOriginY);
        player.prevClaim = player.prevClaim.withPosition(playerPosition.clone());
        player.stateVector.velocity = Vec3.ZERO.clone();
        player.lastTickFinalVelocity = Vec3.ZERO.clone();
        player.predictionResult = new PredictionData(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO);
        player.insideUnloadedChunk = true;
        player.getTeleportUtil().reset(wirePosition);
        player.currentLoadingScreen = null;
        player.inLoadingScreen = true;
        player.loadingScreens++;

        start.setAuthoritativeMovementMode(AuthoritativeMovementMode.SERVER_WITH_REWIND);
        start.setRewindHistorySize(Boar.getConfig().rewindHistory());
        player.blockBreak = (BlockBreak) player.getCheckHolder().get(BlockBreak.class);

        player.sendLatencyStack(new GameTypeAck(start.getLevelGameType(), true));
        player.sendLatencyStack(new GameTypeAck(start.getPlayerGameType()));
    }

    // The block of a spawn point and the position the player stood at when it was set (Player::setSpawnBlockRespawnPosition), for the view the client may keep around it.
    public static void onSetSpawnPosition(final BoarPlayer player, final BoarPacketContext context, final SetSpawnPositionPacket packet) {
        final Dimension dimension = DimensionUtil.dimensionFromId(packet.getDimensionId());
        final boolean world = packet.getSpawnType() == SetSpawnPositionPacket.Type.WORLD_SPAWN;
        if (packet.getBlockPosition() != null) {
            player.compensatedWorld.markSpawn(world ? SpawnSource.WORLD_SPAWN_BLOCK : SpawnSource.PLAYER_SPAWN_BLOCK, dimension, packet.getBlockPosition().getX(), packet.getBlockPosition().getZ());
        }
        final Vector3i position = packet.getSpawnPosition();
        if (position != null && position.getX() != Integer.MIN_VALUE) {
            player.compensatedWorld.markSpawn(world ? SpawnSource.WORLD_SPAWN_POSITION : SpawnSource.PLAYER_SPAWN_POSITION, dimension, position.getX(), position.getZ());
        }
    }

    // Weather::levelEvent: the data of a start of rain is the level it goes to, times 65535.
    public static void onLevelEvent(final BoarPlayer player, final BoarPacketContext context, final LevelEventPacket packet) {
        if (packet.getType() == LevelEvent.START_RAINING) {
            player.sendLatencyStack(new RainAck(packet.getData() / 65535.0F));
        } else if (packet.getType() == LevelEvent.STOP_RAINING) {
            player.sendLatencyStack(new RainAck(0));
        }
    }

    public static void applyRain(final BoarPlayer player, final RainAck ack) {
        player.rainTarget = Math.min(ack.level(), 1);
        // Boar takes a rise at once, so its level stays at or over the client's.
        player.rainLevel = Math.max(player.rainLevel, player.rainTarget);
    }

    public static void onSetGameType(final BoarPlayer player, final BoarPacketContext context, final SetPlayerGameTypePacket packet) {
        // Boar keeps its game type for a mode it does not know.
        if (packet.getGamemode() < 0 || packet.getGamemode() >= GameType.values().length) {
            return;
        }
        player.sendLatencyStack(new GameTypeAck(GameType.from(packet.getGamemode())));
    }

    public static void onSetDefaultGameType(final BoarPlayer player, final BoarPacketContext context, final SetDefaultGameTypePacket packet) {
        if (packet.getGamemode() < 0 || packet.getGamemode() >= GameType.values().length) {
            return;
        }
        player.sendLatencyStack(new GameTypeAck(GameType.from(packet.getGamemode()), true));
    }

    public static void onUpdateGameType(final BoarPlayer player, final BoarPacketContext context, final UpdatePlayerGameTypePacket packet) {
        if (packet.getEntityId() != player.uniqueEntityId) {
            return;
        }
        player.sendLatencyStack(new GameTypeAck(packet.getGameType()));
    }

    public static void onAbilities(final BoarPlayer player, final BoarPacketContext context, final UpdateAbilitiesPacket packet) {
        if (packet.getUniqueEntityId() != player.uniqueEntityId) {
            return;
        }
        player.queueAcknowledgment(new UpdateAbilitiesAck(packet.getAbilityLayers()));
    }

    public static void onEntityData(final BoarPlayer player, final BoarPacketContext context, final SetEntityDataPacket packet) {
        if (packet.getRuntimeEntityId() != player.runtimeEntityId) {
            final EntityCache cache = player.compensatedWorld.getTrackedEntity(packet.getRuntimeEntityId());
            if (cache == null) {
                return;
            }

            // No need to send latency, we only use a few's metadata values from them and most of them almost never actually changed so we should be good,
            // for eg: (COLLIDEABLE flag is always true for certain entity regardless of what).
            player.queueAcknowledgment(new EntityMetadataAck(cache.getRuntimeId(), packet.getMetadata()));
            return;
        }

        // Our own metadata sent with a correction: the client only uses it for the replay (it has a tick).
        if (packet == player.correctionMetadataPacket) {
            return;
        }

        // Where we sit on a vehicle. The server sends it right before the link, and while riding.
        final Vector3f seatOffset = packet.getMetadata().get(EntityDataTypes.SEAT_OFFSET);
        if (seatOffset != null) {
            player.queueAcknowledgment(new SeatOffsetAck(seatOffset));
        }

        final Float height = packet.getMetadata().get(EntityDataTypes.HEIGHT);
        final Float width = packet.getMetadata().get(EntityDataTypes.WIDTH);
        final Float scale = packet.getMetadata().get(EntityDataTypes.SCALE);
        if (player.getVehicleData() != null) {
            // The client keeps a size it gets while riding for after the dismount.
            if (height != null || width != null || scale != null) {
                player.queueAcknowledgment(new PlayerMetadataAck(width, height, scale, null, null, null, player.tick));
            }
            // Boar does not apply flags sent while the player rides, but they may still stop a use on the client.
            if (packet.getMetadata().getFlags() != null) {
                player.getItemInUse().onServerFlagsSent(false);
                player.queueAcknowledgment(new ServerFlagsAck(true));
            }
            return;
        }

        Vector3i bedPosition = packet.getMetadata().get(EntityDataTypes.BED_POSITION);

        final EnumMap<EntityFlag, Boolean> flags = packet.getMetadata().getFlags();
        final Boolean observedSwimming = flags == null ? null : flags.get(EntityFlag.SWIMMING);
        final Boolean observedSprinting = flags == null ? null : flags.get(EntityFlag.SPRINTING);
        final boolean observedFlagsKey = packet.getMetadata().containsKey(EntityDataTypes.FLAGS);
        final boolean observedFlags2Key = packet.getMetadata().containsKey(EntityDataTypes.FLAGS_2);
        if (flags == null && height == null && width == null && scale == null && bedPosition == null) {
            return;
        }

        final Set<EntityFlag> flagsCopy;
        Boolean swimming = null;
        if (flags != null) {
            player.lastServerFlags = new EnumMap<>(flags);
            swimming = flags.get(EntityFlag.SWIMMING);
            flagsCopy = EnumSet.noneOf(EntityFlag.class);
            flags.forEach((k, v) -> {
                if (v != null && v) {
                    flagsCopy.add(k);
                }
            });
        } else {
            flagsCopy = null;
        }
        if (flagsCopy != null) {
            player.getItemInUse().onServerFlagsSent(flagsCopy.contains(EntityFlag.USING_ITEM));
            player.queueAcknowledgment(new ServerFlagsAck(false));
        }
        // Dimension seems to be controlled server-side as far as I know (tested with clumsy).
        final PlayerMetadataAck acknowledgment = new PlayerMetadataAck(width, height, scale, flagsCopy, swimming, bedPosition, player.tick);
        if (Boar.getConfig().debugMode()) {
            final int acknowledgmentId = System.identityHashCode(acknowledgment);
            player.getMovementTrace().log("metadata enqueue: ack=" + acknowledgmentId + " playerTick=" + player.tick
                    + " packetTick=" + packet.getTick() + " keys=" + packet.getMetadata().keySet()
                    + " air=" + packet.getMetadata().get(EntityDataTypes.AIR_SUPPLY)
                    + " flagMap=" + (flags == null ? 0 : System.identityHashCode(flags))
                    + " hasFlagsKey=" + observedFlagsKey + " hasFlags2Key=" + observedFlags2Key
                    + " observedSwimming=" + observedSwimming + " observedSprinting=" + observedSprinting
                    + " swimming=" + swimming + " flags=" + flagsCopy
                    + " width=" + width + " height=" + height + " scale=" + scale);
        }
        player.queueAcknowledgment(acknowledgment);
    }

    public static void onAttributes(final BoarPlayer player, final BoarPacketContext context, final UpdateAttributesPacket packet) {
        if (packet.getRuntimeEntityId() != player.runtimeEntityId) {
            final EntityCache entity = player.compensatedWorld.getTrackedEntity(packet.getRuntimeEntityId());
            if (entity != null) {
                player.queueAcknowledgment(new EntityAttributesAck(packet.getAttributes(), entity));
            }
            return;
        }
        if (!packet.getAttributes().isEmpty()) {
            if (Boar.getConfig().debugMode()) {
                for (final AttributeData data : packet.getAttributes()) {
                    if (data.getName().equals("minecraft:movement")) {
                        Boar.debug(player.getSession().name() + ": [speed-debug] tick=" + player.tick
                                + (packet == player.correctionAttributesPacket ? " correction sent speed value=" : " server sent speed value=") + data.getValue()
                                + " base=" + data.getDefaultValue() + " mods=" + data.getModifiers() + " -> we send " + stripModifiers(data).getValue()
                                + " base=" + stripModifiers(data).getDefaultValue(), Boar.DebugMessage.INFO);
                    }
                }
            }
            // sometimes the attribute list can be immutable
            List<AttributeData> attributes = new ArrayList<>(packet.getAttributes());
            attributes.replaceAll(ServerDataPackets::stripModifiers);
            packet.setAttributes(attributes);
            for (final AttributeData data : attributes) {
                if (data.getName().equals("minecraft:movement")) {
                    player.lastMovementAttribute = data;
                }
            }
        }
        player.sendLatencyStack(new UpdateAttributesAck(packet.getAttributes()));
    }

    public static AttributeData stripModifiers(AttributeData data) {
        if (data.getName().equals("minecraft:movement") || data.getName().equals("minecraft:underwater_movement") || data.getName().equals("minecraft:lava_movement")) {
            if (data.getModifiers().isEmpty()) {
                return withBoundedMovementValues(data, data.getDefaultValue(), data.getValue(), data.getModifiers());
            }

            // Fold only the ADDITION modifiers into the default and forward the rest as is for now (so that servers
            // can send the vanilla sprint boost modifier)
            float newBase = data.getDefaultValue();
            final List<AttributeModifierData> kept = new ArrayList<>();
            for (final AttributeModifierData modifier : data.getModifiers()) {
                if (modifier.getOperation() == AttributeOperation.ADDITION) {
                    newBase += modifier.getAmount();
                } else {
                    kept.add(modifier);
                }
            }

            // MCBE: `AttributeInstance::_calculateValue` uses the base after additions for each base multiplier, then applies total multipliers.
            float newValue = newBase;
            for (final AttributeModifierData modifier : kept) {
                if (modifier.getOperation() == AttributeOperation.MULTIPLY_BASE) {
                    newValue += (newBase * modifier.getAmount());
                }
            }
            for (final AttributeModifierData modifier : kept) {
                if (modifier.getOperation() == AttributeOperation.MULTIPLY_TOTAL) {
                    newValue *= (1.0F + modifier.getAmount());
                }
            }

            return withBoundedMovementValues(data, newBase, newValue, kept);
        }
        return data;
    }

    private static AttributeData withBoundedMovementValues(AttributeData data, float base, float value, List<AttributeModifierData> modifiers) {
        final float boundedBase = AttributeInstance.clampValue(base, data.getDefaultMinimum(), data.getDefaultMaximum());
        final float boundedValue = AttributeInstance.clampValue(value, data.getMinimum(), data.getMaximum());

        if ((modifiers == data.getModifiers())
                && (boundedBase == data.getDefaultValue())
                && (boundedValue == data.getValue())) {
            return data;
        }

        return new AttributeData(
                data.getName(),
                data.getMinimum(), data.getMaximum(), boundedValue,
                data.getDefaultMinimum(), data.getDefaultMaximum(), boundedBase,
                modifiers
        );
    }

    public static void applySeatOffset(final BoarPlayer player, final SeatOffsetAck ack) {
        player.seatOffset = ack.seatOffset();
    }

    public static void applyEntityMetadata(final BoarPlayer player, final EntityMetadataAck ack) {
        final EntityCache cache = player.compensatedWorld.getEntity(ack.runtimeEntityId());
        if (cache != null) {
            final var flags = ack.metadata().getFlags();
            final VehicleData vehicle = player.getVehicleData();
            // After a local landing, only an incoming flag word that contains Standing can set it again.
            if (vehicle != null && vehicle.type == VehicleType.HORSE && vehicle.matchesMountedEntity(cache) && flags != null
                    && flags.containsKey(EntityFlag.STANDING)) {
                vehicle.horseStanding = flags.get(EntityFlag.STANDING);
            }
            cache.setMetadata(ack.metadata());
            cache.getHorseGround().controlTransition();
            updateDriver(player, cache);
        }
    }

    public static void applyEntityAttributes(final BoarPlayer player, final EntityAttributesAck ack) {
        final EntityCache cache = player.compensatedWorld.getEntity(ack.entity().getRuntimeId());
        // ack.entity() is never null: ServerDataPackets only builds this ack for a tracked entity. So this also rejects a null cache.
        if (cache != ack.entity()) {
            return;
        }
        cache.setAttributes(ack.attributes());
        for (final AttributeData attribute : ack.attributes()) {
            if (!"minecraft:health".equals(attribute.getName())) {
                continue;
            }
            final VehicleData vehicle = player.getVehicleData();
            if (attribute.getValue() <= 0) {
                authorizeHorseDeath(player, cache, "health");
                authorizeFollowerDeath(player, cache, "health");
                continue;
            }
            if (attribute.getValue() > 0 && vehicle != null && vehicle.isHorseDeathExitMount(player, cache) && vehicle.horseDeathAuthorized) {
                vehicle.horseDeathAuthorized = false;
                vehicle.logHorseDeath(player, "decline reason=revived decided=" + vehicle.horseDeathDecided);
            }
            // Match by actor only, like the authorization we cancel. The saddle state at this ack must not keep an old authorization alive.
            if (attribute.getValue() > 0 && vehicle != null && vehicle.followerDeathAuthorized && cache == vehicle.mountedEntity) {
                vehicle.followerDeathAuthorized = false;
                vehicle.followerDeathDeadline = Long.MIN_VALUE;
                vehicle.followerDeathPosition = null;
                vehicle.followerDeathPositionChanged = false;
                vehicle.invalidateMatchedClaim(player.tick);
                vehicle.logFollowerDeath(player, "decline reason=revived");
            }
        }
    }

    public static void applyGameType(final BoarPlayer player, final GameTypeAck ack) {
        if (ack.worldDefault()) {
            player.actorGameType.worldDefault = ack.gameType();
        } else {
            player.actorGameType.own = ack.gameType();
        }
        player.actorGameType.resolve();
    }

    public static void applyUpdateAbilities(final BoarPlayer player, final UpdateAbilitiesAck ack) {
        // A later layer of a type replaces an earlier one, and the map goes through the types in the order of their numbers on the wire.
        final Map<AbilityLayer.Type, AbilityLayer> layers = new EnumMap<>(AbilityLayer.Type.class);
        for (final AbilityLayer layer : ack.layers()) {
            layers.put(layer.getLayerType(), layer);
        }

        // The client takes each ability from the highest layer that sets it, also when that layer sets it off, and the client's movement keeps the last value of an ability that no layer sets.
        boolean setsFlying = false;
        boolean setsMayFly = false;
        for (final AbilityLayer layer : layers.values()) {
            for (final Ability ability : layer.getAbilitiesSet()) {
                if (layer.getAbilityValues().contains(ability)) {
                    player.abilities.abilities.add(ability);
                } else {
                    player.abilities.abilities.remove(ability);
                }
            }
            setsFlying |= layer.getAbilitiesSet().contains(Ability.FLYING);
            setsMayFly |= layer.getAbilitiesSet().contains(Ability.MAY_FLY);
        }
        // A packet that sets neither FLYING nor MAY_FLY leaves the flight as it is. A FLYING kept from an earlier packet does not make a player who has stopped flying fly again.
        if (setsFlying || setsMayFly) {
            player.abilities.setFlying(setsFlying && player.abilities.abilities.contains(Ability.FLYING) || player.abilities.abilities.contains(Ability.MAY_FLY) && player.abilities.isFlying());
        }
    }

    public static void applyPlayerMetadata(final BoarPlayer player, final PlayerMetadataAck ack) {
        if (Boar.getConfig().debugMode()) {
            player.getMovementTrace().log("metadata apply before: ack=" + System.identityHashCode(ack)
                    + " playerTick=" + player.tick + " sentTick=" + ack.sentTick()
                    + " swimming=" + ack.swimming() + " flags=" + ack.flags()
                    + " current=" + player.actorDataFlag.cloneFlags());
        }
        if (ack.flags() != null) {
            if (ack.flags().contains(EntityFlag.USING_ITEM)) {
                player.getItemInUse().onServerUsingAcked(ack.sentTick());
            }
            player.getItemInUse().onServerFlagsApplied(ack.flags().contains(EntityFlag.USING_ITEM));
            setServerFlags(player, ack.flags(), ack.sentTick());
        }
        if (ack.swimming() != null) {
            player.actorDataFlag.set(EntityFlag.SWIMMING, ack.swimming());
        }
        if (Boar.getConfig().debugMode()) {
            player.getMovementTrace().log("metadata apply after: ack=" + System.identityHashCode(ack) + " playerTick=" + player.tick + " current=" + player.actorDataFlag.cloneFlags());
        }

        if (ack.width() != null || ack.height() != null || ack.scale() != null) {
            float eyeHeight = player.dimensions.eyeHeight();
            if (ack.width() != null) {
                player.synchedWidth = ack.width();
            }
            if (ack.height() != null) {
                player.synchedHeight = ack.height();
                eyeHeight = 1.62F;
                if (Math.abs(ack.height() - 0.2F) <= 1.0E-3) {
                    eyeHeight = 0.2F;
                } else if (Math.abs(ack.height() - 0.6F) <= 1.0E-3) {
                    eyeHeight = 0.4F;
                } else if (Math.abs(ack.height() - 1.5F) <= 1.0E-3) {
                    eyeHeight = 1.27F;
                }
            }
            if (ack.scale() != null) {
                player.synchedScale = ack.scale();
            }
            // The client's box is the synched width and height times SCALE, each side at least 0.005, and it keeps its box for a width of 1e9 or more (UpdateBoundingBox::baseSetSize).
            final float boxWidth = Math.max(player.synchedWidth * player.synchedScale - 1.0E-4F, 0.005F);
            if (boxWidth < 1.0E9F) {
                player.setDimensions(EntityDimensions.fixed(boxWidth, Math.max(player.synchedHeight * player.synchedScale, 0.005F)).withEyeHeight(eyeHeight));
                player.setBoundingBox(player.stateVector.position);
            }
        }

        if (ack.bedPosition() != null) {
            player.bedPosition = ack.bedPosition().equals(Vector3i.ZERO) ? null : ack.bedPosition();
        }

        if (ack.flags() != null && !ack.flags().contains(EntityFlag.SLEEPING)) {
            player.bedPosition = null;
        }
    }

    public static void applyUpdateAttributes(final BoarPlayer player, final UpdateAttributesAck ack) {
        for (final AttributeData data : ack.attributes()) {
            if (data.getName().equals("minecraft:movement")) {
                player.clientNeedsMovementSpeedAttributeUpdate = false;
            }
            if (data.getName().equals("minecraft:player.hunger")) {
                player.hunger = data.getValue();
            }

            final AttributeInstance attribute = player.attributes.attributes.get(data.getName());
            if (attribute == null) {
                continue;
            }

            // MCBE: `BaseAttributeMap::updateAttribute` replaces the modifiers before reconciling the packet's current value and applying its bounds.
            attribute.clearModifiers();
            attribute.setBaseValue(data.getDefaultValue());
            for (AttributeModifierData mod : data.getModifiers()) {
                attribute.addTemporaryModifier(mod);
            }

            attribute.setValue(data.getValue(), data.getMinimum(), data.getMaximum());

            if (Boar.getConfig().debugMode() && data.getName().equals("minecraft:movement")) {
                Boar.debug(player.getSession().name() + ": [speed-debug] tick=" + player.tick + " speed ack applied value=" + data.getValue()
                        + " base=" + data.getDefaultValue() + " boarSpeed=" + player.getSpeed()
                        + " boarSprinting=" + player.actorDataFlag.has(EntityFlag.SPRINTING), Boar.DebugMessage.INFO);
            }
        }
    }

    // Applies the server's actor flags to the player, keeping Boar's swimming state. It also writes the player's sprint and item-use state.
    private static void setServerFlags(final BoarPlayer player, final Set<EntityFlag> flags, final long sentTick) {
        boolean swimming = player.actorDataFlag.has(EntityFlag.SWIMMING);
        boolean sprinting = player.actorDataFlag.has(EntityFlag.SPRINTING);
        boolean wasUsingFlag = player.actorDataFlag.has(EntityFlag.USING_ITEM);

        player.actorDataFlag.restoreFlags(flags);

        // Don't use the server state for swimming since it'll cause desync and we want to handle it on PlayerAuthInput
        player.actorDataFlag.set(EntityFlag.SWIMMING, swimming);

        // The server's sprint wins for this tick, like on the client. Remember if it stopped a sprint the client started itself: the client will turn it back on silently.
        if (sprinting && !player.actorDataFlag.has(EntityFlag.SPRINTING) && player.clientSprintIntent) {
            player.serverClearedSprint = true;
            player.serverClearedSprintTick = player.tick;
            Boar.debug(player.getSession().name() + ": [sprint-debug] tick=" + player.tick + " server metadata stopped the client's sprint, expecting a silent re-sprint", Boar.DebugMessage.INFO);
        } else if (player.actorDataFlag.has(EntityFlag.SPRINTING)) {
            player.serverClearedSprint = false;
        }

        boolean oldUsingItem = player.getItemInUse().getStack() != ItemData.AIR || wasUsingFlag;
        // Metadata sent before the use changed state is older than it, unless the use is one that earlier metadata started.
        if (player.getItemInUse().getStack() != ItemData.AIR && player.lastItemUseStateChangeTick >= sentTick && !player.getItemInUse().appliesToServerStartedUse(sentTick)) {
            player.actorDataFlag.set(EntityFlag.USING_ITEM, wasUsingFlag);
            return;
        }

        // Don't update this directly, if player actually start using item they will let us know next tick. If the player has already start using, then nothing changed.
        if (player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
            if (!oldUsingItem && player.getItemInUse().startFromServer(sentTick)) {
                return;
            }
            player.actorDataFlag.set(EntityFlag.USING_ITEM, oldUsingItem);
            // Metadata sent before Boar stopped the use by the client's rules is the server's own use, which it ends without Boar.
            if (!oldUsingItem && sentTick > player.getItemInUse().getStopTick()) {
                player.getItemInUse().setServerOnlyUse(true);
            }
        } else {
            // If the player send an inventory transaction packet then receive metadata update set using item to false right before next tick, then the
            // START_USING_ITEM should be ignored (bedrock is weird).
            player.getItemInUse().setServerOnlyUse(false);
        }
    }
}

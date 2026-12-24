package ac.boar.protocol;

import ac.boar.anticheat.packets.input.AuthInputPackets;
import ac.boar.anticheat.packets.other.NetworkLatencyPackets;
import ac.boar.anticheat.packets.other.PacketCheckRunner;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.packets.player.PlayerEffectPackets;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.packets.player.PlayerVelocityPackets;
import ac.boar.anticheat.packets.server.ServerChunkPackets;
import ac.boar.anticheat.packets.server.ServerDataPackets;
import ac.boar.anticheat.packets.server.ServerEntityPackets;
import ac.boar.anticheat.packets.server.ServerRewindPackets;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.AddPlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.BlockEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.ChangeDimensionPacket;
import org.cloudburstmc.protocol.bedrock.packet.ChunkRadiusUpdatedPacket;
import org.cloudburstmc.protocol.bedrock.packet.ContainerOpenPacket;
import org.cloudburstmc.protocol.bedrock.packet.CraftingDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.CreativeContentPacket;
import org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryContentPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventorySlotPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackResponsePacket;
import org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.MotionPredictionHintsPacket;
import org.cloudburstmc.protocol.bedrock.packet.MoveEntityAbsolutePacket;
import org.cloudburstmc.protocol.bedrock.packet.MoveEntityDeltaPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovementEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerEnchantOptionsPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerHotbarPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket;
import org.cloudburstmc.protocol.bedrock.packet.RemoveEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.RespawnPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityLinkPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetHealthPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetSpawnPositionPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetDefaultGameTypePacket;
import org.cloudburstmc.protocol.bedrock.packet.SetPlayerGameTypePacket;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.cloudburstmc.protocol.bedrock.packet.SubChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAbilitiesPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockSyncedPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdatePlayerGameTypePacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateSubChunkBlocksPacket;
import org.cloudburstmc.protocol.bedrock.packet.TrimDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateTradePacket;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

// What Boar does with each packet to the client, in order. A packet type with no route gets the packet checks only.
public final class BoarServerRoutes {
    private static final Map<Class<? extends BedrockPacket>, BoarRoute<?>> ROUTES = new IdentityHashMap<>();
    private static final BoarRoute<BedrockPacket> CHECKS_ONLY = new BoarRoute<BedrockPacket>(false).keepsNoState().always("checks", PacketCheckRunner::toClient);

    static {
        final ServerEntityPackets entities = new ServerEntityPackets();
        // The player's own movement and privilege packets pass a step that throws, as the server applied them.
        server(SetEntityMotionPacket.class).modifies().mustPassWhen((player, packet) -> packet.getRuntimeEntityId() == player.runtimeEntityId)
                .always("rewind", ServerRewindPackets::onMotion)
                .always("seat", ServerEntityPackets::onSeatMovement)
                .always("entities", entities::onMotion)
                .always("velocity", PlayerVelocityPackets::onMotion)
                .always("checks", PacketCheckRunner::toClient);
        server(MoveEntityDeltaPacket.class)
                .always("seat", ServerEntityPackets::onSeatMovement)
                .always("entities", entities::onMoveDelta)
                .always("checks", PacketCheckRunner::toClient);
        server(MoveEntityAbsolutePacket.class)
                .always("seat", ServerEntityPackets::onSeatMovement)
                .always("entities", entities::onMoveAbsolute)
                .always("checks", PacketCheckRunner::toClient);
        server(MovePlayerPacket.class).modifies().mustPassWhen((player, packet) -> packet.getRuntimeEntityId() == player.runtimeEntityId)
                .always("rewind", ServerRewindPackets::onMovePlayer)
                .always("seat", ServerEntityPackets::onSeatMovement)
                .always("entities", entities::onMovePlayer)
                .always("checks", PacketCheckRunner::toClient)
                .always("teleport", AuthInputPackets::onMovePlayer);
        server(MobEffectPacket.class).modifies().mustPassWhen((player, packet) -> packet.getRuntimeEntityId() == player.runtimeEntityId)
                .always("rewind", ServerRewindPackets::onMobEffect)
                .always("effects", PlayerEffectPackets::onMobEffect)
                .always("checks", PacketCheckRunner::toClient);
        server(SetEntityDataPacket.class).modifies().mustPassWhen((player, packet) -> packet.getRuntimeEntityId() == player.runtimeEntityId)
                .always("rewind", ServerRewindPackets::onEntityData)
                .always("metadata", ServerDataPackets::onEntityData)
                .always("checks", PacketCheckRunner::toClient);
        server(UpdateAttributesPacket.class).modifies().mustPassWhen((player, packet) -> packet.getRuntimeEntityId() == player.runtimeEntityId)
                .always("rewind", ServerRewindPackets::onAttributes)
                .always("attributes", ServerDataPackets::onAttributes)
                .always("checks", PacketCheckRunner::toClient);
        server(SetHealthPacket.class).mustPassWhen((player, packet) -> true)
                .always("health", ServerDataPackets::onSetHealth)
                .always("checks", PacketCheckRunner::toClient);
        server(MovementEffectPacket.class).modifies().mustPassWhen((player, packet) -> packet.getEntityRuntimeId() == player.runtimeEntityId)
                .always("movement effect", PlayerVelocityPackets::onMovementEffect)
                .always("checks", PacketCheckRunner::toClient);
        server(StartGamePacket.class).modifies().mustPass()
                .always("start game", ServerDataPackets::onStartGame)
                .always("checks", PacketCheckRunner::toClient);
        server(LevelEventPacket.class)
                .always("weather", ServerDataPackets::onLevelEvent)
                .always("checks", PacketCheckRunner::toClient);
        // The spawn views only make Boar more lenient, so dropping the packet for a step that throws would protect nothing.
        server(SetSpawnPositionPacket.class).keepsNoState()
                .always("spawn", ServerDataPackets::onSetSpawnPosition)
                .always("checks", PacketCheckRunner::toClient);
        server(SetPlayerGameTypePacket.class).mustPassWhen((player, packet) -> true)
                .always("game type", ServerDataPackets::onSetGameType)
                .always("checks", PacketCheckRunner::toClient);
        server(SetDefaultGameTypePacket.class).mustPassWhen((player, packet) -> true)
                .always("default game type", ServerDataPackets::onSetDefaultGameType)
                .always("checks", PacketCheckRunner::toClient);
        server(UpdatePlayerGameTypePacket.class).mustPassWhen((player, packet) -> packet.getEntityId() == player.uniqueEntityId)
                .always("game type", ServerDataPackets::onUpdateGameType)
                .always("checks", PacketCheckRunner::toClient);
        server(UpdateAbilitiesPacket.class).mustPassWhen((player, packet) -> packet.getUniqueEntityId() == player.uniqueEntityId)
                .always("abilities", ServerDataPackets::onAbilities)
                .always("checks", PacketCheckRunner::toClient);
        server(ChangeDimensionPacket.class).mustPass()
                .always("checks", PacketCheckRunner::toClient)
                .always("dimension", AuthInputPackets::onChangeDimension);
        server(RespawnPacket.class).mustPass()
                .always("checks", PacketCheckRunner::toClient)
                .always("respawn", AuthInputPackets::onRespawn);
        server(EntityEventPacket.class)
                .always("entities", entities::onEntityEvent)
                .always("checks", PacketCheckRunner::toClient);
        server(RemoveEntityPacket.class)
                .always("entities", entities::onRemove)
                .always("checks", PacketCheckRunner::toClient);
        server(AddEntityPacket.class)
                .always("entities", entities::onAdd)
                .always("checks", PacketCheckRunner::toClient);
        server(AddPlayerPacket.class)
                .always("entities", entities::onAddPlayer)
                .always("checks", PacketCheckRunner::toClient);
        server(MotionPredictionHintsPacket.class)
                .always("entities", entities::onMotionHints)
                .always("checks", PacketCheckRunner::toClient);
        server(PlayerListPacket.class)
                .always("vehicle", VehiclePackets::onPlayerList)
                .always("checks", PacketCheckRunner::toClient);
        server(SetEntityLinkPacket.class).mustPassWhen((player, packet) -> packet.getEntityLink() != null && packet.getEntityLink().getTo() == player.uniqueEntityId)
                .always("vehicle", VehiclePackets::onLink)
                .always("checks", PacketCheckRunner::toClient);
        server(NetworkStackLatencyPacket.class).modifies().mustPass()
                .always("latency", NetworkLatencyPackets::onPing)
                .always("checks", PacketCheckRunner::toClient);
        server(ChunkRadiusUpdatedPacket.class)
                .always("world", ServerChunkPackets::onChunkRadius)
                .always("checks", PacketCheckRunner::toClient);
        server(LevelChunkPacket.class)
                .always("world", ServerChunkPackets::onLevelChunk)
                .always("checks", PacketCheckRunner::toClient);
        server(SubChunkPacket.class)
                .always("world", ServerChunkPackets::onSubChunk)
                .always("checks", PacketCheckRunner::toClient);
        server(UpdateBlockPacket.class)
                .always("world", ServerChunkPackets::onBlockUpdate)
                .always("checks", PacketCheckRunner::toClient);
        // A route is found by the packet's own class, and UpdateBlockSyncedPacket extends UpdateBlockPacket.
        server(UpdateBlockSyncedPacket.class)
                .always("world", ServerChunkPackets::onBlockUpdate)
                .always("checks", PacketCheckRunner::toClient);
        server(UpdateSubChunkBlocksPacket.class)
                .always("world", ServerChunkPackets::onSubChunkBlocks)
                .always("checks", PacketCheckRunner::toClient);
        server(BlockEntityDataPacket.class)
                .always("world", ServerChunkPackets::onBlockEntity)
                .always("checks", PacketCheckRunner::toClient);
        server(CreativeContentPacket.class)
                .always("inventory", PlayerInventoryPackets::onCreativeContent)
                .always("checks", PacketCheckRunner::toClient);
        server(CraftingDataPacket.class)
                .always("inventory", PlayerInventoryPackets::onCraftingData)
                .always("checks", PacketCheckRunner::toClient);
        server(TrimDataPacket.class)
                .always("inventory", PlayerInventoryPackets::onTrimData)
                .always("checks", PacketCheckRunner::toClient);
        server(ContainerOpenPacket.class)
                .always("inventory", PlayerInventoryPackets::onContainerOpen)
                .always("checks", PacketCheckRunner::toClient);
        server(PlayerEnchantOptionsPacket.class)
                .always("inventory", PlayerInventoryPackets::onEnchantOptions)
                .always("checks", PacketCheckRunner::toClient);
        server(UpdateTradePacket.class)
                .always("inventory", PlayerInventoryPackets::onTrade)
                .always("checks", PacketCheckRunner::toClient);
        server(InventorySlotPacket.class)
                .always("inventory", PlayerInventoryPackets::onSlot)
                .always("checks", PacketCheckRunner::toClient);
        server(InventoryContentPacket.class)
                .always("inventory", PlayerInventoryPackets::onContent)
                .always("checks", PacketCheckRunner::toClient);
        server(ItemStackResponsePacket.class)
                .always("inventory", PlayerInventoryPackets::onStackResponse)
                .always("checks", PacketCheckRunner::toClient);
        server(PlayerHotbarPacket.class)
                .always("inventory", PlayerInventoryPackets::onHotbar)
                .always("checks", PacketCheckRunner::toClient);
        server(MobEquipmentPacket.class)
                .always("inventory", PlayerInventoryPackets::onServerMobEquipment)
                .always("checks", PacketCheckRunner::toClient);
    }

    private BoarServerRoutes() {
    }

    private static <P extends BedrockPacket> BoarRoute<P> server(Class<P> type) {
        final BoarRoute<P> route = new BoarRoute<>(false);
        ROUTES.put(type, route);
        return route;
    }

    static Set<Class<? extends BedrockPacket>> types() {
        return Set.copyOf(ROUTES.keySet());
    }

    static BoarRoute<?> get(Class<? extends BedrockPacket> type) {
        final BoarRoute<?> route = ROUTES.get(type);
        return route == null ? CHECKS_ONLY : route;
    }
}

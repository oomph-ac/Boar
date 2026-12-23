package ac.boar.anticheat.packets.server;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.BlockEntityUpdateAck;
import ac.boar.anticheat.ack.types.BlockUpdateAck;
import ac.boar.anticheat.ack.types.ChunkLoadAck;
import ac.boar.anticheat.ack.types.ChunkRestoreAck;
import ac.boar.anticheat.ack.types.ChunkRadiusUpdateAck;
import ac.boar.anticheat.ack.types.RequestedChunkLoadAck;
import ac.boar.anticheat.ack.types.SubChunkLoadAck;
import ac.boar.anticheat.compensated.world.cache.ChunkSectionCache;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.DimensionUtil;
import ac.boar.anticheat.util.geyser.BlockEntityInfo;
import ac.boar.anticheat.util.geyser.BoarChunk;
import ac.boar.anticheat.util.geyser.BoarChunkSection;
import ac.boar.anticheat.util.geyser.ChunkDecoder;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.protocol.BoarPacketContext;
import io.netty.buffer.ByteBuf;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.BlockChangeEntry;
import org.cloudburstmc.protocol.bedrock.data.ServerboundLoadingScreenPacketType;
import org.cloudburstmc.protocol.bedrock.data.SubChunkData;
import org.cloudburstmc.protocol.bedrock.data.SubChunkRequestResult;
import org.cloudburstmc.protocol.bedrock.packet.BlockEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.ChunkRadiusUpdatedPacket;
import org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.ServerboundLoadingScreenPacket;
import org.cloudburstmc.protocol.bedrock.packet.SubChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateSubChunkBlocksPacket;

import java.util.Objects;

public class ServerChunkPackets {
    public static void onChunkRadius(final BoarPlayer player, final BoarPacketContext context, final ChunkRadiusUpdatedPacket packet) {
        player.queueAcknowledgment(new ChunkRadiusUpdateAck(packet.getRadius()));
    }

    public static void onLevelChunk(final BoarPlayer player, final BoarPacketContext context, final LevelChunkPacket packet) {
        // Before any return, as the client loads the column whatever part of it Boar reads.
        player.compensatedWorld.markSent(DimensionUtil.dimensionFromId(packet.getDimension()), packet.getChunkX(), packet.getChunkZ());
        // Servers will have to implement their own custom handlers for chunks if they want to use the sub-chunk cache system.
        if (packet.isCachingEnabled()) {
            return;
        }
        // Sub-chunk request mode is enabled - actual chunk data will arrive in SubChunkPackets.
        if (packet.isRequestSubChunks()) {
            loadRequestedChunk(player, packet);
            return;
        }

        final int subChunksCount = packet.getSubChunksLength();
        if (subChunksCount <= -2 || packet.getDimension() < 0 || packet.getDimension() > 2) {
            // These cases will all be ignored.
            return;
        }

        final int x = packet.getChunkX() << 4, z = packet.getChunkZ() << 4;
        // Avoid spamming latency if possible, unless the player is seriously lagging then this shouldn't false.
        /* if (Math.abs(player.position.x - x) <= 16 || Math.abs(player.position.z - z) <= 16) {
            player.sendLatencyStack();
        } */

        final Dimension dimension = DimensionUtil.dimensionFromId(packet.getDimension());
        final BoarChunkSection[] sections = new BoarChunkSection[dimension.height() >> 4];
        final boolean[] knownSections = new boolean[sections.length];
        final int airId = player.gameContent.blocks().airId();
        final ChunkSectionCache cache = Boar.getInstance().getChunkCache();

        final ByteBuf buf = packet.getData().retainedDuplicate();
        try {
            for (int i = 0; i < subChunksCount; i++) {
                final int start = buf.readerIndex();
                // Measure the byte range of the sub-chunk without a decode. On a cache hit, no
                // decode occurs. On a cache miss, the decoder below reads this slice.
                final int sectionY = ChunkDecoder.skipSubChunk(buf, i, dimension.minY());
                final int end = buf.readerIndex();
                if (sectionY < 0 || sectionY >= sections.length) {
                    continue;
                }
                knownSections[sectionY] = false;
                sections[sectionY] = null;
                final int index = i;
                final ByteBuf slice = buf.slice(start, end - start);
                sections[sectionY] = cache.getOrDecode(slice, airId,
                        () -> ChunkDecoder.readSubChunk(slice, airId, index, dimension.minY()).section());
                knownSections[sectionY] = sections[sectionY] != null;
            }

            // Ignore the rest, I only need the chunk data.
        } catch (Exception e) {
            // Bedrock just ignore and use whatever they were able to read.
            player.fault("chunk decode", "chunk " + packet.getChunkX() + "," + packet.getChunkZ(), e);
        } finally {
            buf.release();
        }

        // Make sure any sections that were missing aren't marked as null as those would be considered
        // "missing" and that primarily is the concern for the sub-chunk system
        for (int i = 0; i < sections.length; i++) {
            if (sections[i] == null) {
                sections[i] = cache.allAirSection(airId);
            }
        }

        final ChunkLoadAck ack = new ChunkLoadAck(packet.getChunkX(), packet.getChunkZ(), dimension, sections, knownSections);
        if (player.pendingDimensionSwitches > 0) {
            player.queueAcknowledgment(ack);
        } else {
            player.undoIfDropped(() -> new ChunkRestoreAck(player.compensatedWorld.saveChunk(packet.getChunkX(), packet.getChunkZ())));
            player.dispatchAcknowledgment(ack);
        }
    }

    public static void onSubChunk(final BoarPlayer player, final BoarPacketContext context, final SubChunkPacket packet) {
        if (packet.isCacheEnabled()) {
            return;
        }

        // TODO: Implement handling custom dimensions
        if (packet.getDimension() < 0 || packet.getDimension() > 2) {
            return;
        }

        final Dimension dimension = DimensionUtil.dimensionFromId(packet.getDimension());
        final Vector3i center = packet.getCenterPosition();
        for (SubChunkData entry : packet.getSubChunks()) {
            final SubChunkRequestResult result = entry.getResult();
            final Vector3i offset = entry.getPosition();
            final int chunkX = center.getX() + offset.getX();
            final int chunkZ = center.getZ() + offset.getZ();
            final int sectionY = (center.getY() + offset.getY()) - (dimension.minY() >> 4);

            if (result != SubChunkRequestResult.SUCCESS && result != SubChunkRequestResult.SUCCESS_ALL_AIR) {
                Boar.chunkDebug(player.getSession().name() + ": received non-successful sub-chunk request result " + result + " for chunk (" + chunkX + " " + chunkZ + ") for sub-chunk " + sectionY, Boar.DebugMessage.WARNING);
                continue;
            }

            final int airId = player.gameContent.blocks().airId();
            BoarChunkSection section = null;
            if (result == SubChunkRequestResult.SUCCESS) {
                if (entry.getData() != null) {
                    final ByteBuf data = entry.getData();
                    section = Boar.getInstance().getChunkCache().getOrDecode(data, airId, () -> {
                        final ByteBuf dup = data.retainedDuplicate();
                        try {
                            return ChunkDecoder.readSubChunk(dup, airId, sectionY, dimension.minY()).section();
                        } catch (Exception ex) {
                            player.fault("sub-chunk decode", "chunk " + chunkX + "," + chunkZ + " section " + sectionY, ex);
                            return null;
                        } finally {
                            dup.release();
                        }
                    });
                } else {
                    Boar.chunkDebug(player.getSession().name() + ": received sub-chunk " + sectionY + " but no data was provided", Boar.DebugMessage.WARNING);
                }
            }

            final boolean known = result == SubChunkRequestResult.SUCCESS_ALL_AIR || section != null;
            // decoding error or server didn't send?? anyway we just set to air here so that it isn't considered to be "missing"
            if (section == null) {
                section = Boar.getInstance().getChunkCache().allAirSection(airId);
            }

            final SubChunkLoadAck ack = new SubChunkLoadAck(chunkX, chunkZ, sectionY, dimension, section, known);
            if (player.pendingDimensionSwitches > 0) {
                player.queueAcknowledgment(ack);
            } else {
                player.undoIfDropped(() -> new ChunkRestoreAck(player.compensatedWorld.saveChunk(chunkX, chunkZ)));
                player.dispatchAcknowledgment(ack);
            }
        }
    }

    public static void onBlockUpdate(final BoarPlayer player, final BoarPacketContext context, final UpdateBlockPacket packet) {
        // Avoid spamming latency if possible, unless the player is seriously lagging then this shouldn't false.
        /* boolean send = player.position.distanceTo(new Vec3(packet.getBlockPosition())) <= 16;
        if (send) {
            player.sendLatencyStack();
        } */

        player.ghostBlocks.onServerUpdateSent(packet.getBlockPosition(), packet.getDataLayer(), packet.getDefinition().getRuntimeId(), context.sender());
        player.queueAcknowledgment(new BlockUpdateAck(packet.getBlockPosition(), packet.getDataLayer(), packet.getDefinition().getRuntimeId()));
    }

    public static void onSubChunkBlocks(final BoarPlayer player, final BoarPacketContext context, final UpdateSubChunkBlocksPacket packet) {
        // TODO: Figure out the difference between standard block entries and extra block entries and re-evaluate if this current handling is correct.
        for (BlockChangeEntry entry : packet.getStandardBlocks()) {
            player.ghostBlocks.onServerUpdateSent(entry.getPosition(), 0, entry.getDefinition().getRuntimeId(), context.sender());
            player.queueAcknowledgment(new BlockUpdateAck(entry.getPosition(), 0, entry.getDefinition().getRuntimeId()));
        }
        for (BlockChangeEntry entry : packet.getExtraBlocks()) {
            player.ghostBlocks.onServerUpdateSent(entry.getPosition(), 1, entry.getDefinition().getRuntimeId(), context.sender());
            player.queueAcknowledgment(new BlockUpdateAck(entry.getPosition(), 1, entry.getDefinition().getRuntimeId()));
        }
    }

    public static void onBlockEntity(final BoarPlayer player, final BoarPacketContext context, final BlockEntityDataPacket packet) {
        player.sendLatencyStack(new BlockEntityUpdateAck(packet.getBlockPosition(), packet.getData()));
    }

    private static void loadRequestedChunk(final BoarPlayer player, final LevelChunkPacket packet) {
        if (packet.getDimension() < 0 || packet.getDimension() > 2) {
            return;
        }

        final Dimension dimension = DimensionUtil.dimensionFromId(packet.getDimension());
        // The client never requests the sections from the limit up. It fills each one with air when the chunk arrives
        // (LevelChunk::setClientNeedsToRequestSubchunks 0x10a09daac), and later block updates land in them block by block,
        // from UpdateBlockPacket and UpdateSubChunkBlocksPacket alike (UpdateSubChunkBlocksPacket handler lambda 0x10311a46c).
        // So they are known air, the same as a sub-chunk the server answered with "all air".
        final int firstAirSection = packet.getSubChunkLimit() < 0 ? dimension.height() >> 4 : packet.getSubChunkLimit();
        final BoarChunkSection air = Boar.getInstance().getChunkCache().allAirSection(player.gameContent.blocks().airId());
        final RequestedChunkLoadAck ack = new RequestedChunkLoadAck(packet.getChunkX(), packet.getChunkZ(), dimension, firstAirSection, air);
        if (player.pendingDimensionSwitches > 0) {
            player.queueAcknowledgment(ack);
        } else {
            player.undoIfDropped(() -> new ChunkRestoreAck(player.compensatedWorld.saveChunk(packet.getChunkX(), packet.getChunkZ())));
            player.dispatchAcknowledgment(ack);
        }
    }

    public static void onLoadingScreen(final BoarPlayer player, final BoarPacketContext context, final ServerboundLoadingScreenPacket packet) {
        if (packet.getType() == ServerboundLoadingScreenPacketType.END_LOADING_SCREEN) {
            if (Objects.equals(player.currentLoadingScreen, packet.getLoadingScreenId()) && player.inLoadingScreen) {
                player.currentLoadingScreen = null;
                player.inLoadingScreen = false;
                player.sinceLoadingScreen = 0;
            }
        }
    }

    public static void applyChunkRadiusUpdate(final BoarPlayer player, final ChunkRadiusUpdateAck ack) {
        player.compensatedWorld.setViewDistance(ack.radius());
    }

    public static void applyChunkLoad(final BoarPlayer player, final ChunkLoadAck ack) {
        if (ack.dimension() != player.compensatedWorld.getDimension()) {
            return;
        }
        player.compensatedWorld.put(ack.chunkX(), ack.chunkZ(), ack.sections(), ack.knownSections());
    }

    public static void applyRequestedChunkLoad(final BoarPlayer player, final RequestedChunkLoadAck ack) {
        if (ack.dimension() != player.compensatedWorld.getDimension()) {
            return;
        }
        player.compensatedWorld.putRequested(ack.chunkX(), ack.chunkZ(), ack.firstAirSection(), ack.air());
    }

    public static void applySubChunkLoad(final BoarPlayer player, final SubChunkLoadAck ack) {
        if (ack.dimension() != player.compensatedWorld.getDimension()) {
            return;
        }
        player.compensatedWorld.updateSection(ack.chunkX(), ack.chunkZ(), ack.sectionY(), ack.section(), ack.known());
    }

    public static void applyBlockUpdate(final BoarPlayer player, final BlockUpdateAck ack) {
        final Vector3i pos = ack.position();
        if (Boar.getConfig().debugMode() && player.mover().position().distanceTo(new Vec3(pos.getX() + 0.5F, pos.getY() + 0.5F, pos.getZ() + 0.5F)) <= 4.0F) {
            final int oldId = player.compensatedWorld.getRawBlockAt(pos.getX(), pos.getY(), pos.getZ(), ack.layer());
            Boar.debug(player.getSession().name() + ": [placement-debug] tick=" + player.tick + " server block update pos=" + pos
                    + " layer=" + ack.layer() + " runtimeId " + oldId + " -> " + ack.runtimeId()
                    + " wasOurPlacement=" + player.ghostBlocks.isUnansweredPlacement(pos), Boar.DebugMessage.INFO);
        }

        player.ghostBlocks.onServerUpdateReceived(ack.position(), ack.layer(), ack.runtimeId());
        player.compensatedWorld.updateBlock(ack.position(), ack.layer(), ack.runtimeId());
    }

    public static void applyBlockEntityUpdate(final BoarPlayer player, final BlockEntityUpdateAck ack) {
        final BoarChunk chunk = player.compensatedWorld.getChunk(ack.position().getX() >> 4, ack.position().getZ() >> 4);
        if (chunk == null) {
            return;
        }
        final Vector3i pos = ack.position();
        chunk.blockEntities().removeIf(b -> b.x() == pos.getX() && b.y() == pos.getY() && b.z() == pos.getZ());
        chunk.blockEntities().add(new BlockEntityInfo(pos.getX(), pos.getY(), pos.getZ(), ack.data()));
    }
}

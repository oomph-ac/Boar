package ac.boar.anticheat.validator.place;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Direction;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

// Boar's own rules for ghost blocks, the blocks the client shows that the server never placed. No client system matches them. GhostBlocks decides whether a block click
// goes to the server and owns the resync of blocks to the client. For that it tracks the player's block placements against the block updates the server sends:
// 1. Blocks the client placed that the server has not answered yet, so block resyncs don't overwrite them.
// 2. Server block updates the client has not received yet, so block resyncs don't overwrite them.
// 3. Which placement each placement was clicked against, to limit how far players can build on blocks the server refused.
public final class GhostBlocks {

    private static final int PLACEMENT_LIFETIME = 200; // How long any client block placement is tracked for
    private static final int MAX_CHAIN_WALK = 100; // Max cap on ghost-block chains to prevent abuse

    private final BoarPlayer player;

    private final Map<Vector3i, Integer> unansweredPlacements = new HashMap<>();
    private final Map<Vector3i, Integer> pendingServerUpdates = new HashMap<>();
    // The columns with a chunk packet that the client has not answered
    private final Map<Long, PendingChunk> pendingChunks = new HashMap<>();
    // Breaks the server has not answered, and breaks it refused whose block the client has not got back yet
    private final Map<Vector3i, PendingBreak> pendingBreaks = new HashMap<>();

    private final Map<Vector3i, ChainedPlacement> clientPlacedBlocks = new HashMap<>();

    private long lastFailureDebugTick = Long.MIN_VALUE;
    private Vector3i lastFailureDebugPos;

    public GhostBlocks(final BoarPlayer player) {
        this.player = player;
    }

    // Whether Boar keeps this block click from the server.
    public boolean dropsClick(final BlockPlace.Result result, final InventoryTransactionPacket packet) {
        final Vector3i position = result.clicked();
        if (result.outcome() == BlockPlace.Outcome.PREDICTED_FAILURE) {
            // Prevent mega block desync. Boar's own held item decides, as the block definition in the click is the client's word and the server places the block anyway.
            final ItemData held = player.compensatedInventory.inventoryContainer.getHeldItemData();
            final boolean holdsBlock = UnknownItem.is(held) || !ItemTransactionValidator.isEmpty(held) && player.gameContent.items().stack(held).item().isBlock();
            if (this.lastFailureDebugTick != player.tick || !position.equals(this.lastFailureDebugPos)) {
                this.lastFailureDebugTick = player.tick;
                this.lastFailureDebugPos = position;
                placementDebug("skipped clicked=" + position + " face=" + packet.getBlockFace() + " reason=client predicted failure dropped=" + holdsBlock);
            }
            return holdsBlock;
        }

        final Vector3i newBlockPos = result.neighbor();
        if (result.clickedBlock().isAir() && !this.isUnansweredPlacement(position)) {
            // The player can "click" against AIR during SIMULATION_TICK placements, as MCBE's block chaining does not care if the block is air or not.
            this.restoreCorrectBlock(newBlockPos, position);

            // At high ping the server can briefly turn a block the client stands on back into air (optimistic block updates for surrounding blocks)
            // Just keep the click from reaching the server for now
            placementDebug("denied clicked=" + position + " face=" + result.face() + " reason=clicked block is air, resynced");
            if (Boar.getInstance().getPlatform().developerDebug()) {
                sendPopup("§cPLACE_AIR (" + position.getX() + ", " + position.getY() + ", " + position.getZ() + ")");
            }
            return true;
        }

        if (this.exceedsGhostBlockChain(position)) {
            this.restoreCorrectBlock(newBlockPos, position);
            placementDebug("denied clicked=" + position + " face=" + result.face() + " reason=clicked block is a refused ghost block");
            if (Boar.getInstance().getPlatform().developerDebug()) {
                sendPopup("§cGHOST_BLOCK (" + position.getX() + ", " + position.getY() + ", " + position.getZ() + ")");
            }
            return true;
        }
        return false;
    }

    public void restoreCorrectBlock(final Vector3i... positions) {
        if (player.disableMitigations()) {
            return;
        }

        for (final Vector3i position : positions) {
            this.syncBlock(position);
        }
        // The client may have taken a block from the item in its hand for a placement that Boar refuses.
        player.getInventoryAccessor().updateSlot(player.compensatedInventory.heldItemSlot);
    }

    public void syncBlock(final Vector3i position) {
        // Skip the block resync if:
        // - a server update for this spot is still on its way to the client
        // - the client just placed a block here and the server hasn't answered yet
        // Sending ours could overwrite either with an older state (e.g. air under a bridging player)
        if (this.hasPendingServerUpdate(position) || this.isUnansweredPlacement(position)) {
            return;
        }
        final PendingChunk chunk = this.pendingChunks.get(MathUtil.chunkPositionToLong(position.getX() >> 4, position.getZ() >> 4));
        if (chunk != null) {
            // Boar still has the old blocks here, which would overwrite those of the chunk.
            chunk.resync.add(key(position));
            return;
        }
        // Boar would send air for a section it has not got yet, and the section brings its blocks.
        if (player.compensatedWorld.isAwaitedAt(position)) {
            return;
        }
        for (int layer = 0; layer <= 1; layer++) {
            UpdateBlockPacket packet = new UpdateBlockPacket();
            packet.setDataLayer(layer);
            packet.setBlockPosition(position);
            // The runtime ID and not Boar's block state, since Boar does not know every block a server can send.
            final int runtimeId = player.compensatedWorld.getRawBlockAt(position.getX(), position.getY(), position.getZ(), layer);
            packet.setDefinition(() -> runtimeId);
            packet.getFlags().addAll(UpdateBlockPacket.FLAG_ALL_PRIORITY);
            player.getConnection().sendPacket(packet);
        }
    }

    public void onClientPlace(Vector3i placedPosition, Vector3i clickedPosition, Direction face, int prePlaceRuntimeId, int placedRuntimeId) {
        // The client put back the block it broke here, so it shows no gap whatever the server answers to that break.
        this.pendingBreaks.computeIfPresent(key(placedPosition), (pos, pending) -> pending.preBreakRuntimeId == placedRuntimeId ? null : pending);
        this.unansweredPlacements.put(key(placedPosition), PLACEMENT_LIFETIME);
        if (Boar.getConfig().maxGhostBlockChain() < 0) {
            return;
        }

        final Vector3i placedKey = key(placedPosition);
        final ChainedPlacement old = this.clientPlacedBlocks.get(placedKey);
        // Keep a placement the server refused or has not sent an answer for yet, so placing on the same spot again can't cut the chain built on it.
        if (old != null && !(old.confirmed && old.allowed)) {
            if (old.confirmed) {
                old.placedAgain = true;
            } else {
                old.latestPrePlaceRuntimeId = prePlaceRuntimeId;
            }
            return;
        }
        if (old != null) {
            this.clientPlacedBlocks.remove(placedKey);
            old.unlink();
        }

        // A block that replaced the clicked block (tall grass, merging into the clicked slab...) is not next to it, so it starts its own chain.
        final boolean nextToClicked = placedKey.equals(key(clickedPosition).add(face.getUnitVector()));
        final ChainedPlacement parent = nextToClicked ? this.clientPlacedBlocks.get(key(clickedPosition)) : null;
        this.clientPlacedBlocks.put(placedKey, new ChainedPlacement(prePlaceRuntimeId, face, parent));
    }

    public void onClientBreak(final Vector3i position, final int preBreakRuntimeId) {
        this.pendingBreaks.put(key(position), new PendingBreak(preBreakRuntimeId));
    }

    // Whether the client shows as many gaps of refused breaks as the ghost block chain limit. Only refused breaks count: a server need not answer a break it allows.
    public boolean exceedsRefusedBreaks() {
        final int maxChain = Boar.getConfig().maxGhostBlockChain();
        return maxChain >= 0 && this.pendingBreaks.values().stream().filter(pending -> pending.refused).count() >= Math.max(1, maxChain);
    }

    // The server refused a placement when it sends back the block that was there before it, or, for a spot placed on twice before any answer, the block before the second placement.
    public void onServerUpdateSent(Vector3i position, int layer, int runtimeId, BoarPacketContext.Sender sender) {
        final Vector3i key = key(position);
        this.pendingServerUpdates.merge(key, 1, Integer::sum);
        // Boar's own block resync is not the server's answer to a break or placement.
        if (sender == BoarPacketContext.Sender.BOAR) {
            return;
        }
        if (layer == 0) {
            // The server refused a break when it sends back the block that was there before it.
            this.pendingBreaks.computeIfPresent(key, (pos, pending) -> pending.preBreakRuntimeId == runtimeId ? pending.refuse() : null);
        }
        if (layer != 0 || Boar.getConfig().maxGhostBlockChain() < 0) {
            return;
        }

        final ChainedPlacement placement = this.clientPlacedBlocks.get(key);
        if (placement != null) {
            placement.setAllowed(runtimeId != placement.prePlaceRuntimeId && runtimeId != placement.latestPrePlaceRuntimeId);
        }
    }

    // True when this block is a ghost block the server refused, and placing against it would make its chain longer than the config allows.
    public boolean exceedsGhostBlockChain(Vector3i position) {
        final int maxChain = Boar.getConfig().maxGhostBlockChain();
        return maxChain >= 0 && this.ghostBlockChainSize(position) >= Math.max(1, maxChain);
    }

    // How many refused placements the chain at this position holds: the one here and the ones under it, up to the first one the server allowed.
    public int ghostBlockChainSize(Vector3i position) {
        int size = 0;
        for (ChainedPlacement node = this.clientPlacedBlocks.get(key(position)); node != null && !node.allowed && size < MAX_CHAIN_WALK; node = node.parent()) {
            size++;
        }
        return size;
    }

    public boolean isUnansweredPlacement(Vector3i position) {
        return this.unansweredPlacements.containsKey(key(position));
    }

    public void onServerUpdateReceived(Vector3i position, int layer, int runtimeId) {
        final Vector3i key = key(position);
        this.pendingServerUpdates.computeIfPresent(key, (pos, count) -> count > 1 ? count - 1 : null);
        if (layer == 0) {
            this.unansweredPlacements.remove(key);
            // Boar's own resync from before the refusal brings back air, which leaves the gap open.
            this.pendingBreaks.computeIfPresent(key, (pos, pending) -> pending.refused && pending.preBreakRuntimeId == runtimeId ? null : pending);
        }
    }

    // For a server update in a packet Boar dropped, which never reaches the client.
    public void onServerUpdateDropped(Vector3i position) {
        this.pendingServerUpdates.computeIfPresent(key(position), (pos, count) -> count > 1 ? count - 1 : null);
    }

    public void onChunkSent(final int chunkX, final int chunkZ) {
        this.pendingChunks.computeIfAbsent(MathUtil.chunkPositionToLong(chunkX, chunkZ), ignored -> new PendingChunk()).packets++;
    }

    // For a chunk packet the client has, or one that Boar dropped.
    public void onChunkAnswered(final int chunkX, final int chunkZ) {
        final long column = MathUtil.chunkPositionToLong(chunkX, chunkZ);
        final PendingChunk chunk = this.pendingChunks.get(column);
        if (chunk != null && --chunk.packets == 0) {
            this.pendingChunks.remove(column);
            chunk.resync.forEach(this::syncBlock);
        }
    }

    public boolean awaitsChunk(final int chunkX, final int chunkZ) {
        return this.pendingChunks.containsKey(MathUtil.chunkPositionToLong(chunkX, chunkZ));
    }

    public boolean hasPendingServerUpdate(Vector3i position) {
        return this.pendingServerUpdates.containsKey(key(position));
    }

    public void tick() {
        this.unansweredPlacements.replaceAll((pos, ticks) -> ticks - 1);
        this.unansweredPlacements.values().removeIf(ticks -> ticks <= 0);
        this.pendingBreaks.values().removeIf(pending -> --pending.remainingTicks <= 0);

        this.clientPlacedBlocks.values().removeIf(placement -> {
            if (--placement.remainingTicks > 0) {
                return false;
            }
            placement.unlink();
            return true;
        });
    }

    // Server packets can give us their own Vector3i class, which doesn't match ours as a map key.
    // Copy every position into the same class so lookups always work.
    private static Vector3i key(Vector3i position) {
        return Vector3i.from(position.getX(), position.getY(), position.getZ());
    }

    public void clearPlacements() {
        this.unansweredPlacements.clear();
        this.pendingBreaks.clear();
        this.clientPlacedBlocks.clear();
    }

    private void placementDebug(final String message) {
        Boar.debug(player.getSession().name() + ": [placement-debug] tick=" + player.tick + " " + message, Boar.DebugMessage.INFO);
    }

    private void sendPopup(final String message) {
        final TextPacket packet = new TextPacket();
        packet.setType(TextPacket.Type.POPUP);
        packet.setSourceName("");
        packet.setMessage(message);
        packet.setXuid("");
        player.getConnection().sendPacket(packet);
    }

    private static final class PendingChunk {
        private int packets;
        // The blocks that Boar sends the client again after its answer
        private final Set<Vector3i> resync = new LinkedHashSet<>();
    }

    private static final class PendingBreak {
        private final int preBreakRuntimeId;
        private boolean refused;
        private int remainingTicks = PLACEMENT_LIFETIME;

        private PendingBreak(final int preBreakRuntimeId) {
            this.preBreakRuntimeId = preBreakRuntimeId;
        }

        private PendingBreak refuse() {
            this.refused = true;
            return this;
        }
    }

    // A client placement, linked to the placement it was clicked against (its parent) and to the placements clicked against it.
    private static final class ChainedPlacement {
        private final int prePlaceRuntimeId;
        private int latestPrePlaceRuntimeId;
        private final Map<Direction, ChainedPlacement> connections = new EnumMap<>(Direction.class);
        @Nullable private Direction parentFace;
        private boolean allowed = true;
        private boolean confirmed;
        private boolean placedAgain;
        private int remainingTicks = PLACEMENT_LIFETIME;

        private ChainedPlacement(int prePlaceRuntimeId, Direction face, @Nullable ChainedPlacement parent) {
            this.prePlaceRuntimeId = prePlaceRuntimeId;
            this.latestPrePlaceRuntimeId = prePlaceRuntimeId;
            if (parent != null) {
                this.parentFace = face.getOpposite();
                this.connections.put(this.parentFace, parent);
                parent.connections.put(face, this);
            }
        }

        @Nullable
        private ChainedPlacement parent() {
            return this.parentFace == null ? null : this.connections.get(this.parentFace);
        }

        // A server answer for one placement also counts for every placement built on it.
        private void setAllowed(boolean allowed) {
            // A server can send several updates for one spot. Once a placement is confirmed as allowed, a later update doesn't undo it.
            if (this.confirmed && this.allowed) {
                return;
            }
            // A yes for a block placed again on a refused spot is for that block only. The blocks built on the refused one stay refused.
            if (this.placedAgain && allowed) {
                this.allowed = true;
                return;
            }

            this.markChain(allowed, 0);
        }

        private void markChain(boolean allowed, int depth) {
            if ((this.confirmed && this.allowed) || depth >= MAX_CHAIN_WALK) {
                return;
            }

            this.allowed = allowed;
            this.confirmed = true;
            this.connections.forEach((direction, child) -> {
                if (direction != this.parentFace) {
                    child.markChain(allowed, depth + 1);
                }
            });
        }

        private void unlink() {
            this.connections.forEach((direction, other) -> {
                final Direction back = direction.getOpposite();
                other.connections.remove(back);
                if (other.parentFace == back) {
                    other.parentFace = null;
                }
            });
            this.connections.clear();
        }
    }
}

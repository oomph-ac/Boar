package ac.boar.anticheat.player;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.BoarAcknowledgmentTransport;
import ac.boar.anticheat.content.GameContent;
import ac.boar.anticheat.data.vanilla.AttributeInstance;
import ac.boar.anticheat.player.accessor.EntityAccessor;
import ac.boar.anticheat.player.accessor.InventoryAccessor;
import ac.boar.anticheat.player.accessor.WorldAccessor;
import ac.boar.anticheat.player.data.BlockMappingInfo;
import ac.boar.api.anticheat.model.NetworkSession;
import ac.boar.mappings.entity.Entity;
import ac.boar.protocol.BoarBatchAcknowledger;
import ac.boar.protocol.BoarConnection;
import ac.boar.protocol.BoarHandlerAdaptor;
import ac.boar.protocol.CloudburstConnection;
import io.netty.channel.Channel;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public abstract class BoarPlayerManager<T> extends ConcurrentHashMap<T, BoarPlayer> {

    public BoarPlayer add(T session) {
        NetworkSession networkSession = this.createNetworkSession(session);
        BoarConnection connection = this.getConnection(session);

        BoarPlayer player = new BoarPlayer(
                networkSession,
                connection,
                this.getPlayerEntity(session),
                this.getGameContent(session),
                this.createWorldAccessor(session),
                this.createEntityAccessor(session),
                this.createInventoryAccessor(session),
                this.createDefaultAttributes(),
                this.shouldDisableMitigations(session)
        );

        player.setAckTransport(this.createAckTransport(player));

        this.installHandlers(player, connection.getChannel());

        player.future = connection.getChannel().eventLoop().scheduleAtFixedRate(() -> tick(player), 50, 50, TimeUnit.MILLISECONDS);
        this.put(session, player);
        return player;
    }

    @Override
    public BoarPlayer remove(Object session) {
        BoarPlayer player = super.remove(session);
        if (player != null) {
            player.future.cancel(false);
        }
        return player;
    }

    private static void tick(BoarPlayer player) {
        try {
            player.serverTick();
        } catch (Throwable e) {
            // A task that throws would never run again.
            player.fault("tick", e);
        }
    }

    /**
     * Installs the handlers that feed packets into Boar: the packet capture and the batch-end acknowledgment injector, just after the {@link BedrockPacketCodec}. The default needs the player's connection to be a {@link CloudburstConnection}.
     *
     * <p>A platform that already exposes its own packet-event stream can override this to bridge that stream into {@link ac.boar.protocol.BoarPipeline} instead, so it doesn't run a second netty codec on the same channel. It has to run the pipeline on the channel's event loop, where Boar's other work for the player runs.
     */
    protected void installHandlers(BoarPlayer player, Channel channel) {
        BoarHandlerAdaptor handlerAdaptor = new BoarHandlerAdaptor(player, (BedrockPacketCodec) channel.pipeline().get(BedrockPacketCodec.NAME), (CloudburstConnection) player.getConnection());
        channel.pipeline().addAfter(BedrockPacketCodec.NAME, BoarHandlerAdaptor.NAME, handlerAdaptor);
        player.setPacketInjector(handlerAdaptor);
        // Sits between BedrockPacketCodec and BoarHandlerAdaptor in pipeline order — outbound
        // traversal hits us after BoarHandlerAdaptor, so flush() can inject an NSL into the same
        // batch as whatever else is being flushed.
        channel.pipeline().addAfter(BedrockPacketCodec.NAME, BoarBatchAcknowledger.NAME, new BoarBatchAcknowledger(player));
    }

    /**
     * Whether the player being added starts with mitigations off. The default is the {@code disable-mitigations} config value.
     */
    protected boolean shouldDisableMitigations(T session) {
        return Boar.getConfig().disableMitigations();
    }

    protected abstract NetworkSession createNetworkSession(T session);

    protected abstract BoarConnection getConnection(T session);

    protected abstract Entity getPlayerEntity(T session);

    // The content of the session's game. A platform with no ContentProvider gives only the block mapping, through getMappingInfo.
    protected GameContent getGameContent(T session) {
        return new GameContent(this.getMappingInfo(session));
    }

    protected BlockMappingInfo getMappingInfo(T session) {
        throw new UnsupportedOperationException(this.getClass().getName() + " overrides neither getGameContent nor getMappingInfo");
    }

    // The default is for a platform whose item frames are blocks to Boar, as they are to the client.
    protected WorldAccessor createWorldAccessor(T session) {
        return position -> false;
    }

    protected abstract EntityAccessor createEntityAccessor(T session);

    protected abstract InventoryAccessor createInventoryAccessor(T session);

    protected abstract Map<String, AttributeInstance> createDefaultAttributes();

    protected abstract BoarAcknowledgmentTransport createAckTransport(BoarPlayer player);
}

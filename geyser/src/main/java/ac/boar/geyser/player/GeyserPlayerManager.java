package ac.boar.geyser.player;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.BatchAcknowledgmentTransport;
import ac.boar.anticheat.ack.BoarAcknowledgmentTransport;
import ac.boar.anticheat.data.vanilla.AttributeInstance;
import ac.boar.anticheat.fault.Fault;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.accessor.InventoryAccessor;
import ac.boar.api.anticheat.model.NetworkSession;
import ac.boar.protocol.BoarConnection;
import ac.boar.protocol.CloudburstConnection;
import ac.boar.geyser.anticheat.player.accessor.GeyserInventoryAccessor;
import ac.boar.geyser.model.GeyserNetworkSession;
import ac.oomph.boarium.boar.BedrockContentProvider;
import ac.oomph.boarium.boar.BedrockPlayerManager;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.geysermc.geyser.entity.attribute.GeyserAttributeType;
import org.geysermc.geyser.session.GeyserSession;

import java.util.HashMap;
import java.util.Map;

public class GeyserPlayerManager extends BedrockPlayerManager<GeyserSession> {
    private static final String START_GAME_HANDLER = "boar-start-game";

    // Adds the session's player once Geyser sends its StartGame, which is before or after the player is signed in to the Java server, by the auth type.
    public void addAtStartGame(final GeyserSession session) {
        this.getConnection(session).getChannel().pipeline().addAfter(BedrockPacketCodec.NAME, START_GAME_HANDLER, new ChannelOutboundHandlerAdapter() {
            @Override
            public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                final StartGamePacket startGame = msg instanceof BedrockPacketWrapper wrapper && wrapper.getPacket() instanceof StartGamePacket packet ? packet : null;
                if (startGame != null) {
                    GeyserPlayerManager.this.addPlayer(session, startGame);
                }
                // The handlers of the new player are between this one and the codec, so Boar sees the StartGame too.
                ctx.write(msg, promise);
                if (startGame != null) {
                    ctx.pipeline().remove(this);
                }
            }
        });
    }

    // On the connection's thread, so that a StartGame that is still on its way out does not add a player who has left.
    public void leave(final GeyserSession session) {
        final Channel channel = this.getConnection(session).getChannel();
        channel.eventLoop().execute(() -> {
            if (channel.pipeline().get(START_GAME_HANDLER) != null) {
                channel.pipeline().remove(START_GAME_HANDLER);
            }
            this.remove(session);
        });
    }

    private void addPlayer(final GeyserSession session, final StartGamePacket startGame) {
        try {
            this.add(session, session.bedrockUsername(), new BedrockContentProvider.GameStart(session.protocolVersion(), startGame, session.getItemMappings()));
        } catch (Throwable e) {
            final BoarPlayer added = this.get(session);
            Boar.getInstance().getFaultRegistry().dispatch(Fault.of(added, "player add", added == null ? "player " + session.bedrockUsername() : null, e));
        }
    }

    // Null when Boar has no such player.
    public BoarPlayer byBedrockName(final String name) {
        for (final Map.Entry<GeyserSession, BoarPlayer> entry : this.entrySet()) {
            if (entry.getKey().bedrockUsername().equals(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    @Override
    protected NetworkSession createNetworkSession(GeyserSession session) {
        return new GeyserNetworkSession(session);
    }

    @Override
    protected BoarConnection getConnection(GeyserSession session) {
        return new CloudburstConnection(session.getUpstream().getSession());
    }

    @Override
    protected InventoryAccessor createInventoryAccessor(GeyserSession session) {
        return new GeyserInventoryAccessor(session);
    }

    @Override
    protected Map<String, AttributeInstance> createDefaultAttributes() {
        Map<String, AttributeInstance> attributes = new HashMap<>();
        for (GeyserAttributeType type : GeyserAttributeType.values()) {
            final String identifier = type.getBedrockIdentifier();
            if (identifier == null || attributes.containsKey(type.getBedrockIdentifier())) {
                continue;
            }

            attributes.put(identifier, new AttributeInstance(type.getDefaultValue()));
        }

        return attributes;
    }

    @Override
    protected BoarAcknowledgmentTransport createAckTransport(BoarPlayer player) {
        return new BatchAcknowledgmentTransport(player);
    }
}

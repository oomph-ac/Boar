package ac.boar.protocol;

import ac.boar.anticheat.fault.Fault;
import ac.boar.anticheat.player.BoarPlayer;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToMessageCodec;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.util.List;

@RequiredArgsConstructor
public class BoarHandlerAdaptor extends MessageToMessageCodec<BedrockPacketWrapper, BedrockPacketWrapper> implements PacketInjector {
    private final BoarPlayer player;
    private final BedrockPacketCodec codec;
    private final CloudburstConnection connection;

    public static final String NAME = "boar-packet-handler";

    private ChannelHandlerContext ctx;

    @Override
    public void handlerAdded(ChannelHandlerContext ctx) {
        this.ctx = ctx;
    }

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) {
        this.ctx = null;
    }

    /**
     * Push a synthetic Bedrock packet downstream as if the client had just sent it.
     *
     * The packet is fired from this handler's context, so it skips {@link BoarPipeline}
     * on its way to the next handler. Callers that buffer a packet for replay must
     * retain any reference-counted payload before caching — the wrapper built here releases
     * the packet when its own refcount drops to zero.
     */
    @Override
    public void injectClientPacket(BedrockPacket packet) {
        final ChannelHandlerContext ctx = this.ctx;
        if (ctx == null || player.isClosed()) {
            return;
        }

        Runnable task = () -> {
            if (player.isClosed()) {
                return;
            }
            BedrockPacketWrapper wrapper = BedrockPacketWrapper.create(
                    this.codec.getPacketId(packet), 0, 0, packet, null);
            ctx.fireChannelRead(wrapper);
        };

        if (ctx.executor().inEventLoop()) {
            task.run();
        } else {
            ctx.executor().execute(task);
        }
    }

    @Override
    protected void encode(ChannelHandlerContext ctx, BedrockPacketWrapper msg, List<Object> out) {
        final BoarPacketContext.Sender sender = this.connection.takeMark(msg.getPacket()) ? BoarPacketContext.Sender.BOAR : BoarPacketContext.Sender.SERVER;
        if (player.isClosed()) {
            return;
        }

        final BoarPacketContext context = new BoarPacketContext(this.player, msg.getPacket(), sender);
        try {
            BoarPipeline.fromServer(context);
        } catch (Exception e) {
            this.player.fault("pipeline on " + context.packet().getClass().getSimpleName() + " to the client", null, e, Fault.Action.NONE, true);
        }

        if (context.cancelled()) {
            return;
        }

        msg.setPacketBuffer(null);

        ByteBuf buf = ctx.alloc().buffer(128);
        try {
            BedrockPacket packet = context.packet();
            msg.setPacketId(this.codec.getPacketId(packet));
            this.codec.encodeHeader(buf, msg);
            this.codec.getCodec().tryEncode(this.codec.getHelper(), buf, packet);

            msg.setPacketBuffer(buf.retain());
            out.add(msg.retain());
        } catch (Exception e) {
            // The packet is dropped when encoding fails.
            this.player.fault("encode of " + context.packet().getClass().getSimpleName() + " to the client", null, e, Fault.Action.STATE_LOST, true);
        } finally {
            buf.release();
        }

        context.postTasks().forEach(Runnable::run);
    }

    @Override
    protected void decode(ChannelHandlerContext ctx, BedrockPacketWrapper msg, List<Object> out) {
        if (player.isClosed()) {
            return;
        }

        final BoarPacketContext context = new BoarPacketContext(this.player, msg.getPacket(), BoarPacketContext.Sender.CLIENT);
        try {
            BoarPipeline.fromClient(context);
        } catch (Exception e) {
            this.player.fault("pipeline on " + context.packet().getClass().getSimpleName() + " from the client", e);
        }

        if (context.cancelled()) {
            return;
        }

        msg.setPacket(context.packet());
        out.add(msg.retain());

        context.postTasks().forEach(Runnable::run);
    }
}

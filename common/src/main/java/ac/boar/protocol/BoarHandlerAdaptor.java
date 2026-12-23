package ac.boar.protocol;

import ac.boar.anticheat.fault.Fault;
import ac.boar.anticheat.player.BoarPlayer;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.DisconnectPacket;

@RequiredArgsConstructor
public class BoarHandlerAdaptor extends ChannelDuplexHandler implements PacketInjector {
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

    // Not a netty codec, which takes a dropped packet for an error of the encoder and fails its write.
    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
        if (!(msg instanceof BedrockPacketWrapper wrapper)) {
            ctx.write(msg, promise);
            return;
        }
        boolean passes = false;
        try {
            passes = this.passToClient(ctx, wrapper);
        } finally {
            if (!passes) {
                wrapper.release();
            }
        }
        if (passes) {
            ctx.write(wrapper, promise);
        } else {
            promise.trySuccess();
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (!(msg instanceof BedrockPacketWrapper wrapper)) {
            ctx.fireChannelRead(msg);
            return;
        }
        boolean passes = false;
        try {
            passes = this.passToServer(wrapper);
        } finally {
            if (!passes) {
                wrapper.release();
            }
        }
        if (passes) {
            ctx.fireChannelRead(wrapper);
        }
    }

    // Shows Boar a packet to the client and encodes it. False when the packet is dropped.
    private boolean passToClient(ChannelHandlerContext ctx, BedrockPacketWrapper msg) {
        final BoarPacketContext.Sender sender = this.connection.takeMark(msg.getPacket()) ? BoarPacketContext.Sender.BOAR : BoarPacketContext.Sender.SERVER;
        // Geyser closes the session right after it sends the kick, which still has to reach the client.
        if (player.isClosed() && !(msg.getPacket() instanceof DisconnectPacket)) {
            return false;
        }

        final BoarPacketContext context = new BoarPacketContext(this.player, msg.getPacket(), sender);
        try {
            BoarPipeline.fromServer(context);
        } catch (Exception e) {
            this.player.fault("pipeline on " + context.packet().getClass().getSimpleName() + " to the client", null, e, Fault.Action.NONE, true);
        }

        if (context.cancelled()) {
            return false;
        }

        final ByteBuf buf = ctx.alloc().buffer(128);
        try {
            msg.setPacketId(this.codec.getPacketId(context.packet()));
            this.codec.encodeHeader(buf, msg);
            this.codec.getCodec().tryEncode(this.codec.getHelper(), buf, context.packet());
        } catch (Throwable e) {
            buf.release();
            this.player.fault("encode of " + context.packet().getClass().getSimpleName() + " to the client", null, e, Fault.Action.STATE_LOST, true);
            return false;
        }
        msg.setPacketBuffer(buf);
        context.runPostTasks();
        return true;
    }

    // Shows Boar a packet to the server. False when the packet is dropped.
    private boolean passToServer(BedrockPacketWrapper msg) {
        if (player.isClosed()) {
            return false;
        }

        final BoarPacketContext context = new BoarPacketContext(this.player, msg.getPacket(), BoarPacketContext.Sender.CLIENT);
        try {
            BoarPipeline.fromClient(context);
        } catch (Exception e) {
            this.player.fault("pipeline on " + context.packet().getClass().getSimpleName() + " from the client", e);
        }

        if (context.cancelled()) {
            return false;
        }
        context.runPostTasks();
        return true;
    }
}

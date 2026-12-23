package ac.boar.anticheat.ack;

import ac.boar.anticheat.player.BoarPlayer;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@RequiredArgsConstructor
public class BatchAcknowledgmentTransport implements BoarBatchedAcknowledgmentTransport {
    private static final AtomicLong ID_COUNTER = new AtomicLong();

    protected final BoarPlayer player;
    // The acknowledgments that the next outbound batch carries.
    private List<Acknowledgment> pending = new ArrayList<>();

    @Override
    public void markPending(Acknowledgment ack) {
        this.pending.add(ack);
    }

    @Override
    public List<Acknowledgment> drainPending() {
        this.player.handOverHeldAcknowledgments();
        final List<Acknowledgment> drained = this.pending;
        this.pending = new ArrayList<>();
        return drained;
    }

    @Override
    public boolean hasPending() {
        return !this.pending.isEmpty();
    }

    @Override
    public void keepalive() {
        if (this.player.isClosed()) {
            return;
        }

        // Drain any pending acks first via a flush — BoarBatchAcknowledger.flush emits NSL_batch
        // at the end of whatever's currently buffered. Without this pre-flush, the inline
        // writeAndFlush below would land the keepalive NSL in BedrockBatchEncoder's queue *before*
        // BoarBatchAcknowledger.flush appends NSL_batch, leaving the keepalive mid-batch.
        this.player.getConnection().getChannel().flush();

        // fromServer=false marks this NSL as Boar's own for NetworkLatencyPackets.onPing, which flips it to true before it leaves the wire.
        final NetworkStackLatencyPacket packet = new NetworkStackLatencyPacket();
        packet.setTimestamp(nextId());
        packet.setFromServer(false);
        emitImmediate(packet);
    }

    @Override
    public void send(Acknowledgment ack) {
        markPending(ack);
    }

    @Override
    public void attach(Acknowledgment ack) {
        markPending(ack);
    }

    @Override
    public void onPingSent(long id, boolean ours) {
        this.player.getLatencyUtil().queue(id, ours);
    }

    @Override
    public boolean onPingReceived(long id) {
        // Let the latency util handle this so that out-of-order NSL responses can still be handled.
        return this.player.getLatencyUtil().onResponse(id);
    }

    public static long nextId() {
        // we can use ordered IDs here since randomization doesn't really help with anything
        return Math.floorMod(ID_COUNTER.getAndIncrement(), 1_000_000_000L);
    }

    protected void emitImmediate(NetworkStackLatencyPacket packet) {
        if (!this.player.isClosed()) {
            this.player.getConnection().sendPacketImmediately(packet);
        }
    }
}

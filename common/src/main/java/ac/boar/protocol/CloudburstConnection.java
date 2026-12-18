package ac.boar.protocol;

import io.netty.channel.Channel;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.util.ArrayDeque;
import java.util.Iterator;

@RequiredArgsConstructor
public class CloudburstConnection implements BoarConnection {
    // A packet that never reaches BoarHandlerAdaptor (the channel closed, the session dropped it) leaves its mark behind, so only this many of the newest marks are kept.
    public static final int MAX_MARKED = 1024;

    private final BedrockServerSession session;
    // Boar's own packets on their way to BoarHandlerAdaptor, oldest first. Sends come from any thread, and BoarHandlerAdaptor takes them on the event loop.
    private final ArrayDeque<BedrockPacket> marked = new ArrayDeque<>();

    // The packet goes through the session's queue, so that it stays in order with the server's packets.
    @Override
    public void sendPacket(BedrockPacket packet) {
        this.mark(packet);
        this.session.sendPacket(packet);
    }

    @Override
    public void sendPacketImmediately(BedrockPacket packet) {
        this.mark(packet);
        this.session.sendPacketImmediately(packet);
    }

    @Override
    public Channel getChannel() {
        return this.session.getPeer().getChannel();
    }

    private synchronized void mark(BedrockPacket packet) {
        if (this.marked.size() == MAX_MARKED) {
            this.marked.pollFirst();
        }
        this.marked.addLast(packet);
    }

    // Whether Boar sent this packet, by identity, since packets of equal content can come from the server too. Removes its mark.
    synchronized boolean takeMark(BedrockPacket packet) {
        if (this.marked.isEmpty()) {
            return false;
        }
        final Iterator<BedrockPacket> iterator = this.marked.iterator();
        while (iterator.hasNext()) {
            if (iterator.next() == packet) {
                iterator.remove();
                return true;
            }
        }
        return false;
    }
}

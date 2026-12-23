package ac.boar.anticheat.entity.component;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v924.Bedrock_v924;
import org.cloudburstmc.protocol.bedrock.codec.v1001.Bedrock_v1001;
import org.cloudburstmc.protocol.bedrock.codec.v2225.Bedrock_v2225;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataMap;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ActorDataFlagComponentTest {
    private static Stream<BedrockCodec> codecs() {
        return Stream.of(Bedrock_v924.CODEC, Bedrock_v1001.CODEC, Bedrock_v2225.CODEC);
    }

    // A packet with one flag that is on decodes to every flag of its word that the version knows. Boar must fill up the same flags for a packet that was never encoded.
    @ParameterizedTest
    @MethodSource("codecs")
    void completesTheWordAPacketDecodesTo(final BedrockCodec codec) {
        final BedrockCodecHelper helper = codec.createHelper();
        final Map<EntityFlag, Map<EntityFlag, Boolean>> decoded = new EnumMap<>(EntityFlag.class);
        final Set<EntityFlag> known = EnumSet.noneOf(EntityFlag.class);
        for (final EntityFlag flag : EntityFlag.values()) {
            final EntityDataMap sent = new EntityDataMap();
            sent.setFlag(flag, true);
            final ByteBuf buffer = Unpooled.buffer();
            final EntityDataMap received = new EntityDataMap();
            try {
                helper.writeEntityData(buffer, sent);
            } catch (final IllegalArgumentException unknownToThisVersion) {
                continue;
            }
            helper.readEntityData(buffer, received);
            if (received.getFlag(flag)) {
                decoded.put(flag, received.getFlags());
                known.addAll(received.getFlags().keySet());
            }
        }
        final Map<EntityFlag, Map<EntityFlag, Boolean>> completed = new EnumMap<>(EntityFlag.class);
        for (final EntityFlag flag : decoded.keySet()) {
            final Map<EntityFlag, Boolean> words = ActorDataFlagComponent.completeWords(Map.of(flag, true));
            words.keySet().retainAll(known);
            completed.put(flag, words);
        }
        assertEquals(decoded, completed);
    }
}

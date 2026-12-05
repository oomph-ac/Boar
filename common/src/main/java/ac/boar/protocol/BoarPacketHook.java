package ac.boar.protocol;

// Code outside Boar that sees each packet of the pipeline, before Boar's work on it and after it.
public interface BoarPacketHook {
    default void before(BoarPacketContext context, boolean fromClient) {
    }

    default void after(BoarPacketContext context, boolean fromClient) {
    }

    // A hook that may write to a packet makes each packet it sees count as modified.
    default boolean readsOnly() {
        return false;
    }
}

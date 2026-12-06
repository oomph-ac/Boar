package ac.boar.anticheat.fault;

import ac.boar.anticheat.player.BoarPlayer;

import java.util.List;

/**
 * One error in Boar's own code.
 *
 * @param player the player it happened for, or null when there is none
 * @param place where it happened, as short plain text
 * @param detail more about this one fault, or null when there is none
 * @param cause what was thrown, or null when nothing was
 * @param tick the player's tick when it happened; -1 when there is no player or the player has not ticked yet
 * @param kind what {@link #kind(String, Throwable)} gives for the place and the cause. Faults of one kind are counted together.
 * @param action what Boar did about it
 * @param serverPacket whether it came from a packet to the client, which the player has no part in
 */
public record Fault(BoarPlayer player, String place, String detail, Throwable cause, long tick, String kind, Action action, boolean serverPacket) {
    private static final List<String> LIBRARY_PACKAGES = List.of("java.", "jdk.", "sun.", "io.netty.");

    public static Fault of(BoarPlayer player, String place, String detail, Throwable cause) {
        return of(player, place, detail, cause, Action.NONE, false);
    }

    public static Fault of(BoarPlayer player, String place, String detail, Throwable cause, Action action, boolean serverPacket) {
        return new Fault(player, place, detail, cause, player == null ? -1 : player.tick, kind(place, cause), action, serverPacket);
    }

    // The place, the exception class and the first stack frame that is not the JDK's or netty's: the place alone when nothing was thrown, and no frame when there is no such frame.
    public static String kind(String place, Throwable cause) {
        if (cause == null) {
            return place;
        }
        final String kind = place + ": " + cause.getClass().getName();
        for (final StackTraceElement frame : cause.getStackTrace()) {
            if (!isLibrary(frame.getClassName())) {
                return kind + " at " + frame;
            }
        }
        return kind;
    }

    private static boolean isLibrary(String className) {
        for (final String prefix : LIBRARY_PACKAGES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    // The player's name, or null when there is no player.
    public String playerName() {
        return this.player == null ? null : this.player.getSession().name();
    }

    public enum Action {
        // The packet, if there is one, went on.
        NONE("went on"),
        DROPPED("dropped the packet"),
        // An acknowledgment, its undo, or a step on a packet the platform cannot drop threw, so Boar's model and the client differ from then on.
        STATE_LOST("lost a state change");

        private final String text;

        Action(String text) {
            this.text = text;
        }

        // As it follows "Boar" in a line of the log or an alert.
        public String text() {
            return this.text;
        }
    }
}

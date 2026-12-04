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
 */
public record Fault(BoarPlayer player, String place, String detail, Throwable cause, long tick, String kind) {
    private static final List<String> LIBRARY_PACKAGES = List.of("java.", "jdk.", "sun.", "io.netty.");

    public static Fault of(BoarPlayer player, String place, String detail, Throwable cause) {
        return new Fault(player, place, detail, cause, player == null ? -1 : player.tick, kind(place, cause));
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
}

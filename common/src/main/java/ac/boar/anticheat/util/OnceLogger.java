package ac.boar.anticheat.util;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.fault.Fault;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Logs what a source threw with the platform logger only the first time: once for each source, exception class and first stack frame that is not the JDK's or netty's, so that an error that repeats is one line.
public final class OnceLogger {
    private final Set<String> logged = ConcurrentHashMap.newKeySet();

    public void error(String source, String message, Throwable t) {
        if (this.logged.add(Fault.kind(source, t))) {
            try {
                Boar.getInstance().getPlatform().logger().error(message, t);
            } catch (Throwable ignored) {
                // The platform logger threw, so there is nowhere to log it.
            }
        }
    }
}

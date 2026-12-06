package ac.boar.anticheat.fault;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.BoarLogger;
import ac.boar.anticheat.config.Config;

import java.util.function.LongSupplier;

/**
 * Logs the first fault of each kind with its stack trace, then at most one line a minute for that kind with the count of the faults since.
 */
public final class LogFaultListener implements FaultListener {
    private final FaultLimiter limiter;

    public LogFaultListener() {
        this(System::nanoTime);
    }

    // clock gives the time in nanoseconds.
    public LogFaultListener(LongSupplier clock) {
        this.limiter = new FaultLimiter(clock);
    }

    @Override
    public void onFault(Fault fault) {
        final String player = fault.playerName();
        final FaultLimiter.Held held = this.limiter.pass(fault.kind(), player);
        final BoarLogger logger = Boar.getInstance().getPlatform().logger();
        if (held != null && held.faults() == 0) {
            final String line = "Error in " + fault.place() + (player == null ? "" : " for " + player + ", tick " + fault.tick()) + (fault.detail() == null ? "" : ": " + fault.detail())
                    + " (Boar " + fault.action().text() + ")";
            if (fault.cause() == null) {
                logger.error(line);
            } else {
                logger.error(line, fault.cause());
            }
            return;
        }
        if (held != null) {
            logger.error(countLine(fault.kind(), held));
        }

        final Config config = Boar.getConfig();
        if (config != null && config.debugMode()) {
            Boar.debug((player == null ? "" : player + ": ") + "error in " + fault.place() + (fault.detail() == null ? "" : ", " + fault.detail()) + (fault.cause() == null ? "" : ": " + fault.cause())
                    + " (Boar " + fault.action().text() + ")", Boar.DebugMessage.WARNING);
        }
    }

    @Override
    public void flush(boolean all) {
        this.limiter.held(all).forEach((kind, held) -> Boar.getInstance().getPlatform().logger().error(countLine(kind, held)));
    }

    private static String countLine(String kind, FaultLimiter.Held held) {
        return "Error in " + kind + ", " + held.text();
    }
}

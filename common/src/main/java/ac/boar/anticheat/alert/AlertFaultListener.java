package ac.boar.anticheat.alert;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.fault.Fault;
import ac.boar.anticheat.fault.FaultLimiter;
import ac.boar.anticheat.fault.FaultListener;

/**
 * Alerts the staff of the first fault of each kind, then at most once a minute for that kind with the count of the faults since.
 */
public final class AlertFaultListener implements FaultListener {
    private final FaultLimiter limiter = new FaultLimiter(System::nanoTime);

    @Override
    public void onFault(Fault fault) {
        final String player = fault.playerName();
        final FaultLimiter.Held held = this.limiter.pass(fault.kind(), player);
        if (held == null) {
            return;
        }
        if (held.faults() > 0) {
            Boar.getInstance().getAlertManager().alert(countLine(fault.kind(), held));
            return;
        }

        final StringBuilder builder = new StringBuilder("§7Error in§6 " + fault.place());
        if (player != null) {
            builder.append("§7 for§3 ").append(player);
        }
        if (fault.cause() != null) {
            builder.append("§7:§6 ").append(fault.cause().getClass().getSimpleName());
        }
        builder.append("§7 (Boar ").append(fault.action().text()).append(")");

        Boar.getInstance().getAlertManager().alert(builder.toString());
    }

    @Override
    public void flush(boolean all) {
        this.limiter.held(all).forEach((kind, held) -> Boar.getInstance().getAlertManager().alert(countLine(kind, held)));
    }

    private static String countLine(String kind, FaultLimiter.Held held) {
        return "§7Error in§6 " + kind + "§7, " + held.text();
    }
}

package ac.boar.anticheat.fault;

@FunctionalInterface
public interface FaultListener {
    void onFault(Fault fault);

    // Writes the counts of the faults that got no line yet: all of them, or only those of the kinds whose last line is a minute old or more.
    default void flush(boolean all) {
    }
}

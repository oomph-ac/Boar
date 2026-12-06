package ac.boar.anticheat.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import lombok.Setter;
import lombok.ToString;

import java.util.ArrayList;
import java.util.List;

// https://github.com/Mojang/bedrock-protocol-docs/blob/main/additional_docs/AntiCheatServer.properties
@ToString
@Setter
public final class Config {
    public static final Config DEFAULT_CONFIG = new Config();

    @JsonProperty("player-rewind-history-size-ticks")
    @JsonSetter(nulls = Nulls.SKIP)
    private int rewindHistory = 20;
    @JsonProperty("player-position-acceptance-threshold")
    @JsonSetter(nulls = Nulls.SKIP)
    private float acceptanceThreshold = 1.0E-4F;
    @JsonProperty("player-position-drift-amount")
    @JsonSetter(nulls = Nulls.SKIP)
    private float positionDriftAmount = 0.0F;
    @JsonProperty("player-position-retry-enabled")
    @JsonSetter(nulls = Nulls.SKIP)
    private boolean retryEnabled = true;
    @JsonProperty("player-position-retry-max-offset")
    @JsonSetter(nulls = Nulls.SKIP)
    private float retryMaxOffset = 0.0F;
    @JsonProperty("player-position-retry-max-start-offset")
    @JsonSetter(nulls = Nulls.SKIP)
    private float retryMaxStartOffset = 0.6F;
    @JsonProperty("player-position-retry-max-start-velocity-offset")
    @JsonSetter(nulls = Nulls.SKIP)
    private float retryMaxStartVelocityOffset = 0.04F;
    @JsonProperty("player-position-retry-cooldown-ticks")
    @JsonSetter(nulls = Nulls.SKIP)
    private int retryCooldownTicks = 20;
    @JsonProperty("max-tolerance-compensated-reach")
    @JsonSetter(nulls = Nulls.SKIP)
    private float toleranceReach = 2.91F;
    @JsonProperty("differ-till-alert")
    @JsonSetter(nulls = Nulls.SKIP)
    private float alertThreshold = 0.0F;
    @JsonProperty("static-seat-identifiers")
    @JsonSetter(nulls = Nulls.SKIP)
    private List<String> staticSeatIdentifiers = new ArrayList<>();
    @JsonProperty("disabled-checks")
    @JsonSetter(nulls = Nulls.SKIP)
    private List<String> disabledChecks = new ArrayList<>();
    @JsonProperty("disable-mitigations")
    @JsonSetter(nulls = Nulls.SKIP)
    private boolean disableMitigations;
    @JsonProperty("max-latency-wait")
    @JsonSetter(nulls = Nulls.SKIP)
    private long maxLatencyWait = 15000L;
    @JsonProperty("max-balance-advantage")
    @JsonSetter(nulls = Nulls.SKIP)
    private long maxBalanceAdvantage = 2000L;
    @JsonProperty("correction-flag-cooldown-ticks")
    @JsonSetter(nulls = Nulls.SKIP)
    private int correctionFlagCooldownTicks = 100;
    @JsonProperty("max-ghost-block-chain")
    @JsonSetter(nulls = Nulls.SKIP)
    private int maxGhostBlockChain = 10;
    @JsonProperty("fault-removal-count")
    @JsonSetter(nulls = Nulls.SKIP)
    private int faultRemovalCount = 20;
    @JsonProperty("fault-removal-window")
    @JsonSetter(nulls = Nulls.SKIP)
    private long faultRemovalWindow = 1000L;
    @JsonProperty("server-fault-removal-duration")
    @JsonSetter(nulls = Nulls.SKIP)
    private long serverFaultRemovalDuration = 3000L;
    @JsonProperty("state-lost-fault-weight")
    @JsonSetter(nulls = Nulls.SKIP)
    private int stateLostFaultWeight = 4;
    @JsonProperty("shared-fault-players")
    @JsonSetter(nulls = Nulls.SKIP)
    private int sharedFaultPlayers = 5;
    @JsonProperty("shared-fault-window")
    @JsonSetter(nulls = Nulls.SKIP)
    private long sharedFaultWindow = 60000L;
    @JsonProperty("debug-mode")
    @JsonSetter(nulls = Nulls.SKIP)
    private boolean debugMode;
    @JsonProperty("prefix")
    @JsonSetter(nulls = Nulls.SKIP)
    private String prefix = "&3Boar &7>&r ";
    // Cached copy of the prefix with & converted to §. Lives on the config instance,
    // so reloading the config (which creates a new instance) resets it.
    @JsonIgnore
    @ToString.Exclude
    private String formattedPrefix;

    public int rewindHistory() {
        return rewindHistory;
    }

    public float acceptanceThreshold() {
        return acceptanceThreshold;
    }

    public float positionDriftAmount() {
        return Math.max(0.0F, positionDriftAmount);
    }

    public boolean retryEnabled() {
        return retryEnabled;
    }

    public float retryMaxOffset() {
        return Math.max(0.0F, retryMaxOffset);
    }

    public float retryMaxStartOffset() {
        return Math.max(0.0F, retryMaxStartOffset);
    }

    public float retryMaxStartVelocityOffset() {
        return Math.max(0.0F, retryMaxStartVelocityOffset);
    }

    public int retryCooldownTicks() {
        return Math.max(0, retryCooldownTicks);
    }

    public float toleranceReach() {
        return Math.max(2.9F, toleranceReach);
    }

    public float alertThreshold() {
        return alertThreshold;
    }

    public List<String> staticSeatIdentifiers() {
        return this.staticSeatIdentifiers;
    }

    public List<String> disabledChecks() {
        return disabledChecks;
    }

    public boolean disableMitigations() {
        return disableMitigations;
    }

    public long maxLatencyWait() {
        return maxLatencyWait;
    }

    public long maxBalanceAdvantage() {
        return maxBalanceAdvantage;
    }

    public int correctionFlagCooldownTicks() {
        return Math.max(0, correctionFlagCooldownTicks);
    }

    public int maxGhostBlockChain() {
        return maxGhostBlockChain;
    }

    public int faultRemovalCount() {
        return faultRemovalCount;
    }

    public long faultRemovalWindow() {
        return faultRemovalWindow;
    }

    public long serverFaultRemovalDuration() {
        return serverFaultRemovalDuration;
    }

    public int stateLostFaultWeight() {
        return Math.max(1, stateLostFaultWeight);
    }

    public int sharedFaultPlayers() {
        return Math.max(2, sharedFaultPlayers);
    }

    public long sharedFaultWindow() {
        return sharedFaultWindow;
    }

    public boolean debugMode() {
        return debugMode;
    }

    public String prefix() {
        return prefix;
    }

    public String formattedPrefix() {
        if (formattedPrefix == null) {
            formattedPrefix = prefix.replace('&', '§');
        }

        return formattedPrefix;
    }
}

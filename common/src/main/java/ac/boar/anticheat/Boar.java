package ac.boar.anticheat;

import ac.boar.anticheat.alert.AlertFaultListener;
import ac.boar.anticheat.alert.AlertManager;
import ac.boar.anticheat.alert.AlertViolationListener;
import ac.boar.anticheat.check.api.BoarCheckRegistry;
import ac.boar.anticheat.compensated.world.cache.ChunkSectionCache;
import ac.boar.anticheat.fault.BoarFaultRegistry;
import ac.boar.anticheat.fault.BudgetFaultListener;
import ac.boar.anticheat.fault.LogFaultListener;
import ac.boar.anticheat.violation.BoarViolationRegistry;
import ac.boar.anticheat.config.Config;
import ac.boar.anticheat.config.ConfigLoader;
import ac.boar.anticheat.data.block.BoarBlockStateInst;
import ac.boar.anticheat.data.effect.EffectInst;
import ac.boar.anticheat.data.enchantment.EnchantmentInst;
import ac.boar.anticheat.data.inventory.ItemStackInst;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.BoarPlayerManager;
import ac.boar.mappings.block.BlockMappingsInst;
import ac.boar.mappings.entity.EntityMappingsInst;
import ac.boar.mappings.item.ItemMappingsInst;
import ac.boar.protocol.BoarPacketHookRegistry;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Getter
public class Boar {
    @Getter
    private final static Boar instance = new Boar();
    @Getter @Setter
    private static Config config;
    private Boar() {}

    private BoarPlayerManager<?> playerManager;
    private AlertManager alertManager;

    private final BoarCheckRegistry checkRegistry = new BoarCheckRegistry();
    private final BoarViolationRegistry violationRegistry = new BoarViolationRegistry();
    private final BoarFaultRegistry faultRegistry = new BoarFaultRegistry();
    private final BoarPacketHookRegistry packetHookRegistry = new BoarPacketHookRegistry();
    private final ChunkSectionCache chunkCache = new ChunkSectionCache();

    private BoarPlatform platform;
    // The default listeners, and the thread that writes the counts of faults that no later fault of their kind would write. Null before init and after terminate.
    @Getter(AccessLevel.NONE)
    private Defaults defaults;

    private record Defaults(AlertViolationListener violations, LogFaultListener faultLog, AlertFaultListener faultAlerts, BudgetFaultListener faultBudget, ScheduledExecutorService faultFlusher) {
    }

    public void init(BoarPlatform platform) {
        this.platform = platform;

        // A second init must not add the listeners again, which would double each line, nor drop the staff who have alerts on.
        if (this.defaults == null) {
            this.alertManager = new AlertManager();
            this.defaults = new Defaults(new AlertViolationListener(), new LogFaultListener(), new AlertFaultListener(), new BudgetFaultListener(), Executors.newSingleThreadScheduledExecutor(task -> {
                final Thread thread = new Thread(task, "Boar fault counts");
                thread.setDaemon(true);
                return thread;
            }));
            this.violationRegistry.register(this.defaults.violations());
            this.faultRegistry.register(this.defaults.faultLog());
            this.faultRegistry.register(this.defaults.faultAlerts());
            this.faultRegistry.register(this.defaults.faultBudget());
            this.defaults.faultFlusher().scheduleWithFixedDelay(this::flushFaultCounts, 10, 10, TimeUnit.SECONDS);
        }

        config = ConfigLoader.load(platform, platform.getClass(), Config.class, Config.DEFAULT_CONFIG);

        BlockMappingsInst.init(platform);
        EntityMappingsInst.init(platform);
        ItemMappingsInst.init(platform);
        ItemStackInst.init(platform);

        BoarBlockStateInst.init(platform);
        EffectInst.init(platform);
        EnchantmentInst.init(platform);

        this.playerManager = platform.playerManager();
    }

    public void terminate(BoarPlatform platform) {
        // The fault listeners go last, also when a step before them throws, since each step may still report a fault.
        try {
            this.chunkCache.clear();
            // Null when init failed before it set it.
            if (this.playerManager != null) {
                this.playerManager.clear();
            }

            ConfigLoader.save(this.platform, platform.getClass(), config);
        } finally {
            this.faultRegistry.flush(true);
            if (this.defaults != null) {
                this.defaults.faultFlusher().shutdown();
                this.violationRegistry.unregister(this.defaults.violations());
                this.faultRegistry.unregister(this.defaults.faultLog());
                this.faultRegistry.unregister(this.defaults.faultAlerts());
                this.faultRegistry.unregister(this.defaults.faultBudget());
                this.defaults = null;
            }
        }
    }

    public void forgetFaults(BoarPlayer player) {
        if (this.defaults != null) {
            this.defaults.faultBudget().forget(player);
        }
    }

    private void flushFaultCounts() {
        try {
            this.faultRegistry.flush(false);
        } catch (Throwable ignored) {
            // A task that throws would never run again.
        }
    }

    public static boolean DEBUG_CHUNKS = false;

    public static void chunkDebug(String message, DebugMessage type) {
        if (!DEBUG_CHUNKS) {
            return;
        }
        debug(message, type);
    }

    public static void debug(String message, DebugMessage type) {
        if (!config.debugMode()) {
            return;
        }

        switch (type) {
            case INFO -> instance.platform.logger().info(message);
            case WARNING -> instance.platform.logger().warn(message);
            case SERVE -> instance.platform.logger().error(message);
        }
    }

    public enum DebugMessage {
        INFO, WARNING, SERVE;
    }
}

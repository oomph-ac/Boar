package ac.boar.anticheat.config;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.BoarPlatform;
import ac.boar.anticheat.fault.Fault;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

// Credit to https://github.com/onebeastchris/MagicMenu
public class ConfigLoader {
    public static <T> T load(BoarPlatform platform, Class<?> extensionClass, Class<T> configClass, T  defaultConfig) {
        File configFile = platform.dataFolder().resolve("config.yml").toFile();

        // Ensure the data folder exists
        if (!platform.dataFolder().toFile().exists()) {
            if (!platform.dataFolder().toFile().mkdirs()) {
                platform.logger().error("Failed to create data folder");
                return defaultConfig;
            }
        }

        // Create the config file if it doesn't exist
        if (!configFile.exists()) {
            if (writeConfigFile(configFile, extensionClass, null)) {
                return defaultConfig;
            }
        }

        // Load the config file
        try {
            return new ObjectMapper(new YAMLFactory())
                    .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .disable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                    .disable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
                    .readValue(configFile, configClass);
        } catch (Exception e) {
            Boar.getInstance().getFaultRegistry().dispatch(Fault.of(null, "config load, default config used", null, e));
            return defaultConfig;
        }
    }

    public static void save(BoarPlatform platform, Class<?> extensionClass, Config config) {
        File configFile = platform.dataFolder().resolve("config.yml").toFile();
        // Well in case the old config file the server have is outdated.
        writeConfigFile(configFile, extensionClass, config);
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    private static boolean writeConfigFile(File configFile, Class<?> extensionClass, Config config) {
        try (FileWriter writer = new FileWriter(configFile)) {
            try (FileSystem fileSystem = FileSystems.newFileSystem(new File(extensionClass.getProtectionDomain().getCodeSource().getLocation().toURI()).toPath(), Collections.emptyMap())) {
                try (InputStream input = Files.newInputStream(fileSystem.getPath("config.yml"))) {
                    byte[] bytes = new byte[input.available()];
                    input.read(bytes);

                    String s = new String(bytes);
                    // not really cool code ;(, and a bit hacky but ok....
                    if (config != null) {
                        s = s.replace("player-rewind-history-size-ticks: 20", "player-rewind-history-size-ticks: " + config.rewindHistory());
                        s = s.replace("player-position-acceptance-threshold: 1.0E-4", "player-position-acceptance-threshold: " + config.acceptanceThreshold());
                        s = s.replace("max-tolerance-compensated-reach: 2.91", "max-tolerance-compensated-reach: " + config.toleranceReach());
                        s = s.replace("disabled-checks: []", "disabled-checks: " + Arrays.toString(config.disabledChecks().toArray(new String[0])));
                        s = s.replace("disable-mitigations: false", "disable-mitigations: " + config.disableMitigations());
                        s = s.replace("differ-till-alert: 0.0", "differ-till-alert: " + config.alertThreshold());
                        s = s.replace("max-ghost-block-chain: 10", "max-ghost-block-chain: " + config.maxGhostBlockChain());
                        s = s.replace("debug-mode: false", "debug-mode: " + config.debugMode());
                        s = s.replace("static-seat-identifiers: []",
                                "static-seat-identifiers: " + new ObjectMapper().writeValueAsString(config.staticSeatIdentifiers()));
                        s = s.replace("max-latency-wait: 15000", "max-latency-wait: " + config.maxLatencyWait());
                        s = s.replace("fault-removal-count: 20", "fault-removal-count: " + config.faultRemovalCount());
                        s = s.replace("fault-removal-window: 1000", "fault-removal-window: " + config.faultRemovalWindow());
                        s = s.replace("server-fault-removal-duration: 3000", "server-fault-removal-duration: " + config.serverFaultRemovalDuration());
                        s = s.replace("state-lost-fault-weight: 4", "state-lost-fault-weight: " + config.stateLostFaultWeight());
                        s = s.replace("shared-fault-players: 5", "shared-fault-players: " + config.sharedFaultPlayers());
                        s = s.replace("shared-fault-window: 60000", "shared-fault-window: " + config.sharedFaultWindow());
                        String prefix = config.prefix()
                                .replace("\\", "\\\\")
                                .replace("\"", "\\\"")
                                .replace("\r", "\\r")
                                .replace("\n", "\\n");
                        s = s.replace("prefix: \"&3Boar &7>&r \"", "prefix: \"" + prefix + "\"");
                    }

                    writer.write(s.toCharArray());
                    writer.flush();
                }
            }
        } catch (IOException | URISyntaxException e) {
            Boar.getInstance().getFaultRegistry().dispatch(Fault.of(null, "config write", null, e));
            return false;
        }

        return true;
    }
}

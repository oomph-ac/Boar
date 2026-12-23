package ac.boar.geyser;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.alert.AlertManager;
import ac.boar.anticheat.check.api.BoarDefaultChecks;
import ac.boar.anticheat.config.Config;
import ac.boar.anticheat.config.ConfigLoader;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.geyser.model.GeyserMessageRecipient;
import ac.boar.geyser.player.GeyserPlayerManager;
import ac.oomph.boarium.boar.BedrockContentProvider;
import lombok.Getter;
import org.geysermc.event.subscribe.Subscribe;
import org.geysermc.geyser.api.command.Command;
import org.geysermc.geyser.api.command.CommandSource;
import org.geysermc.geyser.api.event.bedrock.SessionDisconnectEvent;
import org.geysermc.geyser.api.event.bedrock.SessionInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCommandsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPostInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPreInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserRegisterPermissionsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserShutdownEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.extension.ExtensionLogger;
import org.geysermc.geyser.api.util.TriState;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.geyser.session.GeyserSession;

import java.util.UUID;

public class GeyserBoar implements Extension {
    @Getter
    private static ExtensionLogger logger;

    private final GeyserPlayerManager playerManager = new GeyserPlayerManager();
    private GeyserBoarPlatform platform;
    private final GeyserMovementAttributes movementAttributes = new GeyserMovementAttributes();

    @Subscribe
    public void onSessionInitialize(SessionInitializeEvent event) {
        if (event.connection() instanceof GeyserSession session) {
            this.playerManager.addAtStartGame(session);
        }
    }

    @Subscribe
    public void onSessionLeave(SessionDisconnectEvent event) {
        if (event.connection() instanceof GeyserSession session) {
            this.playerManager.leave(session);
        }
    }

    // Before Geyser opens its port, since a player who joins before Boar has started is not checked.
    @Subscribe
    public void onGeyserPreInitializeEvent(GeyserPreInitializeEvent event) {
        logger = this.logger();

        this.platform = new GeyserBoarPlatform(
                this.dataFolder(),
                new GeyserBoarLogger(this.logger()),
                this.playerManager
        );

        Boar.getInstance().init(this.platform);
        BoarDefaultChecks.registerAll(Boar.getInstance().getCheckRegistry());
    }

    @Subscribe
    public void onGeyserPostInitializeEvent(GeyserPostInitializeEvent event) {
        // The translator asks Boar for its players, which Boar does not have when it failed to start.
        if (Boar.getInstance().getPlayerManager() != null) {
            this.movementAttributes.register();
        }

        System.out.println(Boar.getInstance().getAlertManager().getPrefix() + " || yes that is the prefix");

        // Last, so that a broken table, which throws, cannot skip the attribute translator.
        GameProtocol.SUPPORTED_BEDROCK_VERSIONS.forEach(version -> {
            if (!BedrockContentProvider.load(version.protocolVersion())) {
                logger.warning("Boar does not check players on " + version.versionString() + ", since it does not have the blocks of that version");
            }
        });
    }

    @Subscribe
    public void onGeyserShutdown(GeyserShutdownEvent event) {
        this.movementAttributes.unregister();
        Boar.getInstance().terminate(this.platform);
    }

    @Subscribe
    public void onRegisterPermissions(GeyserRegisterPermissionsEvent event) {
        event.register("boar.exempt", TriState.FALSE);
        event.register("boar.alert", TriState.NOT_SET);
        event.register("boar.debug", TriState.NOT_SET);
        event.register("boar.reload", TriState.NOT_SET);
    }

    @Subscribe
    public void onDefineCommands(GeyserDefineCommandsEvent event) {
        event.register(Command.builder(this).source(CommandSource.class)
                .name("reload")
                .description("Reload the config for Boar.")
                .permission("boar.reload")
                .executor((source, cmd, args) -> {
                    Boar.setConfig(ConfigLoader.load(this.platform, this.platform.getClass(), Config.class, Config.DEFAULT_CONFIG));

                    final String prefix = Boar.getInstance().getAlertManager().getPrefix();
                    source.sendMessage(prefix + "§fReloaded config! New config: " + Boar.getConfig());
                })
                .build());

        event.register(Command.builder(this).source(CommandSource.class)
                .name("alert")
                .description("Enable alert messages.")
                .permission("boar.alert")
                .executor((source, cmd, args) -> {
                    AlertManager alertManager = Boar.getInstance().getAlertManager();

                    GeyserMessageRecipient recipient = new GeyserMessageRecipient(source);
                    String prefix = alertManager.getPrefix();
                    if (alertManager.hasAlert(recipient)) {
                        alertManager.removeAlert(recipient);
                        source.sendMessage(prefix + "§fDisabled alerts.");
                    } else {
                        alertManager.addAlert(recipient);
                        source.sendMessage(prefix + "§fEnabled alerts.");
                    }
                })
                .build());

        event.register(Command.builder(this).source(CommandSource.class)
                .name("debug")
                .description("Enable prediction debug message.")
                .permission("boar.debug")
                .executor((source, cmd, args) -> {
                    if (args.length < 1) {
                        return;
                    }

                    final String prefix = Boar.getInstance().getAlertManager().getPrefix();
                    BoarPlayer player = this.playerManager.byBedrockName(args[0]);
                    if (player == null) {
                        source.sendMessage(prefix + "§cFailed to find player session.");
                        return;
                    }

                    UUID uuid = source.isConsole() ? AlertManager.CONSOLE_UUID : source.playerUuid();
                    if (player.getTrackedDebugPlayers().containsKey(uuid)) {
                        player.getTrackedDebugPlayers().remove(uuid);
                    } else {
                        player.getTrackedDebugPlayers().put(uuid, new GeyserMessageRecipient(source));
                    }
                })
                .build());
    }
}

package ac.boar.geyser;

import ac.boar.anticheat.BoarLogger;
import ac.boar.anticheat.BoarPlatform;
import ac.boar.anticheat.content.ContentProvider;
import ac.boar.geyser.player.GeyserPlayerManager;
import ac.oomph.boarium.boar.BedrockContentProvider;

import java.nio.file.Path;

public record GeyserBoarPlatform(Path dataFolder, BoarLogger logger, GeyserPlayerManager playerManager) implements BoarPlatform {

    // for local tests, to use run w/ -Dboar.developerDebug=true
    @Override
    public boolean developerDebug() {
        return Boolean.getBoolean("boar.developerDebug");
    }

    @Override
    public ContentProvider<?> contentProvider() {
        return BedrockContentProvider.INSTANCE;
    }
}

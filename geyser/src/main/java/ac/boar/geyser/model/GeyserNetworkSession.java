package ac.boar.geyser.model;

import ac.boar.api.anticheat.model.NetworkSession;
import org.geysermc.api.util.BedrockPlatform;
import org.geysermc.geyser.session.GeyserSession;

import java.util.Objects;
import java.util.UUID;

public record GeyserNetworkSession(GeyserSession session) implements NetworkSession {

    // The name and the UUID are the Java account's, or the Bedrock account's until the Java login.
    @Override
    public String name() {
        final String name = this.session.javaUsername();
        return name == null ? this.session.bedrockUsername() : name;
    }

    @Override
    public UUID uuid() {
        final UUID uuid = this.session.javaUuid();
        return uuid == null ? this.session.getAuthData().uuid() : uuid;
    }

    @Override
    public void sendMessage(String message) {
        this.session.sendMessage(message);
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        GeyserNetworkSession that = (GeyserNetworkSession) o;
        return Objects.equals(this.session, that.session);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(this.session);
    }

    @Override
    public boolean isClosed() {
        return this.session.isClosed() || this.session.getUpstream().isClosed();
    }

    @Override
    public void disconnect(String reason) {
        this.session.disconnect(reason);
    }

    @Override
    public boolean requiresPingMagnitude() {
        return this.session.platform() == BedrockPlatform.PS4;
    }

    // TODO: Only Windows and Android are tested in game and Xbox is assumed to match Windows. Needs more testing.
    @Override
    public boolean wideRandomOffsetSeed() {
        final BedrockPlatform platform = this.session.platform();
        return platform == BedrockPlatform.UWP || platform == BedrockPlatform.WIN32 || platform == BedrockPlatform.XBOX;
    }

    @Override
    public int protocolVersion() {
        return this.session.protocolVersion();
    }

    @Override
    public boolean hasPermission(String permission) {
        // Geyser's plugin platforms look it up on the Java player and throw while there is none, as at the login form. A spawned session has one.
        return this.session.isSpawned() && this.session.hasPermission(permission);
    }
}

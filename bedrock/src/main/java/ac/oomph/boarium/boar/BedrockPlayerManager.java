package ac.oomph.boarium.boar;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.content.GameContent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.BoarPlayerManager;
import ac.oomph.boarium.boar.BedrockContentProvider.GameStart;
import ac.oomph.boarium.boar.blocks.BedrockBlockTable;
import ac.oomph.boarium.boar.blocks.BedrockPalette;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Boar's players on a platform that takes its content from {@link BedrockContentProvider}. Each player is added with the start of its game, which has the client's block runtime IDs.
 */
public abstract class BedrockPlayerManager<T> extends BoarPlayerManager<T> {
    private static final Set<Integer> LOGGED_PROTOCOLS = ConcurrentHashMap.newKeySet();
    private static final Set<List<String>> LOGGED_MISSING_ITEMS = ConcurrentHashMap.newKeySet();

    // The content of each player being added, which Boar asks for while it makes the player.
    private final Map<T, GameContent> adding = new ConcurrentHashMap<>();

    /**
     * @param name the player's name, for the log
     * @return the player, or null when Boar does not check it, since it does not know the blocks of the client's version, or its block runtime IDs
     */
    public BoarPlayer add(T session, String name, GameStart start) {
        if (BedrockBlockTable.forProtocol(start.protocol()) == null) {
            if (LOGGED_PROTOCOLS.add(start.protocol())) {
                Boar.getInstance().getPlatform().logger().warn("Boar does not check players on protocol " + start.protocol() + ", since it does not have the blocks of that version");
            }
            return null;
        }
        // Boar's checks of an item the server's list lacks never match; most likely the server runs an older Bedrock version.
        List<String> missing = BedrockItems.missingReferences(start.items());
        if (!missing.isEmpty() && LOGGED_MISSING_ITEMS.add(missing)) {
            Boar.getInstance().getPlatform().logger().warn("The server of " + name + " lacks Boar's items " + missing);
        }
        GameContent content = BedrockContentProvider.INSTANCE.gameContent(start);
        // Boar would read every block, even air, as a full cube.
        if (BedrockPalette.runtimeIdsUnknown(content.blocks())) {
            Boar.getInstance().getPlatform().logger().warn("Boar does not check " + name + ", since it does not know the client's block runtime IDs");
            BedrockPalette.release(content.blocks());
            return null;
        }
        this.adding.put(session, content);
        try {
            return this.add(session);
        } catch (Throwable e) {
            // A player that Boar added before it failed holds its content until it is removed.
            if (!this.containsKey(session)) {
                BedrockPalette.release(content.blocks());
            }
            throw e;
        } finally {
            this.adding.remove(session);
        }
    }

    @Override
    public BoarPlayer add(T session) {
        BoarPlayer player = super.add(session);
        BedrockPalette.reportTo(player.gameContent.blocks(), player);
        return player;
    }

    @Override
    public BoarPlayer remove(Object session) {
        BoarPlayer player = super.remove(session);
        if (player != null) {
            BedrockPalette.release(player.gameContent.blocks());
        }
        return player;
    }

    @Override
    protected GameContent getGameContent(T session) {
        GameContent content = this.adding.get(session);
        if (content == null) {
            throw new IllegalStateException("A player is added only with the start of its game");
        }
        return content;
    }
}

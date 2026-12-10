package ac.boar.anticheat.content;

import ac.boar.anticheat.player.data.BlockMappingInfo;

/**
 * The content of one player's game, which the client gets once, at the start of its game.
 *
 * @param blocks the client's block runtime IDs, and Boar's block state of each
 * @param items the components of the items the server added
 * @param breakMode how the client sends its block breaking
 */
public record GameContent(BlockMappingInfo blocks, CustomItems items, BreakMode breakMode) {
    // Content without items of the server's own, whose break mode Boar does not know
    public GameContent(BlockMappingInfo blocks) {
        this(blocks, CustomItems.NONE, BreakMode.UNKNOWN);
    }

    // How the client sends its block breaking, which it picks by the server authoritative block breaking flag of the StartGame's level settings.
    public enum BreakMode {
        // The flag is off.
        LEGACY,
        // The flag is on.
        SERVER_AUTHORITATIVE,
        // Boar does not have the StartGame.
        UNKNOWN
    }

    // The items of the server's own, by name
    public interface CustomItems {
        CustomItems NONE = name -> null;

        // The components of the server's item of this name, or null when the server added no such item or Boar cannot read it
        ItemComponents components(String name);

        // Whether Boar knows that this name is not one of the client's vanilla items
        default boolean isServerItem(String name) {
            return false;
        }
    }
}

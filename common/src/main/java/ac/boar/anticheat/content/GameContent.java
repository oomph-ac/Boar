package ac.boar.anticheat.content;

import ac.boar.anticheat.player.data.BlockMappingInfo;

/**
 * The content of one player's game, which the client gets once, at the start of its game.
 *
 * @param blocks the client's block runtime IDs, and Boar's block state of each
 * @param items the client's items
 * @param breakMode how the client sends its block breaking
 */
public record GameContent(BlockMappingInfo blocks, GameItems items, BreakMode breakMode) {
    // How the client sends its block breaking, which it picks by the server authoritative block breaking flag of the StartGame's level settings.
    public enum BreakMode {
        // The flag is off.
        LEGACY,
        // The flag is on.
        SERVER_AUTHORITATIVE,
        // Boar does not have the StartGame.
        UNKNOWN
    }
}

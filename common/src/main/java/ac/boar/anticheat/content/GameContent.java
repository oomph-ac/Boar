package ac.boar.anticheat.content;

import ac.boar.anticheat.player.data.BlockMappingInfo;

/**
 * The content of one player's game, which the client gets once, at the start of its game.
 *
 * @param blocks the client's block runtime IDs, and Boar's block state of each
 * @param items the components of the items the server added
 */
public record GameContent(BlockMappingInfo blocks, CustomItems items) {
    // Content without items of the server's own
    public GameContent(BlockMappingInfo blocks) {
        this(blocks, CustomItems.NONE);
    }

    // The items of the server's own, by name
    public interface CustomItems {
        CustomItems NONE = name -> null;

        // The components of the server's item of this name, or null when the server added no such item or Boar cannot read it
        ItemComponents components(String name);
    }
}

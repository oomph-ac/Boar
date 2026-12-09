package ac.boar.anticheat.content;

import ac.boar.anticheat.player.data.BlockMappingInfo;

/**
 * The content of one player's game, which the client gets once, at the start of its game.
 *
 * @param blocks the client's block runtime IDs, and Boar's block state of each
 */
public record GameContent(BlockMappingInfo blocks) {
}

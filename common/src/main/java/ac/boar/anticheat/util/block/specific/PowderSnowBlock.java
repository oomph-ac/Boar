package ac.boar.anticheat.util.block.specific;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.mappings.item.Items;

public class PowderSnowBlock {
    public static boolean canEntityWalkOnPowderSnow(final BoarPlayer player) {
        return player.gameContent.items().stack(player.compensatedInventory.armorContainer.getBacking(3).getData()).is(Items.LEATHER_BOOTS);
    }
}

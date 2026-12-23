package ac.boar.anticheat.compensated.cache.container.impl;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;

public class ArmorContainerCache extends ContainerCache {
    // The head, chest, legs and feet, and the body slot that only animals use.
    public static final int SIZE = 5;
    public static final int PLAYER_SLOTS = 4;

    public ArmorContainerCache(CompensatedInventory inventory) {
        super(inventory, (byte) ContainerId.ARMOR, ContainerType.INVENTORY, null, -1L, 0, SIZE);
    }

    // The client takes no more than its armor slots.
    @Override
    public void ensureSlots(int slots) {
    }

    @Override
    protected void changed(int slot, ItemCache old, ItemCache cache) {
        if (slot == 2) { // Accounting for swift sneak.
            final BoarPlayer player = this.inventory.getPlayer();
            final int level = CompensatedInventory.getEnchantments(cache.getData()).getOrDefault(Enchantment.SWIFT_SNEAK, 0);
            if (level < 1) {
                player.swiftSneakLevel = 0;
            } else if (player.swiftSneakLevel == 0) {
                // LegacyActorArmorChangedListener::containerContentChanged (105bba74c) keeps the level of the first leggings until the player wears a pair without the enchantment.
                player.swiftSneakLevel = level;
            }
        }
    }
}

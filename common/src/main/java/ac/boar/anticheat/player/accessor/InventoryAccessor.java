package ac.boar.anticheat.player.accessor;

/**
 * Access to the server's copy of the player's inventory.
 */
public interface InventoryAccessor {

    // Sends the client the server's item in this slot of the hotbar, 0 to 8.
    void updateSlot(int slot);

    // Stops the use of an item on the server, for a use the client never started.
    void releaseItem();
}

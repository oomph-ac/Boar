package ac.boar.anticheat.player.accessor;

public interface InventoryAccessor {
    // Sends the client this hotbar slot, 0 to 8, again.
    void updateSlot(int slot);

    // Stops the use of an item on the server, for a use the client never started.
    void releaseItem();
}

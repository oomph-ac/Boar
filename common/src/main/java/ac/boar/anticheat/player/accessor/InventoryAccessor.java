package ac.boar.anticheat.player.accessor;

public interface InventoryAccessor {
    // Sends the client this slot of its inventory again, 0 to 35 with the hotbar first.
    void updateSlot(int slot);

    // Stops the use of an item on the server, for a use the client never started.
    void releaseItem();
}

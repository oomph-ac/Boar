package ac.boar.geyser.anticheat.player.accessor;

import ac.boar.anticheat.player.accessor.InventoryAccessor;
import org.geysermc.geyser.session.GeyserSession;

// Both run on the session's own thread, behind the client's packets that Geyser still has to handle.
public record GeyserInventoryAccessor(GeyserSession session) implements InventoryAccessor {

    @Override
    public void updateSlot(int slot) {
        // Java numbers the slots of the main inventory as Bedrock does (9 to 35), but not the hotbar.
        this.session.ensureInEventLoop(() -> this.session.getPlayerInventoryHolder().updateSlot(slot < 9 ? this.session.getPlayerInventory().getOffsetForHotbar(slot) : slot));
    }

    @Override
    public void releaseItem() {
        this.session.ensureInEventLoop(this.session::releaseItem);
    }
}

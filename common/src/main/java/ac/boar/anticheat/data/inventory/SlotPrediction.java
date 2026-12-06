package ac.boar.anticheat.data.inventory;

import ac.boar.anticheat.compensated.cache.container.ContainerCache;

// The item an item stack request predicted for a slot, and the item the slot held before the request
public record SlotPrediction(ContainerCache container, int slot, ItemCache item, ItemCache before) {
}

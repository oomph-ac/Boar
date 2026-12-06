package ac.boar.anticheat.validator.inventory.click;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TransferItemStackRequestAction;

public final class BundleClickProcessor {
    public static BundleResponse processBundleClick(final CompensatedInventory inventory, final int requestId, final TransferItemStackRequestAction action) {
        // Not a bundle, handle normally.
        if (!isBundle(action.getDestination()) && !isBundle(action.getSource())) {
            return new BundleResponse(false, false);
        }

        if (isBundle(action.getDestination()) && isBundle(action.getSource())) {
            // System.out.println("NOT POSSIBLE!");
            return new BundleResponse(true, false);
        }

        final ItemStackRequestSlotData source = action.getSource();
        final ItemStackRequestSlotData destination = action.getDestination();

        final int sourceSlot = source.getSlot();
        final int destinationSlot = destination.getSlot();

        if (sourceSlot < 0 || destinationSlot < 0 || action.getCount() <= 0) {
            return new BundleResponse(true, false);
        }

        final int count = action.getCount();

        // Player is trying to release the item...
        if (isBundle(action.getSource())) {
            final ContainerCache destinationContainer = ItemRequestProcessor.findContainer(inventory, destination);

            if (destinationContainer == null || !destinationContainer.holdsSlot(destinationSlot)) {
                return new BundleResponse(true, false);
            }

            final ItemCache bundleItem = inventory.getBundleCache().get(source.getContainerName().getDynamicId());
            if (bundleItem == null) {
                // System.out.println("CAN'T FIND BUNDLE CACHE!");
                return new BundleResponse(true, false);
            }
            final ContainerCache bundle = bundleItem.getBundle().getContainer();
            if (!bundle.holdsSlot(sourceSlot)) {
                return new BundleResponse(true, false);
            }

            final ItemCache cache = bundle.get(sourceSlot);
            if (cache.getData().isNull() || count > cache.count()) {
                // System.out.println("INVALID COUNT!");
                // System.out.println(cache.getData());
                return new BundleResponse(true, false);
            }

            final ItemCache destinationCache = destinationContainer.get(destinationSlot);
            if (!destinationCache.getData().isNull() && !ItemTransactionValidator.validate(cache.getData(), destinationCache.getData())) {
                return new BundleResponse(true, false);
            }

            final ItemCache taken = destinationCache.getData().isNull() ? cache.clone().count(count) : destinationCache.clone().count(destinationCache.count() + count);
            if (cache.count() == count) {
                // Remove this item completely and move it to the destination.
                inventory.predict(requestId, bundle, sourceSlot, ItemCache.AIR);
            } else {
                inventory.predict(requestId, bundle, sourceSlot, cache.clone().count(cache.count() - count));
            }
            inventory.predict(requestId, destinationContainer, destinationSlot, taken);
        } else {
            // Moving an item into the bundle!
            final ContainerCache sourceContainer = ItemRequestProcessor.findContainer(inventory, source);

            if (sourceContainer == null || !sourceContainer.holdsSlot(sourceSlot)) {
                return new BundleResponse(true, false);
            }

            final ItemCache bundleItem = inventory.getBundleCache().get(destination.getContainerName().getDynamicId());
            if (bundleItem == null) {
                // System.out.println("CAN'T FIND BUNDLE CACHE!");
                return new BundleResponse(true, false);
            }
            if (!bundleItem.getBundle().getContainer().holdsSlot(destinationSlot)) {
                return new BundleResponse(true, false);
            }

            final ItemCache sourceCache = sourceContainer.get(sourceSlot);
            if (sourceCache.getData().isNull() || count > sourceCache.getData().getCount()) {
                // System.out.println("invalid lol!");
                return new BundleResponse(true, false);
            }

            final ItemCache added = bundleItem.getBundle().itemAfterAdding(destinationSlot, sourceCache.clone().count(count));
            boolean valid = added != null;
            if (valid) {
                inventory.predict(requestId, bundleItem.getBundle().getContainer(), destinationSlot, added);
                if (count == sourceCache.count()) {
                    inventory.predict(requestId, sourceContainer, sourceSlot, ItemCache.AIR);
                } else {
                    inventory.predict(requestId, sourceContainer, sourceSlot, sourceCache.clone().count(sourceCache.count() - count));
                }
            }

            return new BundleResponse(true, valid);
        }

        return new BundleResponse(true, true);
    }

    private static boolean isBundle(final ItemStackRequestSlotData request) {
        return request.getContainerName().getContainer() == ContainerSlotType.DYNAMIC_CONTAINER;
    }

    public record BundleResponse(boolean bundle, boolean valid) {}
}

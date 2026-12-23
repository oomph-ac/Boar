package ac.boar.anticheat;

import ac.boar.anticheat.content.ContentProvider;
import ac.boar.anticheat.data.block.BlockStateFactory;
import ac.boar.anticheat.data.effect.EffectProvider;
import ac.boar.anticheat.data.enchantment.EnchantmentProvider;
import ac.boar.anticheat.data.inventory.ItemStackProvider;
import ac.boar.anticheat.player.BoarPlayerManager;
import ac.boar.anticheat.util.ReferencePopulator;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.block.BlockMappings;
import ac.boar.mappings.block.PropertyProvider;
import ac.boar.mappings.entity.EntityDefinition;
import ac.boar.mappings.entity.EntityType;
import ac.boar.mappings.item.Item;
import ac.boar.mappings.item.ItemMappings;

import java.nio.file.Path;

public interface BoarPlatform {

    // A platform gives Boar its content through a ContentProvider, or by overriding the content methods below.
    default ContentProvider<?> contentProvider() {
        throw new UnsupportedOperationException(this.getClass().getName() + " has no ContentProvider, and does not override the content methods of BoarPlatform");
    }

    default BlockMappings loadBlockMappings() {
        return this.contentProvider().loadBlockMappings();
    }

    default BlockStateFactory blockStateFactory() {
        return this.contentProvider().blockStateFactory();
    }

    default EnchantmentProvider enchantmentProvider() {
        return this.contentProvider().enchantmentProvider();
    }

    default ItemMappings loadItemMappings() {
        return this.contentProvider().loadItemMappings();
    }

    default EffectProvider effectProvider() {
        return this.contentProvider().effectProvider();
    }

    default ItemStackProvider itemStackProvider() {
        return this.contentProvider().itemStackProvider();
    }

    default PropertyProvider propertyProvider() {
        return this.contentProvider().propertyProvider();
    }

    default EntityDefinition entityDefinition(String identifier) {
        return this.contentProvider().entityDefinition(identifier);
    }

    Path dataFolder();

    BoarLogger logger();

    // Developer-only debug output: movement traces in the console, debug popups for the player, etc.
    default boolean developerDebug() {
        return false;
    }

    BoarPlayerManager<?> playerManager();

    default void finalizeBlockMappings(ReferencePopulator<Block> populator) {
        this.contentProvider().finalizeBlockMappings(populator);
    }

    default void finalizeEntityMappings(ReferencePopulator<EntityType> typePopulator, ReferencePopulator<EntityDefinition> definitionPopulator) {
        this.contentProvider().finalizeEntityMappings(typePopulator, definitionPopulator);
    }

    default void finalizeItemMappings(ReferencePopulator<Item> populator) {
        this.contentProvider().finalizeItemMappings(populator);
    }
}

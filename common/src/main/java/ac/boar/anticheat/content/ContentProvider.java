package ac.boar.anticheat.content;

import ac.boar.anticheat.data.block.BlockStateFactory;
import ac.boar.anticheat.data.effect.EffectProvider;
import ac.boar.anticheat.data.enchantment.EnchantmentProvider;
import ac.boar.anticheat.data.inventory.ItemStackProvider;
import ac.boar.anticheat.util.ReferencePopulator;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.block.BlockMappings;
import ac.boar.mappings.block.PropertyProvider;
import ac.boar.mappings.entity.EntityDefinition;
import ac.boar.mappings.entity.EntityType;
import ac.boar.mappings.item.Item;
import ac.boar.mappings.item.ItemMappings;

/**
 * Where Boar gets its content: the content of each player's game, and the vanilla content that Boar loads once and that every player shares.
 *
 * @param <T> what the platform makes the content of a player's game from
 */
public interface ContentProvider<T> {

    GameContent gameContent(T source);

    BlockMappings loadBlockMappings();

    BlockStateFactory blockStateFactory();

    PropertyProvider propertyProvider();

    ItemMappings loadItemMappings();

    ItemStackProvider itemStackProvider();

    EffectProvider effectProvider();

    EnchantmentProvider enchantmentProvider();

    /**
     * The type and size of an entity by the identifier the server spawns it with, also for an identifier the platform does not know.
     */
    EntityDefinition entityDefinition(String identifier);

    void finalizeBlockMappings(ReferencePopulator<Block> populator);

    void finalizeEntityMappings(ReferencePopulator<EntityType> typePopulator, ReferencePopulator<EntityDefinition> definitionPopulator);

    void finalizeItemMappings(ReferencePopulator<Item> populator);
}

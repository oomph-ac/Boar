package ac.oomph.boarium.boar;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.content.ContentProvider;
import ac.boar.anticheat.content.GameContent;
import ac.boar.anticheat.data.block.BlockStateFactory;
import ac.boar.anticheat.data.effect.EffectProvider;
import ac.boar.anticheat.data.enchantment.EnchantmentProvider;
import ac.boar.anticheat.player.data.BlockMappingInfo;
import ac.boar.anticheat.util.ReferencePopulator;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.block.BlockMappings;
import ac.boar.mappings.block.PropertyProvider;
import ac.boar.mappings.entity.EntityDefinition;
import ac.boar.mappings.entity.EntityType;
import ac.boar.mappings.item.Item;
import ac.boar.mappings.item.ItemMappings;
import ac.oomph.boarium.boar.blocks.BedrockBlock;
import ac.oomph.boarium.boar.blocks.BedrockBlockMappings;
import ac.oomph.boarium.boar.blocks.BedrockBlockTable;
import ac.oomph.boarium.boar.blocks.BedrockBlockUnion;
import ac.oomph.boarium.boar.blocks.BedrockPalette;
import ac.oomph.boarium.boar.blocks.BedrockProperties;
import ac.oomph.boarium.boar.blocks.BedrockState;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.cloudburstmc.protocol.common.DefinitionRegistry;

import java.util.Set;

/**
 * Boar's content for a Bedrock client: the vanilla tables of the client's version, and the custom content of the packets that start its game.
 * Block data comes from the Bedrock block table, entity data from {@link BedrockEntities} and item data from {@link BedrockItems}.
 */
public final class BedrockContentProvider implements ContentProvider<BedrockContentProvider.GameStart> {
    public static final BedrockContentProvider INSTANCE = new BedrockContentProvider();

    private BedrockContentProvider() {
    }

    /**
     * Loads the vanilla tables of a protocol, so that a bad one fails at start with its cause, not at a login.
     *
     * @return false when Boar has none for it
     */
    public static boolean load(int protocol) {
        if (BedrockBlockTable.forProtocol(protocol) == null) {
            return false;
        }
        BedrockBlockUnion.get().toShared(protocol, 0);
        BedrockItems.forProtocol(protocol);
        return true;
    }

    /**
     * The client's protocol, the StartGame it was sent, and the item registry of its first server.
     *
     * @param protocol the client's protocol, which picks the vanilla tables
     * @param startGame the StartGame the client was sent, which sets its block runtime IDs and adds the server's custom blocks
     * @param items the item definitions of the client's first server, which it keeps for its whole game
     */
    public record GameStart(int protocol, StartGamePacket startGame, DefinitionRegistry<ItemDefinition> items) {
    }

    // The caller must give the content's blocks to BedrockPalette.release once the player has left; players whose clients got the same StartGame share its palette.
    @Override
    public GameContent gameContent(GameStart start) {
        // GameMode::GameMode (0x109351210) picks the client's break messenger by this flag.
        GameContent.BreakMode breakMode = start.startGame().isServerAuthoritativeBlockBreaking() ? GameContent.BreakMode.SERVER_AUTHORITATIVE : GameContent.BreakMode.LEGACY;
        BlockMappingInfo blocks = BedrockPalette.mappingInfo(BedrockBlockTable.forProtocol(start.protocol()), start.startGame());
        return new GameContent(blocks, new BedrockGameItems(BedrockItems.forProtocol(start.protocol()), start.items(), blocks), breakMode);
    }

    @Override
    public BlockMappings loadBlockMappings() {
        return new BedrockBlockMappings(BedrockItems.ITEM_TO_BLOCK);
    }

    @Override
    public BlockStateFactory blockStateFactory() {
        return BedrockState.FACTORY;
    }

    @Override
    public PropertyProvider propertyProvider() {
        return BedrockProperties.INSTANCE;
    }

    @Override
    public ItemMappings loadItemMappings() {
        return BedrockItems.INSTANCE;
    }

    @Override
    public EffectProvider effectProvider() {
        return BedrockEffects.INSTANCE;
    }

    @Override
    public EnchantmentProvider enchantmentProvider() {
        return BedrockEnchantments.INSTANCE;
    }

    @Override
    public EntityDefinition entityDefinition(String identifier) {
        return BedrockEntities.definition(identifier);
    }

    @Override
    public void finalizeBlockMappings(ReferencePopulator<Block> populator) {
        BedrockBlock.populate(populator);
    }

    @Override
    public void finalizeItemMappings(ReferencePopulator<Item> populator) {
        BedrockItems.populate(populator);
    }

    @Override
    public void finalizeEntityMappings(ReferencePopulator<EntityType> typePopulator, ReferencePopulator<EntityDefinition> definitionPopulator) {
        final Set<String> unmatched = BedrockEntities.populate(typePopulator, definitionPopulator);
        if (!unmatched.isEmpty()) {
            Boar.getInstance().getPlatform().logger().info("Boar's entity references with no Bedrock entity, left empty: " + unmatched);
        }
    }
}

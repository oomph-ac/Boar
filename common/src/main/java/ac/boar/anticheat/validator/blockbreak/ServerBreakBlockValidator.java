package ac.boar.anticheat.validator.blockbreak;

import ac.boar.api.anticheat.annotations.CheckInfo;
import ac.boar.anticheat.check.api.BaseCheck;
import ac.boar.anticheat.data.BreakingData;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.block.BlockUtil;
import ac.boar.anticheat.util.math.Direction;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.PlayerActionType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.cloudburstmc.protocol.bedrock.data.PlayerActionType.*;

@CheckInfo(name = "Block Break")
public class ServerBreakBlockValidator extends BaseCheck {

    private final static List<PlayerActionType> ALLOWED_ACTIONS = List.of(
            START_BREAK,
            ABORT_BREAK,
            BLOCK_PREDICT_DESTROY,
            BLOCK_CONTINUE_DESTROY
    );

    private BreakingData breakingData;
    // The input that broke a block, by Boar's input count
    private long completedInput = -1;

    public ServerBreakBlockValidator(BoarPlayer player) {
        super(player);
    }

    public void handle(final PlayerAuthInputPacket packet) {
        if (!packet.getInputData().contains(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS)) {
            return;
        }

        final List<PlayerBlockActionData> validActions = new ArrayList<>();
        for (final PlayerBlockActionData action : packet.getPlayerActions()) {
            final PlayerActionType actionType = action.getAction();
            final int face = action.getFace();

            // TODO: see if we need to have any other actions pass through
            if (actionType == DROP_ITEM) {
                validActions.add(action);
                continue;
            } else if (actionType == ABORT_BREAK) {
                this.breakingData = null;
                validActions.add(action);
                continue;
            }

            // These action are shouldn't be process, and likely won't be process by Geyser anyway.
            if (!ALLOWED_ACTIONS.contains(actionType) || action.getBlockPosition() == null || !MathUtil.isValid(action.getBlockPosition())) {
                continue;
            }

            if (face < 0 || face >= Direction.VALUES.length) {
                continue;
            }

            final Vector3i blockPosition = action.getBlockPosition();

            if (blockPosition.distance(player.stateVector.position.toVector3i()) > 12) {
                player.ghostBlocks.restoreCorrectBlock(blockPosition);
                continue;
            }

            if (player.getWorldAccessor().isItemFrameAt(blockPosition)) {
                validActions.add(action);
                continue;
            }

            final BoarBlockState state = player.compensatedWorld.getBlockState(blockPosition, 0);
            if (!BlockUtil.determineCanBreak(player, state)) {
                continue;
            }

            // The client breaks one block in a tick: GameMode::continueDestroyBlock (0x10935305c) sets the progress to 0 when it completes.
            if (actionType == BLOCK_PREDICT_DESTROY && this.completedInput == player.tick) {
                player.ghostBlocks.restoreCorrectBlock(blockPosition);
                continue;
            }

            switch (actionType) {
                case START_BREAK, BLOCK_CONTINUE_DESTROY  -> {
                    if (this.breakingData == null) {
                        this.breakingData = new BreakingData(START_BREAK, action.getBlockPosition(), face);
//                        System.out.println("Start break: " + this.breakingData);
                    } else {
                        this.breakingData.setState(BLOCK_CONTINUE_DESTROY);
                    }

                    if (!Objects.equals(blockPosition, this.breakingData.getPosition())) {
                        player.ghostBlocks.restoreCorrectBlock(this.breakingData.getPosition());

                        this.breakingData = new BreakingData(START_BREAK, action.getBlockPosition(), face);
//                        System.out.println("Bedrock moment start break: " + this.breakingData);
                    }

                    // TODO: Properly implement breaking progress.
                    this.breakingData.setBreakingProcess(1F);
                }

                case BLOCK_PREDICT_DESTROY -> {
                    if (this.breakingData == null || !Objects.equals(blockPosition, this.breakingData.getPosition())) {
                        continue;
                    }

                    if (this.breakingData.getBreakingProcess() >= 1) {
//                        System.out.println("Finish break: " + this.breakingData);
                        player.compensatedWorld.updateBlock(breakingData.getPosition(), 0, player.gameContent.blocks().airId());
                        this.completedInput = player.tick;
                    } else {
                        continue;
                    }
                    this.breakingData = null;
                }
                default -> throw new IllegalStateException("Unexpected value: " + action);
            }

            validActions.add(action);
        }

        if (player.disableMitigations()) {
            return;
        }

        packet.getPlayerActions().clear();
        packet.getPlayerActions().addAll(validActions);

        if (packet.getPlayerActions().isEmpty()) {
            packet.getInputData().remove(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
        }
    }

    /**
     * The destroy transaction of a break, which the client sends in place of BLOCK_PREDICT_DESTROY without server authoritative block breaking (GameMode::destroyBlock).
     * It needs the same start, and Boar's world loses the block as with BLOCK_PREDICT_DESTROY. Returns false when it must not reach the server.
     */
    public boolean destroyBlock(final Vector3i position) {
        if (player.getWorldAccessor().isItemFrameAt(position)) {
            return true;
        }
        if (this.completedInput == player.tick || this.breakingData == null || !position.equals(this.breakingData.getPosition()) || this.breakingData.getBreakingProcess() < 1) {
            player.ghostBlocks.restoreCorrectBlock(position);
            return false;
        }
        player.compensatedWorld.updateBlock(position, 0, player.gameContent.blocks().airId());
        // The break goes on at the same block (GameMode::continueDestroyBlock keeps its position), for a block that comes back while the button is held.
        this.completedInput = player.tick;
        return true;
    }
}

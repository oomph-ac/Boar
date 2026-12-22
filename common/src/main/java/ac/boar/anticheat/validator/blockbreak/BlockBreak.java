package ac.boar.anticheat.validator.blockbreak;

import ac.boar.anticheat.ack.types.MobEffectAck;
import ac.boar.anticheat.check.api.BaseCheck;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.content.GameContent;
import ac.boar.anticheat.content.ItemComponents;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.entity.component.ActorHeadInWaterFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.vehicle.PositionPassenger;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.block.BlockUtil;
import ac.boar.anticheat.util.math.Direction;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.api.anticheat.annotations.CheckInfo;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Properties;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.PlayerActionType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction;
import org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.cloudburstmc.protocol.bedrock.data.PlayerActionType.*;

/**
 * The player's block breaking, with the break state the client's GameMode keeps: the block and the progress.
 * A break starts with START_BREAK, or with BLOCK_CONTINUE_DESTROY on another block, and completes with BLOCK_PREDICT_DESTROY or the destroy transaction, whatever break mode the client is in.
 */
@CheckInfo(name = "Block Break")
public class BlockBreak extends BaseCheck {
    private static final int EFFICIENCY = 15, AQUA_AFFINITY = 8;
    private static final List<PlayerActionType> KEPT_ACTIONS = List.of(START_BREAK, ABORT_BREAK, BLOCK_PREDICT_DESTROY, BLOCK_CONTINUE_DESTROY);
    // The distance from the eyes to the closest point of a block within which Boar keeps a block action and a break makes progress
    private static final float RANGE = 12;
    private static final long TICK_NS = 50_000_000L;
    // The most of the connection's jitter that the ticks of inputs Timer cancels take as tolerance
    private static final long MAX_CANCELLED_JITTER_NS = 250_000_000L;
    // The blocks whose Block::attack can fail on the client
    private static final Set<String> ATTACK_MAY_FAIL = Set.of("minecraft:redstone_ore", "minecraft:lit_redstone_ore", "minecraft:deepslate_redstone_ore",
            "minecraft:lit_deepslate_redstone_ore", "minecraft:lectern", "minecraft:dragon_egg", "minecraft:frame", "minecraft:glow_frame");
    // The inputs in which the client may act on a change before Boar has it. Boar takes a server's change at the client's answer to the check it sends in the same
    // batch, and the client answers that check before its next input.
    private static final int LATE_INPUTS = 2;
    // The most ticks of air in a dropped break whose state of the player Boar keeps
    private static final int MAX_DROPPED_AIR_TICKS = 100;
    // The inputs after a loading screen began in which Boar takes the player as on the ground while it has no chunk under the player
    private static final int LOADING_GROUND_INPUTS = 40;
    // How far below the player's feet a block of Boar's world counts as the ground in a loading screen
    private static final float GROUND_PROBE = 0.01F;
    // The inputs after the player leaves creative in which the client may still complete a break Boar has not seen: its first survival step comes once the 5 ticks of
    // the wait after its last creative break are over, and then the late inputs
    private static final int UNSEEN_BREAK_INPUTS = 5;
    // The wait after a break before the client moves on to another block while it holds the button
    private static final long BREAK_DELAY_NS = 250_000_000L;
    // The delay's 5 ticks, less one for a client tick that runs early
    private static final int BREAK_DELAY_TICKS = 4;
    private static final long MIN_ARRIVAL_TOLERANCE_NS = 100_000_000L;

    private Vector3i destroyBlockPos;
    // The block of a break the client may have where Boar has none
    private Vector3i droppedBlock;
    // The client ticks since that break may have started, as Boar counts the ticks of a break, and the arrival time of its start
    private int droppedTicks;
    private long droppedStartNs;
    // The progress of those ticks in which Boar had the block, each at the rate of its own tick, and the fastest of those rates
    private float droppedProgress, droppedMaxRate;
    // The state of the player in each of the other ticks, whose rates Boar takes once it has the block: at the end of that tick's input and of the one before
    private final List<Miner> droppedAirMiners = new ArrayList<>();
    // The state of the player at the end of the last input
    private Miner droppedLastMiner;
    // The state of the player in each of the last ticks of air that did not count, at the end of that tick's input and of the one before, which count once Boar gets
    // the block
    private final List<Miner> droppedWaitingMiners = new ArrayList<>();
    // The inputs since that break may have started, and whether the client may have had its block before Boar since then
    private int droppedInputs;
    private boolean droppedBlockMayBeAhead;
    // Whether the client may hold a break Boar has not seen, as after creative, where a held break moves to the next block with no message, and the last input in
    // which it may complete it
    private boolean mayHoldUnseenBreak;
    private long unseenBreakUntil;
    private boolean wasCreative;
    // The loading screens that began, as the player counts them, and the input in which Boar saw the last one begin
    private int loadingScreens;
    private long loadingScreenInput;
    // The eyes at the end of the last input, before a teleport Boar took since
    private Vec3 inputEndEyes;
    // The eyes at the start of this input and at the start of the last one, after a teleport Boar took before each
    private Vec3 inputStartEyes, lastInputStartEyes;
    // The actions of this input that Boar dropped as out of reach, to report at its end
    private final List<OutOfReach> outOfReach = new ArrayList<>();
    // The block of the last action Boar dropped as out of reach since the last start or move in reach, whose next completion Boar does not report as one with no break:
    // the client may have gone on with it
    private Vector3i outOfReachBlock;
    // Whether this input started or moved a break
    private boolean startedInInput;
    private BreakProgress progress;
    // When the progress started, by arrival time
    private long progressStartNs;

    // What the client may have read of the player in this input's tick: Boar's state at the end of the last input, and at the end of the one before, since the client's
    // tick reads the state before its own move and Boar does not know whether a tick's actions come in its own input. Kept only while a break goes on.
    private Miner miner, lastMiner;

    // The input whose completion Boar counts, by Boar's input count
    private long countedInput = -1;
    private boolean completed;
    // Whether the break of this input started with START_BREAK
    private boolean clicked;
    // Whether the tick of this input made a step
    private boolean stepped;
    // Whether this input carries a destroy transaction, which Boar takes after the input's actions
    private boolean destroyInInput;
    // The input of the tick of the last destroy transaction that came before its input, by Boar's input count
    private long earlyInput = -1;
    // The block of a destroy transaction that came before its input with no break, whose start that input must bring
    private Vector3i pendingBlock;

    // The last break that makes the client wait, by Boar's input count and arrival time, or -1
    private long delayedInput = -1;
    private long delayedArrivalNs;
    // The delay that an ABORT_BREAK of this input ended, and the block of that ABORT_BREAK
    private long abortedDelayedInput = -1;
    private Vector3i abortedBlock;
    // The inputs in a row in which the block of the break is air
    private int airInputs;
    // Whether the client may have waited out a delay at the block of the break since the break started
    private boolean mayHaveWaited;
    // Whether the progress started with a completion of its block
    private boolean brokeHere;

    public BlockBreak(final BoarPlayer player) {
        super(player);
    }

    public void handle(final PlayerAuthInputPacket packet) {
        this.beginInput();
        this.checkPendingStart(packet);
        final ItemUseTransaction use = packet.getItemUseTransaction();
        this.destroyInInput = use != null && use.getActionType() == 2 && packet.getInputData().contains(PlayerAuthInputData.PERFORM_ITEM_INTERACTION);
        if (!packet.getInputData().contains(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS)) {
            return;
        }

        final List<PlayerBlockActionData> validActions = new ArrayList<>();
        for (final PlayerBlockActionData action : packet.getPlayerActions()) {
            if (this.keeps(action, true)) {
                validActions.add(action);
            }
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

    // An action, which reaches the server or comes in an input that Timer cancels. Boar takes the action of a cancelled input but neither reports nor refuses it:
    // the server never gets it, and after a long stall Timer cancels the inputs of an honest client too.
    private boolean keeps(final PlayerBlockActionData action, final boolean reaches) {
        final PlayerActionType actionType = action.getAction();
        final int face = action.getFace();

        // TODO: see if we need to have any other actions pass through
        if (actionType == DROP_ITEM) {
            return true;
        } else if (actionType == ABORT_BREAK) {
            // GameMode::stopDestroyBlock (0x109353c34) also ends the delay.
            this.reset();
            this.droppedBlock = null;
            this.abortedDelayedInput = this.delayedInput;
            this.abortedBlock = action.getBlockPosition();
            this.delayedInput = -1;
            return true;
        }

        // These action are shouldn't be process, and likely won't be process by Geyser anyway.
        if (!KEPT_ACTIONS.contains(actionType) || action.getBlockPosition() == null || !MathUtil.isValid(action.getBlockPosition())) {
            return false;
        }

        final Vector3i blockPosition = action.getBlockPosition();
        // The client takes the face of each action from its hit, and acts only on a block in its pick range, so Boar keeps no break of a bad face, nor of a block beyond
        // its reach.
        if (face < 0 || face >= Direction.VALUES.length) {
            if (reaches) {
                this.fail(actionType + " with a bad face: face=" + face + " block=" + blockPosition);
            }
            return false;
        }
        if (!this.inRange(blockPosition)) {
            if (reaches) {
                player.ghostBlocks.restoreCorrectBlock(blockPosition);
                this.dropsOutOfReach(blockPosition, actionType + " out of reach: block=" + blockPosition);
            }
            return false;
        }
        // A start or move in reach is where the client's break is now, so it no longer goes on with one at a block Boar dropped as out of reach.
        if (actionType == START_BREAK || actionType == BLOCK_CONTINUE_DESTROY) {
            this.outOfReachBlock = null;
        }

        if (player.getWorldAccessor().isItemFrameAt(blockPosition)) {
            return true;
        }

        final BoarBlockState state = player.compensatedWorld.getBlockState(blockPosition, 0);
        // The client starts and moves a break on a block its item cannot mine as on any other, and its steps there add nothing (PlayerDestroy::getDestroyProgress
        // 0x1094bc23c) until the player holds an item that can. Boar drops the action but keeps the break.
        final boolean mines = BlockUtil.determineCanBreak(player, state);
        if (!mines && (actionType == BLOCK_PREDICT_DESTROY || state.isAir())) {
            return this.dropsBreak(actionType, blockPosition);
        }

        if (actionType == BLOCK_PREDICT_DESTROY) {
            return this.completes(blockPosition, "BLOCK_PREDICT_DESTROY", false);
        }
        // A BLOCK_CONTINUE_DESTROY on the block that breaks goes on with the break, also after the block broke and came back.
        if (actionType == BLOCK_CONTINUE_DESTROY && blockPosition.equals(this.destroyBlockPos)) {
            return mines;
        }
        // In legacy mode a move to another block is an ABORT_BREAK at the old block and a START_BREAK at the new one, in the same input
        // (ClientGameModeMessenger::sendChangeContinueDestroyBlock 0x1041dfd58), and a move keeps the delay. A server authoritative client sends a move as
        // BLOCK_CONTINUE_DESTROY, so there the two are a release and a press.
        final boolean legacyMove = actionType == START_BREAK && this.abortedDelayedInput >= 0 && player.gameContent.breakMode() == GameContent.BreakMode.LEGACY
                && !blockPosition.equals(this.abortedBlock);
        if (legacyMove) {
            this.delayedInput = this.abortedDelayedInput;
            this.abortedDelayedInput = -1;
        }
        // GameMode::continueDestroyBlock waits for the delay before it moves to another block (0x109353204); startDestroyBlock does not.
        final boolean move = actionType == BLOCK_CONTINUE_DESTROY || legacyMove;
        if (reaches && move && this.inDelay()) {
            this.fail(actionType + " in the break delay: inputs=" + (player.tick - this.delayedInput) + " ms="
                    + (player.inputArrivalNs - this.delayedArrivalNs) / 1_000_000L + " block=" + blockPosition);
            if (!player.disableMitigations()) {
                player.ghostBlocks.restoreCorrectBlock(blockPosition);
                this.keepsDropped(blockPosition, 0, 0, 0, player.inputArrivalNs);
                return false;
            }
        }
        return this.starts(blockPosition, actionType == START_BREAK, move) && mines;
    }

    // Drops this action, and keeps its block when it starts a break
    private boolean dropsBreak(final PlayerActionType actionType, final Vector3i position) {
        if (actionType == START_BREAK || actionType == BLOCK_CONTINUE_DESTROY) {
            this.keepsDropped(position, 0, 0, 0, player.inputArrivalNs);
        }
        return false;
    }

    // Keeps this action, which Boar drops as out of reach, to report at the end of the input: outside creative, and unless Boar holds the player as a rider with no
    // vehicle to move it. The creative pick range is 12.0 (GameMode::getPickRange 0x1093574e4), as far as RANGE, which leaves no margin for eyes of Boar's that differ
    // from the client's; the survival one is at most 6.7. A rider Boar holds where it was may be wherever its vehicle took it.
    private void dropsOutOfReach(final Vector3i position, final String message) {
        this.outOfReachBlock = position;
        if (player.actorGameType.gameType != GameType.CREATIVE && !this.holdsRider()) {
            this.outOfReach.add(new OutOfReach(position, message));
        }
    }

    // Whether Boar holds a rider where it was, with no vehicle to move it
    private boolean holdsRider() {
        return player.getVehicleData() != null && player.getVehicleData().needsVehicleRestart;
    }

    // Keeps this block as one whose break the client may have where Boar has none, with this progress and fastest rate from a start this many ticks ago. Another drop
    // at the same block keeps the earlier start.
    private void keepsDropped(final Vector3i position, final float progress, final float maxRate, final int ticks, final long startNs) {
        if (position.equals(this.droppedBlock)) {
            return;
        }
        this.droppedBlock = position;
        this.droppedProgress = progress;
        this.droppedMaxRate = maxRate;
        this.droppedTicks = ticks;
        this.droppedStartNs = startNs;
        this.droppedAirMiners.clear();
        this.droppedWaitingMiners.clear();
        this.droppedLastMiner = this.miner();
        this.droppedInputs = 0;
        this.droppedBlockMayBeAhead = false;
    }

    // Counts this tick toward the dropped break, at the rate of its own tick as for a break, which is 0 out of range. While its block is air in Boar's world, the client
    // can have mined it only if it had the block first. A block that Boar gets now was the client's for at most the LATE_INPUTS before, and those ticks count now. The
    // other ticks of air count only in the LATE_INPUTS after the drop, or while the client's own placement, which no answer brings to Boar, may be there.
    private void countDroppedTick() {
        final Miner miner = this.miner(), lastMiner = this.droppedLastMiner;
        this.droppedLastMiner = miner;
        this.droppedInputs++;
        this.droppedBlockMayBeAhead |= player.ghostBlocks.isUnansweredPlacement(this.droppedBlock);
        final BoarBlockState state = player.compensatedWorld.getBlockState(this.droppedBlock, 0);
        if (!state.isAir()) {
            for (int i = 0; i < this.droppedWaitingMiners.size(); i += 2) {
                this.countAirTick(this.droppedWaitingMiners.get(i), this.droppedWaitingMiners.get(i + 1));
            }
            this.droppedWaitingMiners.clear();
            final float rate = Math.max(rate(player, state, this.droppedBlock, miner), rate(player, state, this.droppedBlock, lastMiner));
            this.droppedProgress += rate;
            this.droppedMaxRate = Math.max(this.droppedMaxRate, rate);
            this.droppedTicks++;
        } else if (this.droppedBlockMayBeAhead || this.droppedInputs <= LATE_INPUTS) {
            this.countAirTick(miner, lastMiner);
        } else {
            this.droppedWaitingMiners.add(miner);
            this.droppedWaitingMiners.add(lastMiner);
            if (this.droppedWaitingMiners.size() > 2 * LATE_INPUTS) {
                this.droppedWaitingMiners.subList(0, 2).clear();
            }
        }
    }

    // Counts a tick of air, whose rate Boar takes once it has the block
    private void countAirTick(final Miner miner, final Miner lastMiner) {
        if (this.droppedAirMiners.size() < 2 * MAX_DROPPED_AIR_TICKS) {
            this.droppedAirMiners.add(miner);
            this.droppedAirMiners.add(lastMiner);
            this.droppedTicks++;
        }
    }

    // A start, or a move of the break to another block. Neither adds progress: GameMode::startDestroyBlock (0x109352568) and a move in continueDestroyBlock (0x109353244)
    // set the time of the last step to the time of this tick.
    // A start or move at the block of a dropped break goes on with that break.
    private boolean starts(final Vector3i position, final boolean click, final boolean move) {
        this.clicked = click;
        this.startedInInput = true;
        if (this.destroyBlockPos != null && !this.destroyBlockPos.equals(position)) {
            player.ghostBlocks.restoreCorrectBlock(this.destroyBlockPos);
        }
        if (this.progress == null || !position.equals(this.destroyBlockPos)) {
            final boolean dropped = position.equals(this.droppedBlock);
            this.destroyBlockPos = position;
            this.airInputs = 0;
            this.newProgress(!move, false);
            if (this.miner == null) {
                this.miner = this.miner();
            }
            if (dropped) {
                this.coversDroppedBreak();
            }
        } else {
            // GameMode::startDestroyBlock keeps the progress of the same block.
            this.progress.restart(this.stepped, this.attackMayFail(position));
        }
        this.droppedBlock = null;
        return true;
    }

    // The break at the dropped block as if it started when Boar dropped it, with the progress of each tick since then
    private void coversDroppedBreak() {
        final BoarBlockState state = player.compensatedWorld.getBlockState(this.destroyBlockPos, 0);
        float progress = this.droppedProgress, maxRate = this.droppedMaxRate;
        for (int i = 0; i < this.droppedAirMiners.size(); i += 2) {
            final float rate = Math.max(rate(player, state, this.destroyBlockPos, this.droppedAirMiners.get(i)), rate(player, state, this.destroyBlockPos, this.droppedAirMiners.get(i + 1)));
            progress += rate;
            maxRate = Math.max(maxRate, rate);
        }
        // While the client may still be in the delay, each tick counts at least at the rate of this one.
        if (this.mayBeInDelay()) {
            final float rate = this.rate();
            progress = Math.max(progress, rate * this.droppedTicks);
            maxRate = Math.max(maxRate, rate);
        }
        this.progress.cover(progress, maxRate, this.droppedTicks);
        this.progressStartNs = this.droppedStartNs;
        this.mayHaveWaited = true;
    }

    // Whether Block::attack may fail on a click on this block: RedStoneOreBlock::attack (0x109d33544), LecternBlock::attack (0x109cf2758), DragonEggBlock::attack
    // (0x109caa488) and ItemFrameBlock::attack (0x109ce1b00) can. Boar does not know it for a custom block.
    private boolean attackMayFail(final Vector3i position) {
        final BoarBlockState state = player.compensatedWorld.getBlockState(position, 0);
        if (!state.isVanilla() || !state.hasBedrockMining(player)) {
            return true;
        }
        final String name = state.name(player);
        return name == null || ATTACK_MAY_FAIL.contains(name);
    }

    /**
     * The destroy transaction of a break, which the client sends in place of BLOCK_PREDICT_DESTROY without server authoritative block breaking. It comes in the input of
     * its tick, or on its own before that input when the input already has a transaction (ClientGameModeMessenger::sendTryDestroyBlock 0x1041df888).
     * Returns false when it must not reach the server.
     */
    public boolean destroyBlock(final Vector3i position) {
        final boolean inInput = this.destroyInInput;
        this.destroyInInput = false;
        if (player.getWorldAccessor().isItemFrameAt(position)) {
            return true;
        }
        if (inInput) {
            return this.completes(position, "destroy transaction", false);
        }
        // With server authoritative block breaking BLOCK_PREDICT_DESTROY is the completion, and the client sends no transaction on its own.
        if (player.gameContent.breakMode() == GameContent.BreakMode.SERVER_AUTHORITATIVE) {
            this.fail("destroy transaction before its input with server authoritative block breaking: block=" + position);
            return this.refuse(position);
        }
        return this.completes(position, "destroy transaction before its input", true);
    }

    // The input after a destroy transaction that Boar took for a break that had not started, which must bring the start of that break
    private void checkPendingStart(final PlayerAuthInputPacket packet) {
        if (this.pendingBlock == null) {
            return;
        }
        final Vector3i block = this.pendingBlock;
        this.pendingBlock = null;
        if (packet.getInputData().contains(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS)) {
            for (final PlayerBlockActionData action : packet.getPlayerActions()) {
                if ((action.getAction() == START_BREAK || action.getAction() == BLOCK_CONTINUE_DESTROY) && block.equals(action.getBlockPosition())) {
                    return;
                }
            }
        }
        this.fail("destroy transaction with no break of the block in the next input: block=" + block);
    }

    // A completion of the block that breaks, which the client makes one of in a tick. Boar's world loses the block of each completion that reaches the server.
    // As in GameMode::continueDestroyBlock (0x10935305c), the break then goes on at the same block with no progress, for a block that comes back while the button is held.
    // A destroy transaction before its input comes before the step and the actions of its tick.
    private boolean completes(final Vector3i position, final String path, final boolean early) {
        final boolean second = early ? this.earlyInput == player.tick + 1 : this.completed;
        if (early) {
            this.earlyInput = player.tick + 1;
        } else {
            this.completed = true;
        }
        final boolean creative = player.actorGameType.gameType == GameType.CREATIVE;
        final boolean unseen = this.mayHoldUnseenBreak && !second;
        if (!second) {
            this.mayHoldUnseenBreak = false;
        }
        boolean startsNext = false;
        if (!second && !position.equals(this.destroyBlockPos) && this.keepsBreakOf(position)) {
            if (early && !creative && this.breaksAtStart(position, this.miner())) {
                // GameMode::startDestroyBlock (0x109352568) puts its START_BREAK in the input of its tick and then breaks a block of no hardness at once, also while
                // the client waits after a break, so the transaction of that break comes before its start. Boar takes the start now, and
                // reports the transaction when the input does not bring it.
                startsNext = true;
                this.pendingBlock = position;
                this.starts(position, true, false);
            } else if (creative || unseen || position.equals(this.droppedBlock)) {
                // In creative GameMode::continueDestroyBlock moves a held break to the next block with no message, and in legacy mode the message before its completion
                // is empty too (ClientGameModeMessenger's slot at +0x40, 0x1041dfeb0). So may the client have moved its break to this block before it left creative.
                // A completion at the block of a dropped break goes on with that break.
                this.starts(position, false, true);
            }
        }
        if (second) {
            this.fail(path + " after another completion in the same input: block=" + position);
        } else if (!position.equals(this.destroyBlockPos) && !creative && !position.equals(this.outOfReachBlock)
                && BlockUtil.determineCanBreak(player, player.compensatedWorld.getBlockState(position, 0))) {
            this.fail(path + " with no break of the block: block=" + position);
        }
        if (position.equals(this.outOfReachBlock)) {
            this.outOfReachBlock = null;
        }
        if (second || !position.equals(this.destroyBlockPos)) {
            return this.refuse(position);
        }
        final boolean instant = startsNext || this.breaksAtStart(position);
        final float lastRate = early ? this.nextRate() : this.progress.lastRate();
        final boolean done = early ? this.progress.completesAfterStep(lastRate, this.mayHaveWaited && this.mayBeInDelay()) : this.progress.completes();
        if (!creative && !unseen && !instant && !done) {
            this.fail(path + " too early: progress=" + this.progress.progress() + " ticks=" + this.progress.steps() + " block=" + position);
            this.newProgress(true, true);
            return this.refuse(position);
        }
        // The client shows air where the server may keep the block, so Boar keeps the gaps of breaks the server refused within the ghost block limit.
        if (player.ghostBlocks.exceedsRefusedBreaks() && !player.disableMitigations()) {
            this.newProgress(true, true);
            player.ghostBlocks.restoreCorrectBlock(position);
            return false;
        }
        // The client waits after a break at less than a full step, and after a click on a block of no hardness: continueDestroyBlock and startDestroyBlock set the end
        // of the wait (GameMode +0x90) from its length (+0xa0). Creative breaks wait too, but not while the player moves, so Boar skips them.
        if (!creative && (instant || lastRate < BreakProgress.COMPLETE)) {
            this.delayedInput = early ? player.tick + 1 : player.tick;
            this.delayedArrivalNs = early ? System.nanoTime() : player.inputArrivalNs;
        } else {
            this.delayedInput = -1;
        }
        this.droppedBlock = null;
        this.breakInWorld(position);
        this.newProgress(true, true);
        return true;
    }

    // A completion Boar refuses. With mitigations off it still reaches the server, so Boar's world loses the block as for an accepted break.
    private boolean refuse(final Vector3i position) {
        if (player.disableMitigations()) {
            this.breakInWorld(position);
            return true;
        }
        player.ghostBlocks.restoreCorrectBlock(position);
        return false;
    }

    private void breakInWorld(final Vector3i position) {
        player.ghostBlocks.onClientBreak(position, player.compensatedWorld.getRawBlockAt(position.getX(), position.getY(), position.getZ(), 0));
        player.compensatedWorld.updateBlock(position, 0, player.gameContent.blocks().airId());
    }

    // GameMode::startDestroyBlock (0x109352568) breaks the block in the tick of the click, with no step, when its hardness is 0 or less and getDestroyProgress, which
    // has no second Mining Fatigue, gives a full step.
    private boolean breaksAtStart(final Vector3i position) {
        return this.clicked && this.progress.steps() == 0 && this.breaksAtStart(position, this.miner);
    }

    // Whether a click with this state of the player breaks the block at once
    private boolean breaksAtStart(final Vector3i position, final Miner miner) {
        final BoarBlockState state = player.compensatedWorld.getBlockState(position, 0);
        if (!state.hasBedrockMining(player)) {
            return true;
        }
        for (final Tool tool : miner.held) {
            // The hardness of the block (Block +0xb4), not its time for the held item
            final float hardness = state.isVanilla() ? state.destroyTime(player, tool.data) : state.destroyTime();
            if (tool.unknown || hardness <= 0 && PlayerDestroy.getDestroyProgress(target(player, state, tool), destroyMiner(tool, miner)) >= BreakProgress.COMPLETE) {
                return true;
            }
        }
        return false;
    }

    // Whether the client is surely still in the delay of the last break. The arrival times have the connection's jitter as tolerance, so a lag spike that brings
    // the inputs of the delay at once counts by its inputs.
    private boolean inDelay() {
        if (this.delayedInput < 0 || player.actorGameType.gameType == GameType.CREATIVE) {
            return false;
        }
        final long tolerance = Math.max(MIN_ARRIVAL_TOLERANCE_NS, player.followerArrivalClock.jitterNs());
        return player.tick - this.delayedInput < BREAK_DELAY_TICKS && player.inputArrivalNs - this.delayedArrivalNs < BREAK_DELAY_NS - tolerance;
    }

    // Whether the client may still be in the delay of the last break: within its ticks, one more for a client tick that runs late, or within its time.
    private boolean mayBeInDelay() {
        if (this.delayedInput < 0 || player.actorGameType.gameType == GameType.CREATIVE) {
            return false;
        }
        return player.tick - this.delayedInput <= BREAK_DELAY_TICKS + 1 || player.inputArrivalNs - this.delayedArrivalNs < BREAK_DELAY_NS + MIN_ARRIVAL_TOLERANCE_NS;
    }

    // Once per input, before its actions: the step of this input's tick for the block that breaks. GameMode::continueDestroyBlock (0x10935305c) makes no step while the
    // block is air or while it waits after a break, and the step after that covers each tick since its last one at the rate of its own tick. Where the wait may have
    // ended, Boar takes the larger of a step of this tick and that one step, for a break that started with a completion or a click: a move waits for the end of the
    // delay first.
    private void beginInput() {
        this.beginInput(false);
    }

    // As above, for an input that Timer cancels when cancelled, whose tick counts only within the wall time (onCancelledInput)
    private void beginInput(final boolean cancelled) {
        if (this.countedInput == player.tick) {
            return;
        }
        this.countedInput = player.tick;
        this.lastInputStartEyes = this.inputStartEyes;
        this.inputStartEyes = this.eyes();
        if (player.loadingScreens != this.loadingScreens) {
            this.loadingScreens = player.loadingScreens;
            this.loadingScreenInput = player.tick;
        }
        final boolean creative = player.actorGameType.gameType == GameType.CREATIVE;
        if (this.wasCreative && !creative) {
            this.mayHoldUnseenBreak = true;
            this.unseenBreakUntil = player.tick + UNSEEN_BREAK_INPUTS + LATE_INPUTS;
        }
        this.wasCreative = creative;
        if (this.startedInInput || player.tick > this.unseenBreakUntil) {
            this.mayHoldUnseenBreak = false;
        }
        this.startedInInput = false;
        if (this.droppedBlock != null && (!cancelled || this.withinWallTime(this.droppedTicks, this.droppedStartNs))) {
            this.countDroppedTick();
        }
        // A destroy transaction that came before this input is the completion of its tick.
        this.completed = this.earlyInput == player.tick;
        this.clicked = this.stepped = false;
        this.abortedDelayedInput = -1;
        this.abortedBlock = null;
        if (this.progress == null) {
            this.miner = this.lastMiner = null;
            return;
        }
        this.lastMiner = this.miner;
        this.miner = this.miner();
        if (cancelled && !this.withinWallTime(this.progress.ticks(), this.progressStartNs)) {
            return;
        }
        if (player.compensatedWorld.getBlockState(this.destroyBlockPos, 0).isAir()) {
            // The client ends a break whose block is gone once its ray hits nothing (ClientInstance::stopDestroying 0x101f8b948) or another block, which it moves to
            // once the delay is over. One input of tolerance, for the input that comes with the block's removal. A block that went away during its break may still
            // be there for the client, which then goes on with the break, also in the ticks Boar had air there.
            if (++this.airInputs > 1 && !this.mayBeInDelay()) {
                if (!this.brokeHere) {
                    this.keepsDropped(this.destroyBlockPos, this.progress.progress() + this.airInputs * this.progress.maxRate(), this.progress.maxRate(), this.progress.ticks() + 1,
                            this.progressStartNs);
                }
                this.reset();
                return;
            }
            this.progress.skip();
            return;
        }
        this.airInputs = 0;
        if (this.inDelay()) {
            this.progress.skip();
        } else {
            this.progress.step(this.rate(), this.mayHaveWaited && this.mayBeInDelay());
            this.stepped = true;
        }
    }

    private void newProgress(final boolean mayWait, final boolean broke) {
        this.progress = new BreakProgress();
        this.progressStartNs = player.inputArrivalNs;
        this.mayHaveWaited = mayWait;
        this.brokeHere = broke;
    }

    /**
     * An input that Timer cancels, which is a tick of the client's too. A cheat can send extra inputs for Timer to cancel, so its step counts only while the ticks of the
     * break stay within the wall time since it started, with one tick and the connection's jitter as tolerance, for a start that reached Boar late. A cheat can make the
     * jitter as large as it likes, so the jitter counts up to 5 ticks.
     * The client still made the start or move of the input, so Boar takes it, but not the completion, which the server never gets. A destroy transaction that came
     * before the input did reach the server, so the input must still bring the start of its break.
     */
    public void onCancelledInput(final PlayerAuthInputPacket packet) {
        this.beginInput(true);
        this.checkPendingStart(packet);
        if (!packet.getInputData().contains(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS)) {
            return;
        }
        for (final PlayerBlockActionData action : packet.getPlayerActions()) {
            if (action.getAction() != BLOCK_PREDICT_DESTROY) {
                this.keeps(action, false);
            }
        }
    }

    // Whether these ticks since this arrival time stay within the wall time since then, with one tick and the connection's jitter as tolerance
    private boolean withinWallTime(final int ticks, final long startNs) {
        final long tolerance = 1 + Math.min(player.followerArrivalClock.jitterNs(), MAX_CANCELLED_JITTER_NS) / TICK_NS;
        return ticks < (player.inputArrivalNs - startNs) / TICK_NS + tolerance;
    }

    // Whether Boar would keep a break of this block
    private boolean keepsBreakOf(final Vector3i position) {
        return this.inRange(position) && BlockUtil.determineCanBreak(player, player.compensatedWorld.getBlockState(position, 0));
    }

    // Whether the block is in range of the eyes now, at the end of the last input, or at its start, the one measure of range for an action. The client picks its block
    // in each frame from a camera between the ends of its last two ticks (HitDetectSystem::evaluate 0x10301acd4) and acts on that hit in its tick, so in the tick after
    // a teleport it may act on a block it picked where it was. A teleport also moves the camera's start (Actor::teleportTo 0x108cd5d24 sets the previous position), so the
    // start of the last input, after any teleport, stands for the end of the one before.
    private boolean inRange(final Vector3i position) {
        return inRange(position, this.eyes()) || this.inputEndEyes != null && inRange(position, this.inputEndEyes)
                || this.lastInputStartEyes != null && inRange(position, this.lastInputStartEyes);
    }

    // At the end of each input, after its move: reports each action of the input that Boar dropped as out of reach whose block is out of range of the eyes after the
    // move too. The client may have picked a block from where the move took it.
    public void endInput() {
        this.inputEndEyes = this.eyes();
        if (!this.holdsRider()) {
            for (final OutOfReach action : this.outOfReach) {
                if (!inRange(action.block(), this.inputEndEyes)) {
                    this.fail(action.message());
                }
            }
        }
        this.outOfReach.clear();
    }

    private static boolean inRange(final Vector3i position, final Vec3 eyes) {
        return eyes.distanceTo(closestPoint(position, eyes)) <= RANGE;
    }

    private Vec3 eyes() {
        return PositionPassenger.eyes(player);
    }

    private void reset() {
        this.destroyBlockPos = null;
        this.progress = null;
        this.airInputs = 0;
    }

    // The larger of the block's rates with the two states the client may have read
    private float rate() {
        return this.rate(this.miner, this.lastMiner);
    }

    // The same for the client's next tick, which reads Boar's state of the player now or at the end of the last input
    private float nextRate() {
        return this.rate(this.miner(), this.miner);
    }

    private float rate(final Miner miner, final Miner lastMiner) {
        final BoarBlockState state = player.compensatedWorld.getBlockState(this.destroyBlockPos, 0);
        float rate = rate(player, state, this.destroyBlockPos, miner);
        if (lastMiner != null) {
            rate = Math.max(rate, rate(player, state, this.destroyBlockPos, lastMiner));
        }
        return rate;
    }

    // 0 while the block is out of range of the eyes. Where Boar does not have what the client reads, a full step: for an item Boar lost track of, a custom item whose
    // components Boar does not have, and a block whose Bedrock mining Boar does not have.
    static float rate(final BoarPlayer player, final BoarBlockState state, final Vector3i position, final Miner miner) {
        if (!inRange(position, miner.eyes)) {
            return 0;
        }
        if (!state.hasBedrockMining(player)) {
            return 1;
        }
        float rate = 0;
        for (final Tool tool : miner.held) {
            if (tool.unknown) {
                return 1;
            }
            rate = Math.max(rate, PlayerDestroy.getDestroyRate(target(player, state, tool), destroyMiner(tool, miner)));
        }
        return rate;
    }

    private static PlayerDestroy.Target target(final BoarPlayer player, final BoarBlockState state, final Tool tool) {
        return new PlayerDestroy.Target(state.destroyTime(player, tool.data), state.name(player), state.tags(player), state.requiresCorrectToolForDrops(player));
    }

    private static PlayerDestroy.Miner destroyMiner(final Tool tool, final Miner miner) {
        return new PlayerDestroy.Miner(tool.item, tool.components, tool.efficiency, miner.speedEffect, miner.fatigue, miner.slowedOffGround, miner.underWater);
    }

    // Boar's state of the player as GameMode::getDestroyRate reads it
    private Miner miner() {
        final CompensatedInventory inventory = player.compensatedInventory;
        final int slot = inventory.heldItemSlot;
        // The server's item and the one a request of the client put in the slot before the server answered: the rate takes the faster of the two.
        final ItemData backing = inventory.inventoryContainer.getBacking(slot).getData(), predicted = inventory.inventoryContainer.get(slot).getData();
        final List<Tool> held = backing == predicted ? List.of(this.tool(backing)) : List.of(this.tool(backing), this.tool(predicted));
        // EnchantUtils::getRandomItemWith (0x1096c3f9c) looks for Aqua Affinity on any armor piece.
        boolean aquaAffinity = false;
        for (int i = 0; i < 4; i++) {
            aquaAffinity |= enchantLevel(inventory.armorContainer.getBacking(i).getData(), AQUA_AFFINITY) > 0 || enchantLevel(inventory.armorContainer.get(i).getData(), AQUA_AFFINITY) > 0;
        }
        final boolean flying = player.abilities.isFlying() || player.abilities.isWasFlying();
        final boolean slowedOffGround = player.getVehicleData() != null || !flying && this.offGround();
        return new Miner(this.eyes(), held, Math.max(this.fastestLevel(Effect.HASTE, true), this.fastestLevel(Effect.CONDUIT_POWER, true)),
                this.fastestLevel(Effect.MINING_FATIGUE, false), slowedOffGround, !aquaAffinity && this.headInWater());
    }

    // Whether the player is off the ground. In a loading screen Boar runs no move of the player, so its ground flag stays as it was. There, until Boar has the chunk
    // under the player, for at most LOADING_GROUND_INPUTS after the screen began, Boar does not know the client's flag, and the rate takes the faster one, on the
    // ground. Once Boar has that chunk, the player is on the ground with a block of Boar's world right under its feet, other than one its box is already in.
    private boolean offGround() {
        if (player.inLoadingScreen) {
            final Vec3 position = player.stateVector.position;
            if (player.compensatedWorld.isChunkLoadedAt(position.x, position.z)) {
                final Box box = player.aabbShape.boundingBox;
                final Box inside = box.withMinY(box.minY + GROUND_PROBE);
                for (final Box block : player.compensatedWorld.collectColliders(List.of(), box.withMaxY(box.minY).withMinY(box.minY - GROUND_PROBE))) {
                    if (!block.intersects(inside)) {
                        return false;
                    }
                }
                return true;
            }
            if (player.tick - this.loadingScreenInput <= LOADING_GROUND_INPUTS) {
                return false;
            }
        }
        return !player.entityContext.hasComponent(OnGroundFlagComponent.TYPE);
    }

    private Tool tool(final ItemData data) {
        final boolean unknown = UnknownItem.is(data);
        final String item = unknown || ItemTransactionValidator.isEmpty(data) || data.getDefinition() == null ? null : data.getDefinition().getIdentifier();
        final ItemComponents components = item == null ? null : player.gameContent.items().components(item);
        // A custom item whose components Boar does not have may be any digger.
        final boolean unknownCustom = item != null && !item.startsWith("minecraft:") && components == null;
        return new Tool(data, unknown || unknownCustom, item, components, enchantLevel(data, EFFICIENCY));
    }

    // The level of a Bedrock enchantment ID on an item, the highest of its entries. The client reads these fixed IDs itself (EnchantUtils::getEnchantLevel 0x1096c6304),
    // so Boar does not need the platform's names for them.
    static int enchantLevel(final ItemData item, final int id) {
        if (item == null || item.getTag() == null) {
            return 0;
        }
        int level = 0;
        for (final NbtMap enchantment : item.getTag().getList("ench", NbtType.COMPOUND)) {
            if (enchantment.containsKey("id") && enchantment.containsKey("lvl") && enchantment.getShort("id") == id) {
                level = Math.max(level, enchantment.getShort("lvl"));
            }
        }
        return level;
    }

    // Actor::isUnderLiquid (0x108ccb0e8) asks for water on the block layer itself, so a waterlogged block does not count. The head-in-water flag comes from the position
    // an input earlier, so the head must also be under the surface now (UnderWaterSensingSystem::doUnderWaterSensing).
    private boolean headInWater() {
        if (!player.entityContext.hasComponent(ActorHeadInWaterFlagComponent.TYPE)) {
            return false;
        }
        final float headY = player.judged().nativeOriginY() - player.headSampleOffsetY;
        final int y = GenericMath.floor(headY);
        final Vec3 feet = PositionPassenger.feet(player);
        final BoarBlockState block = player.compensatedWorld.getBlockState(GenericMath.floor(feet.x), y, GenericMath.floor(feet.z), 0);
        if (!block.is(Blocks.WATER)) {
            return false;
        }
        final int depth = block.get(Properties.LEVEL);
        final int n = depth < 8 ? depth + 1 : 1;
        return headY < y + 1 - (n / 9.0F - 0.11111111F);
    }

    // The level of an effect, its amplifier plus 1, or 0 without it. Of that and the changes the client may already have, the one that breaks the fastest.
    private int fastestLevel(final Effect effect, final boolean speedsUp) {
        final StatusEffect status = player.getEffect(effect);
        int level = status == null ? 0 : status.getAmplifier() + 1;
        for (final MobEffectAck change : player.mobEffects.unacknowledgedBreakEffects) {
            if (change.effect() == effect) {
                final int changed = change.event() == MobEffectPacket.Event.REMOVE ? 0 : change.amplifier() + 1;
                level = speedsUp ? Math.max(level, changed) : Math.min(level, changed);
            }
        }
        return level;
    }

    private static Vec3 closestPoint(final Vector3i block, final Vec3 point) {
        return new Vec3(MathUtil.clamp(point.x, block.getX(), block.getX() + 1), MathUtil.clamp(point.y, block.getY(), block.getY() + 1), MathUtil.clamp(point.z, block.getZ(), block.getZ() + 1));
    }

    private record OutOfReach(Vector3i block, String message) {
    }

    record Miner(Vec3 eyes, List<Tool> held, int speedEffect, int fatigue, boolean slowedOffGround, boolean underWater) {
    }

    // A held item, with what the break reads of it. An unknown item may be any item.
    record Tool(ItemData data, boolean unknown, String item, ItemComponents components, int efficiency) {
    }
}

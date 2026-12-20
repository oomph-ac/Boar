package ac.boar.anticheat.check.impl.reach;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.check.api.BaseCheck;
import ac.boar.anticheat.check.api.impl.PacketCheck;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.prediction.vehicle.PositionPassenger;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.Pair;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.ReachUtil;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.api.anticheat.annotations.CheckInfo;
import ac.boar.api.anticheat.annotations.Experimental;
import ac.boar.protocol.BoarPacketContext;
import io.netty.util.ReferenceCountUtil;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.packet.InteractPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;

import java.util.ArrayList;
import java.util.List;


@Experimental
@CheckInfo(name = "Reach")
public final class Reach extends BaseCheck implements PacketCheck {

    private static final int CORRECTION_MITIGATION_ONLY_TICKS = 20;
    private static final int MAX_PENDING_ATTACKS = 2;
    // The first attacks of one input are checked against where the client can show the target, later ones only against the target's moves, for the first
    // such attack on each of at most MAX_MOVES_CHECKS targets with moves, so a flood of attacks costs little.
    private static final int MAX_SHOWN_ATTACKS = MAX_PENDING_ATTACKS + 2;
    private static final int MAX_MOVES_CHECKS = 8;

    private final List<PendingAttack> pending = new ArrayList<>();
    private int attacksThisInput, movesChecksThisInput;
    private float buffer = 0f;

    public Reach(BoarPlayer player) {
        super(player);
    }

    @Override
    public boolean readsOnly() {
        return true;
    }

    @Override
    public void onPacketReceived(final BoarPacketContext context) {
        // The legacy InteractPacket.DAMAGE path is no longer used by the client for attacks.
        // Suppress it so a spoofed one cannot bypass the deferred reach check below.
        if (context.packet() instanceof InteractPacket interact && interact.getAction() == InteractPacket.Action.DAMAGE) {
            this.cancel(context);
            return;
        }

        if (!(context.packet() instanceof InventoryTransactionPacket packet)
                || packet.getActionType() != 1
                || packet.getTransactionType() != InventoryTransactionType.ITEM_USE_ON_ENTITY) {
            return;
        }

        // Holding an attack that a step refused would send it to the server at the next input.
        if (context.cancelledByStep()) {
            return;
        }

        final EntityCache entity = player.compensatedWorld.getEntity(packet.getRuntimeEntityId());
        // TODO: vehicle reach handling. For now we don't have the data to validate, so let the
        // attack through unchanged rather than guess.
        if (entity == null || entity.isInVehicle()) {
            return;
        }

        if (player.actorGameType.gameType == GameType.CREATIVE || player.actorGameType.gameType == GameType.SPECTATOR) {
            return;
        }

        final boolean invalidTouchRotation = player.inputMode == InputMode.TOUCH && MathUtil.wrapDegrees(Math.abs(player.actorRotation.yaw - player.interactRotation.getY())) > 90;
        if (invalidTouchRotation) {
            this.fail("invalid touch rotation, yaw=" + player.actorRotation.yaw + ", interactYaw=" + player.interactRotation.getY());
            if (!player.disableMitigations()) {
                this.cancel(context);
                return;
            }
        }

        this.cancel(context);
        ReferenceCountUtil.retain(packet);
        if (this.pending.size() == MAX_PENDING_ATTACKS) {
            // A third attack before the next input: the oldest is checked now, with the look of the last input, and never sent on with mitigations on.
            final PendingAttack evicted = this.pending.removeFirst();
            this.check(evicted, Boar.getConfig().toleranceReach());
            this.resolveInvalid(evicted);
        }
        EntityCache.Shown shown = null;
        if (this.attacksThisInput++ < MAX_SHOWN_ATTACKS) {
            shown = entity.shown();
        } else if (this.movesChecksThisInput < MAX_MOVES_CHECKS && (shown = entity.shownMovesOnce()) != null && shown.moves() != null) {
            this.movesChecksThisInput++;
        }
        final MovingBody body = player.judged();
        this.pending.add(new PendingAttack(
                packet,
                entity,
                new Pair<>(PositionPassenger.prevFeet(player), PositionPassenger.feet(player)),
                new Pair<>(entity.getCurrent().getPrevPos(), entity.getCurrent().getPos()),
                shown,
                player.claimInStateForm() && (body.position().squaredDistanceTo(body.claim().position()) > 0.000001
                        || body.prevPosition().squaredDistanceTo(body.prevClaim().position()) > 0.000001)
        ));
    }

    public void invalidatePending() {
        this.attacksThisInput = 0;
        this.movesChecksThisInput = 0;
        if (this.pending.isEmpty()) {
            return;
        }

        for (PendingAttack attack : this.pending) {
            this.resolveInvalid(attack);
        }
        this.pending.clear();
    }

    public void validatePending() {
        this.attacksThisInput = 0;
        this.movesChecksThisInput = 0;
        if (this.pending.isEmpty()) {
            return;
        }

        // if the server position and client position are far enough, the reach calculation may be a bit off and cause some false flags
        // we can still mitigate for these hits though to prevent bypasses
        final float tolerance = Boar.getConfig().toleranceReach();
        for (PendingAttack attack : this.pending) {
            final ReachUtil.Result result = this.check(attack, tolerance);
            final float reach = result.distance();
            if (reach > tolerance) {
                this.resolveInvalid(attack);
            } else if (result.obstruction() != null) {
                // only ever mitigate for this since we don't have frame-precise data to be 10000% certain
                Boar.debug(player.getSession().name() + ": [reach-debug] cancelled attack reason=obstructed block=" + result.obstruction() + " distance=" + reach, Boar.DebugMessage.WARNING);
                this.resolveInvalid(attack);
            } else {
                player.injectClientPacket(attack.packet);
                this.buffer = Math.max(this.buffer - 0.01f, 0f);
            }
        }

        this.pending.clear();
    }

    // Fails the attack when it is out of reach, unless Boar's own position may be off.
    private ReachUtil.Result check(PendingAttack attack, float tolerance) {
        final EntityCache.Shown shown = attack.shown;
        final List<Box> shownBoxes = shown == null || shown.trusted() == null ? null : attack.entity.shownBoxes(shown.trusted());
        ReachUtil.Result result = ReachUtil.calculateReach(player, attack.attackerPositions, attack.entity, attack.entityPositionsAtAttack, shownBoxes, tolerance);
        if (result == ReachUtil.Result.MISS && shown != null && shown.moves() != null) {
            // The trusted set is the whole set when there is one.
            final List<Box> setBoxes = shownBoxes != null ? shownBoxes : shown.all() == null ? List.of() : attack.entity.shownBoxes(shown.all());
            result = ReachUtil.missDistance(player, attack.attackerPositions, attack.entity, attack.entityPositionsAtAttack, setBoxes, shown.moves(), tolerance);
        }
        final float reach = result.distance();
        final boolean mitigateOnly = attack.hasPosDrift || player.getTeleportUtil().isTeleporting() || player.getTeleportUtil().correctedWithin(CORRECTION_MITIGATION_ONLY_TICKS);
        if (reach > tolerance && !mitigateOnly && reach != Float.MAX_VALUE) {
            this.fail("distance=" + reach);
        }
        return result;
    }

    private void resolveInvalid(PendingAttack attack) {
        if (player.disableMitigations()) {
            player.injectClientPacket(attack.packet);
        } else {
            ReferenceCountUtil.safeRelease(attack.packet);
        }
    }

    @Override
    public void fail(String verbose) {
        this.buffer = Math.min(this.buffer + 1, 2f);
        if (this.buffer >= 1.01f) {
            super.fail(verbose);
        }
    }

    private record PendingAttack(
            InventoryTransactionPacket packet,
            EntityCache entity,
            Pair<Vec3, Vec3> attackerPositions,
            Pair<Vec3, Vec3> entityPositionsAtAttack,
            // The sets from Boar's last tick before the attack, and the moves answered before it. Null: only the target's own boxes count.
            EntityCache.Shown shown,
            boolean hasPosDrift
    ) {}
}

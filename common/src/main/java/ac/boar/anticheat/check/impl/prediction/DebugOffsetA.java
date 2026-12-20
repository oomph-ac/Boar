package ac.boar.anticheat.check.impl.prediction;

import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.alert.AlertManager;
import ac.boar.anticheat.check.api.BaseCheck;
import ac.boar.api.anticheat.annotations.CheckInfo;
import ac.boar.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

@CheckInfo(name = "DebugOffset")
public class DebugOffsetA extends BaseCheck implements OffsetHandlerCheck {
    public DebugOffsetA(BoarPlayer player) {
        super(player);
    }

    @Override
    public void onPredictionComplete(float offset) {
        if (player.getTrackedDebugPlayers().isEmpty()) {
            return;
        }

        final AlertManager alertManager = Boar.getInstance().getAlertManager();

        final MovingBody body = player.judged();
        final float maxOffset = player.getPosAcceptanceThreshold();
        float eotOffset = body.claim().delta().distanceTo(body.velocity());

        Vec3 predicted = body.position().subtract(body.prevClaim().position());
        Vec3 actual = body.claim().position().subtract(body.prevClaim().position());
        if (actual.length() > 1e-5 || offset > maxOffset || eotOffset > maxOffset) {
            String colorOffset = offset > maxOffset ? "§c" : offset > 1.0E-5 ? "§6" : "§a";
            if (body.position().distanceTo(body.claim().position()) > maxOffset && offset < maxOffset) {
                colorOffset = "§7";
            }

            String predDebug = colorOffset + "O:" + offset + ", T: " + player.bestPossibility.getType() + ", P: " + predicted.x + "," + predicted.y + "," + predicted.z + ", pos=" + body.position();
            alertManager.alertToPlayers(player.getTrackedDebugPlayers().values().stream().toList(), predDebug);
            alertManager.alertToPlayers(player.getTrackedDebugPlayers().values().stream().toList(), colorOffset + "A: " + actual.x + "," + actual.y + "," + actual.z + ", " + "SPRINTING=" + player.actorDataFlag.has(EntityFlag.SPRINTING) + ", SNEAKING=" + player.actorDataFlag.has(EntityFlag.SNEAKING) + ", water=" + player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE));
            alertManager.alertToPlayers(player.getTrackedDebugPlayers().values().stream().toList(), "A EOT: " + body.velocity().toVector3f().toString());
            alertManager.alertToPlayers(player.getTrackedDebugPlayers().values().stream().toList(), "EOT O: " + (eotOffset > 1e-4 ? "§b" : "§a") + eotOffset + "," + body.claim().delta().toVector3f().toString());
        }
    }
}

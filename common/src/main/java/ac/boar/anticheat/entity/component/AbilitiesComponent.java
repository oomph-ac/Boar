package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;
import lombok.Getter;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.AbilityLayer;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// The abilities of the player in their layers (entt::type_info<AbilitiesComponent> 10098ea0c), and the values the movement reads from them (MovementAbilitiesComponent).
public final class AbilitiesComponent {
    public static final TypeInfo<AbilitiesComponent> TYPE = TypeInfo.of(AbilitiesComponent.class);

    private static final int LAYERS = AbilityLayer.Type.values().length;

    // The abilities the movement has
    public final Set<Ability> abilities = new HashSet<>();
    // For each layer, by its type's number, the abilities it sets and those of them that are on. Null for a layer the client does not have.
    private final Set<Ability>[] set = newLayers(), on = newLayers();
    private final float[] flySpeeds = new float[LAYERS], verticalFlySpeeds = new float[LAYERS];
    @Getter
    private float flySpeed = 0.05F, verticalFlySpeed = 1.0F;
    @Getter
    private boolean wasFlying;
    // The flight the vertical control reads: the flight at the start of the input, flipped by a toggle in it (FlyTriggerSystem::doIntentTick 1051a67d4).
    private boolean controlFlying;
    // The flight of the last input's travel and of this one's
    private boolean previousTravelFlying, travelFlying;
    // Set while FlightRetry runs the tick again with the last input's flight
    private Boolean retryFlying;
    // Whether the last change of the flight was the client's own, from a toggle or a landing
    private boolean changedByClient;

    public boolean isFlying() {
        return this.abilities.contains(Ability.FLYING);
    }

    public void startInput() {
        this.controlFlying = this.isFlying();
    }

    public void toggleFlight(final boolean flying) {
        this.controlFlying = flying;
    }

    public void startTravel() {
        this.previousTravelFlying = this.travelFlying;
        this.travelFlying = this.isFlying();
    }

    public boolean travelsFlying() {
        return this.retryFlying != null ? this.retryFlying : this.travelFlying;
    }

    public boolean controlsFlying() {
        return this.retryFlying != null ? this.retryFlying : this.controlFlying;
    }

    public boolean flightChanged() {
        return this.travelFlying != this.previousTravelFlying && this.changedByClient;
    }

    public boolean previousTravelFlying() {
        return this.previousTravelFlying;
    }

    public void retryFlying(final Boolean flying) {
        this.retryFlying = flying;
    }

    public void flying(boolean flying) {
        this.setFlying(flying);
        this.wasFlying = flying;
    }

    public void setFlying(boolean flying) {
        // Keep it until the end of the tick. The server can send abilities twice in a row (CubeTap does on a gamemode change), and the second one must not wipe the "was flying" from the first.
        this.wasFlying |= this.isFlying();
        if (flying) {
            this.abilities.add(Ability.FLYING);
        } else {
            this.abilities.remove(Ability.FLYING);
        }
    }

    public void tickFlying() {
        this.wasFlying = this.isFlying();
    }

    // An UpdateAbilitiesPacket. The client first unsets every ability of every layer (SerializedAbilitiesData::fillIn 105dc96b8), then fills in the layers sent.
    // A later layer of a type replaces an earlier one.
    public void apply(final List<AbilityLayer> layers) {
        final Map<AbilityLayer.Type, AbilityLayer> byType = new EnumMap<>(AbilityLayer.Type.class);
        for (final AbilityLayer layer : layers) {
            byType.put(layer.getLayerType(), layer);
        }
        for (int i = 0; i < LAYERS; i++) {
            this.set[i] = null;
            this.on[i] = null;
        }
        for (final AbilityLayer layer : byType.values()) {
            final int i = layer.getLayerType().ordinal();
            this.set[i] = EnumSet.noneOf(Ability.class);
            this.set[i].addAll(layer.getAbilitiesSet());
            this.on[i] = EnumSet.noneOf(Ability.class);
            this.on[i].addAll(layer.getAbilityValues());
            this.on[i].retainAll(this.set[i]);
            this.flySpeeds[i] = layer.getFlySpeed();
            this.verticalFlySpeeds[i] = layer.getVerticalFlySpeed();
        }
        this.resolve(false);
    }

    // The client's own change to an ability, which goes in the base layer (AbilitiesRequestVisitor 1051ebb50).
    public void setBase(final Ability ability, final boolean value) {
        final int base = AbilityLayer.Type.BASE.ordinal();
        if (this.set[base] == null) {
            this.set[base] = EnumSet.noneOf(Ability.class);
            this.on[base] = EnumSet.noneOf(Ability.class);
        }
        this.set[base].add(ability);
        if (value) {
            this.on[base].add(ability);
        } else {
            this.on[base].remove(ability);
        }
        this.resolve(true);
    }

    // The ability as the highest layer that sets it has it, or null when no layer sets it (LayeredAbilities::getAbility 109438300).
    public Boolean layered(final Ability ability) {
        for (int i = LAYERS - 1; i >= 0; i--) {
            if (this.set[i] != null && this.set[i].contains(ability)) {
                return this.on[i].contains(ability);
            }
        }
        return null;
    }

    // Each ability of the movement from the highest layer that sets it. One that no layer sets keeps its last value (UpdateAbilitiesSystemImpl::tickUpdateAbilitiesSystem 10520ed44,
    // InheritFromVisitor 1047e76ec).
    private void resolve(final boolean byClient) {
        final boolean flying = this.isFlying();
        for (final Ability ability : Ability.values()) {
            for (int i = LAYERS - 1; i >= 0; i--) {
                if (this.set[i] == null || !this.set[i].contains(ability)) {
                    continue;
                }
                switch (ability) {
                    case FLY_SPEED -> this.flySpeed = this.flySpeeds[i];
                    case VERTICAL_FLY_SPEED -> this.verticalFlySpeed = this.verticalFlySpeeds[i];
                    case WALK_SPEED -> {
                    }
                    default -> {
                        if (this.on[i].contains(ability)) {
                            this.abilities.add(ability);
                        } else {
                            this.abilities.remove(ability);
                        }
                    }
                }
                break;
            }
        }
        this.wasFlying |= flying;
        if (this.isFlying() != flying) {
            this.changedByClient = byClient;
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<Ability>[] newLayers() {
        return new Set[LAYERS];
    }
}

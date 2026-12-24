package ac.boar.anticheat.data.vanilla;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// The attributes of a player that Boar reads, each with the value the client starts a player with
@Getter
@RequiredArgsConstructor
public enum Attribute {
    MOVEMENT("minecraft:movement", 0.1F),
    HEALTH("minecraft:health", 20),
    FRICTION_MODIFIER("minecraft:friction_modifier", 1),
    AIR_DRAG_MODIFIER("minecraft:air_drag_modifier", 1),
    BOUNCINESS("minecraft:bounciness", 0);

    private final String identifier;
    private final float defaultValue;
}

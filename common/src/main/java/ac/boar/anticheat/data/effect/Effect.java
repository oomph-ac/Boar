package ac.boar.anticheat.data.effect;

import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeModifierData;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeOperation;
import org.jetbrains.annotations.Nullable;

public enum Effect {
    // MobEffect::initEffects (1092c957c)
    SPEED(new AttributeModifierData("91AEAA56-376B-4498-935B-2F7F68070635", "MovementSpeed", 0.2F, AttributeOperation.MULTIPLY_TOTAL, 2, false)),
    SLOWNESS(new AttributeModifierData("7107DE5E-7CE8-4030-940E-514C1F160890", "MovementSlowdown", -0.15F, AttributeOperation.MULTIPLY_TOTAL, 2, false)),
    HASTE,
    MINING_FATIGUE,
    JUMP_BOOST,
    LEVITATION,
    CONDUIT_POWER,
    SLOW_FALLING,
    BAD_OMEN,
    HERO_OF_THE_VILLAGE,
    DARKNESS,
    TRIAL_OMEN,
    WIND_CHARGED,
    WEAVING,
    OOZING,
    INFESTED,
    RAID_OMEN;

    // The change of the walking speed that the client makes itself at level 1
    @Nullable
    private final AttributeModifierData speed;

    Effect() {
        this(null);
    }

    Effect(@Nullable final AttributeModifierData speed) {
        this.speed = speed;
    }

    public boolean changesSpeed() {
        return this.speed != null;
    }

    // MobEffect::getAttributeModifierValue (1092d0748)
    public AttributeModifierData speedModifier(final int amplifier) {
        return new AttributeModifierData(this.speed.getId(), this.speed.getName(), this.speed.getAmount() * (amplifier + 1), this.speed.getOperation(), this.speed.getOperand(), this.speed.isSerializable());
    }

    public static Effect byId(int id) {
        return EffectInst.provider().byId(id);
    }
}

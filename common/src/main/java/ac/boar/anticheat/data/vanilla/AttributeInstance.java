package ac.boar.anticheat.data.vanilla;

import lombok.Getter;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeModifierData;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeOperation;

import java.util.ArrayList;
import java.util.List;

// According to BDS, unlike Java, attribute will update its value instantly after adding/removing an attribute instead
// of setting dirty to true, and dirty will only be set to true IF baseValue is updated.
@Getter
public class AttributeInstance {
    private float baseValue;
    private float minimum = Float.NEGATIVE_INFINITY;
    private float maximum = Float.POSITIVE_INFINITY;
    private float value;
    private boolean dirty = true;

    private final List<AttributeModifierData> modifiers = new ArrayList<>();

    public AttributeInstance(float baseValue) {
        this.baseValue = baseValue;
        this.value = baseValue;
    }

    public static float clampValue(float value, float minimum, float maximum) {
        // MCJE: `RangedAttribute#sanitizeValue` returns the minimum for NaN.
        if (Float.isNaN(value)) {
            return minimum;
        }

        return Math.max(minimum, Math.min(value, maximum));
    }

    public void setValue(float value) {
        this.value = clampValue(value, this.minimum, this.maximum);
        this.dirty = false;
    }

    public void setValue(float value, float minimum, float maximum) {
        this.minimum = minimum;
        this.maximum = maximum;

        this.setValue(value);
    }

    public void setBaseValue(float baseValue) {
        if (this.baseValue == baseValue) {
            return;
        }

        this.baseValue = baseValue;
        this.setDirty();
    }

    public void clearModifiers() {
        this.modifiers.clear();
    }

    // AttributeInstance::addModifier (1094f29c8) does nothing with a modifier it already has.
    public void addModifier(final AttributeModifierData modifier) {
        if (!this.hasModifier(modifier)) {
            this.modifiers.add(modifier);
            this.update();
        }
    }

    // AttributeInstance::updateModifier (1094f3094) replaces the modifiers with this id, and adds none.
    public void updateModifier(final AttributeModifierData modifier) {
        this.modifiers.replaceAll(other -> other.getId().equalsIgnoreCase(modifier.getId()) ? modifier : other);
        this.update();
    }

    // AttributeInstance::removeModifier (1094f32f4)
    public void removeModifier(final AttributeModifierData modifier) {
        this.modifiers.removeIf(other -> isSame(other, modifier));
        this.update();
    }

    public boolean hasModifier(final AttributeModifierData modifier) {
        return this.modifiers.stream().anyMatch(other -> isSame(other, modifier));
    }

    // The client ignores the amount when it matches modifiers.
    private static boolean isSame(final AttributeModifierData a, final AttributeModifierData b) {
        return a.getId().equalsIgnoreCase(b.getId()) && a.getName().equals(b.getName()) && a.getOperation() == b.getOperation() && a.getOperand() == b.getOperand();
    }

    protected void update() {
        this.value = this.computeValue();
    }

    public float getValue() {
        if (this.dirty) {
            this.value = this.computeValue();
            this.dirty = false;
        }

        return this.value;
    }

    public void setDirty() {
        this.dirty = true;
    }

    private float computeValue() {
        float base = this.getBaseValue();
        for (final AttributeModifierData modifier : this.modifiers) {
            if (modifier.getOperation() == AttributeOperation.ADDITION) {
                base += modifier.getAmount();
            }
        }
        float value = base;
        for (final AttributeModifierData modifier : this.modifiers) {
            if (modifier.getOperation() == AttributeOperation.MULTIPLY_BASE) {
                value += (base * modifier.getAmount());
            }
        }
        for (final AttributeModifierData modifier : this.modifiers) {
            if (modifier.getOperation() == AttributeOperation.MULTIPLY_TOTAL) {
                value *= (1.0F + modifier.getAmount());
            }
        }

        // AttributeInstance::_calculateValue (1094f2bb8) leaves the value as it is when the modifiers give just the base.
        if (!this.modifiers.isEmpty() && value == this.baseValue) {
            return this.value;
        }

        // MCBE: `AttributeInstance::_sanitizeValue` clamps the modified value to the current bounds.
        return clampValue(value, this.minimum, this.maximum);
    }

    @Override
    public AttributeInstance clone() {
        final AttributeInstance instance = new AttributeInstance(baseValue);
        instance.minimum = this.minimum;
        instance.maximum = this.maximum;
        instance.value = value;
        instance.dirty = dirty;
        instance.modifiers.addAll(modifiers);

        return instance;
    }
}
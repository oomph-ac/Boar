package ac.boar.anticheat.compensated.cache.entity;

import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Properties;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataMap;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.common.NamedDefinition;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.Set;

public final class BoatBuoyancy {
    // How the boat moves up and down while it floats, and how far that takes it down at least and at most, before the factors of its float speed (BuoyancySystem::tickBuoyancyFloatSystem 1050e6490)
    public enum Movement {
        NONE(0, 0), WAVES(0, 0.07F), BOBBING(0.1F, 1.1F);

        public final float lowest, highest;

        Movement(final float lowest, final float highest) {
            this.lowest = lowest;
            this.highest = highest;
        }
    }

    // The boat makes this component before its spawn metadata arrives. So it starts with these defaults and no liquids.
    private boolean enabled = true;
    private float base = 1.0F;
    private boolean applyGravity = true;
    private Movement movement = Movement.WAVES;
    private boolean autoStep;
    private final Set<String> liquids = new HashSet<>();

    public boolean enabled() {
        return this.enabled;
    }

    public float base() {
        return this.base;
    }

    public boolean appliesGravity() {
        return this.enabled && this.applyGravity;
    }

    public Movement movement() {
        return this.movement;
    }

    public boolean autoStep() {
        return this.autoStep;
    }

    public boolean hasLiquids() {
        return this.enabled && !this.liquids.isEmpty();
    }

    public boolean matches(final String identifier) {
        return this.enabled && this.liquids.contains(identifier);
    }

    // canFloat: the boat is at the surface of its liquid. resurface: the boat is under it.
    public record Probe(boolean canFloat, boolean resurface) {
        private static final Probe NONE = new Probe(false, false);
    }

    // The boat at this wire position, which includes the boat offset.
    public Probe probe(final BoarPlayer player, final Vec3 position) {
        if (!this.hasLiquids()) {
            return Probe.NONE;
        }

        final int x = GenericMath.floor(position.x);
        final int y = GenericMath.floor(position.y);
        final int z = GenericMath.floor(position.z);
        final BoarBlockState current = player.compensatedWorld.getLiquidBlockState(x, y, z);
        final BlockDefinition currentDefinition = current.definition(player);
        final BlockDefinition aboveDefinition = player.compensatedWorld.getLiquidBlockState(x, y + 1, z).definition(player);
        final int depth = liquidDepth(current, currentDefinition);
        final int level = depth < 8 ? depth + 1 : 1;
        final float cutoff = (float) (y + 1) - ((float) level / 9.0F + -0.11111111F);
        final boolean matchesCurrent = this.matches(currentDefinition);
        final boolean matchesAbove = this.matches(aboveDefinition);
        return new Probe(position.y < cutoff && matchesCurrent && !matchesAbove, matchesCurrent && matchesAbove);
    }

    private boolean matches(final BlockDefinition block) {
        // The buoyancy profile uses Bedrock block names. flowing_water and water are different names here.
        return block instanceof NamedDefinition definition && this.matches(definition.getIdentifier());
    }

    private static int liquidDepth(final BoarBlockState block, final BlockDefinition definition) {
        if (definition instanceof SimpleBlockDefinition simple) {
            final Object depth = simple.getState().getCompound("states").get("liquid_depth");
            return depth instanceof Number number ? number.intValue() : 0;
        }
        if (!block.is(Blocks.WATER) && !block.is(Blocks.LAVA)) {
            return 0;
        }
        try {
            final Integer depth = block.get(Properties.LEVEL);
            return depth == null ? 0 : depth;
        } catch (IllegalArgumentException absent) {
            // A configured block without LiquidDepth gets depth 0, which means level 1.
            return 0;
        }
    }

    public void update(final EntityDataMap update) {
        // Loop over the new entries only, so we keep the order they were sent in. The merged metadata map also holds old entries.
        update.forEach((type, value) -> {
            if (type == EntityDataTypes.IS_BUOYANT) {
                final boolean enabled = Boolean.TRUE.equals(value);
                if (enabled && !this.enabled) {
                    this.reset();
                }
                this.enabled = enabled;
            } else if (type == EntityDataTypes.BUOYANCY_DATA && this.enabled) {
                this.load((String) value);
            }
        });
    }

    private void reset() {
        this.base = 1.0F;
        this.applyGravity = true;
        this.movement = Movement.WAVES;
        this.autoStep = false;
        this.liquids.clear();
    }

    private void load(final String data) {
        // BuoyancyComponent::loadData clears the list even when the JSON cannot be parsed.
        this.liquids.clear();
        final JsonObject profile;
        try {
            profile = new JsonParser().parse(data).getAsJsonObject();
        } catch (RuntimeException invalid) {
            return;
        }

        this.base = number(profile, "base_buoyancy", this.base);
        this.applyGravity = bool(profile, "apply_gravity", this.applyGravity);
        final JsonElement mode = profile.get("movement_type");
        final String name = mode != null && mode.isJsonPrimitive() && mode.getAsJsonPrimitive().isString() ? mode.getAsString() : "";
        this.movement = switch (name) {
            case "none" -> Movement.NONE;
            case "bobbing" -> Movement.BOBBING;
            default -> Movement.WAVES;
        };
        this.autoStep = bool(profile, "can_auto_step_from_liquid", this.autoStep);

        final JsonElement blocks = profile.get("liquid_blocks");
        if (blocks != null && blocks.isJsonArray()) {
            for (final JsonElement block : blocks.getAsJsonArray()) {
                if (block.isJsonPrimitive() && block.getAsJsonPrimitive().isString()) {
                    final String identifier = block.getAsString();
                    this.liquids.add(identifier.contains(":") ? identifier : "minecraft:" + identifier);
                }
            }
        }
    }

    // Json::Value conversions use the default only for null. Other JSON types are converted (coerced) to a number or boolean.
    private static float number(final JsonObject profile, final String key, final float fallback) {
        final JsonElement value = profile.get(key);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (!value.isJsonPrimitive()) {
            return 0;
        }
        if (value.getAsJsonPrimitive().isBoolean()) {
            return value.getAsBoolean() ? 1 : 0;
        }
        if (!value.getAsJsonPrimitive().isNumber()) {
            return 0;
        }

        final String literal = value.getAsString();
        if (literal.indexOf('.') < 0 && literal.indexOf('e') < 0 && literal.indexOf('E') < 0) {
            final BigInteger integer = value.getAsBigInteger();
            if (integer.bitLength() <= (integer.signum() < 0 ? 63 : 64)) {
                return integer.floatValue();
            }
        }
        return (float) value.getAsDouble();
    }

    private static boolean bool(final JsonObject profile, final String key, final boolean fallback) {
        final JsonElement value = profile.get(key);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (value.isJsonArray()) {
            return value.getAsJsonArray().size() != 0;
        }
        if (value.isJsonObject()) {
            return !value.getAsJsonObject().entrySet().isEmpty();
        }
        if (value.getAsJsonPrimitive().isBoolean()) {
            return value.getAsBoolean();
        }
        if (value.getAsJsonPrimitive().isNumber()) {
            return value.getAsDouble() != 0;
        }
        final String string = value.getAsString();
        return !string.isEmpty() && string.charAt(0) != 0;
    }
}

package ac.boar.anticheat.player.data;

import ac.boar.anticheat.content.GameContent;
import ac.boar.anticheat.entity.component.VanillaOffsetComponent;
import ac.boar.anticheat.entity.component.AABBShapeComponent;
import ac.boar.anticheat.entity.component.StateVectorComponent;
import ac.boar.anticheat.entity.component.ActorDataFlagComponent;
import ac.boar.anticheat.entity.component.ActorRotationComponent;
import ac.boar.anticheat.entity.component.AttributesComponent;
import ac.boar.anticheat.entity.component.AbilitiesComponent;
import ac.boar.anticheat.entity.component.ActorGameTypeComponent;
import ac.boar.anticheat.entity.component.MovementEffectsComponent;
import ac.boar.anticheat.entity.component.MobEffectsComponent;
import ac.boar.anticheat.entity.component.SwimAmountComponent;
import ac.boar.anticheat.entity.component.BlockMovementSlowdownMultiplierComponent;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.entity.component.DepenetrationComponent;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.data.EntityDimensions;
import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.data.input.PredictionData;
import ac.boar.anticheat.data.input.ReplayableActorInput;
import ac.boar.anticheat.data.vanilla.AttributeInstance;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.entity.EntityContext;
import ac.boar.anticheat.entity.EntityRegistry;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.Vector;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.AttributeData;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeModifierData;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeOperation;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@RequiredArgsConstructor
public class PlayerData {

    // apparently this is exactly what the client uses (SharedModifiers::SPRINTING_BOOST) and it also allows for the client
    // to predict it's own stop sprinting as well. more server softwares should implement this!
    public final static AttributeModifierData SPRINTING_SPEED_BOOST = new AttributeModifierData("D208FC00-42AA-4AAD-9276-D5446530DE43",
            "Sprinting speed boost",
            0.3F, AttributeOperation.MULTIPLY_TOTAL, 2, false);

    public final static float JUMP_HEIGHT = 0.42F;
    public final static float STEP_HEIGHT = 0.5625F;
    public final static float GRAVITY = 0.08F;

    public final GameContent gameContent;

    public final EntityRegistry entityRegistry = new EntityRegistry();
    public final EntityContext entityContext = this.entityRegistry.createEntity();

    // Boar's own tick counter, +1 for every PlayerAuthInput. Use this for all timing, never the client's claimed tick.
    public long tick = -1; // Allow tick id 0.
    // The tick the client claims in PlayerAuthInput. Only use it to stamp packets the client matches to its own frames
    // (corrections, rewind packets). The client can send any value here.
    public long simulationFrame;
    public long sinceAuthInput = System.currentTimeMillis();

    public Integer currentLoadingScreen = null;
    public boolean inLoadingScreen;
    public int sinceLoadingScreen;
    // How many loading screens the client has started.
    public int loadingScreens;

    public int pendingDimensionSwitches;
    // The next input is the first after the client answered a packet about the player whose step threw.
    public boolean lostStateInput;
    // When an answer last made an input exempt.
    public long lostStateExemptionMs = Long.MIN_VALUE / 2;
    public boolean insideUnloadedChunk;
    // The StartGame lets the client build chunk columns the server never sent.
    public boolean clientSideGeneration;

    public boolean dead;

    public final ActorGameTypeComponent actorGameType = this.entityContext.addComponent(ActorGameTypeComponent.TYPE, new ActorGameTypeComponent());
    public InputMode inputMode = InputMode.UNDEFINED;

    // Position, rotation, other.
    public final ActorRotationComponent actorRotation = this.entityContext.addComponent(ActorRotationComponent.TYPE, new ActorRotationComponent());

    public Vector2f interactRotation = Vector2f.ZERO, prevInteractRotation = Vector2f.ZERO;

    public final StateVectorComponent stateVector = this.entityContext.addComponent(StateVectorComponent.TYPE, new StateVectorComponent());
    // Keep accepted packet origin Y separately since the feet conversion can lose float precision - yes, I tested that out
    public float nativeOriginY;
    // The client's box was last set from a position, not by a move.
    // ActorSetPosSystemImpl::_tickActorUpdatePositionAndAABBSystem2 (10505c6f4) then puts its bottom at the position's Y less the height offset, as Boar does.
    public boolean boxFromPosition;

    // Sprinting, sneaking, swimming and other status.
    public final ActorDataFlagComponent actorDataFlag = this.entityContext.addComponent(ActorDataFlagComponent.TYPE, new ActorDataFlagComponent());

    public float sneakingAttributeModifier;
    public float hunger = 20;
    public long ackDebugUntilTick = Long.MIN_VALUE;

    public boolean clientSprintIntent;
    // Server metadata turned off a sprint the client started itself. The client lets that win for one tick, then turns
    // sprint back on by itself if it still can (SprintTriggerSystem::doIntentTick), without sending START_SPRINTING
    public boolean serverClearedSprint;
    public long serverClearedSprintTick;
    // Tick of the last kept collision retry, for its cooldown.
    public long lastCollisionRetryTick = Long.MIN_VALUE;
    public float sneakingEyeHeightReduction = 0.35F;

    public int ticksSinceCrawling, ticksSinceCanSlowdown;
    // ViewT<StrictEntityContext, Include<InterpolateMovementNeededComponent>, SwimAmountComponent, ActorDataFlagComponent const>::each<void (*)(StrictEntityContext const&, SwimAmountComponent&, ActorDataFlagComponent const&)>
    // The swimAmount rises toward 1 while swimming or crawling. Otherwise, it falls toward 0
    public final SwimAmountComponent swimAmount = this.entityContext.addComponent(SwimAmountComponent.TYPE, new SwimAmountComponent());

    public final VanillaOffsetComponent vanillaOffset = this.entityContext.addComponent(VanillaOffsetComponent.TYPE, new VanillaOffsetComponent());
    public float headSampleOffsetY = 0.0F;

    public boolean doingInventoryAction;
    public AtomicLong desyncedFlag = new AtomicLong(-1);

    public boolean clientNeedsMovementSpeedAttributeUpdate = false;
    public volatile AttributeData lastMovementAttribute;
    public volatile UpdateAttributesPacket correctionAttributesPacket;
    public volatile EnumMap<EntityFlag, Boolean> lastServerFlags;
    public volatile SetEntityDataPacket correctionMetadataPacket;

    // Effect status related
    public final MobEffectsComponent mobEffects = this.entityContext.addComponent(MobEffectsComponent.TYPE, new MobEffectsComponent());
    public final MovementEffectsComponent movementEffects = this.entityContext.addComponent(MovementEffectsComponent.TYPE, new MovementEffectsComponent());

    public boolean hasEffect(final Effect effect) {
        return this.mobEffects.activeEffects.containsKey(effect);
    }
    public StatusEffect getEffect(final Effect effect) {
        return this.mobEffects.activeEffects.get(effect);
    }

    // What the client sent for this tick, and the result it reports for this tick and the one before.
    public ReplayableActorInput input = ReplayableActorInput.NONE;
    public ClientClaim claim = ClientClaim.NONE, prevClaim = ClientClaim.NONE;

    public boolean prevUsingItemFlag;
    public long lastItemUseStateChangeTick = Long.MIN_VALUE / 4;

    public Vector certainVelocity;

    // Attribute related, abilities
    public final AttributesComponent attributes = this.entityContext.addComponent(AttributesComponent.TYPE, new AttributesComponent());
    public Map<String, AttributeInstance> cloneAttributes() {
        final Map<String, AttributeInstance> map = new HashMap<>();
        this.attributes.attributes.forEach((k, v) -> map.put(k, v.clone()));
        return map;
    }

    public final AbilitiesComponent abilities = this.entityContext.addComponent(AbilitiesComponent.TYPE, new AbilitiesComponent());

    // Riptide related
    public boolean dirtyRiptide, dirtySpinStop, thisTickSpinAttack;
    public int autoSpinAttackTicks, sinceTridentUse;
    public ItemData riptideItem = ItemData.AIR;
    // The server's rain level, and a bound over the client's.
    public float rainTarget, rainLevel;
    public float startGameRain;
    // The client's level falls to the server's by 0.01 a tick (Weather::tick).
    public void tickRain() {
        this.rainLevel = Math.max(this.rainTarget, this.rainLevel - 0.01F);
    }

    public void setDirtyRiptide(int j, ItemData data) {
        if (j < 10 || !CompensatedInventory.getEnchantments(data).containsKey(Enchantment.RIPTIDE)) {
            return;
        }

        this.riptideItem = data;
        this.dirtyRiptide = true;
    }
    public void stopRiptide() {
        this.dirtyRiptide = this.dirtySpinStop = false;
        this.autoSpinAttackTicks = 0;
        this.riptideItem = ItemData.AIR;

        this.actorDataFlag.set(EntityFlag.DAMAGE_NEARBY_MOBS, false);
    }

    // Prediction related
    public EntityDimensions dimensions = EntityDimensions.changing(0.6F, 1.8F).withEyeHeight(1.62F);
    // The server's WIDTH, HEIGHT and SCALE of the player, which the client keeps apart.
    public float synchedWidth = 0.6F, synchedHeight = 1.8F, synchedScale = 1;
    public final AABBShapeComponent aabbShape = this.entityContext.addComponent(AABBShapeComponent.TYPE, new AABBShapeComponent());

    public Vec3 lastTickFinalVelocity = Vec3.ZERO;
    // The run of inputs whose claimed velocity Boar bounds: the velocity it starts from (Boar's or the server's) and then its last input's bounded velocity, its inputs so far, the tick of its last input, the bound of that input's y (highest and lowest) and horizontal length, and Boar's ground state at the input's start.
    public Vec3 boundVelocity = Vec3.ZERO;
    public int boundInputs;
    public long boundTick = Long.MIN_VALUE;
    public float boundY, boundMinY, boundLength;
    public boolean boundStartOnGround;

    public PredictionData predictionResult = new PredictionData(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO);
    public Vector bestPossibility = Vector.NONE;
    public Vec3 beforeCollision = Vec3.ZERO, afterCollision = Vec3.ZERO;
    public boolean edgeBackedOffX, edgeBackedOffZ;

    public final BlockMovementSlowdownMultiplierComponent blockMovementSlowdownMultiplier = this.entityContext.addComponent(BlockMovementSlowdownMultiplierComponent.TYPE, new BlockMovementSlowdownMultiplierComponent());

    public float fallDistance = 0;

    public Fluid selectedFluid = Fluid.EMPTY;
    public final DepenetrationComponent depenetration = this.entityContext.addComponent(DepenetrationComponent.TYPE, new DepenetrationComponent(new Vec3(.01F, .01F, .01F)));
    private final HorizontalCollisionFlagComponent horizontalCollisionFlag = new HorizontalCollisionFlagComponent();

    public final Map<Fluid, Float> fluidHeight = new HashMap<>();
    public float getFluidHeight(Fluid tagKey) {
        return this.fluidHeight.getOrDefault(tagKey, 0F);
    }

    public BoarBlockState inBlockState;
    public boolean scaffoldDescend;

    private VehicleData vehicleData = null;

    public VehicleData getVehicleData() {
        return this.vehicleData;
    }

    // Starts or ends a ride. The entity of the ride it replaces leaves the registry.
    public void setVehicleData(final VehicleData vehicle) {
        final VehicleData previous = this.vehicleData;
        this.vehicleData = vehicle;
        if (previous != null && previous != vehicle) {
            this.entityRegistry.destroyEntity(previous.entity);
        }
    }

    public final StaticSeatTracker staticSeatTracker = new StaticSeatTracker();
    public StaticSeatData staticSeat;

    public Vector3i bedPosition = null;

    // Prediction related method
    public final float getPosAcceptanceThreshold() {
        return Boar.getConfig().acceptanceThreshold();
    }

    public final float getPositionUlp() {
        return Math.max(Math.max(Math.ulp(this.stateVector.position.x), Math.ulp(this.stateVector.position.z)), Math.max(Math.ulp(this.claim.position().x), Math.ulp(this.claim.position().z)));
    }

    // An offset below this is accepted: the acceptance threshold plus one float step at the position (getPositionUlp).
    public final float getPosAcceptanceLimit() {
        return this.getPosAcceptanceThreshold() + this.getPositionUlp();
    }

    // For an input where the player cannot move: no velocity, no certain velocity, a zero prediction result and no chosen possibility.
    public final void clearMovementForImmobileInput() {
        this.stateVector.velocity = Vec3.ZERO.clone();
        this.certainVelocity = null;
        this.predictionResult = new PredictionData(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO);
        this.bestPossibility = Vector.NONE;
    }

    // As SprintTriggerSystem::setSprinting 104c78de8, nothing changes while the flag already has the value, also when the sprint speed does not match it.
    public final void setSprinting(boolean sprinting) {
        if (this.actorDataFlag.has(EntityFlag.SPRINTING) == sprinting) {
            return;
        }
        this.actorDataFlag.set(EntityFlag.SPRINTING, sprinting);
        final AttributeInstance lv = this.attributes.attributes.get(Attribute.MOVEMENT.getIdentifier());
        if (lv == null) {
            ((BoarPlayer) this).fault("sprint", "no movement attribute");
            return;
        }

        lv.removeModifier(SPRINTING_SPEED_BOOST.getId());
        if (sprinting) {
            lv.addTemporaryModifier(SPRINTING_SPEED_BOOST);
        }
    }

    public boolean isInLava() {
        return this.tick != 1 && this.fluidHeight.getOrDefault(Fluid.LAVA, 0F) != 0.0;
    }

    public final float getEffectiveGravity(final Vec3 vec3) {
        return vec3.y < 0.0 && this.hasEffect(Effect.SLOW_FALLING) ? Math.min(GRAVITY, 0.01F) : GRAVITY;
    }

    public final float getEffectiveGravity() {
        return this.getEffectiveGravity(this.stateVector.velocity);
    }

    // doGlideMoveSystem (1051ce3fc) takes the gravity of Slow Falling whatever the direction of the velocity.
    public final float getGlideGravity() {
        return this.hasEffect(Effect.SLOW_FALLING) ? Math.min(GRAVITY, 0.01F) : GRAVITY;
    }

    public float getSpeed() {
        AttributeInstance movementAttr = this.attributes.attributes.get(Attribute.MOVEMENT.getIdentifier());
        return this.clientNeedsMovementSpeedAttributeUpdate ?
                movementAttr.getBaseValueWithModifiers() :
                movementAttr.getValue();
    }

    // Others (methods)
    public final void setPos(Vec3 vec3) {
        this.setPos(vec3, true);
    }

    public void setPos(Vec3 vec3, boolean prev) {
        if (prev) {
            this.stateVector.prevPosition = this.stateVector.position.clone();
        }

        this.stateVector.position = vec3;
        if (this.vehicleData != null) {
            return;
        }

        this.setBoundingBox(vec3);

        this.inBlockState = null;
    }

    public void setDimensions(final EntityDimensions dimensions) {
        if (this.dimensions.width() != dimensions.width() || this.dimensions.height() != dimensions.height()) {
            this.depenetration.onSizeChanged();
        }
        this.dimensions = dimensions;
    }

    public final void setBoundingBox(Vec3 vec3) {
        this.aabbShape.boundingBox = this.dimensions.getBoxAt(vec3.x, vec3.y, vec3.z);
    }

    // Sets x and z, and removes the component when neither holds, as FinalizeMoveSystemImpl::tickFinalizeMoveSystem (1051a3204) does.
    public final void setHorizontalCollision(final boolean x, final boolean z) {
        if (!x && !z) {
            this.entityContext.removeComponent(HorizontalCollisionFlagComponent.TYPE);
            return;
        }
        if (!this.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE)) {
            this.entityContext.addComponent(HorizontalCollisionFlagComponent.TYPE, this.horizontalCollisionFlag);
        }
        this.horizontalCollisionFlag.x = x;
        this.horizontalCollisionFlag.z = z;
    }

    public int fromRawBlockId(int id) {
        return this.gameContent.blocks().toIntermediary().applyAsInt(id);
    }
}

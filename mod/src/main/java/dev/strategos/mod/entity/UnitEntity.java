package dev.strategos.mod.entity;

import dev.strategos.core.sim.DeployView;
import dev.strategos.mod.registry.ModEntityTypes;
import dev.strategos.mod.server.body.BodyEvents;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.IEntityWithComplexSpawn;
import org.jspecify.annotations.Nullable;

/**
 * The body of one core unit. A view: never saved (its type is {@code noSave}), created only by the body registry and
 * posed by the kinematic driver; the core owns its position. No physics, pushing, loot, riding, portals, damage or
 * armour; its hands hold only what the core says, its task's tool and its load (ECO-05), and vanilla shows them to its
 * trackers.
 */
public final class UnitEntity extends LivingEntity implements IEntityWithComplexSpawn {
    /** The rank the insignia shows (CMB-11), 0 for none: synched, so a promotion reaches the trackers (a byte in a body's spawn data too). */
    private static final EntityDataAccessor<Integer> DATA_RANK =
            SynchedEntityData.defineId(UnitEntity.class, EntityDataSerializers.INT);

    /**
     * A siege body's arm (CMB-15), a {@link DeployView} packed in one int: synched, so a catapult's trackers raise or
     * fold it, and a body that comes into view shows the pose it has. 0 (no deploy) on every other body, so a
     * soldier costs no packet.
     */
    private static final EntityDataAccessor<Integer> DATA_DEPLOY =
            SynchedEntityData.defineId(UnitEntity.class, EntityDataSerializers.INT);

    private @Nullable UnitSpawnData spawnData;
    private boolean removedByRegistry;
    private float deployProgress = -1F; // on a client: 0 folded to 1 raised, -1 before its first tick
    private int clientPacked; // on a client: the packed deploy last unpacked
    private @Nullable DeployView clientView;
    private int deployTravel =
            60; // on a client: the ticks a full raise or fold takes, kept past a phase that sends none

    private boolean selectedOnClient;
    private int factionColourOnClient = -1;
    private ItemStack mainHand = ItemStack.EMPTY;
    private ItemStack offHand = ItemStack.EMPTY;

    /**
     * On a client only, the look the renderer dresses it in (ART-01): head, chest, legs and feet, then what its hands
     * hold when its gear leaves them empty; never on the server, which sends the hands alone.
     */
    private ItemStack[] worn = {ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY};

    private ItemStack restMain = ItemStack.EMPTY;
    private ItemStack restOff = ItemStack.EMPTY;
    private boolean dressed;
    private int dressedTiers = -1; // the weapon and armour tiers it was dressed at, packed; -1 before

    public UnitEntity(EntityType<? extends UnitEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_RANK, 0);
        builder.define(DATA_DEPLOY, 0);
    }

    /** The arm as the server last sent it (CMB-15): its phase, how far it was raised then and its travel time. */
    public DeployView deploy() {
        return DeployView.unpack(getEntityData().get(DATA_DEPLOY));
    }

    /** On the server: the siege body's arm changed; a no-op for a body that is not a large unit's. */
    public void setDeploy(DeployView view) {
        if (getType().equals(ModEntityTypes.UNIT_LARGE.get())) {
            getEntityData().set(DATA_DEPLOY, view.pack());
        }
    }

    /**
     * On a client: how far the arm has risen, 0 folded to 1 raised, eased towards where {@link #deploy}'s phase leads
     * it, at the pace of the travel time the server sent.
     */
    public float deployProgress() {
        return Math.max(0F, deployProgress);
    }

    /** The rank this body shows, 0 for none. */
    public int rank() {
        return getEntityData().get(DATA_RANK);
    }

    /** On the server: the unit reached {@code rank}; vanilla sends the change to the body's trackers. */
    public void setRank(int rank) {
        getEntityData().set(DATA_RANK, rank);
    }

    /** On the server, before {@code addFreshEntity}: which unit this body shows. */
    public void bind(UnitSpawnData data) {
        this.spawnData = data;
    }

    public boolean isBound() {
        return spawnData != null;
    }

    /** The server's binding, or what the client read from the spawn packet; null before either. */
    public @Nullable UnitSpawnData spawnData() {
        return spawnData;
    }

    /** How far a body renders (UNIT-03): 192 blocks, the RTS camera's reach at its highest. */
    static final double RENDER_DISTANCE = 192;

    /** On a client: whether the player has it selected, which draws its outline (UNIT-03); the client's code sets it. */
    public void selectedOnClient(boolean selected) {
        this.selectedOnClient = selected;
    }

    /** A selected body glows on its own client only: never a scoreboard team, never the server's glowing flag. */
    @Override
    public boolean isCurrentlyGlowing() {
        return level().isClientSide() ? selectedOnClient : super.isCurrentlyGlowing();
    }

    /** Client-only presentation; no entity attachment or scoreboard membership is synchronized. */
    public void factionColourOnClient(int rgb) {
        if (factionColourOnClient != rgb) {
            factionColourOnClient = rgb;
            dressed = false;
        }
    }

    /** The outline's colour: its faction's (blue, red, green, yellow, purple, orange, cyan; beyond them, white). */
    @Override
    public int getTeamColor() {
        if (level().isClientSide() && factionColourOnClient >= 0) return factionColourOnClient;
        UnitSpawnData data = spawnData;
        return switch (data == null ? -1 : data.faction()) {
            case 0 -> 0x3B82F6;
            case 1 -> 0xEF4444;
            case 2 -> 0x22C55E;
            case 3 -> 0xEAB308;
            case 4 -> 0xA855F7;
            case 5 -> 0xF97316;
            case 6 -> 0x06B6D4;
            default -> 0xF5F5F5;
        };
    }

    /**
     * A body never sounds by itself (AUD-01): a server-side sound reaches everyone in range, fog or not, so every
     * vanilla path through {@code Entity#playSound} (a splash, a death, a hurt) stops here; the unit's sounds are
     * {@code fx} events its trackers play.
     */
    @Override
    public boolean isSilent() {
        return true;
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < RENDER_DISTANCE * RENDER_DISTANCE;
    }

    /**
     * A ram's culling box is its hit box grown a block each way (CMB-09): its log swings out past the 2 x 2 box, and a
     * frame culled while its log is still in view would blink at the screen's edge. A ship's is grown up for its mast. Other bodies' are their hit boxes.
     */
    @Override
    public AABB getBoundingBoxForCulling() {
        AABB box = super.getBoundingBoxForCulling();
        if (getType().equals(ModEntityTypes.UNIT_SHIP.get())) {
            return box.expandTowards(0.0, 1.0, 0.0); // a mast stands a block above the 1-high hit box
        }
        return getType().equals(ModEntityTypes.UNIT_LARGE.get()) ? box.inflate(1.0, 0.5, 1.0) : box;
    }

    /** The body registry removes this body itself, so its leave event is not a lost body. */
    public void markRemovedByRegistry() {
        removedByRegistry = true;
    }

    public boolean removedByRegistry() {
        return removedByRegistry;
    }

    /** Puts the body where the core says: position, and yaw for the body, the head and the entity. */
    public void applyPose(double x, double y, double z, float yaw) {
        setPos(x, y, z);
        setYRot(yaw);
        setYHeadRot(yaw);
        setYBodyRot(yaw);
    }

    /** The client runs the vanilla tick for interpolation and the walk animation; on the server the core moves it. */
    @Override
    public void tick() {
        if (level().isClientSide()) {
            super.tick();
            if (!getType().equals(ModEntityTypes.UNIT_LARGE.get())) {
                return; // only a large body carries a deploy
            }
            int packed = getEntityData().get(DATA_DEPLOY);
            if (packed != clientPacked || clientView == null) {
                clientPacked = packed;
                clientView = DeployView.unpack(packed);
            }
            DeployView view = clientView;
            if (view.ticks() > 0) {
                deployTravel = view.ticks();
            }
            if (deployProgress < 0F) {
                deployProgress = view.raised() / 1000F; // a body that comes into view shows its arm as it stands
            } else {
                float step = 1F / deployTravel;
                deployProgress = view.phase().raising()
                        ? Math.min(1F, deployProgress + step)
                        : Math.max(0F, deployProgress - step);
            }
        }
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    /** Both sides: a client would otherwise query the players around it every tick. */
    @Override
    protected void pushEntities() {}

    @Override
    protected Entity.MovementEmission getMovementEmission() {
        return Entity.MovementEmission.NONE;
    }

    @Override
    protected boolean shouldDropLoot() {
        return false;
    }

    @Override
    protected boolean canRide(Entity vehicle) {
        return false;
    }

    @Override
    public boolean canUsePortal(boolean allowPassengers) {
        return false;
    }

    @Override
    public boolean canChangeDimensions(Level oldLevel, Level newLevel) {
        return false;
    }

    /**
     * Nothing hurts a body: the damage becomes the core's {@code ExternalDamage} input (UNIT-09), which CMB-01 (M2)
     * applies; until then a unit takes none, and false tells vanilla the blow did nothing.
     */
    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (!level().isClientSide()) {
            BodyEvents.onHurt(this, source, amount); // inside the match's fault barrier
        }
        return false;
    }

    @Override
    public void knockback(double strength, double x, double z) {}

    /**
     * The unit died in the core (CMB-01): vanilla health, full until now, drops to 0 and {@code die} sends the death
     * event and the dying pose to the trackers, which play the fall; no loot drops ({@link #shouldDropLoot}).
     */
    public void dieAsUnit(DamageSource source) {
        setHealth(0);
        die(source);
    }

    /** One tick of vanilla's death, which the server's body never runs itself; at the twentieth it is removed. */
    public void driveDeath() {
        tickDeath();
    }

    /** The fog gate (NET-01 / FOW-07): another match's member is never paired; under fog, only visible enemies are. */
    @Override
    public boolean broadcastToPlayer(ServerPlayer player) {
        UnitSpawnData data = spawnData;
        return data != null && BodyEvents.canSee(data, player);
    }

    @Override
    public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        UnitSpawnData data = spawnData;
        if (data != null) {
            BodyEvents.paired(player, data, true);
        }
    }

    @Override
    public void stopSeenByPlayer(ServerPlayer player) {
        super.stopSeenByPlayer(player);
        UnitSpawnData data = spawnData;
        if (data != null) {
            BodyEvents.paired(player, data, false);
        }
    }

    @Override
    public Iterable<ItemStack> getArmorSlots() {
        return List.of();
    }

    @Override
    public ItemStack getItemBySlot(EquipmentSlot slot) {
        return switch (slot) {
            case MAINHAND -> mainHand.isEmpty() ? restMain : mainHand;
            case OFFHAND -> offHand.isEmpty() ? restOff : offHand;
            case HEAD -> worn[0];
            case CHEST -> worn[1];
            case LEGS -> worn[2];
            case FEET -> worn[3];
            default -> ItemStack.EMPTY;
        };
    }

    /** Whether a client's renderer dressed it already. */
    public boolean dressed() {
        return dressed;
    }

    /** The equipment tiers a client dressed it at (TECH-03), packed; -1 while undressed. */
    public int dressedTiers() {
        return dressedTiers;
    }

    /**
     * On a client: the look it wears, and what its hands hold at rest (ART-01), at the faction's equipment tiers
     * {@code tiers} (TECH-03), which the renderer compares to the faction's current ones to dress it again.
     */
    public void dress(
            ItemStack head, ItemStack chest, ItemStack legs, ItemStack feet, ItemStack main, ItemStack off, int tiers) {
        worn = new ItemStack[] {head, chest, legs, feet};
        restMain = main;
        restOff = off;
        dressed = true;
        dressedTiers = tiers;
    }

    /** The hands only: what the core's gear puts there on the server, or the equipment packet on a client. */
    @Override
    public void setItemSlot(EquipmentSlot slot, ItemStack stack) {
        if (slot == EquipmentSlot.MAINHAND) {
            mainHand = stack;
        } else if (slot == EquipmentSlot.OFFHAND) {
            offHand = stack;
        }
    }

    /**
     * On the server: the body holds {@code tool} and {@code load}; whether they changed. A body in a level tells its
     * trackers through the gateway, since its server tick, which would notice the change, never runs
     * ({@code LivingEntity#detectEquipmentUpdates}); a new body's spawn pairing sends them (ServerEntity.java:274).
     */
    public boolean hold(ItemStack tool, ItemStack load) {
        if (ItemStack.matches(tool, mainHand) && ItemStack.matches(load, offHand)) {
            return false;
        }
        mainHand = tool;
        offHand = load;
        return true;
    }

    @Override
    public HumanoidArm getMainArm() {
        return HumanoidArm.RIGHT;
    }

    /** The server's spawn packet; a body spawned unbound is a bug of the body registry. */
    @Override
    public void writeSpawnData(RegistryFriendlyByteBuf buffer) {
        UnitSpawnData data = spawnData;
        if (data == null) {
            throw new IllegalStateException("unit body " + getId() + " spawned without its spawn data");
        }
        UnitSpawnData.STREAM_CODEC.encode(buffer, data);
    }

    @Override
    public void readSpawnData(RegistryFriendlyByteBuf additionalData) {
        spawnData = UnitSpawnData.STREAM_CODEC.decode(additionalData);
        setRank(spawnData.rank());
    }
}

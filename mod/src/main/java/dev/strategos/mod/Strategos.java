package dev.strategos.mod;

import dev.strategos.mod.registry.ModDataMaps;
import dev.strategos.mod.registry.ModEntityTypes;
import dev.strategos.mod.registry.ModPayloads;
import dev.strategos.mod.registry.ModSounds;
import dev.strategos.mod.registry.ModTickets;
import dev.strategos.mod.server.body.BodyEvents;
import dev.strategos.mod.server.command.DebugCommands;
import dev.strategos.mod.server.command.StrategosCommands;
import dev.strategos.mod.server.commander.CommanderGuard;
import dev.strategos.mod.server.commander.ObserverRules;
import dev.strategos.mod.server.content.TemplateReloadListener;
import dev.strategos.mod.server.content.TemplateSync;
import dev.strategos.mod.server.tick.TickDriver;
import dev.strategos.mod.server.world.MatchGrowth;
import dev.strategos.mod.server.world.MatchSpawns;
import dev.strategos.mod.server.world.Protection;
import java.util.List;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.entity.living.LivingDestroyBlockEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.PistonEvent;
import net.neoforged.neoforge.event.level.block.CropGrowEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapsUpdatedEvent;

/** The common entry; it never references the client package, whose entry is {@code StrategosClient}. */
@Mod(Strategos.MOD_ID)
public final class Strategos {
    public static final String MOD_ID = "strategos";

    /**
     * FML injects the mod bus and the container (FMLModContainer#constructMod); the server's lifecycle, ticks and entity
     * events come from the game bus.
     */
    public Strategos(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, StrategosConfig.SPEC, StrategosConfig.FILE);
        ModEntityTypes.register(modBus);
        ModSounds.register(modBus);
        ModDataMaps.register(modBus);
        ModTickets.register(modBus);
        ModPayloads.register(modBus);
        IEventBus game = NeoForge.EVENT_BUS;
        game.addListener(ServerAboutToStartEvent.class, StrategosServer::onAboutToStart);
        game.addListener(ServerStartedEvent.class, StrategosServer::onStarted);
        game.addListener(ServerStoppingEvent.class, StrategosServer::onStopping);
        game.addListener(ServerStoppedEvent.class, StrategosServer::onStopped);
        game.addListener(ServerTickEvent.Pre.class, TickDriver::onServerTickPre);
        game.addListener(ServerTickEvent.Post.class, StrategosServer::onTickPost);
        game.addListener(PlayerTickEvent.Post.class, CommanderGuard::onPlayerTick);
        game.addListener(PlayerEvent.PlayerLoggedInEvent.class, StrategosServer::onLoggedIn);
        game.addListener(PlayerEvent.PlayerLoggedOutEvent.class, StrategosServer::onLoggedOut);
        game.addListener(LevelTickEvent.Pre.class, TickDriver::onLevelTickPre);
        game.addListener(EntityJoinLevelEvent.class, BodyEvents::onJoin);
        game.addListener(EntityLeaveLevelEvent.class, BodyEvents::onLeave);
        game.addListener(PlayLevelSoundEvent.AtEntity.class, BodyEvents::onUnitSound);
        game.addListener(RegisterCommandsEvent.class, StrategosCommands::onRegister);
        game.addListener(RegisterCommandsEvent.class, DebugCommands::onRegister);
        game.addListener(DataMapsUpdatedEvent.class, StrategosServer::onDataMapsUpdated);
        game.addListener(TagsUpdatedEvent.class, StrategosServer::onTagsUpdated);
        game.addListener(
                AddReloadListenerEvent.class, event -> reloadListeners().forEach(event::addListener));
        game.addListener(OnDatapackSyncEvent.class, TemplateSync::onDatapackSync);
        game.addListener(ChunkWatchEvent.Sent.class, StrategosServer::onChunkSent);
        game.addListener(ChunkEvent.Load.class, StrategosServer::onChunkLoad);
        game.addListener(LivingIncomingDamageEvent.class, ObserverRules::onIncomingDamage);
        game.addListener(AttackEntityEvent.class, ObserverRules::onAttack);
        game.addListener(PlayerInteractEvent.RightClickBlock.class, ObserverRules::onRightClickBlock);
        game.addListener(PlayerInteractEvent.LeftClickBlock.class, ObserverRules::onLeftClickBlock);
        game.addListener(PlayerInteractEvent.EntityInteract.class, ObserverRules::onEntityInteract);
        game.addListener(CropGrowEvent.Pre.class, MatchGrowth::onCropGrowPre);
        game.addListener(MobSpawnEvent.PositionCheck.class, MatchSpawns::onPositionCheck);
        game.addListener(BlockEvent.BreakEvent.class, Protection::onBreak);
        game.addListener(BlockEvent.EntityPlaceEvent.class, Protection::onPlace);
        game.addListener(PlayerInteractEvent.RightClickBlock.class, Protection::onUseBlock);
        game.addListener(BlockEvent.FluidPlaceBlockEvent.class, Protection::onFluidPlace);
        game.addListener(ExplosionEvent.Detonate.class, Protection::onDetonate);
        game.addListener(PistonEvent.Pre.class, Protection::onPiston);
        game.addListener(EntityMobGriefingEvent.class, Protection::onMobGriefing);
        game.addListener(LivingDestroyBlockEvent.class, Protection::onLivingDestroy);
        game.addListener(PlayerInteractEvent.RightClickItem.class, Protection::onUseItem);
    }

    /** The listeners every data pack reload gets, made fresh for each; the engine-surface inventory reads them (B12). */
    public static List<PreparableReloadListener> reloadListeners() {
        return List.of(new TemplateReloadListener());
    }
}

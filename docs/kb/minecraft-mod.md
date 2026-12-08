# Minecraft mods on NeoForge 1.21.1

Facts and pitfalls of the toolchain, tests and licences for Minecraft Java mods. The reference
is this repository (an RTS mod): [02-tooling.md](../02-tooling.md),
[05-testing.md](../05-testing.md), [research/](../research/) (verified reports with sources).
Saves (`SavedData`) — [minecraft-mod-data.md](minecraft-mod-data.md), GameTest and measurements —
[minecraft-mod-gametest.md](minecraft-mod-gametest.md), client (window focus, screenshots, frame,
Xvfb) — [minecraft-mod-client.md](minecraft-mod-client.md), build (Gradle, MDG, Spotless,
ErrorProne) — [minecraft-mod-build.md](minecraft-mod-build.md).

## Versions and toolchain (checked 2026-10-20)

- 1.21.1 is the main version of the NeoForge ecosystem: Modrinth has 21.5k mods and 2.2k
  modpacks for it, against 9.7k and 99 for all 26.x together. The 21.1 branch is alive: about
  ten builds in October 2026; 21.1.262 closes three GitHub advisories on networking, 21.1.264
  syncs attachments with a per-player filter and on the first send.
- 26.x (26.1 on 24.03.2026, 26.3 on 15.09.2026) needs Java 25 and ships without obfuscation,
  but it breaks every quarter (rendering, GUI, input).
- The official MDK `NeoForgeMDKs/MDK-1.21.1-ModDevGradle`: Gradle 9.2.1, ModDevGradle 2.0.148,
  Parchment 1.21.1/2024.11.17, foojay-resolver 1.0.0. A cold build on an M4 Pro takes 98 s; the
  Gradle caches are about 1 GB.
- Gradle installs JDK 21 itself through foojay into `~/.gradle/jdks` (Temurin 21.0.12). Do not
  install `openjdk@21` from Homebrew: keg-only JDKs get mixed up in the lookup. The daemon can
  run on the Homebrew JDK 25 (Gradle >= 9.1), but it is better to pin it to 21 with
  `gradle/gradle-daemon-jvm.properties`.

## Server config: read it no earlier than `ServerAboutToStartEvent`

A `SERVER` config (`ModConfigSpec`) is loaded from the world's `serverconfig/` right before
`ServerAboutToStartEvent` (ServerLifecycleHooks.java:96), the same way on a dedicated, an
integrated and a GameTest server; an earlier `.get()` throws. Register with
`ModContainer#registerConfig(Type, spec, name)`; FML passes the container to the `@Mod`
constructor together with the bus: `IEventBus`, `ModContainer`, `FMLModContainer`, `Dist` are
allowed in any order (FMLModContainer#constructMod, javap). There is no public list of registered
configs: the `ConfigTracker` maps are package-private, so the inventory test reads its own list,
from which the mod also registers.

## Brigadier: two `register(literal("x"))` merge into one root; `word()` and `=`

- A second `dispatcher.register(literal("strategos")...)` does not replace the first:
  `CommandNode.addChild` merges its children into the existing node. `requires` stays from the
  first root.
- So subcommands can be registered from a separate class without touching the main one.
- `StringArgumentType.word()` takes only `[0-9A-Za-z_\-.+]`: an argument like `seed=3` stops at
  `=`, and the command silently finds no branch ("Incorrect argument"). For `key=value` in the
  tail use `greedyString()` and parse it yourself (or `string()` with quotes).

## A block batch with `UPDATE_KNOWN_SHAPE`: what still changes the states

The flags `UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE` silence neighbour updates, but not `onPlace`:
sand and gravel schedule a falling tick, water and lava schedule a flow tick (place them after
the supports, liquids last, into closed banks). Any `updateShape` on leaves schedules a tick, and
on it `distance` is recomputed, even with `persistent=true` — so a shape pass over the edge of an
imported piece breaks a byte-for-byte comparison (in Strategos the map hash did not match). Grass
under an opaque block turns into dirt on a random tick; non-persistent leaves without logs decay.
Air is not written into tiles, so an import is placed only into empty space.

## Chunk unload: the leave event has no reason, and the entity can come back

A real unload sends `EntityLeaveLevelEvent` when the chunk section becomes HIDDEN
(`stopTracking`), and `getRemovalReason()` is still `null` at that moment: `UNLOADED_TO_CHUNK` is
set later by `unloadEntity`, silently. If nothing is done on `null`, the entity stays in the
hidden section and is tracked again when the chunk comes back — without an enter event. Your own
body bookkeeping ("one body per unit") must treat the body as stale on `null` and remove it
outside the engine's section flow (on the next tick); otherwise there are two bodies after the
chunk returns.

## A `MISC` entity without attributes does not complain at startup

`DefaultAttributes.validate()` checks the attributes of all types except `MobCategory.MISC`. A
`LivingEntity` with the `MISC` category (convenient for units: no spawner costs) that is not
registered in `EntityAttributeCreationEvent` passes startup silently and fails only on spawn.
Register the attributes explicitly and cover the spawn with a test.

## Block protection by events: where cancelling does not work

`EventHooks.fireFluidPlaceBlockEvent` returns `event.getNewState()` and ignores cancellation: to
stop a liquid from turning a block, the handler sets `setNewState(getOriginalState())`.
`EntityMobGriefingEvent` is not cancelled; it is decided with `setCanGrief(false)`.
`PistonEvent.Pre` is cancelled before `moveBlocks`, so the piston does not extend. In a GameTest
it is convenient to check the handlers through the hooks themselves (`EventHooks.onBlockPlace`,
`canEntityGrief`, `onEntityDestroyBlock`, `fireFluidPlaceBlockEvent`), and spawning by posting
`MobSpawnEvent.PositionCheck` and reading its `getResult()`: with `DEFAULT`, `checkSpawnPosition`
also applies the light rules, so a "before the match" control proves nothing. Block breaking —
`FakePlayerFactory.getMinecraft(level).gameMode.destroyBlock(pos)`: it posts `BreakEvent` and
returns `false` on cancel.

## jqwik >= 1.10 is not allowed

Since 1.10 the jqwik licence has an "Anti-AI Usage Clause", and 1.10.0 printed text aimed at
coding agents (LWN). Instead of property tests use `@ParameterizedTest` over a hundred seeds,
printing the seed on failure.

## `Level.getBlockState` loads the chunk, and other chunks with it (M13, 2026-12-07)

- On a server level, `getBlockState` on an unloaded chunk goes through `getChunk(…, FULL, true)`: it loads or
  generates the chunk and blocks the server thread in `managedBlock` until it is ready. While it waits, it runs
  every other queued chunk task, so a player's chunk loads finish inside the caller's stack.
- M13's perf scene counted 140 chunk loads "by Strategos" outside the area. They were survival walkers' loads,
  drained inside `OutputAppliers` reading a block for a properties-only effect. `getFluidState` and `getBlockEntity`
  behave the same way.
- Rule: code that must not load chunks reads through `getChunkNow` (`BlockWriter.loadedState`) and handles null.
  `ChunkLoadArchTest` flags these calls on `Level` and `BlockGetter` in the server's tick and world packages.

## Which tickets keep chunks loaded with nobody near (M13, 2026-12-07)

- The world spawn holds a `start` ticket at distance `spawnChunkRadius + 1` (ServerLevel.java:1402–1404). A NeoForge
  `TicketController.forceChunk` ticket sits at distance 2, level 31 (ForcedChunkManager.java:113–119). Chunks
  around either one stay FULL with no player in range.
- A test or demo that expects an area's chunks to unload must leave those chunks out of the count. M13's march
  chapter keeps 9 of 100 chunks around the match's level-alive anchor.
- A chunk kept in memory after its ticket lapsed becomes FULL again when a new ticket reaches it, with no
  `ChunkEvent.Load`. Code that waits for that event to capture a chunk waits forever. M13's follow tickets ask
  for the capture again each tick until `getChunkNow` returns the chunk.
- A demo client that re-enters RTS mode every tick pulls its player back into the match. Leaving must also stop the
  client from entering again (`DemoDirector.viewerAway`).

## Licences of other mods: ideas only

- Reign of Nether (RTS, Forge 1.20.1) — GPL-3.0-only; MineColonies, Structurize, BlockUI —
  GPL-3.0; Villager Recruits — all rights reserved; 0 A.D. — code and data GPL-2.0+, art
  CC BY-SA 3.0.
- By the FSF position, a GPL plugin to a closed host (Minecraft) is already a violation, so
  "let us make the mod GPL" is not a way out.
- An agent with GPL code in its context may reproduce it, so implementation sessions do not open
  such repositories — only behavioural notes. MIT/Apache (i113w Camera Lib, Freecam, PathWeaver,
  RVO2) are fine, with a NOTICE.

## `LevelLightEngine.hasLightWork()` does not see queued light tasks (M13, 2026-12-08)

- Every light-relevant `setBlockState` queues a `checkBlock` task through the chunk task sorter
  (`ThreadedLevelLightEngine.addTask`, ThreadedLevelLightEngine.java:131). `hasLightWork()` (LevelLightEngine.java:38)
  checks only the engines' pending changes, not those queued tasks, so it answers false while millions wait.
- M12's map import trusted it. Twenty imports back to back (the seed smoke batches) left about 13 M tasks behind,
  three such batches about 45 M (about 5 GB): the slow suite ran out of a 6 GB heap. `main` showed the same queue.
- `getChunkSource().getLightEngine().waitForPendingTasks(cx, cz)` (ThreadedLevelLightEngine.java:219) returns a
  future that completes after that chunk's earlier tasks ran. Making the import wait on it for every chunk was too
  slow: a large map's real light takes tens of seconds (100 of 625 chunks in 6 s), past M12's import and lobby time
  limits. So the import keeps M12's end, and tests that import many maps back to back wait on the barrier after each
  (`LightBarrier`); the river batch then took 16 s longer and left 0.85 M tasks instead of 12.6 M. A barrier on a
  chunk that unloaded was seen never to complete (5 chunks of a mainland seed, 40,000 ticks), so the barrier counts
  a chunk no longer loaded (`getChunkNow` null) as settled.
- Count the queue with `jcmd <pid> GC.class_histogram` (`ThreadedLevelLightEngine$$Lambda` instances).
- Lighting an imported map per block is the cost itself; writing sections and lighting each chunk once would be the
  production fix (listed for the owner).

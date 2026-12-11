# Knowledge base

Facts and pitfalls that cost a debugging session and may recur: how Minecraft 1.21.1, NeoForge,
the toolchain and an RTS simulation actually behave. Project decisions live in the specs, the
architecture and the ADRs; this is what the engine and the tools do. Moved here from the owner's
private notes on 2026-10-25, so every developer has it.

Read only the file the task needs. A file past ~150 lines is split, not extended. A new pitfall is
written in the same session, into the file of its area (a branch does it on the branch).

| Question | File |
|---|---|
| Versions and toolchain, server config, block batches, chunk unloading, reads that load chunks, tickets that hold chunks, queued light tasks, Brigadier roots and `word()` against `=`, protecting blocks with events (where cancelling does not work), licences | [minecraft-mod.md](minecraft-mod.md) |
| Build: sources jar, Spotless, the dev runtime, MDG, the Spotless/compile race, `:mod:test` as a server, ErrorProne, `build/` in `.gitignore` and a package named `build`, two worktrees and one smoke port | [minecraft-mod-build.md](minecraft-mod-build.md) |
| Save/reload: stable template identities, legacy custom indices, atomic reload guards, terminal lifecycle, pending terrain baselines, unsaved state that breaks a mid-match replay | [save-reload-identities.md](save-reload-identities.md) |
| Recipient boundaries: queued and asynchronous origins, per-player generations, full-join snapshots and co-op vision deltas | [recipient-rejoin.md](recipient-rejoin.md) |
| Commander bodies: complete mock connection ticks, listener position restoration, skipped spectator ticks and player-body fog refresh | [commander-body-guards.md](commander-body-guards.md) |
| Cloud gates: aggregate deadlines, concurrent test JVMs and incomplete XML evidence | [cloud-gates.md](cloud-gates.md) |
| Cloud-only validation snapshots: executor boundaries, source/index selection, evidence and bounded repair | [cloud-validation.md](cloud-validation.md) |
| JMH: a CPU-load profiler can contaminate the allocation gate; reusable Linux cumulative counters | [jmh-profiler-allocation.md](jmh-profiler-allocation.md) |
| Lobby: detached readiness, configuration versus state revisions, runtime admission and launch durability, an appended wire tail that cannot be embedded | [lobby-readiness.md](lobby-readiness.md) |
| Team damage: frozen-shot source provenance and dead/reused shooter migration | [frozen-damage-authority.md](frozen-damage-authority.md) |
| Data: SavedData, an unreadable file, the IO worker, DFU, a reload listener at start-up, test datapacks with errors, a data map without `synced` is invisible to the client, the 16-field limit of `RecordCodecBuilder`, finding a mismatch after loading, a `classes` key merged as a token list | [minecraft-mod-data.md](minecraft-mod-data.md) |
| GameTest and measurements: verdict from the report, shared per-tick budgets (wait, no fixed delay), a COMPLETE building before its blocks land, retries, chunks, tickets, mass generation, CPU load, blocks next to a moving unit, tick pacing for measurements, work in Post outside MSPT, a batch without its after-batch hook, fog pairing within the tracking range | [minecraft-mod-gametest.md](minecraft-mod-gametest.md) |
| GameTest arena and players: coordinates, barriers, the roof and vanilla trees, the heightmap, a large arena, FakePlayer, a mock player with packets, names ≤ 16, operator level 0, batches on one spot and shared services, the heightmap of an unloaded chunk, blocks above the arena, commands to a preparing match | [minecraft-mod-gametest-arena.md](minecraft-mod-gametest-arena.md) |
| Client: window focus, repeatable screenshots and frozen bodies, freezing on a condition, the cursor from code, `renderDistance` not reaching the server, frame and tick timing, JFR on a Mac, a client command from code, Xvfb on CI, step interpolation, no plain letter left for a new key | [minecraft-mod-client.md](minecraft-mod-client.md) |
| Client rendering: an own GUI layer and F1, section geometry dirty marks lost under Sodium, particles past 32 blocks, camera vectors, armour and hand layers of a renderer and their cost in a crowd (vanilla and Sodium), `GuiGraphics` fills over `blit`, "long ago" as `Long.MIN_VALUE`, vanilla animal models for an own entity, scenes "in stages" with `/tick sprint` | [minecraft-mod-client-render.md](minecraft-mod-client-render.md) |
| Network: NeoForge payloads, a disconnect from a codec, a player's channel, a mock connection, flushing packets in a tick, dirty data of a new entity, pairing a joining player with standing entities, teleport after the connection tick, tracking range by client, packet bytes via JFR PacketSent, server-side entity sounds, body equipment without a server tick | [minecraft-mod-net.md](minecraft-mod-net.md) |
| RTS simulation in Java: ORCA (head-on pairs, standing and walking units), crowd arrival, group formation and slot checks (angled ranks), large formations, vision before the world phase, a wall of trees as one node, invented surfaces that must match the blocks, a gate column with a top above it, a handle kept for a later check outliving its unit, one victory resolution per tick, a stamp touched at every mutation, references dropped where an object dies, neutral as neither allied nor hostile, a spec's rate model checked against the data, a dropped object keeping its carrier's height, startup commands in canonical order | [rts-sim.md](rts-sim.md) |
| The stuck ladder and its backstop: a re-path, and the last point of a truncated route, are not progress; a bot's repeated order; a backstop restarting where the stall check does; a step and the leg check crossing the same columns at a corner; finding a given-up order in a perf journal | [rts-sim-ladder.md](rts-sim-ladder.md) |
| Measuring the core: the pathfinding job pool, `Arrays.sort` allocations, a for-each over a `List` in a hot path, JMH `-prof gc` background, an exception in `@Setup` silently dropping a benchmark, `jmhCompare` on another machine, JMH straight after an all-core run | [rts-sim-perf.md](rts-sim-perf.md) |
| Large-unit clearance: adjacent construction eviction, mixed formation recovery, ordered changed-page notifications, a large page that depends on its neighbours' residency | [rts-sim-large.md](rts-sim-large.md) |
| Analytic combat: used-empty shot allocators, release/movement phase alignment, circular and layered hit footprints | [rts-sim-combat.md](rts-sim-combat.md) |
| RTS economy and construction: buildable ground ≠ walkable ground, demolition in the grid with a `pageK` delay, a target on a blocked cell, order news for an empty queue, AI slots, worker shares and the silence watchdog, expansion with storehouses and territory, an AI saving for a big price; the sim spending in the think's tick after the think; a sim effect keyed on one AI slot; a worker inside is not spare | [rts-sim-economy.md](rts-sim-economy.md) |
| Performance fixtures: first asynchronous tick interval, idle warm-up and CPU sampling, equal probe working sets, no wall-clock comparison in a unit test, keeping a Mac awake, invalid measurements | [perf-tick-spacing.md](perf-tick-spacing.md) |
| Fog foundations: signed handles, persistent observation watermarks, shared exploration, private enemy orders and per-event audiences | [fog-contracts.md](fog-contracts.md) |
| PowerShell: quote dotted Gradle property arguments | [windows-gradle-arguments.md](windows-gradle-arguments.md) |
| A tick's tail (budget A's p99): a p99 at the limit is a bug, GC first, per-system times of the slowest 1 % of ticks headless and on `main`, no hash nobody reads in an immutable value's constructor | [perf-tick-tail.md](perf-tick-tail.md) |

- [Diplomacy restore](diplomacy-restore.md): immutable authority, current-save validation versus legacy migration, live Play writers, first-tick setup and legacy state hashes.

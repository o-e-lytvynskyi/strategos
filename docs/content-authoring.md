# Strategos Content Authoring Guide

How third-party data packs add units, buildings, technologies, civilisations, scenarios, and
terrain overrides to Strategos without writing Java code (`DATA-05`,
[ADR-0012](adr/0012-template-and-content-pipeline.md),
[ADR-0027](adr/0027-save-template-identities.md),
[ADR-0028](adr/0028-civilisations-and-rule-seams.md)).

> [!IMPORTANT]
> **Clean-room policy ([ADR-0005](adr/0005-clean-room-and-licensing.md)):** Never copy code, JSON,
> models, textures, or audio from GPL or all-rights-reserved mods or games. Author all data-pack
> JSONs and optional resource-pack assets from scratch or use verified compatible open licences.

---

## 1. Data-pack and resource-pack layout

Place content files inside a standard Minecraft data pack (`pack.mcmeta` + `data/<namespace>/...`):

```text
my_pack/
  pack.mcmeta
  data/<namespace>/
    strategos/
      templates/
        template/<name>.json      # abstract bases and mixins
        unit/<name>.json          # playable units
        building/<name>.json      # buildings
      techs/<name>.json           # technologies and phases
      civs/<name>.json            # civilisations
      scenarios/<name>.json       # scripted match setups
      maps/<name>.json            # exported/packaged arena manifests
      ai/<profile>.json           # AI strategy profiles
    structure/strategos/buildings/<name>.nbt   # building blueprints
    data_maps/block/
      nav_class.json              # navigation overrides on vanilla/mod blocks
      resource_yield.json         # resource yield overrides on blocks/tags
  assets/<namespace>/             # optional resource pack for unit skins & lang keys
    textures/entity/<path>.png
    lang/en_us.json
```

**ID derivation:** A file at `data/<ns>/strategos/templates/unit/vanguard.json` gets template ID
`<ns>:unit/vanguard`. A tech at `data/<ns>/strategos/techs/forge/steel.json` gets `<ns>:forge/steel`.
A civilisation at `data/<ns>/strategos/civs/republic.json` gets `<ns>:republic`.

---

## 2. Schema versioning, migrations, and stability rules

Every template, tech, civilisation, and scenario JSON accepts an integer `"schemaVersion"` field:

- **Current version:** `1` (`ContentSchema.CURRENT = 1`).
- **Legacy version:** `0` (`ContentSchema.LEGACY = 0`, used when `"schemaVersion"` is omitted).
- **Future versions:** Any `"schemaVersion" > 1` or negative/non-integer value fails immediately at
  `"/schemaVersion"` without breaking valid sibling files.

### Canonical keys in both versions

Use `parent` for template inheritance, `time` for technology research,
`ai.profile` for civilisation AI and `victory` for scenario victory.
The speculative aliases `extends`, `researchTime`, `aiProfile` and `victoryRule`
are rejected, including in unversioned files. Unknown scenario and campaign fields
are reported with their file and JSON Pointer. Resource identifiers remain open keys.

Campaign chapter `carryOver` describes the incoming transition. Its optional
`resources`, `units` and `technology` flags must be booleans. Each defaults to
false independently on every chapter. The first chapter has no predecessor and
cannot enable any of them. The schema records intent for future campaign play.
Loading a definition does not transfer live game state.

### Stability rules

1. **Canonical hash & sync budget:** `schemaVersion` is stripped before canonical hashing
   (`TemplateSet` SHA-256). The synced client payload `TemplateSetView` is capped at **256 KiB**
   (`262,144` bytes); keep third-party packs concise.
2. **Append-only network IDs:** Within a running server session, `TemplateIdTable` and
   `TechIdTable` preserve existing numeric indices across `/reload`.
3. **In-use protection ([ADR-0027](adr/0027-save-template-identities.md)):** Reloads that delete a
   template referenced by a live unit, building, production queue, or resource node in any
   active/paused match are refused atomically; the previous `TemplateSet` stays active.
4. **No Java mod API:** External packs configure data, inheritance, modifiers, and rule seams; new
   engine archetypes or rule seams require a mod release.

---

## 3. Templates (`strategos/templates/`)

Templates support single inheritance (`"parent"`), left-to-right overlay arrays (`"mixins"`), and
`"abstract": true` base files. A template listed in another template's `"mixins"` is treated as an
overlay and is not compiled as a standalone unit.

### Inheritance and `$derive` operations

- **Class tokens:** `"classes": "+Vanguard -Spearman"` appends `Vanguard` and removes `Spearman`
  relative to the parent's `Identity/classes`.
- **Derived stats:** Any numeric field can reference another value using `"$derive"`:
  ```json
  "time": {
    "$derive": { "from": "strategos:unit/worker", "path": "Cost/time", "factor": 1.5 },
    "note": "Optional author note"
  }
  ```

### Playable unit example (`data/example_pack/strategos/templates/unit/vanguard.json`)

```json
{
  "schemaVersion": 1,
  "parent": "strategos:template/unit_infantry",
  "Identity": {
    "name": "example_pack.unit.vanguard",
    "icon": "minecraft:iron_sword",
    "classes": "+Vanguard"
  },
  "UnitMotion": {
    "walkSpeed": 0.25,
    "turnRate": 0.35,
    "mobility": "infantry"
  },
  "Body": {
    "entityType": "strategos:unit_humanoid",
    "model": "humanoid",
    "skin": "example_pack:units/vanguard",
    "width": 0.6,
    "height": 1.8,
    "radius": 0.4
  },
  "Health": { "max": 120 },
  "Attack": {
    "Melee": {
      "hack": 5,
      "pierce": 4,
      "reach": 1.2,
      "prepare": 10,
      "repeat": 20,
      "bonus": { "Cavalry": 2.5 },
      "preferred": "Infantry",
      "restrictedClasses": "Structure"
    },
    "Structure": { "fire": 6, "prepare": 10, "repeat": 20 }
  },
  "Resistance": { "hack": 6, "pierce": 5, "crush": 2 },
  "Cost": {
    "resources": { "food": 60, "wood": 45, "iron": 15 },
    "population": 1,
    "time": 16
  },
  "Loot": { "resources": { "food": 12, "iron": 5 } },
  "Capture": { "strength": 3.0 },
  "Promotion": { "value": 120 },
  "Behaviour": { "stance": "aggressive" }
}
```

### Template component reference

| Section | Purpose & key fields |
|---|---|
| `Identity` | `name` (lang key), `icon` (optional item id), `classes` (space-separated tokens or `+`/`-` edits) |
| `UnitMotion` | `walkSpeed` (> 0 blocks/tick), `turnRate` (> 0), `mobility` (`"infantry"` or `"large"`, `large` requires `Body/radius >= 0.7`) |
| `Body` | `entityType` (`strategos:unit_humanoid`, `strategos:unit_fauna`, `strategos:unit_mount`, `strategos:unit_large`), `model` (`humanoid`, `chicken`, `pig`, `sheep`, `ram`), `skin` (`""`, shipped `strategos:units/*`, or external `<ns>:<path>`), `width`, `height`, `radius` |
| `Attack/Melee` | `hack`, `pierce`, `crush`, `fire`, `reach`, `prepare`, `repeat`, `bonus` (`{ "<Class>": <multiplier> }`), `preferred`, `restrictedClasses` |
| `Attack/Ranged` | `hack`, `pierce`, `crush`, `fire`, `range`, `prepare`, `repeat`, `speed`, `spread`, `highGround` (`rangePerBlock`, `damagePerBlock`, `maxBlocks`), `preferred` |
| `Attack/Structure` | `fire`, `prepare`, `repeat` (anti-building torch damage) |
| `Attack/Building` | `arrows`, `perGarrisoned`, `interval`, `pierce`, `range`, `speed`, `spread`, `preferred` (tower/centre garrison arrows) |
| `Resistance` | `hack`, `pierce`, `crush`, `fire` |
| `Health` | `max` (> 0) |
| `Cost` | `resources` (`{ "food": ..., "wood": ..., "stone": ..., "iron": ... }`), `population`, `time` (seconds) |
| `Loot` | `resources` awarded to the attacker's faction on kill/razing |
| `Capture` | `strength` (capture rate against `Capturable` buildings) |
| `Promotion` | `value` (XP/promotion value); rank tiers inherit via `strategos:template/unit_base` |
| `Behaviour` | `stance`: `"violent"`, `"aggressive"`, `"defensive"`, `"stand_ground"`, `"passive"` |
| `Abilities` | Named ability entries (see `AbilityChecks` & `strategos:template/healer` / `ram` examples) |

### Buildings and blueprints (`strategos/templates/building/` + `structure/strategos/buildings/*.nbt`)

```json
{
  "schemaVersion": 1,
  "parent": "strategos:template/building_base",
  "Identity": {
    "name": "example_pack.building.watchpost",
    "icon": "minecraft:oak_fence",
    "classes": "+Tower +Village"
  },
  "Building": { "blueprint": "example_pack:watchpost", "material": "stone" },
  "Capturable": { "points": 600, "regen": 8, "garrisonRegen": 1 },
  "TerritoryInfluence": { "weight": 250, "radius": 18, "root": 0 },
  "GarrisonHolder": { "capacity": 4, "classes": "Infantry Ranged", "heal": 0, "ejectBelow": 0.1 },
  "Attack": {
    "Building": { "arrows": 1, "perGarrisoned": 1, "interval": 30, "pierce": 6, "range": 14, "speed": 1.2, "spread": 0.05 }
  },
  "Resistance": { "fire": 0 },
  "Health": { "max": 900 },
  "Cost": { "resources": { "wood": 80, "stone": 100 }, "time": 40 }
}
```

**Blueprint rules (`TemplateLint`):**
- Structure NBT lives at `data/<ns>/structure/strategos/buildings/<name>.nbt` (`blueprint` value `<ns>:<name>`).
- Every block state in the palette must be non-flammable (`!isFlammable`) and must not carry a block
  entity (only `minecraft:bell` is allowed).
- Buildings with a `"Trainer"` section (`{ "units": "...", "batchExponent": 0.8 }`) must include a
  `"spawn"` marker in the blueprint.
- `"Researcher"` lists space-separated tech IDs (`{ "techs": "strategos:phalanx ..." }`).

---

## 4. Technologies (`strategos/techs/`)

```json
{
  "schemaVersion": 1,
  "name": "example_pack.tech.heavy_shields",
  "icon": "minecraft:shield",
  "classes": ["Infantry"],
  "cost": { "wood": 80, "iron": 60 },
  "time": 35,
  "requires": { "tech": "strategos:phase_town" },
  "effects": [
    { "path": "Resistance/pierce", "op": "ADD", "value": 2, "filter": "Vanguard" }
  ],
  "unlocks": [],
  "excludes": []
}
```

- Phase technologies carry the `"Phase"` class token and an integer `"ordinal"` (`0..255`); regular
  technologies must omit `"ordinal"`.
- `"supersedes"` replaces an earlier tech; `"excludes"` declares mutually exclusive tech choices
  (each side of an exclusion pair must list the other).

---

## 5. Civilisations (`strategos/civs/`)

```json
{
  "schemaVersion": 1,
  "name": "example_pack.civ.vanguard_league",
  "phases": ["strategos:phase.0", "strategos:phase.1", "strategos:phase.2"],
  "roster": {
    "templates": "*",
    "techs": "*"
  },
  "centreClass": "CivicCentre",
  "roles": {
    "centre": "strategos:building/civic_centre",
    "house": "strategos:building/house",
    "worker": "strategos:unit/worker",
    "infantry": "example_pack:unit/vanguard"
  },
  "start": {
    "resources": { "food": 300, "wood": 150, "stone": 100, "iron": 100 },
    "entities": [
      { "role": "centre" },
      { "role": "worker", "dz": 9, "count": 5, "spread": 2 },
      { "role": "infantry", "dx": -4, "dz": 10, "count": 2, "spread": 1.5 }
    ]
  },
  "bonuses": [
    { "path": "Health/max", "op": "MUL", "value": 1.05, "filter": "Infantry" }
  ],
  "rules": {
    "population": { "id": "fixed", "params": { "cap": 150 } }
  },
  "ai": { "profile": "skirmish" }
}
```

- `"roster"` accepts `"*"` or explicit arrays of allowed template/tech IDs.
- `"rules"` binds per-seam variants from `RuleCatalogue` ([ADR-0028](adr/0028-civilisations-and-rule-seams.md)).
  Unknown variant IDs or invalid parameters fail validation at reload time.

---

## 6. Scenarios (`strategos/scenarios/`) and NeoForge data maps

### Scenarios

```json
{
  "schemaVersion": 1,
  "map": "strategos:proving_ground",
  "victory": "civic_centre",
  "slots": [
    {
      "player": "human",
      "civ": "example_pack:vanguard_league",
      "kit": true,
      "resources": { "food": 400, "wood": 200 },
      "entities": [
        { "template": "example_pack:unit/vanguard", "dx": 0, "dz": 8, "count": 4, "spread": 2.0 }
      ]
    },
    {
      "player": "ai:skirmish",
      "kit": true,
      "entities": []
    }
  ]
}
```

### Block data maps (`data/<ns>/data_maps/block/`)

- `nav_class.json`: maps block IDs or block tags to Strategos navigation classes (`walkable`,
  `blocked`, `water`, `ramp`, etc.).
- `resource_yield.json`: maps block IDs or tags (`#minecraft:logs`) to resource type, yield per
  block, and optional regrowth rate.

---

## 7. Validation, hot reload, and troubleshooting

- **Reload in game:** run `/reload`, then `/strategos templates errors` to inspect any compiler,
  linter, or rule-catalogue problems.
- **Diagnostic format:** Every problem names `<file>: <json-pointer>: <message>`. Typos on known
  keys include `(did you mean '<candidate>'?)` suggestions when within edit distance 2.
- **Common pitfalls:**
  - Setting `"Body/skin"` under the `"strategos:"` namespace to an unshipped path fails `/Body/skin`;
    use your own namespace (`example_pack:units/vanguard`) for custom textures.
  - Using `"schemaVersion"` > `1` or non-integer values rejects that file at `/schemaVersion`.
  - Removing a template currently used in a running match refuses the entire reload until the match
    ends or restores the template.

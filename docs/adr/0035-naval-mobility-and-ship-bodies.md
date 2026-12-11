# ADR-0035: Naval mobility, ship bodies and unit carriers

Date: 2026-12-08

## Status

Accepted 2026-12-10, as built at M14 T23: `NavalPathTests.aroundIslands` and `TransportTests.tenAcross` pass in the slow
batch (2026-12-10). It was
Proposed 2026-12-08 with the [M14 spec](../milestones/M14-expansion.md) (§2.12, §2.13). What the build changed in
decision 3 is listed under "As built" below.

## Context

M14 brings ships (UNIT-08) on water navigation (PATH-14). Three questions have no answer in the architecture yet:
- **Where ships move.** The path grid knows two mobility classes, INFANTRY and LARGE, both on land surfaces. Water is
  captured today only as SHALLOW_WATER (passable, costly) and DEEP_WATER (impassable).
- **What a ship's body is.** Every unit has a kinematic body of one of four entity types (`unit_humanoid`,
  `unit_fauna`, `unit_mount`, `unit_large`); UNIT-08 asks an ADR to decide between a body mode and an entity type.
- **Where carried units are.** Garrisons hold units inside buildings as records; a transport must hold them inside a
  unit that moves.

Vanilla boats are physics vehicles ridden by players and mobs. The core owns movement (ADR-0008), so they do not fit.

## Decision

1. **A third mobility class, NAVAL (code 2),** with its own surface grid, portals and components (`WaterNavigation`,
   beside `LargeNavigation`). A naval surface is a water column at least 2 deep with 2 clear blocks above it; its floor
   is the water's surface. SHORE (surface kind 3) marks a naval surface next to standable land within a rise of 1:
   docks are placed on it and transports load and unload there. The grid is built only in matches whose content puts a
   naval template or a dock in play, so maps without water keep their memory (budget G) and their hashes.
2. **Ships are an entity type, `strategos:unit_ship`,** with the same kinematic body path as every unit: the core
   moves it, the adapter poses it. Its model and dimensions come from the template (`Body/model`), as for the other
   types. No vanilla `Boat` is used.
3. **Carriers generalise the garrison.** `CarrierStore` holds units as records inside a holder that is a building or
   a unit; `Garrisons`' API stays and its building case becomes one holder kind. A transport loads at its landing point
   (a SHORE cell and its land neighbour) and unloads onto the land cells next to it. A destroyed carrier kills its
   carried units, as a destroyed garrison building ejects them today only because buildings are on land.
4. **Fish are resource nodes on water cells** (`MaterialKind.FISH`), shown by blocks written at cosmetic priority (sea
   pickles, kelp), never by entities.

## Consequences

- Open-world areas store a third summary per page (`AreaTerrainStore` format 3).
- `MobilityClass.code()`, `MapChecker` and every loop over mobility classes handle three values.
- A ship's projectile rules are CMB-04's; naval artillery stays out of scope.
- Carried units do not tick as bodies; their records are hashed and saved with the carrier, as garrisoned units are.

## Alternatives

- **A body mode on `unit_large`.** Cheaper in entity types, but a ship's model, hit box and bobbing differ from a
  ram's, and the client renderer would branch on the mode everywhere.
- **Vanilla boats driven by the adapter.** Their physics fight the core's positions, and passengers would need real
  entities.
- **Water as a cost on the LARGE grid.** Ships would share land portals and components, so reachability would be
  wrong at every shore.

## As built (M14 T23)

Decisions 1, 2 and 4 stand as written. Decision 3 was built differently in these ways:

- **No `CarrierStore`.** Cargo is a garrison row keyed by the hull's handle: `GarrisonStore` holds a holder that is a
  building or a unit (`carriers()` lists the unit holders), and the rules are `sim.naval.Carriers`. `Garrisons`' API
  stays as the decision says.
- **Wire ids 51 and 52,** not the spec's 48 and 49 (48 is SetRelation, 49 Tribute, 50 SpawnShoals: the diplomacy and fishing commands came first): `LOAD` (units, hull)
  and `UNLOAD` (hull, a land cell).
- **Boarding is own-faction only,** so there is no ex-ally rule; a unit already inside a holder, a ship, or a unit of a
  class the hull does not admit is refused.
- **A voyage is a plain MOVE order with a reserved slot** (`Carriers.UNLOAD_SLOT`) carrying the unload's goal; the cargo
  steps out when the hull reaches its shore cell. A voyage that ends with cargo still aboard (its order replaced, or the
  hull stopped short) sends the faction `ORDER_FAILED` with the detail `unload`.
- **A sunk transport kills its cargo,** each death recorded; a deleted one does the same.
- **Warships cannot attack buildings** under CMB-04 (ranged units hit units only); naval artillery stays out of scope.
- **The client** sends `LOAD` for a right click of land units on an own transport and `UNLOAD` for a right click of a
  loaded transport on land (the click on water stays a plain move); the command card shows an unload button for a loaded
  transport (each hull to the land nearest it) and the panel shows `n / 10 aboard`. The cargo count rides `unit_detail`
  as a fifth trailer (`UnitDetail.cargo`), absent for a frame that queries no transport.

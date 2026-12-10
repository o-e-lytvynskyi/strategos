package dev.strategos.core.content;

/** The built-in building templates' JSON text, moved out of {@link BuiltinTemplates}. */
final class BuiltinBuildings {
    static final String BUILDING_BASE = """
            {
              "abstract": true,
              "Identity": { "classes": "Structure" },
              "Vision": { "night": 0.6 },
              "Building": { "material": "stone" },
              "Placement": { "territory": 1 },
              "GarrisonHolder": { "ejectBelow": 0.1 },
              "Health": { "max": 500 },
              "Resistance": { "fire": 7 },
              "DamageStages": { "first": 85, "second": 65, "third": 35 }
            }
            """;
    static final String CIVIC_CENTRE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.civic_centre", "icon": "minecraft:bell", "classes": "+CivicCentre" },
              "Building": { "blueprint": "strategos:civic_centre" },
              "Capturable": { "points": 2000, "regen": 30, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 65535, "radius": 56, "root": 1 },
              "Placement": { "territory": 2, "spacing": 64 },
              "Health": { "max": 2000 },
              "Vision": { "light": 12 },
              "Attack": { "Building": { "arrows": 3, "perGarrisoned": 1, "interval": 80, "pierce": 8, "range": 24 } },
              "Loot": { "resources": { "wood": 60, "stone": 60, "iron": 50 } },
              "Cost": { "resources": { "wood": 300, "stone": 200, "iron": 100 }, "time": 150 },
              "Dropsite": { "resources": "food wood stone iron" },
              "Housing": { "capacity": 20 },
              "GarrisonHolder": { "capacity": 20, "classes": "Worker Infantry", "heal": 1 },
              "Trainer": { "units": "strategos:unit/worker", "batchExponent": 0.8 },
              "Limit": { "count": 1 },
              "Researcher": { "techs": "strategos:phase_town" }
            }
            """;
    static final String FIELD = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.field", "icon": "minecraft:wheat", "classes": "+Field" },
              "Building": { "blueprint": "strategos:field", "material": "wood" },
              "Resistance": { "fire": 0 },
              "Footprint": { "obstructs": 0 },
              "Health": { "max": 200 },
              "Loot": { "resources": { "wood": 12 } },
              "Cost": { "resources": { "wood": 60 }, "time": 20 },
              "Field": { "amount": 300, "ripenTime": 30, "reseed": { "wood": 40 } }
            }
            """;
    static final String HOUSE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.house", "icon": "minecraft:oak_door", "classes": "+House +Village" },
              "Building": { "blueprint": "strategos:house", "material": "wood" },
              "Capturable": { "points": 400, "regen": 5, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 16, "root": 0 },
              "Resistance": { "fire": 0 },
              "Health": { "max": 400 },
              "Loot": { "resources": { "wood": 16 } },
              "Cost": { "resources": { "wood": 80 }, "time": 30 },
              "Vision": { "light": 8 },
              "Housing": { "capacity": 5 },
              "GarrisonHolder": { "capacity": 5, "classes": "Worker" }
            }
            """;
    static final String BARRACKS = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.barracks", "icon": "minecraft:shield", "classes": "+Barracks +Village" },
              "Building": { "blueprint": "strategos:barracks", "material": "wood" },
              "Capturable": { "points": 800, "regen": 10, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 24, "root": 0 },
              "Resistance": { "fire": 0 },
              "Health": { "max": 1200 },
              "Loot": { "resources": { "wood": 40, "stone": 20, "iron": 10 } },
              "Cost": { "resources": { "wood": 200, "stone": 100, "iron": 50 }, "time": 60 },
              "Trainer": { "units": "strategos:unit/infantry strategos:unit/archer strategos:unit/horseman", "batchExponent": 0.8 },
              "Researcher": { "techs": "strategos:phalanx strategos:skirmish_drill" }
            }
            """;

    /**
     * The net indices the built-in set gives, in the order its templates arrived: M2's units first, so their indices
     * stay 0 and 1 whatever ids later templates sort under (M3 spec §9 R10); a new id is appended.
     */
    static final String TOWER = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.tower", "icon": "minecraft:crossbow", "classes": "+Tower +Town" },
              "Building": { "blueprint": "strategos:tower" },
              "Capturable": { "points": 800, "regen": 10, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 24, "root": 0 },
              "Health": { "max": 1000 },
              "Vision": { "range": 24, "light": 24 },
              "Attack": { "Building": { "arrows": 1, "perGarrisoned": 1, "interval": 40, "pierce": 10, "range": 28 } },
              "GarrisonHolder": { "capacity": 5, "classes": "Infantry" },
              "Loot": { "resources": { "wood": 20, "stone": 30 } },
              "Cost": { "resources": { "wood": 100, "stone": 150 }, "time": 75 }
            }
            """;

    static final String SENTRY_TOWER = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.sentry_tower", "icon": "minecraft:bow", "classes": "+Tower" },
              "Building": { "blueprint": "strategos:sentry_tower", "material": "wood" },
              "Capturable": { "points": 400, "regen": 5, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 20, "root": 0 },
              "Resistance": { "fire": 0 },
              "Health": { "max": 400 },
              "Vision": { "range": 20, "light": 20 },
              "Attack": { "Building": { "arrows": 1, "perGarrisoned": 1, "interval": 40, "pierce": 8, "range": 24 } },
              "GarrisonHolder": { "capacity": 3, "classes": "Infantry" },
              "Loot": { "resources": { "wood": 20 } },
              "Cost": { "resources": { "wood": 100 }, "time": 40 },
              "Upgrade": {
                "to": "strategos:building/tower",
                "time": 50,
                "requires": "strategos:phase_town",
                "Cost": { "resources": { "wood": 50, "stone": 100 } }
              }
            }
            """;

    static final String PALISADE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.palisade", "icon": "minecraft:crimson_fence", "classes": "+Wall +Decoration" },
              "Building": { "blueprint": "strategos:palisade", "material": "wood" },
              "Resistance": { "fire": 0 },
              "Health": { "max": 300 },
              "Loot": { "resources": { "wood": 3 } },
              "Cost": { "resources": { "wood": 14 }, "time": 8 },
              "Wall": { "segment": 4 }
            }
            """;

    static final String PALISADE_GATE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.palisade_gate", "icon": "minecraft:crimson_fence_gate", "classes": "+Wall +Decoration" },
              "Building": { "blueprint": "strategos:palisade_gate", "material": "wood" },
              "Resistance": { "fire": 0 },
              "Health": { "max": 500 },
              "Loot": { "resources": { "wood": 4 } },
              "Cost": { "resources": { "wood": 20 }, "time": 10 },
              "Wall": { "segment": 4, "gate": 1 }
            }
            """;

    static final String STONE_WALL = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.stone_wall", "icon": "minecraft:stone_bricks", "classes": "+Wall +Decoration +Fortification" },
              "Building": { "blueprint": "strategos:stone_wall" },
              "Health": { "max": 2400 },
              "Loot": { "resources": { "stone": 8 } },
              "Cost": { "resources": { "stone": 40 }, "time": 20 },
              "Wall": { "segment": 4, "tower": 12, "towerTemplate": "strategos:building/stone_tower", "top": 4 }
            }
            """;

    static final String STONE_WALL_GATE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.stone_wall_gate", "icon": "minecraft:iron_bars", "classes": "+Wall +Decoration +Fortification" },
              "Building": { "blueprint": "strategos:stone_wall_gate" },
              "Health": { "max": 3000 },
              "Loot": { "resources": { "stone": 10, "iron": 2 } },
              "Cost": { "resources": { "stone": 50, "iron": 10 }, "time": 21 },
              "Wall": { "segment": 4, "gate": 1, "gateLayers": 3, "gateBlock": "minecraft:iron_bars", "top": 4 }
            }
            """;

    static final String STONE_TOWER = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.stone_tower", "icon": "minecraft:stone_brick_stairs", "classes": "+Wall +Decoration +Fortification" },
              "Building": { "blueprint": "strategos:stone_tower" },
              "Health": { "max": 3600 },
              "Loot": { "resources": { "stone": 24, "wood": 4 } },
              "Cost": { "resources": { "stone": 120, "wood": 20 }, "time": 55 },
              "Wall": { "top": 4, "stair": 1 }
            }
            """;

    static final String ARSENAL = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.arsenal", "icon": "minecraft:anvil", "classes": "+Arsenal +Town" },
              "Building": { "blueprint": "strategos:arsenal" },
              "Capturable": { "points": 800, "regen": 10, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 24, "root": 0 },
              "Health": { "max": 1500 },
              "Loot": { "resources": { "wood": 40, "stone": 30 } },
              "Cost": { "resources": { "wood": 200, "stone": 150 }, "time": 90 },
              "Trainer": { "units": "strategos:unit/ram", "batchExponent": 0.8 },
              "Researcher": { "techs": "" }
            }
            """;
    static final String TEMPLE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.temple", "icon": "minecraft:golden_apple", "classes": "+Temple +Town" },
              "Building": { "blueprint": "strategos:temple" },
              "Capturable": { "points": 800, "regen": 10, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 24, "root": 0 },
              "Health": { "max": 1200 },
              "GarrisonHolder": { "capacity": 10, "classes": "Worker Infantry Healer", "heal": 3 },
              "Loot": { "resources": { "wood": 20, "stone": 40 } },
              "Cost": { "resources": { "wood": 150, "stone": 100 }, "time": 80 },
              "Trainer": { "units": "strategos:unit/healer", "batchExponent": 0.8 }
            }
            """;
    static final String MARKET = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.market", "icon": "minecraft:emerald", "classes": "+Market +Town" },
              "Building": { "blueprint": "strategos:market" },
              "Capturable": { "points": 800, "regen": 10, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 24, "root": 0 },
              "Health": { "max": 1500 },
              "Loot": { "resources": { "wood": 60 } },
              "Cost": { "resources": { "wood": 300 }, "time": 50 },
              "Market": { "barterFee": 100, "barterStep": 20, "barterRecover": 10, "barterRecoverTicks": 200, "priceMin": 250, "priceMax": 4000, "tradeGain": 5, "alliedBonus": 250 },
              "Researcher": { "techs": "strategos:cartography" },
              "Trainer": { "units": "strategos:unit/trader", "batchExponent": 0.8 }
            }
            """;
    static final String WONDER = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.wonder", "icon": "minecraft:gold_block", "classes": "+Wonder +City" },
              "Building": { "blueprint": "strategos:wonder" },
              "Capturable": { "points": 2000, "regen": 20, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 800, "radius": 32, "root": 0 },
              "Health": { "max": 5000 },
              "Vision": { "light": 16 },
              "Loot": { "resources": { "wood": 160, "stone": 200, "iron": 120 } },
              "Cost": { "resources": { "wood": 800, "stone": 1000, "iron": 600 }, "time": 240 }
            }
            """;
    static final String HEALER = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.healer", "icon": "minecraft:glistering_melon_slice", "classes": "+Healer +Organic" },
              "Promotion": { "value": 130 },
              "Loot": { "resources": { "food": 15, "iron": 3 } },
              "Capture": { "strength": 1.0 },
              "Health": { "max": 60 },
              "Behaviour": { "flee": 8, "stance": "passive" },
              "Attack": { "Melee": { "hack": 1, "reach": 1.2, "prepare": 10, "repeat": 20 } },
              "Abilities": {
                "heal": {
                  "target": "unit",
                  "range": 12,
                  "cooldown": 40,
                  "autocast": true,
                  "pick": "most_wounded_ally",
                  "icon": "minecraft:glistering_melon_slice",
                  "effects": [
                    { "kind": "heal", "params": { "amount": 5 } }
                  ]
                }
              },
              "Cost": {
                "resources": { "food": 100, "iron": 30 },
                "population": 1,
                "time": { "$derive": { "from": "strategos:unit/worker", "path": "Cost/time", "factor": 1.5 }, "note": "Training a healer takes as long as drilling a spearman" }
              },
              "Body": { "skin": "strategos:units/worker" }
            }
            """;
    static final String RAM = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.ram", "icon": "minecraft:oak_log", "classes": "+Siege +Ram" },
              "Promotion": { "value": 220 },
              "Loot": { "resources": { "wood": 30, "iron": 14 } },
              "Health": { "max": 500 },
              "UnitMotion": { "walkSpeed": 0.1, "mobility": "large" },
              "Attack": { "Melee": { "crush": 40, "reach": 1.5, "prepare": 20, "repeat": 40, "restrictedClasses": "Unit Field" } },
              "Resistance": { "hack": 1, "pierce": 8, "crush": 3 },
              "Cost": {
                "resources": { "wood": 150, "iron": 70 },
                "population": 3,
                "time": { "$derive": { "from": "strategos:unit/worker", "path": "Cost/time", "factor": 3 }, "note": "A ram is framed and hung in three times a worker's training" }
              },
              "Body": { "entityType": "strategos:unit_large", "model": "ram", "width": 2.0, "height": 2.0, "radius": 1.0 }
            }
            """;

    static final String STOREHOUSE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.storehouse", "icon": "minecraft:barrel", "classes": "+Storehouse +Village" },
              "Building": { "blueprint": "strategos:storehouse" },
              "Capturable": { "points": 400, "regen": 5, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 20, "root": 0 },
              "Health": { "max": 800 },
              "Loot": { "resources": { "wood": 20, "stone": 10 } },
              "Cost": { "resources": { "wood": 100, "stone": 50 }, "time": 40 },
              "Dropsite": { "resources": "wood stone iron" },
              "Researcher": { "techs": "strategos:gather_wood_1 strategos:gather_stone_1 strategos:gather_iron_1 strategos:carry_1 strategos:guild_lumber strategos:guild_mining" }
            }
            """;
    static final String FARMSTEAD = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.farmstead", "icon": "minecraft:hay_block", "classes": "+Farmstead +Village" },
              "Building": { "blueprint": "strategos:farmstead" },
              "Capturable": { "points": 300, "regen": 5, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 20, "root": 0 },
              "Health": { "max": 600 },
              "Loot": { "resources": { "wood": 20 } },
              "Cost": { "resources": { "wood": 100 }, "time": 35 },
              "Dropsite": { "resources": "food" },
              "Reseeder": { "reach": 24 },
              "Researcher": { "techs": "strategos:gather_farm_1" }
            }
            """;
    static final String CORRAL = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.corral", "icon": "minecraft:crimson_fence", "classes": "+Corral +Village" },
              "Building": { "blueprint": "strategos:corral" },
              "Capturable": { "points": 300, "regen": 5, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 20, "root": 0 },
              "Health": { "max": 500 },
              "Loot": { "resources": { "wood": 20 } },
              "Cost": { "resources": { "wood": 100 }, "time": 30 },
              "Trainer": { "units": "strategos:unit/sheep strategos:unit/pig", "batchExponent": 0.8 }
            }
            """;
    static final String DOCK = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.dock", "icon": "minecraft:oak_boat", "classes": "+Dock +Village" },
              "Building": { "blueprint": "strategos:dock", "material": "wood" },
              "Placement": { "shore": 1 },
              "Capturable": { "points": 400, "regen": 5, "garrisonRegen": 1 },
              "TerritoryInfluence": { "weight": 400, "radius": 20, "root": 0 },
              "Resistance": { "fire": 0 },
              "Health": { "max": 1200 },
              "Loot": { "resources": { "wood": 30 } },
              "Cost": { "resources": { "wood": 150 }, "time": 40 },
              "Dropsite": { "resources": "food" },
              "Trainer": { "units": "strategos:unit/fishing_boat strategos:unit/transport strategos:unit/warship", "batchExponent": 0.8 }
            }
            """;
    static final String QUARRY = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.quarry", "icon": "minecraft:stone", "classes": "+Deposit" },
              "Building": { "blueprint": "strategos:quarry" },
              "TerritoryInfluence": { "weight": 200, "radius": 12, "root": 0 },
              "Deposit": { "resource": "stone", "subtype": "rock", "amount": 2000, "slots": 3, "depleted": "minecraft:gravel" }
            }
            """;

    static final String QUARRY_LARGE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.quarry_large", "icon": "minecraft:stone", "classes": "+Deposit" },
              "Building": { "blueprint": "strategos:quarry_large" },
              "TerritoryInfluence": { "weight": 200, "radius": 12, "root": 0 },
              "Deposit": { "resource": "stone", "subtype": "rock", "amount": 5000, "slots": 6, "depleted": "minecraft:gravel" }
            }
            """;
    static final String IRON_MINE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.iron_mine", "icon": "minecraft:iron_ore", "classes": "+Deposit" },
              "Building": { "blueprint": "strategos:iron_mine" },
              "TerritoryInfluence": { "weight": 200, "radius": 12, "root": 0 },
              "Deposit": { "resource": "iron", "subtype": "ore", "amount": 1000, "slots": 3, "depleted": "minecraft:stone" }
            }
            """;
    static final String IRON_MINE_LARGE = """
            {
              "parent": "strategos:template/building_base",
              "Identity": { "name": "strategos.building.iron_mine_large", "icon": "minecraft:iron_ore", "classes": "+Deposit" },
              "Building": { "blueprint": "strategos:iron_mine_large" },
              "TerritoryInfluence": { "weight": 200, "radius": 12, "root": 0 },
              "Deposit": { "resource": "iron", "subtype": "ore", "amount": 5000, "slots": 6, "depleted": "minecraft:stone" }
            }
            """;

    private BuiltinBuildings() {}
}

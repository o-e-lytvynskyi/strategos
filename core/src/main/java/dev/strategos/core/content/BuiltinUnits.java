package dev.strategos.core.content;

/** The built-in unit and fauna templates' JSON text, moved out of {@link BuiltinTemplates}. */
final class BuiltinUnits {
    static final String UNIT_BASE = """
            {
              "abstract": true,
              "Identity": { "classes": "Unit" },
              "Vision": { "night": 0.6 },
              "UnitMotion": { "walkSpeed": 0.1875, "turnRate": 45, "mobility": "infantry" },
              "Body": { "entityType": "strategos:unit_humanoid", "model": "humanoid", "width": 0.6, "height": 1.8, "radius": 0.35 }
            }
            """;
    static final String UNIT_SOLDIER = """
            {
              "parent": "strategos:template/unit_base",
              "abstract": true,
              "Promotion": {
                "thresholds": [200, 500, 1000],
                "ranks": [
                  [
                    { "path": "Health/max", "op": "mul", "value": 1.05 },
                    { "path": "Attack/Melee/hack", "op": "mul", "value": 1.05 },
                    { "path": "Attack/Melee/pierce", "op": "mul", "value": 1.05 },
                    { "path": "Attack/Ranged/pierce", "op": "mul", "value": 1.05 }
                  ],
                  [
                    { "path": "Health/max", "op": "mul", "value": 1.10 },
                    { "path": "Attack/Melee/hack", "op": "mul", "value": 1.10 },
                    { "path": "Attack/Melee/pierce", "op": "mul", "value": 1.10 },
                    { "path": "Attack/Ranged/pierce", "op": "mul", "value": 1.10 }
                  ],
                  [
                    { "path": "Health/max", "op": "mul", "value": 1.15 },
                    { "path": "Attack/Melee/hack", "op": "mul", "value": 1.15 },
                    { "path": "Attack/Melee/pierce", "op": "mul", "value": 1.15 },
                    { "path": "Attack/Ranged/pierce", "op": "mul", "value": 1.15 }
                  ]
                ]
              }
            }
            """;
    static final String UNIT_INFANTRY = """
            {
              "parent": "strategos:template/unit_soldier",
              "abstract": true,
              "Identity": { "classes": "+Infantry +Organic" },
              "Look": { "weapon": 0, "armour": 0 }
            }
            """;
    static final String DEBUG_WALKER = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.debug_walker", "icon": "minecraft:armor_stand" },
              "UnitMotion": { "walkSpeed": 0.25 },
              "Body": { "skin": "strategos:units/debug_walker" }
            }
            """;
    static final String INFANTRY = """
            {
              "parent": "strategos:template/unit_infantry",
              "Identity": { "name": "strategos.unit.infantry", "icon": "minecraft:trident", "classes": "+Spearman" },
              "Promotion": { "value": 100 },
              "Loot": { "resources": { "food": 11, "wood": 4 } },
              "Capture": { "strength": 2.5 },
              "Attack": {
                "Melee": {
                  "hack": 3,
                  "pierce": { "$derive": { "from": "self", "path": "Attack/Melee/hack" }, "note": "A spear thrusts as hard as it cuts" },
                  "reach": 1.2,
                  "prepare": 10,
                  "repeat": 20,
                  "bonus": { "Cavalry": 2.5 }
                },
                "Structure": { "fire": 6, "prepare": 10, "repeat": 20 }
              },
              "Resistance": {
                "hack": 5,
                "pierce": { "$derive": { "from": "self", "path": "Resistance/hack" }, "note": "Shield and padding stop a thrust as well as a cut" },
                "crush": 2
              },
              "Cost": {
                "resources": {
                  "food": { "$derive": { "from": "strategos:unit/worker", "path": "Cost/resources/food" }, "note": "A soldier eats what a worker does" },
                  "wood": 40
                },
                "population": 1,
                "time": { "$derive": { "from": "strategos:unit/worker", "path": "Cost/time", "factor": 1.5 }, "note": "Drilling a spearman takes half again a worker's training" }
              },
              "Body": { "skin": "strategos:units/infantry" }
            }
            """;
    static final String ARCHER = """
            {
              "parent": "strategos:template/unit_infantry",
              "Identity": { "name": "strategos.unit.archer", "icon": "minecraft:bow", "classes": "+Archer" },
              "Promotion": { "value": 120 },
              "Loot": { "resources": { "food": 11, "wood": 4, "iron": 2 } },
              "Capture": { "strength": 2.5 },
              "Health": { "max": 70 },
              "UnitMotion": { "walkSpeed": 0.2 },
              "Attack": { "Ranged": { "pierce": 16, "range": 20, "prepare": 16, "repeat": 20, "speed": 4, "spread": 2.25 } },
              "Vision": { "range": 32 },
              "Resistance": { "hack": 1, "pierce": 1, "crush": 1 },
              "Cost": {
                "resources": { "food": 60, "wood": 40, "iron": 20 },
                "population": 1,
                "time": { "$derive": { "from": "strategos:unit/worker", "path": "Cost/time", "factor": 1.5 }, "note": "Training an archer takes as long as drilling a spearman" }
              },
              "Body": { "skin": "strategos:units/infantry" }
            }
            """;
    static final String HORSEMAN = """
            {
              "parent": "strategos:template/unit_soldier",
              "Identity": { "name": "strategos.unit.horseman", "icon": "minecraft:saddle", "classes": "+Cavalry +Melee +Organic +Hunter" },
              "Promotion": { "value": 150 },
              "Loot": { "resources": { "food": 13, "wood": 4, "iron": 3 } },
              "Capture": { "strength": 1.75 },
              "Health": { "max": 200 },
              "ResourceGatherer": { "rates": { "food": { "hunt": 5, "meat": 3 } }, "capacities": { "food": 20 } },
              "UnitMotion": { "walkSpeed": 0.34, "mobility": "large" },
              "Attack": { "Melee": { "hack": 10, "reach": 1.5, "prepare": 8, "repeat": 18 } },
              "Resistance": { "hack": 3, "pierce": 2, "crush": 2 },
              "Look": { "weapon": 0, "armour": 0 },
              "Abilities": {
                "charge": {
                  "target": "none",
                  "cooldown": 600,
                  "icon": "minecraft:iron_horse_armor",
                  "effects": [
                    { "kind": "apply_modifiers", "params": { "ticks": 100, "modifiers": [
                      { "path": "UnitMotion/walkSpeed", "op": "mul", "value": 1.5 },
                      { "path": "Attack/Melee/hack", "op": "mul", "value": 1.2 }
                    ] } }
                  ]
                }
              },
              "Cost": {
                "resources": { "food": 80, "wood": 40, "iron": 30 },
                "population": 1,
                "time": { "$derive": { "from": "strategos:unit/worker", "path": "Cost/time", "factor": 1.5 }, "note": "Training a horseman takes as long as drilling a spearman" }
              },
              "Body": { "entityType": "strategos:unit_mount", "width": 1.4, "height": 2.0, "radius": 0.7, "skin": "strategos:units/infantry" }
            }
            """;
    static final String WORKER = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.worker", "icon": "minecraft:wooden_axe", "classes": "+Worker +Gatherer +Builder +Organic" },
              "Promotion": { "value": 60 },
              "Loot": { "resources": { "food": 3 } },
              "Capture": { "strength": 1.0 },
              "Health": { "max": 50 },
              "Behaviour": { "flee": 8, "stance": "passive" },
              "Cost": { "resources": { "food": 60 }, "population": 1, "time": 10 },
              "Builder": { "rate": 1, "buildings": "strategos:building/civic_centre strategos:building/house strategos:building/barracks strategos:building/storehouse strategos:building/farmstead strategos:building/field strategos:building/corral strategos:building/dock strategos:building/sentry_tower strategos:building/palisade strategos:building/palisade_gate" },
              "ResourceGatherer": {
                "rates": { "food": { "fruit": 1, "grain": 0.5, "meat": 1, "hunt": 1 }, "wood": { "tree": 0.6 }, "stone": { "rock": 0.4 }, "iron": { "ore": 0.35 } },
                "capacities": { "food": 10, "wood": 10, "stone": 10, "iron": 10 },
                "slaughter": 2
              },
              "Body": { "skin": "strategos:units/worker" }
            }
            """;

    static final String UNIT_FAUNA = """
            {
              "abstract": true,
              "parent": "strategos:template/unit_base",
              "Identity": { "classes": "+Fauna +Organic" },
              "UnitMotion": { "walkSpeed": 0.1 },
              "Body": { "entityType": "strategos:unit_fauna" }
            }
            """;
    static final String SHEEP = """
            {
              "parent": "strategos:template/unit_fauna",
              "Identity": { "name": "strategos.unit.sheep", "icon": "minecraft:white_wool" },
              "Health": { "max": 8 },
              "Fauna": { "meat": 100, "slots": 3 },
              "Cost": { "resources": { "food": 50 }, "time": 10 },
              "Body": { "model": "sheep", "width": 0.9, "height": 1.3, "radius": 0.45 }
            }
            """;
    static final String PIG = """
            {
              "parent": "strategos:template/unit_fauna",
              "Identity": { "name": "strategos.unit.pig", "icon": "minecraft:porkchop" },
              "Health": { "max": 10 },
              "Fauna": { "meat": 150, "slots": 3 },
              "Cost": { "resources": { "food": 75 }, "time": 15 },
              "Body": { "model": "pig", "width": 0.9, "height": 0.9, "radius": 0.45 }
            }
            """;
    static final String CHICKEN = """
            {
              "parent": "strategos:template/unit_fauna",
              "Identity": { "name": "strategos.unit.chicken", "icon": "minecraft:feather" },
              "Health": { "max": 4 },
              "Fauna": { "meat": 40, "slots": 2 },
              "Body": { "model": "chicken", "width": 0.4, "height": 0.7, "radius": 0.25 }
            }
            """;

    static final String WILD_BOAR = """
            {
              "parent": "strategos:template/unit_fauna",
              "Identity": { "name": "strategos.unit.wild_boar", "icon": "minecraft:porkchop" },
              "Health": { "max": 30 },
              "Fauna": { "meat": 150, "slots": 3, "wild": 1 },
              "Behaviour": { "flee": 16, "stance": "passive" },
              "UnitMotion": { "walkSpeed": 0.25 },
              "Body": { "model": "pig", "width": 0.9, "height": 0.9, "radius": 0.45 }
            }
            """;

    static final String TRADER = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.trader", "icon": "minecraft:gold_ingot", "classes": "+Trader +Organic" },
              "Promotion": { "value": 180 },
              "Loot": { "resources": { "food": 15, "iron": 8 } },
              "Capture": { "strength": 1.0 },
              "Health": { "max": 150 },
              "Behaviour": { "flee": 8, "stance": "passive" },
              "Cost": {
                "resources": { "food": 100, "iron": 80 },
                "population": 1,
                "time": { "$derive": { "from": "strategos:unit/worker", "path": "Cost/time", "factor": 2.5 }, "note": "Training a trader takes two and a half workers' time" }
              },
              "Body": { "skin": "strategos:units/worker" }
            }
            """;
    static final String FISHING_BOAT = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.fishing_boat", "icon": "minecraft:oak_boat", "classes": "+Ship +Gatherer" },
              "Promotion": { "value": 50 },
              "Loot": { "resources": { "wood": 5 } },
              "Health": { "max": 150 },
              "Behaviour": { "flee": 8, "stance": "passive" },
              "ResourceGatherer": { "rates": { "food": { "fish": 0.6 } }, "capacities": { "food": 20 } },
              "UnitMotion": { "walkSpeed": 0.25, "mobility": "naval" },
              "Cost": { "resources": { "wood": 50 }, "population": 1, "time": 20 },
              "Body": { "entityType": "strategos:unit_ship", "model": "fishing_boat", "width": 2.0, "height": 1.0, "radius": 1.0 }
            }
            """;
    static final String TRANSPORT = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.transport", "icon": "minecraft:oak_chest_boat", "classes": "+Ship +Transport" },
              "Promotion": { "value": 150 },
              "Loot": { "resources": { "wood": 15 } },
              "Health": { "max": 400 },
              "Behaviour": { "flee": 8, "stance": "passive" },
              "GarrisonHolder": { "capacity": 10, "classes": "Organic" },
              "UnitMotion": { "walkSpeed": 0.25, "mobility": "naval" },
              "Cost": { "resources": { "wood": 150 }, "population": 1, "time": 35 },
              "Body": { "entityType": "strategos:unit_ship", "model": "transport", "width": 3.0, "height": 1.5, "radius": 1.5 }
            }
            """;
    static final String WARSHIP = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.warship", "icon": "minecraft:dark_oak_boat", "classes": "+Ship +Warship" },
              "Promotion": { "value": 280 },
              "Loot": { "resources": { "wood": 20, "iron": 8 } },
              "Health": { "max": 600 },
              "Attack": { "Ranged": { "pierce": 32, "range": 24, "prepare": 16, "repeat": 20, "speed": 4, "spread": 2.25 } },
              "Vision": { "range": 32 },
              "Resistance": { "hack": 2, "pierce": 3, "crush": 1 },
              "UnitMotion": { "walkSpeed": 0.22, "mobility": "naval" },
              "Cost": { "resources": { "wood": 200, "iron": 80 }, "population": 2, "time": 45 },
              "Body": { "entityType": "strategos:unit_ship", "model": "warship", "width": 3.0, "height": 1.5, "radius": 1.5 }
            }
            """;
    static final String CATAPULT = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.catapult", "icon": "minecraft:cobblestone", "classes": "+Siege +Catapult" },
              "Promotion": { "value": 320 },
              "Loot": { "resources": { "wood": 40, "iron": 24 } },
              "Health": { "max": 300 },
              "UnitMotion": { "walkSpeed": 0.08, "mobility": "large" },
              "Attack": {
                "Ranged": {
                  "crush": 60,
                  "minRange": 8,
                  "range": 40,
                  "prepare": 20,
                  "repeat": 60,
                  "speed": 1.5,
                  "spread": 3.0,
                  "splash": { "radius": 3, "friendlyFire": 0 }
                }
              },
              "Deploy": { "packTicks": 60, "unpackTicks": 60 },
              "Vision": { "range": 44 },
              "Resistance": { "hack": 1, "pierce": 5, "crush": 2 },
              "Cost": {
                "resources": { "wood": 200, "iron": 120 },
                "population": 3,
                "time": { "$derive": { "from": "strategos:unit/worker", "path": "Cost/time", "factor": 4 }, "note": "A catapult is framed and wound in four times a worker's training" }
              },
              "Body": { "entityType": "strategos:unit_large", "model": "catapult", "width": 2.0, "height": 2.0, "radius": 1.0 }
            }
            """;

    static final String HERO_STRATEGOS = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.hero_strategos", "icon": "minecraft:golden_sword", "classes": "+Hero +Infantry +Organic" },
              "Promotion": { "value": 400 },
              "Loot": { "resources": { "food": 40, "wood": 20, "iron": 20 } },
              "Capture": { "strength": 4.0 },
              "Health": { "max": 500 },
              "UnitMotion": { "walkSpeed": 0.21 },
              "Attack": {
                "Melee": { "hack": 14, "pierce": 6, "reach": 1.5, "prepare": 10, "repeat": 18 },
                "Structure": { "fire": 8, "prepare": 10, "repeat": 20 }
              },
              "Resistance": { "hack": 6, "pierce": 6, "crush": 3 },
              "Vision": { "range": 18 },
              "Auras": {
                "battle_cry": {
                  "radius": 12,
                  "classes": "Infantry Cavalry",
                  "affects": "own",
                  "modifiers": [
                    { "path": "Attack/Melee/hack", "op": "mul", "value": 1.15 },
                    { "path": "Attack/Melee/pierce", "op": "mul", "value": 1.15 },
                    { "path": "Attack/Ranged/pierce", "op": "mul", "value": 1.15 }
                  ]
                }
              },
              "Abilities": {
                "war_cry": {
                  "target": "area",
                  "range": 12,
                  "radius": 12,
                  "cooldown": 900,
                  "icon": "minecraft:golden_sword",
                  "effects": [
                    { "kind": "apply_modifiers", "params": { "ticks": 160, "on": "ally", "modifiers": [
                      { "path": "UnitMotion/walkSpeed", "op": "mul", "value": 1.25 },
                      { "path": "Attack/Melee/hack", "op": "mul", "value": 1.2 },
                      { "path": "Attack/Melee/pierce", "op": "mul", "value": 1.2 },
                      { "path": "Attack/Ranged/pierce", "op": "mul", "value": 1.2 }
                    ] } }
                  ]
                }
              },
              "Cost": {
                "resources": { "food": 200, "wood": 100, "iron": 100 },
                "population": 2,
                "time": 45
              },
              "Body": { "skin": "strategos:units/infantry" }
            }
            """;

    static final String HERO_QUARTERMASTER = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.hero_quartermaster", "icon": "minecraft:golden_axe", "classes": "+Hero +Infantry +Organic" },
              "Promotion": { "value": 350 },
              "Loot": { "resources": { "food": 30, "wood": 24, "iron": 16 } },
              "Capture": { "strength": 3.0 },
              "Health": { "max": 420 },
              "UnitMotion": { "walkSpeed": 0.21 },
              "Attack": {
                "Melee": { "hack": 8, "reach": 1.3, "prepare": 10, "repeat": 20 }
              },
              "Resistance": { "hack": 4, "pierce": 4, "crush": 2 },
              "Vision": { "range": 16 },
              "Auras": {
                "logistics": {
                  "radius": 16,
                  "classes": "Worker",
                  "affects": "own",
                  "modifiers": [
                    { "path": "ResourceGatherer/rates/food/fruit", "op": "mul", "value": 1.2 },
                    { "path": "ResourceGatherer/rates/food/grain", "op": "mul", "value": 1.2 },
                    { "path": "ResourceGatherer/rates/food/meat", "op": "mul", "value": 1.2 },
                    { "path": "ResourceGatherer/rates/food/hunt", "op": "mul", "value": 1.2 },
                    { "path": "ResourceGatherer/rates/wood/tree", "op": "mul", "value": 1.2 },
                    { "path": "ResourceGatherer/rates/stone/rock", "op": "mul", "value": 1.2 },
                    { "path": "ResourceGatherer/rates/iron/ore", "op": "mul", "value": 1.2 }
                  ]
                }
              },
              "Abilities": {
                "field_rations": {
                  "target": "area",
                  "range": 12,
                  "radius": 10,
                  "cooldown": 600,
                  "icon": "minecraft:golden_apple",
                  "effects": [
                    { "kind": "heal", "params": { "amount": 50 } }
                  ]
                }
              },
              "Cost": {
                "resources": { "food": 150, "wood": 120, "iron": 80 },
                "population": 2,
                "time": 40
              },
              "Body": { "skin": "strategos:units/worker" }
            }
            """;

    static final String HERO_SHIELDBEARER = """
            {
              "parent": "strategos:template/unit_base",
              "Identity": { "name": "strategos.unit.hero_shieldbearer", "icon": "minecraft:shield", "classes": "+Hero +Infantry +Organic" },
              "Promotion": { "value": 420 },
              "Loot": { "resources": { "food": 36, "wood": 16, "iron": 32 } },
              "Capture": { "strength": 5.0 },
              "Health": { "max": 650 },
              "UnitMotion": { "walkSpeed": 0.1875 },
              "Attack": {
                "Melee": { "hack": 10, "pierce": 4, "reach": 1.3, "prepare": 10, "repeat": 20 },
                "Structure": { "fire": 6, "prepare": 10, "repeat": 20 }
              },
              "Resistance": { "hack": 9, "pierce": 9, "crush": 5 },
              "Vision": { "range": 15 },
              "Auras": {
                "aegis": {
                  "radius": 10,
                  "classes": "Infantry Cavalry",
                  "affects": "own",
                  "modifiers": [
                    { "path": "Resistance/hack", "op": "add", "value": 2 },
                    { "path": "Resistance/pierce", "op": "add", "value": 2 }
                  ]
                }
              },
              "Abilities": {
                "shield_slam": {
                  "target": "area",
                  "range": 4,
                  "radius": 5,
                  "cooldown": 600,
                  "icon": "minecraft:shield",
                  "effects": [
                    { "kind": "damage", "params": { "type": "crush", "amount": 40 } }
                  ]
                }
              },
              "Cost": {
                "resources": { "food": 180, "wood": 80, "iron": 160 },
                "population": 2,
                "time": 45
              },
              "Body": { "skin": "strategos:units/infantry" }
            }
            """;

    private BuiltinUnits() {}
}

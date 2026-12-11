package dev.strategos.core.content;

/** The built-in technologies' JSON text (gather, armour, weapon and phase techs), moved out of {@link BuiltinTemplates}. */
final class BuiltinTechs {
    static final String GATHER_WOOD_1 = """
            {
              "name": "strategos.tech.gather_wood_1",
              "icon": "minecraft:iron_axe",
              "cost": { "food": 100, "wood": 50 },
              "time": 30,
              "effects": [
                { "path": "ResourceGatherer/rates/wood/tree", "op": "mul", "value": 1.2, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_FARM_1 = """
            {
              "name": "strategos.tech.gather_farm_1",
              "icon": "minecraft:iron_hoe",
              "cost": { "food": 50, "wood": 100 },
              "time": 30,
              "effects": [
                { "path": "ResourceGatherer/rates/food/grain", "op": "mul", "value": 1.2, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_STONE_1 = """
            {
              "name": "strategos.tech.gather_stone_1",
              "icon": "minecraft:iron_pickaxe",
              "cost": { "food": 100, "wood": 100 },
              "time": 35,
              "effects": [
                { "path": "ResourceGatherer/rates/stone/rock", "op": "mul", "value": 1.2, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_IRON_1 = """
            {
              "name": "strategos.tech.gather_iron_1",
              "icon": "minecraft:raw_iron",
              "cost": { "food": 100, "wood": 100, "stone": 50 },
              "time": 40,
              "effects": [
                { "path": "ResourceGatherer/rates/iron/ore", "op": "mul", "value": 1.2, "filter": "Worker" }
              ]
            }
            """;

    static final String CARRY_1 = """
            {
              "name": "strategos.tech.carry_1",
              "icon": "minecraft:bundle",
              "cost": { "food": 150, "wood": 100 },
              "time": 40,
              "effects": [
                { "path": "ResourceGatherer/capacities/food", "op": "add", "value": 5, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/wood", "op": "add", "value": 5, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/stone", "op": "add", "value": 5, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/iron", "op": "add", "value": 5, "filter": "Worker" }
              ]
            }
            """;

    static final String IRON_WEAPONS = """
            {
              "name": "strategos.tech.iron_weapons",
              "icon": "minecraft:iron_sword",
              "cost": { "food": 200, "wood": 100, "iron": 150 },
              "time": 60,
              "requires": { "phase": "town" },
              "effects": [
                { "path": "Attack/Melee/hack", "op": "add", "value": 1, "filter": "Spearman Cavalry" },
                { "path": "Attack/Melee/pierce", "op": "add", "value": 1, "filter": "Spearman Cavalry" },
                { "path": "Attack/Ranged/pierce", "op": "add", "value": 1, "filter": "Archer" },
                { "path": "Look/weapon", "op": "add", "value": 1, "filter": "Infantry Cavalry" }
              ]
            }
            """;

    static final String CHAINMAIL = """
            {
              "name": "strategos.tech.chainmail",
              "icon": "minecraft:chainmail_chestplate",
              "cost": { "food": 200, "wood": 100, "iron": 150 },
              "time": 60,
              "requires": { "phase": "town" },
              "effects": [
                { "path": "Resistance/hack", "op": "add", "value": 1, "filter": "Infantry Cavalry" },
                { "path": "Resistance/pierce", "op": "add", "value": 1, "filter": "Infantry Cavalry" },
                { "path": "Look/armour", "op": "add", "value": 1, "filter": "Infantry Cavalry" }
              ]
            }
            """;

    static final String GATHER_WOOD_2 = """
            {
              "name": "strategos.tech.gather_wood_2",
              "icon": "minecraft:diamond_axe",
              "cost": { "food": 200, "wood": 100 },
              "time": 45,
              "requires": { "all": [{ "phase": "town" }, { "tech": "strategos:gather_wood_1" }] },
              "supersedes": "strategos:gather_wood_1",
              "effects": [
                { "path": "ResourceGatherer/rates/wood/tree", "op": "mul", "value": 1.4, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_WOOD_3 = """
            {
              "name": "strategos.tech.gather_wood_3",
              "icon": "minecraft:netherite_axe",
              "cost": { "food": 300, "wood": 150 },
              "time": 60,
              "requires": { "all": [{ "phase": "city" }, { "tech": "strategos:gather_wood_2" }] },
              "supersedes": "strategos:gather_wood_2",
              "effects": [
                { "path": "ResourceGatherer/rates/wood/tree", "op": "mul", "value": 1.6, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_FARM_2 = """
            {
              "name": "strategos.tech.gather_farm_2",
              "icon": "minecraft:diamond_hoe",
              "cost": { "food": 100, "wood": 200 },
              "time": 45,
              "requires": { "all": [{ "phase": "town" }, { "tech": "strategos:gather_farm_1" }] },
              "supersedes": "strategos:gather_farm_1",
              "effects": [
                { "path": "ResourceGatherer/rates/food/grain", "op": "mul", "value": 1.4, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_FARM_3 = """
            {
              "name": "strategos.tech.gather_farm_3",
              "icon": "minecraft:netherite_hoe",
              "cost": { "food": 150, "wood": 300 },
              "time": 60,
              "requires": { "all": [{ "phase": "city" }, { "tech": "strategos:gather_farm_2" }] },
              "supersedes": "strategos:gather_farm_2",
              "effects": [
                { "path": "ResourceGatherer/rates/food/grain", "op": "mul", "value": 1.6, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_STONE_2 = """
            {
              "name": "strategos.tech.gather_stone_2",
              "icon": "minecraft:diamond_pickaxe",
              "cost": { "food": 200, "wood": 200 },
              "time": 50,
              "requires": { "all": [{ "phase": "town" }, { "tech": "strategos:gather_stone_1" }] },
              "supersedes": "strategos:gather_stone_1",
              "effects": [
                { "path": "ResourceGatherer/rates/stone/rock", "op": "mul", "value": 1.4, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_STONE_3 = """
            {
              "name": "strategos.tech.gather_stone_3",
              "icon": "minecraft:netherite_pickaxe",
              "cost": { "food": 300, "wood": 300 },
              "time": 65,
              "requires": { "all": [{ "phase": "city" }, { "tech": "strategos:gather_stone_2" }] },
              "supersedes": "strategos:gather_stone_2",
              "effects": [
                { "path": "ResourceGatherer/rates/stone/rock", "op": "mul", "value": 1.6, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_IRON_2 = """
            {
              "name": "strategos.tech.gather_iron_2",
              "icon": "minecraft:iron_ingot",
              "cost": { "food": 200, "wood": 200, "stone": 100 },
              "time": 55,
              "requires": { "all": [{ "phase": "town" }, { "tech": "strategos:gather_iron_1" }] },
              "supersedes": "strategos:gather_iron_1",
              "effects": [
                { "path": "ResourceGatherer/rates/iron/ore", "op": "mul", "value": 1.4, "filter": "Worker" }
              ]
            }
            """;

    static final String GATHER_IRON_3 = """
            {
              "name": "strategos.tech.gather_iron_3",
              "icon": "minecraft:iron_block",
              "cost": { "food": 300, "wood": 300, "stone": 150 },
              "time": 70,
              "requires": { "all": [{ "phase": "city" }, { "tech": "strategos:gather_iron_2" }] },
              "supersedes": "strategos:gather_iron_2",
              "effects": [
                { "path": "ResourceGatherer/rates/iron/ore", "op": "mul", "value": 1.6, "filter": "Worker" }
              ]
            }
            """;

    static final String CARRY_2 = """
            {
              "name": "strategos.tech.carry_2",
              "icon": "minecraft:chest",
              "cost": { "food": 300, "wood": 200 },
              "time": 55,
              "requires": { "all": [{ "phase": "town" }, { "tech": "strategos:carry_1" }] },
              "supersedes": "strategos:carry_1",
              "effects": [
                { "path": "ResourceGatherer/capacities/food", "op": "add", "value": 10, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/wood", "op": "add", "value": 10, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/stone", "op": "add", "value": 10, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/iron", "op": "add", "value": 10, "filter": "Worker" }
              ]
            }
            """;

    static final String CARRY_3 = """
            {
              "name": "strategos.tech.carry_3",
              "icon": "minecraft:ender_chest",
              "cost": { "food": 450, "wood": 300 },
              "time": 70,
              "requires": { "all": [{ "phase": "city" }, { "tech": "strategos:carry_2" }] },
              "supersedes": "strategos:carry_2",
              "effects": [
                { "path": "ResourceGatherer/capacities/food", "op": "add", "value": 15, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/wood", "op": "add", "value": 15, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/stone", "op": "add", "value": 15, "filter": "Worker" },
                { "path": "ResourceGatherer/capacities/iron", "op": "add", "value": 15, "filter": "Worker" }
              ]
            }
            """;

    static final String DIAMOND_WEAPONS = """
            {
              "name": "strategos.tech.diamond_weapons",
              "icon": "minecraft:diamond_sword",
              "cost": { "food": 300, "wood": 150, "iron": 250 },
              "time": 80,
              "requires": { "all": [{ "phase": "town" }, { "tech": "strategos:iron_weapons" }] },
              "supersedes": "strategos:iron_weapons",
              "effects": [
                { "path": "Attack/Melee/hack", "op": "add", "value": 2, "filter": "Spearman Cavalry" },
                { "path": "Attack/Melee/pierce", "op": "add", "value": 2, "filter": "Spearman Cavalry" },
                { "path": "Attack/Ranged/pierce", "op": "add", "value": 2, "filter": "Archer" },
                { "path": "Look/weapon", "op": "add", "value": 2, "filter": "Infantry Cavalry" }
              ]
            }
            """;

    static final String NETHERITE_WEAPONS = """
            {
              "name": "strategos.tech.netherite_weapons",
              "icon": "minecraft:netherite_sword",
              "cost": { "food": 450, "wood": 250, "iron": 350 },
              "time": 100,
              "requires": { "all": [{ "phase": "city" }, { "tech": "strategos:diamond_weapons" }] },
              "supersedes": "strategos:diamond_weapons",
              "effects": [
                { "path": "Attack/Melee/hack", "op": "add", "value": 3, "filter": "Spearman Cavalry" },
                { "path": "Attack/Melee/pierce", "op": "add", "value": 3, "filter": "Spearman Cavalry" },
                { "path": "Attack/Ranged/pierce", "op": "add", "value": 3, "filter": "Archer" },
                { "path": "Look/weapon", "op": "add", "value": 3, "filter": "Infantry Cavalry" }
              ]
            }
            """;

    static final String IRON_ARMOUR = """
            {
              "name": "strategos.tech.iron_armour",
              "icon": "minecraft:iron_chestplate",
              "cost": { "food": 300, "wood": 150, "iron": 250 },
              "time": 80,
              "requires": { "all": [{ "phase": "town" }, { "tech": "strategos:chainmail" }] },
              "supersedes": "strategos:chainmail",
              "effects": [
                { "path": "Resistance/hack", "op": "add", "value": 2, "filter": "Infantry Cavalry" },
                { "path": "Resistance/pierce", "op": "add", "value": 2, "filter": "Infantry Cavalry" },
                { "path": "Look/armour", "op": "add", "value": 2, "filter": "Infantry Cavalry" }
              ]
            }
            """;

    static final String DIAMOND_ARMOUR = """
            {
              "name": "strategos.tech.diamond_armour",
              "icon": "minecraft:diamond_chestplate",
              "cost": { "food": 450, "wood": 250, "iron": 350 },
              "time": 100,
              "requires": { "all": [{ "phase": "city" }, { "tech": "strategos:iron_armour" }] },
              "supersedes": "strategos:iron_armour",
              "effects": [
                { "path": "Resistance/hack", "op": "add", "value": 3, "filter": "Infantry Cavalry" },
                { "path": "Resistance/pierce", "op": "add", "value": 3, "filter": "Infantry Cavalry" },
                { "path": "Look/armour", "op": "add", "value": 3, "filter": "Infantry Cavalry" }
              ]
            }
            """;

    static final String MASONRY_1 = """
            {
              "name": "strategos.tech.masonry_1",
              "icon": "minecraft:stone_bricks",
              "cost": { "wood": 200, "stone": 200 },
              "time": 60,
              "requires": { "phase": "town" },
              "effects": [
                { "path": "Health/max", "op": "mul", "value": 1.2, "filter": "Structure+!Field" }
              ]
            }
            """;

    static final String MASONRY_2 = """
            {
              "name": "strategos.tech.masonry_2",
              "icon": "minecraft:deepslate_bricks",
              "cost": { "wood": 300, "stone": 400, "iron": 100 },
              "time": 90,
              "requires": { "all": [{ "phase": "city" }, { "tech": "strategos:masonry_1" }] },
              "supersedes": "strategos:masonry_1",
              "effects": [
                { "path": "Health/max", "op": "mul", "value": 1.5, "filter": "Structure+!Field" }
              ]
            }
            """;

    static final String ARROW_SLITS = """
            {
              "name": "strategos.tech.arrow_slits",
              "icon": "minecraft:arrow",
              "cost": { "wood": 150, "stone": 150 },
              "time": 60,
              "requires": { "phase": "town" },
              "effects": [
                { "path": "Attack/Building/arrows", "op": "add", "value": 1, "filter": "CivicCentre Tower" }
              ]
            }
            """;

    static final String CARPENTRY = """
            {
              "name": "strategos.tech.carpentry",
              "icon": "minecraft:crafting_table",
              "cost": { "food": 150, "wood": 200 },
              "time": 50,
              "requires": { "phase": "town" },
              "effects": [
                { "path": "Builder/rate", "op": "mul", "value": 1.25, "filter": "Worker" }
              ]
            }
            """;

    static final String CARTOGRAPHY = """
            {
              "name": "strategos.tech.cartography",
              "icon": "minecraft:map",
              "cost": { "food": 100, "wood": 100, "iron": 50 },
              "time": 40,
              "requires": { "phase": "town" },
              "effects": []
            }
            """;

    static final String GUILD_LUMBER = """
            {
              "name": "strategos.tech.guild_lumber",
              "icon": "minecraft:oak_log",
              "cost": { "food": 250, "wood": 250, "stone": 100 },
              "time": 60,
              "requires": { "phase": "town" },
              "excludes": ["strategos:guild_mining"],
              "effects": [
                { "path": "ResourceGatherer/rates/wood/tree", "op": "mul", "value": 1.3, "filter": "Worker" }
              ]
            }
            """;

    static final String GUILD_MINING = """
            {
              "name": "strategos.tech.guild_mining",
              "icon": "minecraft:stone_pickaxe",
              "cost": { "food": 250, "wood": 250, "stone": 100 },
              "time": 60,
              "requires": { "phase": "town" },
              "excludes": ["strategos:guild_lumber"],
              "effects": [
                { "path": "ResourceGatherer/rates/stone/rock", "op": "mul", "value": 1.25, "filter": "Worker" },
                { "path": "ResourceGatherer/rates/iron/ore", "op": "mul", "value": 1.25, "filter": "Worker" }
              ]
            }
            """;

    static final String PHALANX = """
            {
              "name": "strategos.tech.phalanx",
              "icon": "minecraft:shield",
              "cost": { "food": 250, "wood": 150, "iron": 100 },
              "time": 60,
              "requires": { "phase": "town" },
              "excludes": ["strategos:skirmish_drill"],
              "effects": [
                { "path": "Resistance/hack", "op": "add", "value": 2, "filter": "Spearman" },
                { "path": "Resistance/pierce", "op": "add", "value": 2, "filter": "Spearman" }
              ]
            }
            """;

    static final String SKIRMISH_DRILL = """
            {
              "name": "strategos.tech.skirmish_drill",
              "icon": "minecraft:leather_boots",
              "cost": { "food": 250, "wood": 150, "iron": 100 },
              "time": 60,
              "requires": { "phase": "town" },
              "excludes": ["strategos:phalanx"],
              "effects": [
                { "path": "UnitMotion/walkSpeed", "op": "mul", "value": 1.1, "filter": "Infantry Cavalry" },
                { "path": "Attack/Ranged/range", "op": "add", "value": 3, "filter": "Archer" }
              ]
            }
            """;

    static final String PHASE_VILLAGE = """
            {
              "name": "strategos.tech.phase_village",
              "icon": "minecraft:hay_block",
              "classes": ["Phase"],
              "ordinal": 0,
              "time": 1
            }
            """;

    static final String PHASE_TOWN = """
            {
              "name": "strategos.tech.phase_town",
              "icon": "minecraft:bell",
              "classes": ["Phase"],
              "ordinal": 1,
              "cost": { "food": 500, "wood": 600, "stone": 300, "iron": 200 },
              "time": 60,
              "requires": { "buildings": { "filter": "Village", "count": 5 } },
              "effects": [
                { "path": "Health/max", "op": "mul", "value": 1.1, "filter": "Structure+!Field" },
                { "path": "Vision/range", "op": "add", "value": 2, "filter": "Structure+!Field" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:iron_weapons +strategos:chainmail +strategos:diamond_weapons +strategos:iron_armour", "filter": "Barracks" },
                { "path": "Builder/buildings", "op": "tokens", "tokens": "+strategos:building/tower +strategos:building/arsenal +strategos:building/temple +strategos:building/market +strategos:building/stone_wall +strategos:building/stone_wall_gate +strategos:building/stone_tower", "filter": "Builder" },
                { "path": "Limit/count", "op": "add", "value": 1, "filter": "CivicCentre" },
                { "path": "Capturable/garrisonRegen", "op": "add", "value": 0.5, "filter": "Structure" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:phase_city", "filter": "CivicCentre" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:gather_wood_2 +strategos:gather_stone_2 +strategos:gather_iron_2 +strategos:carry_2", "filter": "Storehouse" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:gather_farm_2", "filter": "Farmstead" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:masonry_1 +strategos:arrow_slits +strategos:carpentry", "filter": "Arsenal" }
              ],
              "unlocks": ["strategos:iron_weapons", "strategos:chainmail", "strategos:building/tower", "strategos:building/arsenal", "strategos:building/temple", "strategos:building/market", "strategos:building/stone_wall", "strategos:building/stone_wall_gate", "strategos:building/stone_tower", "strategos:phase_city", "strategos:diamond_weapons", "strategos:iron_armour", "strategos:gather_wood_2", "strategos:gather_stone_2", "strategos:gather_iron_2", "strategos:carry_2", "strategos:gather_farm_2", "strategos:masonry_1", "strategos:arrow_slits", "strategos:carpentry"]
            }
            """;

    static final String PHASE_CITY = """
            {
              "name": "strategos.tech.phase_city",
              "icon": "minecraft:beacon",
              "classes": ["Phase"],
              "ordinal": 2,
              "cost": { "food": 600, "wood": 700, "stone": 350, "iron": 250 },
              "time": 90,
              "requires": { "all": [{ "phase": "town" }, { "buildings": { "filter": "Town", "count": 3 } }] },
              "effects": [
                { "path": "TerritoryInfluence/radius", "op": "mul", "value": 1.3, "filter": "CivicCentre" },
                { "path": "Attack/Building/arrows", "op": "add", "value": 2, "filter": "CivicCentre Tower" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:gather_wood_3 +strategos:gather_stone_3 +strategos:gather_iron_3 +strategos:carry_3", "filter": "Storehouse" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:gather_farm_3", "filter": "Farmstead" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:netherite_weapons +strategos:diamond_armour", "filter": "Barracks" },
                { "path": "Researcher/techs", "op": "tokens", "tokens": "+strategos:masonry_2", "filter": "Arsenal" },
                { "path": "Trainer/units", "op": "tokens", "tokens": "+strategos:unit/catapult", "filter": "Arsenal" },
                { "path": "Trainer/units", "op": "tokens", "tokens": "+strategos:unit/hero_strategos +strategos:unit/hero_quartermaster +strategos:unit/hero_shieldbearer", "filter": "CivicCentre" },
                { "path": "Builder/buildings", "op": "tokens", "tokens": "+strategos:building/wonder", "filter": "Builder" }
              ],
              "unlocks": ["strategos:gather_wood_3", "strategos:gather_stone_3", "strategos:gather_iron_3", "strategos:carry_3", "strategos:gather_farm_3", "strategos:netherite_weapons", "strategos:diamond_armour", "strategos:masonry_2", "strategos:unit/catapult", "strategos:unit/hero_strategos", "strategos:unit/hero_quartermaster", "strategos:unit/hero_shieldbearer", "strategos:building/wonder"]
            }
            """;

    private BuiltinTechs() {}
}

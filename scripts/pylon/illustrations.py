"""Bind original atlas art and built-in client texture references. Never copy client assets."""

import argparse
import csv
from io import BytesIO
import json
from pathlib import Path
from zipfile import ZipFile

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "src/main/resources/pylon"
PACK = "plugins/ItemsAdder/contents/arc/resourcepack/arc"
BASE = 0xF2000
ICON = 0xF3000

SHEETS = {
    "icons": """pedestal bread tape drill hopper arrows elevator shimmer
        medkit pump watering press bronze filter gears pick
        pipe barrel sword tnt motor rotor spark potion
        charm hammer crate book furnace rune tea oil""",
    "supplies": """loupe flour dough jerky confetti pot grindstone pane
        points chest blueprint funnel water steel piston tank""",
    "extras": "screwdriver solder shaft blade nozzle valve gauge anvil",
    "workshop": """skull refractory bricks mold alloy brace grille window
        port_in port_out fluid_in fluid_out lens circuit cable splitter
        extractor inserter monitor battery pliers breaker farmer quarry
        nucleus chalk pipe_frame stack prism altar fountain granules""",
    "fluids": """fluid_biodiesel fluid_bronze fluid_copper fluid_dirty_hydraulic_fluid fluid_ethanol
        fluid_gold fluid_hydraulic_fluid fluid_iron fluid_liquid_xp fluid_mercury fluid_obscyra
        fluid_plant_oil fluid_reflector_fluid fluid_slurry fluid_slurry_carbon fluid_slurry_coal
        fluid_slurry_raw_copper fluid_slurry_raw_gold fluid_slurry_raw_iron fluid_slurry_raw_tin
        fluid_slurry_redstone fluid_slurry_sponge_iron fluid_steel fluid_sulfur fluid_tin fluid_water""",
}
# Multi-level technologies share a silhouette. Item cards can be much more specific.
TECH = {
    "pedestal": "showing_off", "bread": "baking", "tape": "tape_measure", "drill": "drilling oil_drilling",
    "hopper": "vacuum_hoppers", "arrows": "fletching", "elevator": "elevators",
    "shimmer": "shimmer_magic shimmer_field_manipulation", "medkit": "medicine", "pump": "pumps",
    "watering": "irrigation", "press": "pressing", "bronze": "smelting_1", "furnace": "smelting",
    "filter": "manual_hydraulic_purification solar_hydraulic_purification straining thermal_hydraulic_purification liselette_hydraulic_purification",
    "gears": "assembling components", "pick": "climbing_equipment deforestation", "pipe": "fluid_handling",
    "barrel": "silos", "sword": "bronze_equipment hydraulic_combat french_revolution steel_tools",
    "tnt": "combat_engineering", "motor": "diesel_booster hydraulic_machines diesel_machines",
    "valve": "fluid_machines", "spark": "igneous_magic wither_reactivation", "potion": "experience_liquefaction potion_magic",
    "charm": "talismans", "hammer": "improved_hammers", "crate": "cargo", "book": "scientific_revolution",
    "blueprint": "portable_workstations", "rune": "runes", "tea": "tea_brewing advanced_tea_brewing",
    "oil": "diesel_production", "iron_chestplate": "steel_armor",
}
ITEMS = {
    "pedestal": "pedestal shimmer_pedestal potion_pedestal", "confetti": "confetti_popper",
    "flour": "flour", "dough": "dough", "jerky": "monster_jerky", "tape": "tape_measure",
    "drill": "improved_manual_core_drill manual_core_drill hydraulic_core_drill diesel_core_drill oil_sample_drill hydraulic_fracturing_drill copper_drill_bit bronze_drill_bit steel_drill_bit",
    "pump": "water_pump hydraulic_pumpjack", "watering": "watering_can sprinkler", "press": "press diesel_press",
    "bronze": "bronze_ingot", "steel": "steel_ingot tin_ingot wrought_iron", "pick": "climbing_pick",
    "sword": "bronze_sword", "rotor": "rotor", "motor": "internal_combustion_engine hydraulic_motor diesel_booster",
    "medkit": "medkit", "shimmer": "shimmer_dust_1 shimmer_dust_2 shimmer_dust_3", "gears": "kinetic_control_mechanism",
    "piston": "hydraulic_hammer_head diesel_hammer_head hydraulic_press_piston",
    "book": "research_pack_1 research_pack_2 research_pack_3", "rune": "soulbound_rune fireproof_rune",
    "furnace": "bloomery kiln firebox fluid_firebox crude_alloy_furnace diesel_furnace smeltery_burner",
    "tea": "small_boiler small_fluid_boiler large_boiler large_fluid_boiler",
    "filter": "fluid_filter fluid_strainer filter_mesh cargo_filter",
    "grindstone": "grindstone diesel_grindstone hydraulic_grindstone_turner",
    "pot": "mixing_pot piped_cauldron diesel_mixing_attachment hydraulic_mixing_attachment",
    "solder": "redstone_soldering_iron", "shaft": "axle steel_crankshaft weighted_shaft",
    "blade": "sawblade hydraulic_table_saw diesel_table_saw", "nozzle": "nozzle", "anvil": "bronze_anvil",
    "valve": "backflow_valve leaf_valve fluid_valve cargo_valve", "gauge": "analogue_display fluid_meter cargo_meter",
    "pipe": "copper_pipe_assembly large_copper_pipe_assembly", "loupe": "loupe",
    "potion": "cleansing_potion disinfectant", "spark": "ascendant_ember", "water": "water_placer water_drainer",
    "iron_axe": "lumber_axe", "lava_bucket": "lava_placer lava_drainer",
    "workbench": "assembly_table portable_crafting_table forming_table",
    "water_bucket": "fluid_tank", "chest": "portable_ender_chest", "black_dye": "coal_dust carbon",
    "copper_ingot": "copper_sheet", "iron_ingot": "iron_sheet steel_sheet tin_sheet", "gold_ingot": "gold_sheet",
    "gold_nugget": "bronze_nugget", "iron_nugget": "tin_nugget steel_nugget", "glowstone_dust": "bronze_dust sulfur_powder",
    "skull": "reactivated_wither_skull hyper_activated_wither_skull shimmer_skull",
    "refractory": "refractory_mix", "bricks": "refractory_bricks", "alloy": "casting_unit",
    "mold": "brick_mold mold_nugget mold_ingot mold_block mold_sheet mold_pipe",
    "brace": "iron_support_beam steel_support_beam", "grille": "bronze_grating bronze_foundation",
    "window": "copper_framed_glass reinforced_glass reinforced_glass_casing",
    "port_in": "item_input_hatch smeltery_input_hatch", "port_out": "item_output_hatch smeltery_output_hatch",
    "fluid_in": "fluid_input_hatch", "fluid_out": "fluid_output_hatch", "lens": "solar_lens",
    "circuit": "cargo_circuit", "cable": "cargo_duct", "splitter": "cargo_splitter cargo_merger",
    "extractor": "cargo_extractor", "inserter": "cargo_inserter", "monitor": "cargo_monitor",
    "battery": "fluid_accumulator cargo_accumulator cargo_fluid_accumulator",
    "pliers": "tongs hydraulic_pipe_bender diesel_pipe_bender", "breaker": "hydraulic_breaker diesel_breaker",
    "farmer": "hydraulic_farmer", "quarry": "diesel_quarry",
    "nucleus": "shallow_core_chunk subsurface_core_chunk intermediate_core_chunk deep_core_chunk",
    "chalk": "gypsum gypsum_block", "stack": "smokestack smokestack_cap smokestack_ring flare_stack",
    "prism": "collimator collimator_pillar", "altar": "shimmer_altar potion_altar",
    "fountain": "experience_fountain experience_fountain_spout", "granules": "gypsum_dust rock_dust steel_dust tin_dust",
    "iron_block": "steel_block", "gold_block": "bronze_block",
    "soul_soil": "enriched_soul_soil", "obsidian": "obsidian_chip", "magma_cream": "igneous_composite",
    "wheat": "fiber", "raw_iron": "raw_tin iron_bloom sponge_iron",
}
TAGS = {
    "copper": "copper_ingot", "leaves": "oak_leaves", "coals": "coal", "fence_gates": "oak_planks", "logs": "oak_log", "planks": "oak_planks",
    "stone_buttons": "stone", "wooden_fences": "oak_planks", "wooden_slabs": "oak_planks",
    "wool": "white_wool", "wool_carpets": "white_wool", "dyes_settag": "blue_dye", "rocks": "cobblestone",
}
VANILLA = {
    "large_fern": "large_fern_top", "lilac": "lilac_top", "melon": "melon_side", "peony": "peony_top",
    "pumpkin": "pumpkin_side", "rose_bush": "rose_bush_top", "sunflower": "sunflower_front",
    "tall_grass": "tall_grass_top", "seagrass": "kelp", "sulfur": "yellow_concrete",
    "glass_pane": "pane", "barrel": "barrel", "tnt": "tnt", "chest": "chest", "ender_chest": "chest",
    "piston": "piston_top", "hopper": "hopper", "furnace": "furnace", "blast_furnace": "blast_furnace_front",
    "dispenser": "dispenser_front", "dropper": "dropper_front",
    "daylight_detector": "daylight_detector_top", "hay_block": "hay_block_side",
    "quartz_block": "quartz_block_side", "chiseled_quartz_block": "chiseled_quartz_block",
    "lever": "lever", "stone_brick_wall": "stone_bricks", "smooth_stone_slab": "smooth_stone",
    "stone_slab": "stone", "magma_block": "magma_cream", "target": "target_side", "crafting_table": "workbench",
    "wither_skeleton_skull": "skull", "clock": "clock_00", "potion": "potion", "cactus": "cactus_side",
    "redstone_torch": "redstone_torch", "chest_minecart": "chest", "heavy_core": "heavy_core",
}

# Additional crafting guides share the Pylon font. Append new materials to keep published IDs stable.
CRAFT_GUIDE = """leather gold_ingot iron_ingot chest iron_block string gold_nugget carrot feather kelp
    redstone hopper piston brick barrel copper_block blast_furnace comparator diamond dropper amethyst_shard
    quartz tripwire_hook lava_bucket obsidian blaze_powder music_disc_otherside rabbit_foot nautilus_shell
    rabbit_hide bundle diamond_block netherite_ingot""".split()
GUIDE_STYLES = (0, 1024, 1536)  # Button, crafting grid, ingredient list.
GUIDE_PORTRAITS = {"diamond_block", "netherite_ingot"}


def index(table):
    return {name: ref for ref, group in table.items() for name in group.split()}


def check_shared_resources(pack):
    # The first argument is readable text for clients that lack this release of the pack.
    if json.loads((pack / "lang/en_us.json").read_text()).get("arc.ui.pylon.atlas") != "%2$s":
        raise SystemExit(f"Missing atlas artwork selector: {pack}")
    providers = json.loads((pack / "font/fishing.json").read_text())["providers"]
    for file, height, ascent, start, count in (
        ("controls", 18, 13, 0xE160, 15), ("meter", 4, -3, 0xE180, 1), ("paper", 144, 11, 0xE190, 1),
    ):
        texture = f"arc:font/fishing/atlas_{file}.png"
        match = [p for p in providers if p.get("file") == texture]
        chars = [chr(start + i) for i in range(count)]
        if (len(match) != 1 or match[0].get("type") != "bitmap" or
                (match[0].get("height"), match[0].get("ascent")) != (height, ascent) or
                match[0].get("chars", [])[:count] != chars or
                not (pack / f"textures/font/fishing/atlas_{file}.png").is_file()):
            raise SystemExit(f"Shared atlas controls changed: {pack} / {texture}")


# Separate codepoints keep the existing research, machine and old client mappings intact.
# The shared bitmap sheets also contain entries called "bread", "hopper", "chest" etc.
# Only vanilla item IDs use this range. All image data stays in the player's client.
CLIENT_SPRITES = {
    # index, texture, columns, rows, column, row
    "barrel": (384, "block/barrel_top", 1, 1, 0, 0),
    "bread": (385, "item/bread", 1, 1, 0, 0),
    "bricks": (386, "block/bricks", 1, 1, 0, 0),
    "furnace": (387, "block/furnace_front", 1, 1, 0, 0),
    "glass_pane": (388, "block/glass", 1, 1, 0, 0),
    "hopper": (389, "item/hopper", 1, 1, 0, 0),
    "tnt": (390, "block/tnt_side", 1, 1, 0, 0),
    "wither_skeleton_skull": (391, "entity/skeleton/wither_skeleton", 8, 4, 1, 1),
    "seagrass": (392, "block/seagrass", 1, 18, 0, 0),
    "magma_block": (393, "block/magma", 1, 3, 0, 0),
    "potion": (394, "item/potion", 1, 1, 0, 0),
}
CHESTS = {"chest": (400, "normal"), "ender_chest": (408, "ender")}
SIZES = [(0, 16, 12), (512, 48, 0), (1024, 16, 8), (1536, 8, 8)]


def client_icons(add, clients, supported, refs, art, usage):
    def modes(key):
        for style, size, ascent in SIZES:
            if key in usage[style] or (key.removeprefix("minecraft:") in CRAFT_GUIDE and style in GUIDE_STYLES):
                yield style, size, ascent

    def cell(texture, index, height, ascent, cols, rows, x, y):
        # BitmapProvider skips NUL cells. Only the selected UV region becomes a glyph.
        assert "minecraft:" + texture in supported and ascent <= height
        chars = ["\0" * cols for _ in range(rows)]
        chars[y] = "\0" * x + chr(ICON + index) + "\0" * (cols - x - 1)
        add("minecraft:" + texture, height, ascent, chars)

    def verify(texture, cols, rows, x, y, side=16):
        widths = set()
        for client in clients:
            with Image.open(BytesIO(client.read(f"assets/minecraft/textures/{texture}.png"))) as image:
                assert image.size == (cols * side, rows * side), (texture, image.size)
                region = (x * side, y * side, (x + 1) * side, (y + 1) * side)
                box = image.convert("RGBA").crop(region).getchannel("A").getbbox()
                assert box, texture
                widths.add(box[2] * 16 // side)
        assert len(widths) == 1, (texture, widths)
        return widths.pop()

    for name, (index, texture, cols, rows, x, y) in CLIENT_SPRITES.items():
        key = "minecraft:" + name
        refs[key] = key
        art[key] = (index, verify(texture, cols, rows, x, y, 8 if name == "wither_skeleton_skull" else 16))
        for style, size, ascent in modes(key):
            cell(texture, index + style, size, ascent, cols, rows, x, y)
            if name == "potion":
                cell("item/potion_overlay", index + style + 1, size, ascent, 1, 1, 0, 0)

    # A chest is an entity model. Its front spans x=42..55, with the lid at y=14..18
    # and the body at y=33..42. Power-of-two slices line up at higher resolutions too.
    # Transparent padding lets the client align the lid and clasp at the text baseline.
    for name, (index, variant) in CHESTS.items():
        texture = "entity/chest/" + variant
        key = "minecraft:" + name
        refs[key] = key
        art[key] = (index, 14)
        verify(texture, 1, 1, 0, 0, 64)
        for style, size, ascent in modes(key):
            top = ascent - size // 16
            for i, (cols, col) in enumerate(((32, 21), (16, 11), (8, 6))):
                cell(texture, index + style + i, size * 2, top + 14 * size // 16, cols, 2, col, 0)
                cell(texture, index + style + 3 + i, size, top - 4 * size // 16, cols, 4, col, 2)
            clasp_height = 12 * size // 16
            cell(texture, index + style + 6, clasp_height, min(clasp_height, top - 2 * size // 16), 32, 5, 1, 0)


def chest_projection(add, clients):
    # GUI view at 45 degrees around Y, 30 degrees above the horizontal. Each
    # one-pixel column steps half a pixel along the two receding lid edges.
    # A strip uses one column of the entity UV, including its transparent
    # padding. This works even on a single-line button (ascent <= height).
    for variant, (_, name) in enumerate(CHESTS.values()):
        texture = "minecraft:entity/chest/" + name
        # Include the 1px font gap. Every strip must advance by 2 so PylonArt
        # can place a whole face with a single negative spacer between strips.
        masks = [
            Image.open(BytesIO(client.read(f"assets/minecraft/textures/entity/chest/{name}.png")))
                .convert("RGBA").getchannel("A")
            for client in clients
        ]
        for mode, (_, size, ascent) in enumerate(s for s in SIZES if s[0] in GUIDE_STYLES):
            first = 0xF4000 + variant * 256 + mode * 64
            tiny = size == 8
            half = 3 if tiny else 6
            planes = {}

            def strip(offset, cols, rows, col, row, height, top):
                assert ascent - top <= height and 0 <= col < cols and 0 <= row < rows
                w, h = 64 // cols, 64 // rows
                bounds = (col * w, row * h, (col + 1) * w, (row + 1) * h)
                for mask in masks:
                    box = mask.crop(bounds).getbbox()
                    assert box and int(box[2] * height / h + 0.5) == 1, (name, mode, offset, box)
                group = planes.setdefault((cols, rows, height, ascent - top), [])
                plane = next((p for p in group if (row, col) not in p), None)
                if plane is None:
                    plane = {}
                    group.append(plane)
                plane[row, col] = chr(first + offset)

            for x in range(half * 2):
                front = x >= half
                depth = min(x, half * 2 - 1 - x)
                # y=14..18 is the rim, y=33..42 the box. Use transparent
                # padding around both to place the edge at half-pixel intervals.
                if tiny:
                    u = x % half
                    strip(x, 32, 2, 22 + x, 0, (16, 16, 19)[depth], (-5, -6, -8)[depth])
                    strip(16 + x, 16, 2, 11 + u, 0, (10, 11, 11)[depth], -2)
                    strip(32 + x, 16, 2, (11 if front else 0) + u, 1, (8, 8, 9)[depth], 3 if depth == 0 else 4)
                else:
                    # First paint the upper plane. The two faces cover its
                    # lower edge. The left side uses the plain wood panel.
                    top = 4 - depth // 2
                    edge = 4 + (depth + 1) // 2
                    height = 17 - depth % 2
                    u = (0, 1, 2, 4, 5, 6)[x % half]
                    # At the two shallowest half-steps only the rim is
                    # visible. Its UV padding gives us a half-height offset.
                    if depth in (0, 2):
                        strip(x, 32, 2, 22 if depth else 21, 0, 17, -3 - depth // 2)
                    else:
                        strip(x, 32, 4, 14 + x // 2, 0, max(8, ascent - top), top)
                    strip(16 + x, 32, 2, 21 + u, 0, height, edge - 7)
                    strip(32 + x, 32, 2, (21 if front else 0) + u, 1, height, edge + 2)
            strip(48, 32, 6, 1, 0, 5 if tiny else 6, 3 if tiny else 7)
            for (cols, rows, height, baseline), group in planes.items():
                for plane in group:
                    add(texture, height, baseline, [
                        "".join(plane.get((y, x), "\0") for x in range(cols)) for y in range(rows)
                    ])


def build(ops, clients, check):
    versions = json.loads((ops / "classic/plugins/ARC/scripts/resourcepack_clients.json").read_text())["clients"]
    supported = set.intersection(*(set(client["textures"]) for client in versions))
    rows = list(csv.reader((DATA / "research-catalog.tsv").open(), delimiter="\t"))
    recipes = json.loads((DATA / "recipes.json").read_text())
    technologies, items = index(TECH), index(ITEMS)
    refs = {name: name for sheet in SHEETS.values() for name in sheet.split()}
    for key, _, _, _, item, _, _, material, model in rows:
        kind = key.split(":")[1]
        tech = technologies.get(kind) or technologies[kind.rsplit("_", 1)[0]]
        refs["tech/" + key] = tech
        name = item.split(":")[1]
        model = model.split(":")[1] if model != "-" else material.lower()
        ref = items.get(name)
        if not ref:
            if name.endswith("_hammer"): ref = "hammer"
            elif name.endswith("_screwdriver"): ref = "screwdriver"
            elif name.startswith("portable_fluid_tank_"): ref = "tank"
            elif name.startswith("fluid_pipe_"): ref = "pipe"
            elif name.startswith("fluid_tank_casing_"): ref = "pipe_frame"
            elif name.startswith("vacuum_hopper_"): ref = "hopper"
            elif name.startswith("elevator_"): ref = "elevator"
            elif name.startswith("explosive_target"): ref = "tnt"
            elif name.endswith("_silo"): ref = "barrel"
            elif name.startswith(("bronze_", "steel_")) and name.split("_")[1] in (
                    "sword", "chestplate", "boots", "leggings", "helmet", "axe", "hoe", "pickaxe", "shovel"):
                ref = ("golden_" if name.startswith("bronze_") else "iron_") + name.split("_")[1]
            elif "minecraft:item/" + model in supported: ref = model
            else: ref = tech
        refs[item] = ref
    for recipe in recipes:
        for key in [recipe["result"], *(x["id"] for x in recipe["ingredients"])]:
            if key in refs: continue
            name = key.split(":")[-1]
            if key.startswith("fluid:"):
                ref = "fluid_" + name
                assert ref in SHEETS["fluids"].split(), f"Missing fluid illustration: {name}"
            elif key.startswith("#"): ref = TAGS[name]
            elif key.startswith("minecraft:"): ref = VANILLA.get(name, name)
            else:
                ref = items.get(name) or {
                    "charcoal_block": "coal_block", "raw_tin_block": "raw_iron_block", "tin_block": "iron_block",
                    "grindstone_handle": "stick", "manual_core_drill_lever": "lever", "portable_fluid_tank_wood": "tank",
                    "research_pack_1": "book", "shallow_core_chunk": "flint", "slag": "charcoal", "flare_stack_structure": "furnace",
                    "fine_sediment": "sand", "fluid_pipe_wood": "pipe",
                }.get(name, "gunpowder" if name.endswith("_dust") else "raw_iron")
            refs[key] = ref

    providers, art = [], {}
    source = ops / "classic" / PACK
    def add(texture, height, ascent, chars):
        providers.append(dict(type="bitmap", file=texture + ".png", height=height, ascent=ascent, chars=chars))

    frames = [
        ("sign", 29, 19, 0, 1, 1), ("header", 36, 12, 1, 2, 2), ("meter", 6, -1, 3, 1, 1),
        ("rows", 18, 13, 4, 1, 2),
        ("tab", 18, 13, 6, 1, 1), ("card", 98, 12, 7, 1, 1), ("plate", 98, 12, 8, 1, 1),
        ("slot", 18, 9, 9, 1, 1), ("letters", 7, -3, 64, 27, 27),
    ]
    paths = {file + ".png" for file, *_ in frames} | {name + ".png" for name in SHEETS}
    directory = Path("textures/font/pylon")
    for node in ("classic", "classic_survival"):
        check_shared_resources(ops / node / PACK)
        mirror = ops / node / PACK / directory
        actual = {p.name for p in mirror.glob("*.png")}
        if actual != paths:
            raise SystemExit(f"Unexpected atlas files in {mirror}: {sorted(paths ^ actual)}")
        for file in paths:
            if (source / directory / file).read_bytes() != (mirror / file).read_bytes():
                raise SystemExit(f"Atlas graphics differ: {mirror / file}")
    sizes = dict(sign=(254, 29), header=(288, 36), meter=(86, 6), rows=(248, 36), tab=(34, 18),
                 card=(248, 98), plate=(248, 98), slot=(18, 18), letters=(135, 7))
    for file, height, ascent, offset, columns, count in frames:
        with Image.open(source / directory / (file + ".png")) as png:
            if png.size != sizes[file] or not png.convert("RGBA").getchannel("A").getbbox():
                raise SystemExit(f"Empty or invalid atlas frame {file} {png.size}")
        add("arc:font/pylon/" + file, height, ascent,
            ["".join(chr(BASE + offset + i + j) for j in range(columns)) for i in range(0, count, columns)])

    # Catalogues and list controls use 16px. Only publish the other sizes for textures drawn
    # in those positions. Minecraft creates a bitmap provider for every file/size combination.
    research = {row[4] for row in rows}
    ingredients = {part["id"] for recipe in recipes for part in recipe["ingredients"]}
    outputs = {recipe["result"] for recipe in recipes}
    usage = {
        0: research | outputs | ingredients,
        512: research | outputs,
        1024: {part["id"] for recipe in recipes
               if recipe["shape"] or recipe["type"] == "minecraft:crafting_shapeless"
               for part in recipe["ingredients"]},
        1536: ingredients,
    }
    styles = {style: {refs[key] for key in keys} for style, keys in usage.items()}
    styles[0].update(technologies.values())

    catalogue = set(refs.values())
    guide = {}
    for name in CRAFT_GUIDE:
        ref = refs.setdefault("minecraft:" + name, VANILLA.get(name, name))
        guide[ref] = (*GUIDE_STYLES, 512) if name in GUIDE_PORTRAITS else GUIDE_STYLES
    extra_providers = []

    def register(texture, names, image, columns):
        first = len(art)
        assert image.size == (columns * 16, len(names) // columns * 16), (texture, image.size)
        for i, name in enumerate(names):
            x, y = i % columns * 16, i // columns * 16
            bbox = image.crop((x, y, x + 16, y + 16)).getchannel("A").getbbox()
            assert bbox and name not in art, name
            art[name] = (first + i, bbox[2])
        for offset, height, ascent in SIZES:
            if columns == 1 and names[0] not in styles[offset]:
                if offset in guide.get(names[0], ()):
                    extra_providers.append((texture, height, ascent, [chr(ICON + offset + first)]))
                continue
            add(texture, height, ascent, [
                "".join(chr(ICON + offset + first + i + j) for j in range(columns))
                for i in range(0, len(names), columns)])

    for file, names in SHEETS.items():
        register("arc:font/pylon/" + file, names.split(),
                 Image.open(source / f"textures/font/pylon/{file}.png").convert("RGBA"),
                 13 if file == "fluids" else 8)
    # Allocate the original sorted catalogue before any guide-only textures or variants.
    for name in sorted(catalogue - art.keys()) + list(guide):
        if name in art: continue
        filename = "crafting_table_top" if name == "workbench" else name
        texture = next((f"minecraft:{group}/{filename}" for group in ("item", "block")
                        if f"minecraft:{group}/{filename}" in supported), None)
        assert texture, name
        path = texture.replace("minecraft:", "assets/minecraft/textures/") + ".png"
        native = [Image.open(BytesIO(client.read(path))).convert("RGBA") for client in clients]
        assert all(image.size == (16, 16) and image.getchannel("A").getbbox()[2] ==
                   native[0].getchannel("A").getbbox()[2] for image in native), (name, [i.size for i in native])
        register(texture, [name], native[0], 1)
    for provider in extra_providers:
        add(*provider)
    assert len(art) <= min(entry[0] for entry in CLIENT_SPRITES.values()), "Published client icon range reached"
    client_icons(add, clients, supported, refs, art, usage)
    chest_projection(add, clients)
    chars = "".join(row for entry in providers for row in entry["chars"]).replace("\0", "")
    assert len(chars) == len(set(chars)), "Overlapping atlas glyph IDs"
    for name in CRAFT_GUIDE:
        ref = refs["minecraft:" + name]
        offsets = GUIDE_STYLES + ((512,) if name in GUIDE_PORTRAITS else ())
        assert all(chr(ICON + offset + art[ref][0]) in chars for offset in offsets), name
    assert max(index for index, _ in art.values()) < 512
    # Cancel the bitmap provider's 1px character gap inside a continuous face.
    providers.append(dict(type="space", advances={chr(0xF47FF): -1}))
    font = '{\n  "providers": [\n' + ",\n".join(
        "    " + json.dumps(provider, ensure_ascii=False) for provider in providers) + "\n  ]\n}\n"
    symbols = "".join(f"{key}\t{art[ref][0]}\t{art[ref][1]}\n" for key, ref in sorted(refs.items()))
    for path, content in [(DATA / "illustrations.tsv", symbols),
                          *((ops / node / PACK / "font/pylon.json", font) for node in ("classic", "classic_survival"))]:
        if check:
            if path.read_text() != content: raise SystemExit(f"Stale atlas index: {path}")
        else:
            path.write_text(content)
    print(f"{len(art)} pictures, {len(refs)} keys, {len(providers)} providers")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ops", type=Path, default=ROOT.parent / "ruscrafting-ops")
    parser.add_argument("--check", action="store_true")
    parser.add_argument("clients", type=Path, nargs="+")
    args = parser.parse_args()
    build(args.ops, [ZipFile(p) for p in args.clients], args.check)

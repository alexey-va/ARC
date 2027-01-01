"""Contract checks for the packaged catalogue. No running server or vendor JAR required."""

from collections import Counter
import json
from pathlib import Path
import unittest


RESOURCES = Path(__file__).resolve().parents[2] / "src/main/resources/pylon"
ROWS = json.loads((RESOURCES / "recipes.json").read_text(encoding="utf-8"))
RESEARCH = {line.split("\t")[4]: line.split("\t")[5]
            for line in (RESOURCES / "research-catalog.tsv").read_text(encoding="utf-8").splitlines()}


def recipes(item):
    return [row for row in ROWS if row["result"] == item]


def inputs(row):
    return {entry["id"]: entry["amount"] for entry in row["ingredients"]}


class RecipeCatalogueTest(unittest.TestCase):
    def test_coverage_and_no_placeholder_recipe(self):
        outputs = {row["result"] for row in ROWS}
        custom = {item for item in outputs if item.startswith("pylon:")}
        unresolved = {"pylon:copper_pipe_assembly"}
        self.assertEqual(len(RESEARCH), 317)
        self.assertEqual(set(RESEARCH) - custom, unresolved)
        self.assertEqual(len(custom - set(RESEARCH)), 40)
        self.assertEqual({key for row in ROWS for key in inputs(row) if key.startswith("pylon:")} - custom, unresolved)
        self.assertEqual({row["result"] for row in ROWS if "pylon:copper_pipe_assembly" in inputs(row)}, {
            "pylon:large_copper_pipe_assembly", "pylon:small_boiler", "pylon:small_fluid_boiler",
        })
        self.assertEqual(len({(r["type"], r["id"], r["result"]) for r in ROWS}), len(ROWS))

    def test_articles_cover_every_non_research_item_and_every_fluid(self):
        outputs = {row["result"] for row in ROWS}
        for filename, prefix in [("basic-items", "pylon:"), ("fluids", "fluid:")]:
            entries = (RESOURCES / f"{filename}.tsv").read_text(encoding="utf-8").splitlines()
            keys = []
            for line in entries:
                key, original, about = line.split("\t")
                keys.append(key)
                self.assertRegex(original, "[a-zA-Z]")
                self.assertRegex(about, "[А-Яа-яЁё]")
            expected = {key for key in outputs if key.startswith(prefix)} - set(RESEARCH)
            self.assertCountEqual(keys, expected)
        described = {line.partition("=")[0] for line in (RESOURCES / "research-ru.properties")
                     .read_text(encoding="utf-8").splitlines() if "=" in line and not line.startswith("#")}
        self.assertEqual(described, {key.replace("pylon:", "about.") for key in RESEARCH})

    def test_guide_only_explains_server_inputs_without_a_recipe(self):
        rows = (RESOURCES / "material-guide.tsv").read_text(encoding="utf-8").splitlines()
        methods = {}
        for row in rows:
            key, station, steps = row.split("\t")
            self.assertNotIn(key, methods)
            self.assertRegex(station, "[А-Яа-яЁё]")
            self.assertRegex(steps, "[А-Яа-яЁё]")
            methods[key] = steps
        ingredients = {key for row in ROWS for key in inputs(row)}
        server_inputs = {key for key in ingredients if key.startswith(("pylon:", "#pylon:", "fluid:pylon:"))}
        necessary = server_inputs - {row["result"] for row in ROWS}
        self.assertSetEqual(set(methods), necessary)
        self.assertEqual({part["name"] for row in ROWS for part in row["ingredients"]
                          if part["id"] == "minecraft:potion"}, {"Зелье исцеления"})

    def test_every_material_has_art_and_large_source_lists_have_a_searchable_input(self):
        pictures = {}
        for line in (RESOURCES / "illustrations.tsv").read_text(encoding="utf-8").splitlines():
            key, index, ink = line.split("\t")
            self.assertNotIn(key, pictures)
            self.assertTrue(0 <= int(index) < 512 and 1 <= int(ink) <= 16)
            pictures[key] = index
        self.assertFalse(set(RESEARCH) - pictures.keys())
        # A server machine and its vanilla ingredient may share a name, never a drawing.
        sheet_indices = {index for key, index in pictures.items() if ":" not in key}
        for key, index in pictures.items():
            if key.startswith("minecraft:"):
                self.assertNotIn(index, sheet_indices, key)
        self.assertNotEqual(pictures["minecraft:chest"], pictures["minecraft:ender_chest"])
        self.assertTrue({"minecraft:diamond_block", "minecraft:netherite_ingot"} <= pictures.keys())
        counts = Counter(row["result"] for row in ROWS)
        for row in ROWS:
            self.assertIn(row["result"], pictures)
            self.assertFalse(set(inputs(row)) - pictures.keys())
            if counts[row["result"]] > 6:
                self.assertTrue(row["ingredients"])

    def test_labels_and_units(self):
        for row in ROWS:
            with self.subTest(key=row["id"], result=row["result"]):
                self.assertIs(type(row["count"]), int)
                self.assertGreater(row["count"], 0)
                if row["result"] in RESEARCH:
                    self.assertEqual(row["resultName"], RESEARCH[row["result"]])
                for label in [row["station"], row["resultName"], *(x["name"] for x in row["ingredients"])]:
                    self.assertRegex(label, "[А-Яа-яЁё]")
                    self.assertNotRegex(label, "[<>%]")
                for item, amount in inputs(row).items():
                    unit = " мВ" if item.startswith("fluid:") else ""
                    self.assertRegex(amount, rf"^[1-9][0-9]*{unit}$")
                self.assertLessEqual(len(row["notes"]), 6)
        self.assertEqual({row["id"] for row in ROWS if not row["ingredients"]}, {
            "pylon:shallow_core_chunk", "pylon:subsurface_core_chunk", "pylon:water_pump", "pylon:experience_drain",
        })

    def test_atlas_links_and_capacity(self):
        for row in ROWS:
            with self.subTest(recipe=row["id"]):
                if "stationId" in row:
                    self.assertTrue(recipes(row["stationId"]))
                self.assertLessEqual(len(row["ingredients"]), 7)
                if len(row["ingredients"]) == 7:
                    self.assertTrue(row["ingredients"][-1]["id"].startswith("fluid:"))
        self.assertEqual(recipes("pylon:dough")[0]["stationId"], "pylon:mixing_pot")
        self.assertEqual(sum("chance" in r for r in ROWS), 21)

    def test_every_shape_preserves_its_item_counts(self):
        shaped = [row for row in ROWS if row["shape"]]
        self.assertEqual(Counter(row["type"] for row in shaped),
                         {"minecraft:crafting_shaped": 250, "pylon:shimmer_altar": 13})
        for row in shaped:
            with self.subTest(key=row["id"]):
                self.assertEqual(list(map(len, row["shape"])), [3, 3, 3])
                cells = Counter("".join(row["shape"]).replace(" ", ""))
                self.assertEqual(cells, {str(i): int(item["amount"]) for i, item in enumerate(row["ingredients"], 1)})
                if row["type"] == "pylon:shimmer_altar":
                    self.assertNotEqual(row["shape"][1][1], " ")
        sword, = recipes("pylon:bronze_sword")
        self.assertEqual(sword["shape"], [" 1 ", " 1 ", " 2 "])
        self.assertEqual(inputs(sword), {"pylon:bronze_ingot": "2", "minecraft:stick": "1"})
        self.assertEqual(recipes("pylon:piped_cauldron")[0]["shape"], ["121", "   ", "   "])

    def test_spatial_and_machine_recipes_are_distinct(self):
        dough, = recipes("pylon:dough")
        self.assertEqual(dough["station"], "Смесительный котёл")
        self.assertEqual(inputs(dough), {"pylon:flour": "2", "fluid:pylon:water": "250 мВ"})
        self.assertEqual(dough["shape"], [])
        bronze = recipes("pylon:bronze_ingot")
        self.assertEqual([(r["type"], r["count"]) for r in bronze], [
            ("pylon:crude_alloy_furnace", 2), ("pylon:casting", 1),
            ("minecraft:crafting_shaped", 1), ("minecraft:crafting_shapeless", 9),
        ])
        self.assertEqual(inputs(bronze[0]), {"minecraft:copper_ingot": "2", "pylon:tin_ingot": "1"})
        self.assertEqual(inputs(bronze[1]), {"pylon:mold_ingot": "1", "fluid:pylon:bronze": "144 мВ"})
        self.assertEqual(inputs(recipes("pylon:explosive_target_super")[0]), {"pylon:explosive_target": "4"})
        self.assertIn("#minecraft:wool_carpets", inputs(recipes("pylon:tongs")[0]))
        self.assertEqual(recipes("pylon:cleansing_potion")[0]["ingredients"][0]["name"], "Зелье исцеления")

    def test_reverse_links_keep_only_vanilla_results_with_a_pylon_item(self):
        vanilla = [r for r in ROWS if r["result"].startswith("minecraft:")]
        self.assertEqual((len(vanilla), len({r["result"] for r in vanilla})), (35, 23))
        for row in vanilla:
            self.assertTrue(any(key.startswith("pylon:") for key in inputs(row)), row)
        bread = recipes("minecraft:bread")
        self.assertEqual({r["station"] for r in bread}, {"Костёр", "Коптильня", "Печь"})
        self.assertTrue(all(inputs(r) == {"pylon:dough": "1"} for r in bread))
        leather, = recipes("minecraft:leather")
        self.assertEqual(inputs(leather), {"pylon:monster_jerky": "4"})
        self.assertEqual(leather["shape"], ["11 ", "11 ", "   "])
        self.assertEqual(leather["count"], 1)

    def test_registration_and_world_interactions(self):
        self.assertEqual(inputs(recipes("pylon:cohesive_unit")[0]), {"fluid:pylon:obscyra": "350 мВ"})
        self.assertEqual(inputs(recipes("pylon:sponge_iron")[0]), {"fluid:pylon:slurry_sponge_iron": "500 мВ"})
        bloomery, = recipes("pylon:bloomery")
        self.assertEqual(bloomery["type"], "pylon:world_formation")
        self.assertEqual(inputs(bloomery), {"minecraft:coal_block": "1", "pylon:gypsum_dust": "1"})
        xp = recipes("pylon:liquid_xp_bottle_1")
        self.assertEqual(len(xp), 2)
        self.assertTrue(all(inputs(r)["fluid:pylon:liquid_xp"] == "10 мВ" for r in xp))
        self.assertEqual({r["id"] for r in xp}, {"pylon:diesel_experience_bottler", "pylon:hydraulic_experience_bottler"})

    def test_weighted_results_are_alternatives(self):
        core = [r for r in ROWS if r["type"] == "pylon:grindstone" and r["id"] == "pylon:shallow_core_chunk"]
        self.assertEqual({r["result"] for r in core}, {"minecraft:coal", "minecraft:raw_copper", "pylon:raw_tin"})
        tin, = [r for r in core if r["result"] == "pylon:raw_tin"]
        self.assertIn("25 %", tin["notes"][0])  # 0.3 / (0.5 + 0.4 + 0.3)

    def test_all_fluid_dependencies_resolve(self):
        liquid = [r for r in ROWS if r["result"].startswith("fluid:")]
        supplied = {r["result"] for r in liquid}
        required = {key for row in ROWS for key in inputs(row) if key.startswith("fluid:")}
        self.assertEqual((len(liquid), len(supplied)), (165, 26))
        self.assertEqual(required, supplied)
        # A self-supporting cycle cannot count as a way to make a first batch.
        reachable = set()
        for _ in range(len(supplied)):
            for row in liquid:
                if all(key in reachable for key in inputs(row) if key.startswith("fluid:")):
                    reachable.add(row["result"])
        self.assertEqual(reachable, supplied)

    def test_sulfur_powder_block_and_melt_are_distinct(self):
        powder, block, melt = "pylon:sulfur_powder", "minecraft:sulfur", "fluid:pylon:sulfur"
        self.assertIn(powder, RESEARCH)
        self.assertNotIn(block, RESEARCH)
        for row in ROWS:
            self.assertTrue({"pylon:sulfur_block", "pylon:sulfur"}.isdisjoint({row["result"], *inputs(row)}))
        self.assertEqual([r["count"] for r in recipes(melt) if powder in inputs(r)], [144])
        self.assertEqual([r["count"] for r in recipes(melt) if block in inputs(r)], [1296])
        self.assertEqual([inputs(r) for r in recipes(block)], [
            {powder: "9"}, {"pylon:mold_block": "1", melt: "1296 мВ"}])
        self.assertEqual([(r["count"], inputs(r)) for r in recipes(powder) if block in inputs(r)], [(9, {block: "1"})])
        self.assertEqual([inputs(r)[melt] for r in recipes(powder) if melt in inputs(r)], ["144 мВ"])
        for result in ("pylon:research_pack_1", "minecraft:gunpowder"):
            self.assertTrue(any(inputs(r).get(powder) == "1" for r in recipes(result)))

    def test_mixing_and_slurry_paths(self):
        obscyra, = recipes("fluid:pylon:obscyra")
        self.assertEqual((obscyra["resultName"], obscyra["count"]), ("Обскира", 1000))
        self.assertEqual(inputs(obscyra),
                         {"pylon:obsidian_chip": "3", "minecraft:blaze_powder": "1", "fluid:pylon:water": "1000 мВ"})
        self.assertIn("обогащённой почве душ", " ".join(obscyra["notes"]))
        hydraulic, regeneration = recipes("fluid:pylon:hydraulic_fluid")
        self.assertEqual(inputs(hydraulic), {"pylon:shimmer_dust_1": "1", "fluid:pylon:plant_oil": "1000 мВ"})
        self.assertEqual(inputs(regeneration), {"fluid:pylon:dirty_hydraulic_fluid": "160 мВ"})
        self.assertEqual(regeneration["count"], 160)
        iron, carbon, recycled = recipes("fluid:pylon:slurry_sponge_iron")
        self.assertEqual(inputs(iron), {"pylon:carbon": "1", "fluid:pylon:slurry_raw_iron": "1000 мВ"})
        self.assertEqual(inputs(carbon), {"pylon:crushed_raw_iron": "1", "fluid:pylon:slurry_carbon": "1000 мВ"})
        self.assertEqual(inputs(recycled), {"pylon:sponge_iron": "1", "fluid:pylon:slurry": "500 мВ"})
        self.assertEqual([x["count"] for x in (iron, carbon, recycled)], [1000, 1000, 500])

    def test_fluid_volumes_and_independent_technologies(self):
        oil = recipes("fluid:pylon:plant_oil")
        self.assertEqual(len(oil), 67)
        self.assertEqual(next(r["count"] for r in oil if "minecraft:wheat" in inputs(r)), 100)
        biodiesel, = recipes("fluid:pylon:biodiesel")
        self.assertEqual(inputs(biodiesel), {"fluid:pylon:ethanol": "800 мВ", "fluid:pylon:plant_oil": "200 мВ"})
        self.assertEqual(biodiesel["count"], 1000)
        bronze = next(r for r in recipes("fluid:pylon:bronze") if r["type"] == "pylon:smeltery")
        self.assertEqual(inputs(bronze), {"fluid:pylon:copper": "850 мВ", "fluid:pylon:tin": "150 мВ"})
        self.assertEqual(bronze["count"], 1000)
        self.assertNotIn("pylon:gold_smelting", {r["id"] for r in recipes("fluid:pylon:mercury")})
        xp, = recipes("fluid:pylon:liquid_xp")
        self.assertEqual(xp["count"], 1)
        self.assertIn("очко опыта", " ".join(xp["notes"]))
        bucket, pump, crucible = recipes("fluid:pylon:water")
        self.assertEqual([r["count"] for r in (bucket, pump, crucible)], [1000, 500, 50])

    def test_starter_controls_and_structures(self):
        for row in ROWS:
            if row["type"] == "pylon:mixing_pot":
                notes = " ".join(row["notes"])
                self.assertIn("бросьте", notes)
                self.assertIn("ПКМ по котлу, не приседая", notes)
        flour = " ".join(recipes("pylon:flour")[0]["notes"])
        self.assertIn("рукоять сверху", flour)
        self.assertIn("ПКМ по жёрнову с пшеницей", flour)
        self.assertIn("ПКМ по рукояти", flour)
        shallow = " ".join(recipes("pylon:shallow_core_chunk")[0]["notes"])
        self.assertIn("рычаг ручного колонкового бура", shallow)
        self.assertIn("9 булыжных оград", shallow)
        self.assertIn("Слева, справа и сзади", shallow)
        self.assertIn("по 3 ограды", shallow)
        self.assertIn("30 с", shallow)
        subsurface = " ".join(recipes("pylon:subsurface_core_chunk")[0]["notes"])
        self.assertIn("9 оград из полированного глубинного сланца", subsurface)
        self.assertIn("20 с", subsurface)


if __name__ == "__main__":
    unittest.main()

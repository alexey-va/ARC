import hashlib
import io
import json
import sys
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path

from PIL import Image


SCRIPT_DIR = Path(__file__).resolve().parents[2] / "main" / "resources" / "scripts"
sys.path.insert(0, str(SCRIPT_DIR))

import resourcepack_variants as variants  # noqa: E402


def pack_metadata():
    return {
        "pack": {
            "pack_format": 75,
            "supported_formats": [32, 99],
            "min_format": [32, 0],
            "max_format": [99, 9],
            "description": "fixture pack",
        },
        "overlays": {
            "entries": [
                {"directory": "legacy", "formats": [84, 99]},
                {
                    "directory": "modern",
                    "min_format": {"major": 84, "minor": 0},
                    "max_format": [97, 1],
                },
                {"directory": "inactive", "formats": {"min": [88, 0], "max": [96, 0]}},
            ]
        },
    }


def make_atlas(sources):
    return json.dumps({"sources": sources, "future_root_field": {"kept": True}}, separators=(",", ":")).encode()


def write_pack(path, files):
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for name, data in files.items():
            archive.writestr(name, data)


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


class ItemAliasSpritesTest(unittest.TestCase):
    client = variants.Client("26.3", 777, [97, 1], (97, 1), frozenset())
    item = "assets/demo/items/wolf.json"
    model = "assets/demo/models/wolf.json"
    png = "assets/freeminecraftmodels/textures/entity/wolf.png"
    source = {"type": "single", "resource": "freeminecraftmodels:entity/wolf"}
    alias = {**source, "sprite": "ia:wolf"}

    def setUp(self):
        self.files = {
            "pack.mcmeta": b'{"pack":{"min_format":[97,1],"max_format":[97,1]}}',
            variants.BLOCKS_ATLAS: make_atlas([self.source]),
            variants.ITEMS_ATLAS: make_atlas([self.alias]),
            self.png: b"texture",
            self.png + ".mcmeta": b'{"animation":{"frametime":1}}',
            self.item: b'{"model":{"type":"minecraft:model","model":"demo:wolf"}}',
            self.model: b'{"textures":{"0":"ia:wolf"}}',
        }

    def test_removes_identity_singles_only_after_resolving_item_models_and_overlays(self):
        other = {"type": "minecraft:single", "resource": "elitemobs:items/bow"}
        outside = {"type": "single", "resource": "elitemobs:item/shield"}
        alternate = {**self.source, "sprite": "demo:custom"}
        filtered = {"type": "filter", "pattern": {"namespace": "^minecraft$"}}
        sources = [self.source, alternate, other, {**self.source, "sprite": self.source["resource"]}, outside, filtered]
        metadata = pack_metadata()
        files = self.files | {
            "pack.mcmeta": json.dumps(metadata).encode(),
            "assets/elitemobs/textures/items/bow.png": b"bow",
            "assets/elitemobs/textures/item/shield.png": b"shield",
            variants.BLOCKS_ATLAS: make_atlas(sources),
            variants.ITEMS_ATLAS: make_atlas([self.alias, {**other, "sprite": "ia:bow"}, {**outside, "sprite": "ia:shield"}]),
            self.item: json.dumps({"model": {"type": "minecraft:select", "cases": [{"model": {
                "type": "condition", "on_true": {"type": "minecraft:range_dispatch", "entries": [],
                                                  "fallback": {"type": "model", "model": "demo:wolf"}},
            }}]}}).encode(),
            self.model: b'{"textures":{"0":"freeminecraftmodels:entity/wolf"}}',
            "modern/" + self.model: b'{"textures":{"0":"ia:wolf","1":"ia:bow","2":"ia:shield"}}',
        }
        universal, _ = variants._universal_files(files, metadata, variants._texture_ids(files))
        self.assertEqual(universal, files)
        result, stats = variants._variant_files(files, metadata, self.client)
        self.assertEqual(stats["unusedItemAliasBlockSpritesRemoved"], 2)
        self.assertEqual(stats["unusedItemAliasBlockSourcesRemoved"], 3)
        self.assertEqual(stats["atlasesOptimized"], 1)
        self.assertEqual(json.loads(result[variants.BLOCKS_ATLAS]), json.loads(make_atlas([alternate, outside, filtered])))
        expected, _, _ = variants._active_layers(files, metadata, self.client.format_key)
        self.assertEqual(result.keys(), expected.keys())
        self.assertEqual({name for name in expected if result[name] != expected[name]}, {"pack.mcmeta", variants.BLOCKS_ATLAS})
        again, stats = variants._omit_unused_item_alias_sprites(result, self.client)
        self.assertEqual(again, result)
        self.assertEqual(set(stats.values()), {0})

    def test_retains_ambiguous_names_unreachable_models_and_unresolved_packs(self):
        conflicting = {"type": "single", "resource": "demo:missing"}
        for label, patch in {
            "unused model": {self.item: b'{"model":{"type":"model","model":"demo:other"}}'},
            "unknown selector": {self.item: b'{"model":{"type":"custom","model":"demo:wolf"}}'},
            "alias outside textures": {self.model: b'{"comment":"ia:wolf"}'},
            "other alias": {self.model: b'{"textures":{"0":"demo:wolf"}}',
                            variants.ITEMS_ATLAS: make_atlas([{**self.source, "sprite": "demo:wolf"}])},
            "item override": {variants.ITEMS_ATLAS: make_atlas([{**conflicting, "sprite": "ia:wolf"}, self.alias])},
            "block override": {variants.BLOCKS_ATLAS: make_atlas([{**conflicting, "sprite": self.source["resource"]}, self.source])},
            "other atlas": {"assets/demo/atlases/gui.json": make_atlas([self.alias])},
            "unknown atlas": {"assets/demo/atlases/gui.json": make_atlas([{"type": "unknown"}])},
            "unknown field": {variants.BLOCKS_ATLAS: make_atlas([{**self.source, "future": 1}])},
            "directory": {variants.ITEMS_ATLAS: make_atlas([self.alias, {"type": "directory", "source": "a", "prefix": "a/"}])},
            "filtered alias": {variants.ITEMS_ATLAS: make_atlas([self.alias, {"type": "filter", "pattern": {"namespace": "ia"}}])},
            "filtered sprite": {variants.BLOCKS_ATLAS: make_atlas([self.source, {"type": "filter", "pattern": {}}])},
            "pack filter": {"pack.mcmeta": b'{"pack":{"min_format":[97,1],"max_format":[97,1]},"filter":{}}'},
            "universal": {"pack.mcmeta": json.dumps(pack_metadata()).encode()},
            "bad metadata": {self.png + ".mcmeta": b'{"invalid"'},
            "duplicate key": {"unrelated.json": b'{"key":1,"key":2}'},
        }.items():
            with self.subTest(case=label):
                self.assert_unchanged(self.files | patch)
        for missing in (self.png, variants.ITEMS_ATLAS, variants.BLOCKS_ATLAS):
            with self.subTest(missing=missing):
                self.assert_unchanged({key: value for key, value in self.files.items() if key != missing})

    def test_raw_sprite_references_in_keys_values_and_metadata_prevent_removal(self):
        for path, ref in [
            ("assets/demo/other.json", {"ref": [[self.source["resource"]]]}),
            ("assets/demo/item.json", {"freeminecraftmodels:textures/entity/wolf.png": True}),
            ("assets/demo/other.png.mcmeta", [{"freeminecraftmodels:entity/wolf.png": 1}]),
            ("extra.mcmeta", {"ref": self.png + ".mcmeta"}),
            ("other.json", {"ref": "freeminecraftmodels:textures/entity/wolf"}),
        ]:
            with self.subTest(path=path):
                self.assert_unchanged(self.files | {path: json.dumps(ref).encode()})

    def test_requires_a_matching_pinned_client_and_an_actual_pack_png(self):
        baseline, stats = variants._omit_unused_item_alias_sprites(self.files, self.client)
        self.assertEqual(stats["unusedItemAliasBlockSpritesRemoved"], 1)
        self.assertEqual(json.loads(baseline[variants.BLOCKS_ATLAS])["sources"], [])
        self.assertEqual(self.files[variants.BLOCKS_ATLAS], make_atlas([self.source]))
        for client in (
            variants.Client("future", 778, [97, 1], (97, 1), frozenset()),
            variants.Client("26.2", 776, [88, 0], (88, 0), frozenset()),
        ):
            self.assert_unchanged(self.files, client)
        catalog_only = variants.Client("26.3", 777, [97, 1], (97, 1), frozenset({self.source["resource"]}))
        self.assert_unchanged({key: value for key, value in self.files.items() if key != self.png}, catalog_only)

    def portal_pack(self):
        files = self.files | {variants.BLOCKS_ATLAS: make_atlas([])}
        sources = []
        textures = {}
        for gate in ("astral", "origin", "void"):
            for size in ("big", "middle", "small"):
                name = f"portal_{gate}_{size}"
                path = "item/merged/origin_gate_portals/" + name
                png = "assets/arc/textures/" + path + ".png"
                files[png] = name.encode()
                files[png + ".mcmeta"] = b'{"animation":{"frametime":2}}'
                textures[name] = "ia:" + name
                sources.append({"type": "single", "resource": "arc:" + path, "sprite": textures[name]})
        files[variants.ITEMS_ATLAS] = make_atlas(sources)
        files[self.model] = json.dumps({"textures": textures}).encode()
        return files, sources

    def test_portal_filter_removes_only_nine_native_copies_and_preserves_every_alias(self):
        files, sources = self.portal_pack()
        for prefix, suffix in (("other", ""), ("arc", "_extra")):
            files[f"assets/{prefix}/textures/item/merged/origin_gate_portals/portal_origin_big{suffix}.png"] = b"other"
        result, stats = variants._omit_unused_item_alias_sprites(files, self.client)
        self.assertEqual(stats["unusedPortalItemSpritesRemoved"], 9)
        self.assertEqual(result.keys(), files.keys())
        self.assertEqual([name for name in files if files[name] != result[name]], [variants.ITEMS_ATLAS])
        doc = json.loads(result[variants.ITEMS_ATLAS])
        self.assertEqual(doc["sources"][1:], sources)
        native = {"type": "directory", "source": "item", "prefix": "item/"}
        textures = variants._texture_ids(result)
        expected = variants._evaluate_sources([native, *sources], textures)
        for source in sources:
            self.assertEqual(expected.pop(source["resource"]), source["resource"])
        self.assertEqual(variants._evaluate_sources([native, *doc["sources"]], textures), expected)
        self.assert_unchanged(result)
        built, stats = variants._variant_files(files, json.loads(files["pack.mcmeta"]), self.client)
        self.assertEqual(built[variants.ITEMS_ATLAS], result[variants.ITEMS_ATLAS])
        self.assertEqual(stats["atlasesOptimized"], 1)

    def test_portals_require_the_whole_animated_set_and_unambiguous_active_aliases(self):
        files, sources = self.portal_pack()
        first = sources[0]
        png = "assets/arc/textures/" + first["resource"].removeprefix("arc:") + ".png"
        model = json.loads(files[self.model])
        model["textures"].pop("portal_astral_big")
        for missing in (png, png + ".mcmeta"):
            self.assert_unchanged({name: data for name, data in files.items() if name != missing})
        for label, patch in {
            "static": {png + ".mcmeta": b'{"texture":{"blur":false}}'},
            "unused alias": {self.model: json.dumps(model).encode()},
            "direct reference": {"other.json": json.dumps({first["resource"] + ".png": True}).encode()},
            "metadata reference": {"extra.mcmeta": json.dumps([png]).encode()},
            "explicit sprite": {variants.ITEMS_ATLAS: make_atlas(sources + [{**first, "sprite": first["resource"]}])},
            "alias conflict": {variants.ITEMS_ATLAS: make_atlas(sources + [{**first, "sprite": "ia:another"}])},
            "prior filter": {variants.ITEMS_ATLAS: make_atlas([{"type": "filter", "pattern": {}}, *sources])},
            "pack filter": {"pack.mcmeta": b'{"pack":{"min_format":[97,1],"max_format":[97,1]},"filter":{}}'},
        }.items():
            with self.subTest(case=label):
                self.assert_unchanged(files | patch)

    def assert_unchanged(self, files, client=None):
        original = dict(files)
        result, stats = variants._omit_unused_item_alias_sprites(files, client or self.client)
        self.assertEqual(result, original)
        self.assertEqual(set(stats.values()), {0})


class UniversalBlockOverlayTest(unittest.TestCase):
    def setUp(self):
        self.target = variants.Client("26.4.1", 779, [104, 0], (104, 0), frozenset({
            "minecraft:gui/title/background/panorama_0", "minecraft:entity/conduit/base",
            "minecraft:entity/bell/bell_body", "minecraft:gui/used", "minecraft:gui/replaced",
        }))
        self.meta = {"pack": {"min_format": 32, "max_format": 9999, "description": "retained"},
                     "overlays": {"entries": [{"directory": "ia", "min_format": 84, "max_format": 9999}]}}
        self.sources = [{"type": "directory", "prefix": key + "/", "source": key} for key in ("gui", "entity")]
        self.files = {
            "pack.mcmeta": json.dumps(self.meta).encode(),
            variants.BLOCKS_ATLAS: make_atlas([]),
            "ia/" + variants.BLOCKS_ATLAS: make_atlas(self.sources),
            "ia/" + variants.ITEMS_ATLAS: make_atlas([]),
            "assets/demo/models/block/box.json": b'{"textures":{"front":"gui/used"}}',
            "assets/minecraft/textures/gui/replaced.png": b"replacement",
            "assets/demo/textures/entity/pet.png": b"pet",
        }

    def run_overlay(self, files=None, client=None):
        data = self.files if files is None else files
        return variants._block_overlay_104(data, json.loads(data["pack.mcmeta"]), client or self.target)

    def test_selects_only_104_0_preserving_pack_files_and_existing_priority(self):
        result, stats = self.run_overlay()
        overlay = "arc_format_104/" + variants.BLOCKS_ATLAS
        self.assertEqual(set(result) - set(self.files), {overlay})
        for name in self.files.keys() - {"pack.mcmeta"}:
            self.assertEqual(self.files[name], result[name])
        meta = json.loads(result["pack.mcmeta"])
        self.assertEqual(meta["pack"], self.meta["pack"])
        self.assertEqual(meta["overlays"]["entries"][:-1], self.meta["overlays"]["entries"])
        self.assertEqual(stats["unusedVanillaBlockSourcesRemoved"], 1)
        for key in ((75, 0), (97, 1), (103, 1), (104, 1), (105, 0)):
            new, _, _ = variants._active_layers(result, meta, key)
            old, _, _ = variants._active_layers(self.files, self.meta, key)
            self.assertEqual(new | {"pack.mcmeta": old["pack.mcmeta"]}, old)
        view, _, _ = variants._active_layers(result, meta, (104, 0))
        self.assertEqual(view[variants.BLOCKS_ATLAS], result[overlay])
        atlas = json.loads(result[overlay])
        self.assertIn("future_root_field", atlas)
        self.assertEqual({s["resource"] for s in atlas["sources"]}, {
            "minecraft:entity/conduit/base", "minecraft:entity/bell/bell_body",
            "minecraft:gui/used", "minecraft:gui/replaced", "demo:entity/pet",
        })
        self.assertEqual(self.run_overlay(result)[0], result)

    def test_missing_or_unproven_effective_stack_keeps_the_universal_pack_unchanged(self):
        for patch in (
            {"pack.mcmeta": json.dumps(self.meta | {"filter": {}}).encode()},
            {"pack.mcmeta": json.dumps(self.meta | {"pack": {"min_format": 32, "max_format": 102}}).encode()},
            {"ia/" + variants.BLOCKS_ATLAS: make_atlas([{"type": "demo:unknown"}])},
            {"assets/demo/atlases/gui.json": make_atlas([{"type": "other"}])},
            {"assets/demo/models/block/broken.json": b"{"},
            {"arc_format_104/any": b"other content"},
        ):
            with self.subTest(patch=list(patch)):
                files = self.files | patch
                self.assertEqual(self.run_overlay(files), (files, {}))
        for client in (variants.Client("future", 780, [104, 0], (104, 0), self.target.textures),
                       variants.Client("26.4.1", 779, [104, 1], (104, 1), self.target.textures)):
            self.assertEqual(self.run_overlay(client=client), (self.files, {}))

    def test_removes_matching_scroll_copies_only_when_the_item_and_its_png_are_proven(self):
        def texture(button):
            return "_iainternal:gui/scrollable/buttons/" + button

        buttons = ("back", "previous", "search", "next", "get", "changed")
        generated = {"parent": "minecraft:item/generated", "textures": {"layer0": texture("back"), "particle": "#layer0"}}
        files = dict(self.files)
        items = []
        for button in buttons:
            png = "assets/_iainternal/textures/gui/scrollable/buttons/" + button + ".png"
            files[png] = b"button"
            if button != "search":
                files[f"assets/_iainternal/models/item/{button}.json"] = json.dumps(generated | {
                    "textures": {"layer0": texture(button), "particle": "#layer0"}
                }).encode()
            if button != "get":
                items.append({"type": "single", "resource": texture(button)})
        items.append({"type": "single", "resource": texture("back"), "sprite": texture("changed")})
        files["ia/" + variants.ITEMS_ATLAS] = make_atlas(items)
        files["assets/demo/models/block/panel.json"] = json.dumps({"textures": {"panel": texture("next")}}).encode()
        result, stats = self.run_overlay(files)
        self.assertEqual(stats["duplicateScrollSpritesRemoved"], 1)
        view, _, _ = variants._active_layers(result, json.loads(result["pack.mcmeta"]), (104, 0))
        declarations = {s["resource"] for s in json.loads(view[variants.BLOCKS_ATLAS])["sources"]}
        self.assertEqual({texture(b) for b in buttons} - declarations, {texture("previous")})
        self.assertEqual(view[variants.ITEMS_ATLAS], files["ia/" + variants.ITEMS_ATLAS])
        files["ia/" + variants.BLOCKS_ATLAS] = make_atlas([
            *self.sources, {"type": "single", "resource": texture("previous")}
        ])
        _, stats = self.run_overlay(files)
        self.assertEqual(stats["duplicateScrollSpritesRemoved"], 0)

    def test_block_aliases_need_reachable_items_and_must_not_be_requested_directly(self):
        alias = ItemAliasSpritesTest()
        alias.setUp()
        files = {**alias.files, **self.files, "ia/" + variants.ITEMS_ATLAS: make_atlas([alias.alias])}
        result, stats = self.run_overlay(files)
        self.assertEqual(stats["unusedItemAliasBlockSpritesRemoved"], 1)
        for key in (alias.model, alias.item, alias.png):
            self.assertEqual(result[key], files[key])
        files["assets/test/models/block/test.json"] = b'{"textures":{"back":"freeminecraftmodels:entity/wolf"}}'
        _, stats = self.run_overlay(files)
        self.assertEqual(stats["unusedItemAliasBlockSpritesRemoved"], 0)

    def test_pinned_inventory_adds_a_layer_without_another_download(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp)
            catalog = path / "clients.json"
            catalog.write_text(json.dumps({"clients": [
                {"version": "26.4.1", "protocol": 779, "format": [104, 0], "textures": sorted(self.target.textures)},
                {"version": "26.3", "protocol": 777, "format": [97, 1], "textures": []},
            ]}))
            variants._write_reproducible_zip(path / "input.zip", self.files)
            manifest = variants.build_variants(path / "input.zip", path / "packs", catalog, "global.zip")
            self.assertEqual([p["file"] for p in manifest["packs"]], ["global.zip", "global-26.3.zip"])
            self.assertEqual(manifest["packs"][0]["stats"]["overlayDirectories"], ["ia", "arc_format_104"])
            self.assertEqual(manifest["packs"][0]["stats"]["layersAfter"], 3)
            with zipfile.ZipFile(path / "packs/global-26.3.zip") as archive:
                self.assertNotIn("overlays", json.loads(archive.read("pack.mcmeta")))
                self.assertFalse(any(n.startswith("arc_format_104/") for n in archive.namelist()))


class UniversalOverlayOptimizationTest(unittest.TestCase):
    first = "ia_overlay_1_21_2_plus/"
    second = "ia_overlay_1_21_4_plus/"
    target = "ia_overlay_1_21_6_plus/"
    later = "ia_overlay_modern_atlas/"
    texture = "assets/arc/textures/font/glyph.png"
    model = "assets/demo/items/example.json"
    icon = "assets/demo/textures/icon.png"

    def setUp(self):
        self.meta = {
            "pack": {"pack_format": 64, "supported_formats": [32, 64], "min_format": 32, "max_format": 9999},
            "overlays": {"entries": [
                {"directory": root, "formats": [low, high], "min_format": low, "max_format": maximum}
                for root, low, high, maximum in (
                    ("ia_overlay_1_21_2_plus", 42, 64, 9999),
                    ("ia_overlay_1_21_4_to_5", 46, 55, 55),
                    ("ia_overlay_1_21_4_plus", 46, 64, 9999),
                    ("ia_overlay_1_21_6_plus", 63, 64, 9999),
                    ("ia_overlay_modern_atlas", 75, 9999, 9999),
                )
            ]},
        }
        image = io.BytesIO()
        Image.new("RGBA", (3, 2), (12, 34, 56, 0)).save(image, format="PNG")
        self.font = json.dumps({"providers": [
            {"type": "bitmap", "file": "arc:font/glyph.png", "ascent": 7, "chars": [char]} for char in "ab"
        ]}).encode()
        self.files = {
            "pack.mcmeta": json.dumps(self.meta).encode(),
            self.icon: b"base", self.first + self.icon: b"first", self.later + self.icon: b"later",
            self.second + self.model: b"{}",
            "ia_overlay_1_21_4_to_5/assets/demo/items/other.json": b'{"value":1}',
            self.target + "assets/demo/items/other.json": b'{"value":2}',
            self.texture: image.getvalue(),
            **dict.fromkeys(variants.FONT_PATHS, self.font),
        }

    def test_only_modern_views_use_grouped_fonts_and_two_fewer_layers(self):
        original = dict(self.files)
        result, stats = variants._optimize_universal_overlays(self.files)
        self.assertEqual(self.files, original)
        self.assertEqual({key for key, data in original.items() if result[key] != data}, {"pack.mcmeta"})
        self.assertEqual(stats["assetsCopied"], 2)
        self.assertEqual((stats["fontsOptimized"], stats["fontSheetsAdded"]), (2, 1))
        self.assertEqual(len(result) - len(original), 5)
        self.assertTrue(all(name.startswith(self.target) for name in result.keys() - original.keys()))
        meta = json.loads(result["pack.mcmeta"])
        expected = json.loads(original["pack.mcmeta"])
        for i in (0, 2):
            entry = expected["overlays"]["entries"][i]
            entry["formats"][1] = entry["max_format"] = 62
        self.assertEqual(meta, expected)
        for major in (32, 41, 42, 45, 46, 55, 56, 62, 63, 64, 65, 75, 104, 9999):
            with self.subTest(major=major):
                old, _, before = variants._active_layers(original, self.meta, (major, 0))
                new, _, after = variants._active_layers(result, meta, (major, 0))
                self.assertEqual(before - after, 2 if major >= 63 else 0)
                if major >= 63:
                    old, _ = variants.optimize_fonts(old)
                self.assertEqual(new, old | {"pack.mcmeta": result["pack.mcmeta"]})
        self.assertEqual(variants._optimize_universal_overlays(result), (result, {}))

    def test_unknown_ranges_order_filters_and_conflicting_assets_preserve_the_input(self):
        entries = self.meta["overlays"]["entries"]
        for patch in (
            {"filter": {}},
            {"overlays": {"entries": entries[1:] + entries[:1]}},
            {"overlays": {"entries": [entries[0], entries[1] | {"max_format": 63}, *entries[2:]]}},
            {"overlays": {"entries": [entries[0] | {"formats": [42, 63]}, *entries[1:]]}},
            {"overlays": {"entries": [entries[0] | {"future": True}, *entries[1:]]}},
            {"overlays": {"entries": [*entries, {"directory": "nested/overlay", "formats": 80}]}},
        ):
            with self.subTest(patch=patch):
                files = self.files | {"pack.mcmeta": json.dumps(self.meta | patch).encode()}
                self.assertEqual(variants._optimize_universal_overlays(files), (files, {}))
        for path in (self.first + "readme", self.second + self.icon, self.target + self.model,
                     self.target + "assets/demo/textures", self.second + self.icon + "/file"):
            with self.subTest(path=path):
                files = self.files | {path: b"conflict"}
                self.assertEqual(variants._optimize_universal_overlays(files), (files, {}))

    def test_unproven_fonts_or_atlases_skip_only_the_font_copy(self):
        grouped, _ = variants.optimize_fonts(self.files)
        sheet, = grouped.keys() - self.files.keys()
        resource = "arc:" + sheet.removeprefix("assets/arc/textures/").removesuffix(".png")
        default, uniform = variants.FONT_PATHS
        atlas = self.later + variants.BLOCKS_ATLAS
        cases = [
            ("ia_overlay_1_21_4_to_5/" + self.texture, b"other texture"),
            (self.later + self.texture + ".mcmeta", b"{}"),
            (self.later + uniform, self.font),
            (self.target + default, self.font),
            (self.target + "assets/arc/textures/font", b"conflicting file"),
            (self.target + default + "/nested", b"conflicting parent"),
            (self.later + sheet, b"existing texture"), (sheet, b"collision"), (sheet + ".mcmeta", b"{}"),
            (uniform, b"invalid"), (default, b'{"providers":[{"type":"future"}]}'),
            (atlas, b"invalid"), (atlas, b'{"sources":[{"type":"future"}]}'),
            (variants.BLOCKS_ATLAS, b'{"sources":[{"type":"directory","source":"","prefix":""}]}'),
            (atlas, json.dumps({"sources": [{"type": "single", "resource": resource}]}).encode()),
        ]
        for directory in ("font", "font/optimized", "font/optimized/"):
            cases.append((atlas, json.dumps({"sources": [
                {"type": "minecraft:directory", "source": directory, "prefix": "custom/"},
                {"type": "filter", "pattern": {}},
            ]}).encode()))
        for path, data in cases:
            with self.subTest(path=path, data=data[:80]):
                files = self.files | {path: data}
                result, stats = variants._optimize_universal_overlays(files)
                self.assertEqual(stats["assetsCopied"], 2)
                self.assertEqual(result.keys() - files.keys(), {self.target + self.icon, self.target + self.model})
                self.assertEqual({k for k in files if result[k] != files[k]}, {"pack.mcmeta"})

    def test_publisher_adds_the_104_atlas_first_and_keeps_specialized_inputs_independent(self):
        files = self.files | {
            variants.BLOCKS_ATLAS: b'{"sources":[{"type":"directory","source":"gui","prefix":"gui/"}]}',
            variants.ITEMS_ATLAS: b'{"sources":[]}',
        }
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            catalog = root / "clients.json"
            catalog.write_text(json.dumps({"clients": [
                {"version": "26.4.1", "protocol": 779, "format": [104, 0], "textures": ["minecraft:gui/test"]},
                {"version": "26.3", "protocol": 777, "format": [97, 1], "textures": []},
            ]}))
            write_pack(root / "input.zip", files)
            result = variants.build_variants(root / "input.zip", root / "packs", catalog, "global.zip")
            universal, specialized = result["packs"]
            archive = variants._read_archive(root / "packs/global.zip")
            self.assertIn("arc_format_104/" + variants.BLOCKS_ATLAS, archive)
            self.assertEqual(universal["stats"]["format63Plus"]["fontSheetsAdded"], 1)
            self.assertEqual(universal["stats"]["format104"]["unusedVanillaBlockSourcesRemoved"], 1)
            client = variants.Client("26.3", 777, [97, 1], (97, 1), frozenset())
            expected, stats = variants._variant_files(files, self.meta, client)
            self.assertEqual(specialized["stats"], stats)
            self.assertEqual(variants._read_archive(root / "packs/global-26.3.zip"), expected)


class ResourcePackVariantsTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.input_zip = self.root / "input.zip"
        self.catalog = self.root / "catalog.json"

    def tearDown(self):
        self.temporary.cleanup()

    def write_catalog(self, clients=None):
        if clients is None:
            clients = [{"version": "26.3", "protocol": 777, "format": [97, 1], "textures": ["minecraft:block/stone"]}]
        self.catalog.write_text(json.dumps({"clients": clients}), encoding="utf-8")

    def build(self, output="out", upload_name="RusCraftingResource.zip"):
        return variants.build_variants(self.input_zip, self.root / output, self.catalog, upload_name)

    def test_merges_reviewed_private_assets_only_in_resolved_variants(self):
        self.write_catalog()
        atlas = "assets/minecraft/atlases/items.json"
        item = "assets/minecraft/items/apple.json"
        block = "assets/minecraft/blockstates/test.json"
        font = "assets/minecraft/font/test.json"
        texture = "assets/heads/textures/item/example.png"
        model = "assets/heads/models/item/child.json"
        files = {
            "pack.mcmeta": json.dumps(pack_metadata()).encode(),
            texture: b"old",
            "modern/" + texture: b"effective",
            "modern/" + texture + ".mcmeta": b'{"animation":{"frametime":2}}',
            model: b'{"parent":"heads:item/base","textures":{"layer0":"ia:alias"}}',
            "assets/heads/models/item/base.json": b'{"parent":"minecraft:item/generated"}',
            "assets/gardenplus/textures/font/b.png": b"glyph",
            "assets/unknown/models/item/keep.json": b"{}",
            "assets/minecraft/models/item/test.json": b'{"overrides":[{"model":"heads:item/child"}]}',
            "assets/arc/items/public.json": b'{"model":{"model":"heads:item/child"}}',
            item: b'{"model":{"type":"minecraft:model","model":"heads:item/child"}}',
            block: b'{"variants":{"":{"model":"heads:item/base"}}}',
            font: b'{"providers":[{"type":"bitmap","file":"gardenplus:font/b.png"}]}',
            atlas: make_atlas([
                {"type": "single", "resource": "heads:item/example"},
                {"type": "minecraft:single", "resource": "heads:item/example", "sprite": "ia:alias"},
            ]),
        }
        write_pack(self.input_zip, files)
        manifest = self.build()
        first = self.root / "out" / manifest["packs"][1]["file"]
        self.assertEqual(manifest["packs"][1]["stats"]["mergedNamespaces"], ["gardenplus", "heads"])
        with zipfile.ZipFile(self.root / "out" / manifest["packs"][0]["file"]) as universal:
            self.assertEqual(universal.read(texture), b"old")
            self.assertEqual(universal.read("modern/" + texture), b"effective")
            self.assertEqual(universal.read(model), files[model])
        with zipfile.ZipFile(first) as archive:
            def document(name):
                return json.loads(archive.read(name))

            target = "assets/arc/textures/item/merged/heads/example.png"
            self.assertEqual(archive.read(target), b"effective")
            self.assertEqual(archive.read(target + ".mcmeta"), files["modern/" + texture + ".mcmeta"])
            self.assertNotIn(texture, archive.namelist())
            self.assertNotIn(model, archive.namelist())
            self.assertIn("assets/unknown/models/item/keep.json", archive.namelist())
            for path in (item, "assets/arc/items/public.json"):
                self.assertEqual(document(path)["model"]["model"], "arc:merged/heads/item/child")
            self.assertEqual(document(block)["variants"][""]["model"], "arc:merged/heads/item/base")
            override = document("assets/minecraft/models/item/test.json")["overrides"][0]
            self.assertEqual(override["model"], "arc:merged/heads/item/child")
            child = document("assets/arc/models/merged/heads/item/child.json")
            self.assertEqual(child["parent"], "arc:merged/heads/item/base")
            self.assertEqual(child["textures"], {"layer0": "ia:alias"})
            self.assertEqual(document(font)["providers"][0]["file"], "arc:merged/gardenplus/font/b.png")
            sources = document(atlas)["sources"]
            self.assertEqual([s["sprite"] for s in sources], ["heads:item/example", "ia:alias"])
            self.assertEqual({s["resource"] for s in sources}, {"arc:item/merged/heads/example"})
        second = self.build("again")
        self.assertEqual(sha256(first), sha256(self.root / "again" / second["packs"][1]["file"]))

    def test_unsafe_consumers_and_collisions_keep_the_entire_original_namespace(self):
        base = {
            "assets/heads/textures/example.png": b"png",
            "assets/heads/models/one.json": b"{}",
            "assets/minecraft/items/apple.json": b'{"model":{"model":"heads:one"}}',
        }
        for path, data in [
            ("assets/heads/items/public.json", b"{}"),
            ("assets/heads/textures/gui/sprites/a.png", b"sprite"),
            ("assets/heads/textures/alone.png.mcmeta", b"{}"),
            ("assets/arc/textures/merged/heads/example.png", b"collision"),
            ("assets/arc/textures/merged/heads/example.png.mcmeta", b"{}"),
            ("assets/arc/models/merged/heads/one.json", b"{}"),
            ("assets/arc/models/other.json", b'{"parent":"heads:missing"}'),
            ("assets/arc/models/other.json", b'{"textures":{"model":"heads:one"}}'),
            ("assets/arc/models/other.json", b'{"textures":{"parent":"heads:one"}}'),
            ("assets/arc/other.json", b'{"first":["heads:one"]}'),
            ("assets/arc/other.json", b'{"heads:one":{}}'),
            ("assets/arc/other.json", b'{"file":"heads:example.png"}'),
            ("assets/arc/other.json", b"invalid json"),
        ]:
            with self.subTest(path=path, data=data):
                files = {**base, path: data}
                self.assertEqual(variants._merge_namespaces(files, frozenset()), (files, []))

    def test_unknown_atlas_or_pack_filter_disables_namespace_merge(self):
        self.write_catalog()
        for filtered in (True, False):
            with self.subTest(filtered=filtered):
                metadata = pack_metadata()
                files = {"assets/heads/models/one.json": b"{}"}
                if filtered:
                    metadata["filter"] = {"block": [{"namespace": "heads"}]}
                else:
                    files["assets/minecraft/atlases/blocks.json"] = make_atlas([{"type": "future"}])
                files["pack.mcmeta"] = json.dumps(metadata).encode()
                write_pack(self.input_zip, files)
                manifest = self.build(str(filtered))
                self.assertEqual(manifest["packs"][1]["stats"]["mergedNamespaces"], [])

    def test_flattens_exact_overlay_stack_and_expands_with_filter_equivalence(self):
        atlas = make_atlas([
            {"type": "directory", "source": "items", "prefix": "custom/"},
            {"type": "directory", "source": "absent", "prefix": "unused/"},
            {"type": "filter", "pattern": {"namespace": "^demo$", "path": "^custom/a$"}},
            {"type": "minecraft:single", "resource": "demo:items/b", "sprite": "demo:custom/a"},
        ])
        write_pack(self.input_zip, {
            "pack.mcmeta": json.dumps(pack_metadata()).encode(),
            "README.txt": b"root readme",
            "modern/README.txt": b"active readme",
            "assets/demo/textures/items/base.png": b"base",
            "legacy/assets/demo/textures/items/a.png": b"legacy a",
            "legacy/assets/demo/textures/items/override.png": b"legacy override",
            "modern/assets/demo/textures/items/a.png": b"modern a",
            "modern/assets/demo/textures/items/b.png": b"modern b",
            "modern/assets/demo/textures/items/override.png": b"modern override",
            "modern/assets/demo/atlases/items.json": atlas,
            "inactive/assets/demo/textures/items/inactive.png": b"must omit",
        })
        input_hash = sha256(self.input_zip)
        self.write_catalog([
            {"version": "26.3", "protocol": 777, "format": [97, 1], "textures": ["minecraft:block/stone"]},
            {"version": "26.4", "protocol": 778, "format": [99, 0], "textures": []},
            {"version": "1.20.6", "protocol": 766, "format": 41, "textures": []},
        ])

        manifest = self.build()

        self.assertEqual([pack["file"] for pack in manifest["packs"]], [
            "RusCraftingResource.zip", "RusCraftingResource-26.3.zip",
        ])
        variant_path = self.root / "out" / manifest["packs"][1]["file"]
        with zipfile.ZipFile(variant_path) as archive:
            self.assertIsNone(archive.testzip())
            names = set(archive.namelist())
            self.assertNotIn("legacy/assets/demo/textures/items/a.png", names)
            self.assertNotIn("inactive/assets/demo/textures/items/inactive.png", names)
            self.assertNotIn("modern/assets/demo/textures/items/a.png", names)
            self.assertNotIn("modern/README.txt", names)
            self.assertEqual(archive.read("assets/demo/textures/items/a.png"), b"modern a")
            self.assertEqual(archive.read("assets/demo/textures/items/override.png"), b"modern override")
            self.assertEqual(archive.read("README.txt"), b"root readme")
            metadata = json.loads(archive.read("pack.mcmeta"))
            self.assertNotIn("overlays", metadata)
            self.assertEqual(metadata["pack"]["pack_format"], 97)
            self.assertEqual(metadata["pack"]["min_format"], [97, 1])
            self.assertEqual(metadata["pack"]["max_format"], [97, 1])
            self.assertNotIn("supported_formats", metadata["pack"])
            self.assertEqual(metadata["pack"]["description"], "fixture pack")
            atlas_json = json.loads(archive.read("assets/demo/atlases/items.json"))
            sources = atlas_json["sources"]
            self.assertEqual(atlas_json["future_root_field"], {"kept": True})
            self.assertEqual([source["type"] for source in sources], [
                "minecraft:single", "minecraft:single", "minecraft:single", "minecraft:single", "filter", "minecraft:single",
            ])
            self.assertEqual(
                [(source["resource"], source.get("sprite")) for source in sources[:4]],
                [
                    ("demo:items/a", "demo:custom/a"),
                    ("demo:items/b", "demo:custom/b"),
                    ("demo:items/base", "demo:custom/base"),
                    ("demo:items/override", "demo:custom/override"),
                ],
            )
        stats = manifest["packs"][1]["stats"]
        self.assertEqual(stats["activeOverlays"], ["legacy", "modern"])
        self.assertEqual(stats["layersBefore"], 3)
        self.assertEqual(stats["layersAfter"], 1)
        self.assertEqual(stats["directoriesExpanded"], 1)
        self.assertEqual(stats["emptyDirectories"], 1)
        self.assertEqual(stats["duplicateSourcesRemoved"], 0)
        self.assertEqual(sha256(self.input_zip), input_hash)

    def test_universal_deduplicates_only_exact_repeated_operation_blocks(self):
        directory = {"type": "directory", "source": "items", "prefix": "items/"}
        repeated_filter = {"type": "filter", "pattern": {"namespace": "^demo$", "path": "^items/a$"}}
        other_filter = {"type": "filter", "pattern": {"namespace": "^demo$", "path": "^items/b$"}}
        sources = [directory, repeated_filter, directory, repeated_filter, directory, other_filter, directory]
        write_pack(self.input_zip, {
            "pack.mcmeta": json.dumps({"pack": {"pack_format": 75, "min_format": 75, "max_format": 99}}).encode(),
            "assets/demo/textures/items/a.png": b"a",
            "assets/demo/textures/items/b.png": b"b",
            "assets/demo/atlases/blocks.json": make_atlas(sources),
        })
        self.write_catalog()

        manifest = self.build()

        with zipfile.ZipFile(self.root / "out" / "RusCraftingResource.zip") as archive:
            atlas_json = json.loads(archive.read("assets/demo/atlases/blocks.json"))
        self.assertEqual(len(atlas_json["sources"]), 5)
        self.assertEqual(manifest["packs"][0]["stats"]["duplicateSourcesRemoved"], 2)
        self.assertEqual(manifest["packs"][1]["stats"]["duplicateSourcesRemoved"], 2)

    def test_omits_only_implicit_unused_vanilla_gui_entity_block_sprites(self):
        panoramas = [f"minecraft:gui/title/background/panorama_{index}" for index in range(6)]
        native = sorted(variants.VANILLA_BLOCK_ENTITY_TEXTURES) + ["minecraft:entity/conduit/base"]
        referenced = "minecraft:entity/zombie/zombie"
        unused = "minecraft:entity/cow/cow"
        atlas = make_atlas([
            {"type": "directory", "source": "gui", "prefix": "gui/"},
            {"type": "directory", "source": "entity", "prefix": "entity/"},
            {"type": "single", "resource": panoramas[0]},
            {"type": "single", "resource": panoramas[5], "sprite": "demo:panorama_alias"},
        ])
        write_pack(self.input_zip, {
            "pack.mcmeta": json.dumps(pack_metadata()).encode(),
            "assets/minecraft/atlases/blocks.json": atlas,
            "assets/minecraft/atlases/items.json": atlas,
            "assets/demo/models/item/example.json": json.dumps({"textures": {"0": panoramas[1]}}).encode(),
            "assets/demo/models/item/example2.json": json.dumps({"textures": {"0": panoramas[2].split(":")[1]}}).encode(),
            "assets/demo/other.json": json.dumps({"minecraft:textures/entity/zombie/zombie.png": True}).encode(),
            "assets/minecraft/textures/gui/title/background/panorama_3.png": b"custom replacement",
            "assets/demo/textures/gui/icon.png": b"custom gui",
        })
        self.write_catalog([{
            "version": "26.3", "protocol": 777, "format": [97, 1],
            "textures": panoramas + native + [referenced, unused, "minecraft:gui/sprites/widget/button"],
        }])

        manifest = self.build()

        with zipfile.ZipFile(self.root / "out" / "RusCraftingResource.zip") as archive:
            self.assertEqual(archive.read("assets/minecraft/atlases/blocks.json"), atlas)
        with zipfile.ZipFile(self.root / "out" / "RusCraftingResource-26.3.zip") as archive:
            blocks = variants._evaluate_sources(json.loads(archive.read("assets/minecraft/atlases/blocks.json"))["sources"], set(panoramas + native + [referenced, unused]) | {"demo:gui/icon", "minecraft:gui/sprites/widget/button"})
            items = json.loads(archive.read("assets/minecraft/atlases/items.json"))["sources"]
            for resource in panoramas[:4]:
                self.assertEqual(blocks[resource], resource)
            self.assertNotIn(panoramas[4], blocks)
            self.assertNotIn(panoramas[5], blocks)
            self.assertEqual(blocks["demo:panorama_alias"], panoramas[5])
            self.assertEqual(blocks["demo:gui/icon"], "demo:gui/icon")
            for resource in native + [referenced]:
                self.assertEqual(blocks[resource], resource)
            self.assertNotIn(unused, blocks)
            self.assertNotIn("minecraft:gui/sprites/widget/button", blocks)
            self.assertIn({"type": "minecraft:single", "resource": panoramas[4]}, items)
            self.assertEqual(archive.read("assets/minecraft/textures/gui/title/background/panorama_3.png"), b"custom replacement")
        self.assertEqual(manifest["packs"][1]["stats"]["unusedVanillaBlockSourcesRemoved"], 4)

    def test_vanilla_texture_omission_keeps_unknown_atlas_and_unparseable_consumers(self):
        panorama = "minecraft:gui/title/background/panorama_0"
        files = {"assets/demo/models/item/bad.json": b"not JSON"}
        self.assertEqual(variants._unused_vanilla_block_textures(files, frozenset([panorama])), set())
        atlas = make_atlas([
            {"type": "directory", "source": "gui", "prefix": "gui/"},
            {"type": "future:procedural"},
        ])
        write_pack(self.input_zip, {
            "pack.mcmeta": json.dumps(pack_metadata()).encode(),
            "assets/minecraft/atlases/blocks.json": atlas,
        })
        self.write_catalog([{"version": "26.3", "format": [97, 1], "textures": [panorama]}])
        manifest = self.build()
        with zipfile.ZipFile(self.root / "out" / "RusCraftingResource-26.3.zip") as archive:
            self.assertEqual(archive.read("assets/minecraft/atlases/blocks.json"), atlas)
        self.assertEqual(manifest["packs"][1]["stats"]["unusedVanillaBlockSourcesRemoved"], 0)

    def test_implicit_directory_alias_is_retained_even_between_candidate_ids(self):
        textures = {"minecraft:gui/example", "minecraft:entity/example"}
        atlas = make_atlas([
            {"type": "directory", "source": "gui", "prefix": "entity/"},
            {"type": "directory", "source": "entity", "prefix": "entity/"},
        ])
        expanded, _ = variants._rewrite_atlas(atlas, textures, expand_directories=True, strict=True)
        kept, removed = variants._omit_unused_directory_sprites(atlas, expanded, textures, textures)
        self.assertEqual(kept, expanded)
        self.assertEqual(removed, 0)

    def test_unknown_atlas_source_is_preserved_without_partial_rewrite(self):
        atlas = make_atlas([
            {"type": "directory", "source": "items", "prefix": "items/"},
            {"type": "future:procedural", "settings": {"mode": "future"}},
        ])
        write_pack(self.input_zip, {
            "pack.mcmeta": json.dumps({"pack": {"pack_format": 75, "min_format": 75, "max_format": 99}}).encode(),
            "assets/demo/textures/items/a.png": b"a",
            "assets/demo/atlases/blocks.json": atlas,
        })
        self.write_catalog()

        manifest = self.build()

        with zipfile.ZipFile(self.root / "out" / "RusCraftingResource-26.3.zip") as archive:
            self.assertEqual(archive.read("assets/demo/atlases/blocks.json"), atlas)
        self.assertEqual(manifest["packs"][1]["stats"]["atlasesSkipped"], 1)

    def test_pack_outputs_are_reproducible_and_catalog_formats_accept_tuple_objects(self):
        write_pack(self.input_zip, {
            "pack.mcmeta": json.dumps(pack_metadata()).encode(),
            "assets/demo/textures/items/a.png": b"a",
        })
        self.write_catalog([{
            "version": "26.3",
            "protocol": 777,
            "format": {"major": 97, "minor": 1},
            "textures": ["minecraft:block/stone"],
        }])
        original_hash = sha256(self.input_zip)

        first = self.build("out-one")
        second = self.build("out-two")

        self.assertEqual([p["sha256"] for p in first["packs"]], [p["sha256"] for p in second["packs"]])
        self.assertEqual(sha256(self.input_zip), original_hash)

    def test_optimizes_only_effective_variant_fonts_after_atlas_expansion(self):
        cell = io.BytesIO()
        Image.new("RGBA", (3, 2), (12, 34, 56, 0)).save(cell, format="PNG")
        base_font = b'{"providers":[{"type":"space","advances":{" ":4}}]}'
        overlay_font = json.dumps({"providers": [
            {"type": "bitmap", "file": "demo:font/cell.png", "ascent": 7, "chars": ["a"]},
            {"type": "bitmap", "file": "demo:font/cell.png", "ascent": 7, "chars": ["b"]},
        ]}).encode()
        write_pack(self.input_zip, {
            "pack.mcmeta": json.dumps(pack_metadata()).encode(),
            "assets/minecraft/font/default.json": base_font,
            "modern/assets/minecraft/font/default.json": overlay_font,
            "modern/assets/demo/textures/font/cell.png": cell.getvalue(),
            "assets/arc/atlases/items.json": make_atlas([{"type": "directory", "source": "", "prefix": ""}]),
        })
        self.write_catalog()

        manifest = self.build()

        with zipfile.ZipFile(self.root / "out" / "RusCraftingResource.zip") as archive:
            self.assertEqual(archive.read("assets/minecraft/font/default.json"), base_font)
            self.assertEqual(archive.read("modern/assets/minecraft/font/default.json"), overlay_font)
            self.assertFalse(any("/font/optimized/" in name for name in archive.namelist()))
        with zipfile.ZipFile(self.root / "out" / "RusCraftingResource-26.3.zip") as archive:
            provider = json.loads(archive.read("assets/minecraft/font/default.json"))["providers"][0]
            self.assertEqual(provider["chars"], ["ab"])
            self.assertTrue(provider["file"].startswith("arc:font/optimized/"))
            self.assertEqual(len([name for name in archive.namelist() if "/font/optimized/" in name]), 1)
            sources = json.loads(archive.read("assets/arc/atlases/items.json"))["sources"]
            self.assertFalse(any(source.get("resource", "").startswith("arc:font/optimized/") for source in sources))
            self.assertEqual(archive.read("assets/demo/textures/font/cell.png"), cell.getvalue())
        self.assertEqual(manifest["packs"][1]["stats"]["fontProvidersBefore"], 2)
        self.assertEqual(manifest["packs"][1]["stats"]["fontProvidersAfter"], 1)

    def test_prunes_only_replaced_unreferenced_warhammer_stickers_from_variants(self):
        cell = io.BytesIO()
        Image.new("RGBA", (3, 2), (12, 34, 56, 0)).save(cell, format="PNG")
        textures = "assets/arc_warhammer/textures/stickers/"
        stickers = ["merged", "other_font", "atlas", "model", "with_metadata"]
        resources = [f"arc_warhammer:stickers/{name}.png" for name in stickers] + ["demo:font/other.png"]
        providers = [
            {"type": "bitmap", "file": resource, "height": 48, "ascent": 8, "chars": [character]}
            for resource, character in zip(resources, "abcdef", strict=True)
        ]
        font = json.dumps({"providers": providers}).encode()
        original_images = {textures + name + ".png": cell.getvalue() for name in stickers + ["untouched"]}
        original_images["assets/demo/textures/font/other.png"] = cell.getvalue()
        files = {
            "pack.mcmeta": json.dumps(pack_metadata()).encode(),
            "assets/minecraft/font/default.json": font,
            "assets/minecraft/font/uniform.json": font,
            "assets/demo/font/secondary.json": json.dumps({"providers": [providers[1]]}).encode(),
            "assets/demo/atlases/items.json": make_atlas([
                {"type": "single", "resource": "arc_warhammer:stickers/atlas", "sprite": "demo:sticker"},
            ]),
            "assets/demo/models/item/demo.json": b'{"textures":{"layer0":"arc_warhammer:stickers/model"}}',
            textures + "with_metadata.png.mcmeta": b'{"texture":{"blur":true}}',
            **original_images,
        }
        self.write_catalog()

        for case, extra_file in (
            ("resolved", {}),
            ("unknown_atlas_source", {"assets/demo/atlases/unknown.json": make_atlas([{"type": "future"}])}),
            ("invalid_consumer_json", {"assets/demo/models/item/malformed.json": b"{"}),
        ):
            with self.subTest(case=case):
                write_pack(self.input_zip, files | extra_file)
                manifest = self.build(case)
                with zipfile.ZipFile(self.root / case / manifest["packs"][0]["file"]) as archive:
                    self.assertEqual(archive.read("assets/minecraft/font/default.json"), font)
                    for path, data in original_images.items():
                        self.assertEqual(archive.read(path), data)
                with zipfile.ZipFile(self.root / case / manifest["packs"][1]["file"]) as archive:
                    names = set(archive.namelist())
                    removed = {textures + "merged.png"} if case == "resolved" else set()
                    self.assertEqual(set(original_images) - names, removed)
                    self.assertEqual(manifest["packs"][1]["stats"]["warhammerOriginalTexturesRemoved"], len(removed))
                    for path in set(original_images) - removed:
                        self.assertEqual(archive.read(path), original_images[path])
                    default = archive.read("assets/minecraft/font/default.json")
                    self.assertEqual(archive.read("assets/minecraft/font/uniform.json"), default)
                    provider, = json.loads(default)["providers"]
                    self.assertEqual((provider["chars"], provider["height"], provider["ascent"]), (["abcdef"], 48, 8))
                    sheet = "assets/arc/textures/" + provider["file"].removeprefix("arc:")
                    with Image.open(io.BytesIO(archive.read(sheet))) as image:
                        self.assertEqual(image.size, (18, 2))
                        self.assertEqual(image.tobytes(), bytes([12, 34, 56, 0]) * 36)

    def test_missing_single_resource_does_not_replace_an_existing_sprite(self):
        textures = {"demo:items/present"}
        sources = [
            {"type": "single", "resource": "demo:items/present", "sprite": "demo:custom/shared"},
            {"type": "single", "resource": "demo:items/missing", "sprite": "demo:custom/shared"},
        ]
        self.assertEqual(
            variants._evaluate_sources(sources, textures),
            {"demo:custom/shared": "demo:items/present"},
        )

    def test_pack_range_rejects_unsupported_variant_format(self):
        write_pack(self.input_zip, {
            "pack.mcmeta": json.dumps({"pack": {"pack_format": 75, "supported_formats": [75, 84]}}).encode(),
        })
        self.write_catalog()

        with self.assertRaisesRegex(variants.PackError, "does not declare support"):
            self.build()

    def test_legacy_formats_range_dict_and_reversed_scalar_pair(self):
        value = {"min_inclusive": {"major": 97, "minor": 0}, "max_inclusive": [97, 1]}
        self.assertTrue(variants._overlay_is_active({"directory": "x", "formats": value}, (97, 1)))
        with self.assertRaisesRegex(variants.PackError, "reversed legacy formats range"):
            variants._legacy_formats_range([97, 1])

    def test_rejects_duplicate_zip_paths_before_transforming(self):
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            with zipfile.ZipFile(self.input_zip, "w") as archive:
                archive.writestr("pack.mcmeta", b'{"pack":{"pack_format":75}}')
                archive.writestr("pack.mcmeta", b'{"pack":{"pack_format":76}}')
        self.write_catalog()

        with self.assertRaisesRegex(variants.PackError, "duplicate ZIP path"):
            self.build()


if __name__ == "__main__":
    unittest.main()

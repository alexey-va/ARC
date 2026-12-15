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

import io
import json
import struct
import sys
import unittest
import zlib
from pathlib import Path
from unittest.mock import patch

from PIL import Image


SCRIPT_DIR = Path(__file__).resolve().parents[2] / "main" / "resources" / "scripts"
sys.path.insert(0, str(SCRIPT_DIR))

import resourcepack_fonts as fonts  # noqa: E402
import resourcepack_variants as variants  # noqa: E402


FONT = fonts.FONT_PATHS[0]


def png(image, **options):
    output = io.BytesIO()
    image.save(output, format="PNG", **options)
    return output.getvalue()


def bitmap(character, file="demo:font/cell.png", **metadata):
    return {"type": "bitmap", "file": file, "height": 8, "ascent": 7, "chars": [character], **metadata}


def pack(providers, textures=None, **root):
    files = {FONT: json.dumps({"providers": providers, **root}).encode()}
    files.update(textures or {"assets/demo/textures/font/cell.png": png(Image.new("RGBA", (3, 2), (50, 60, 70, 255)))})
    return files


def document(files, path=FONT):
    return json.loads(files[path])


def protected_png(source):
    output = bytearray(source)
    offset = 8
    while offset + 12 <= len(output):
        length = struct.unpack(">I", output[offset:offset + 4])[0]
        if output[offset + 4:offset + 8] == b"IDAT":
            output[offset + 8 + length - 1] ^= 1
        output[offset + 8 + length:offset + 12 + length] = b"\x00" * 4
        offset += length + 12
    return bytes(output)


class ResourcePackFontsTest(unittest.TestCase):
    def test_copies_full_nonsquare_rgba_palette_rgb_and_la_cells_without_losing_hidden_rgb(self):
        rgba = Image.new("RGBA", (3, 2))
        rgba.putdata([(99, 88, 77, 0), (1, 2, 3, 127), (4, 5, 6, 255), (0, 0, 0, 0), (20, 30, 40, 255), (80, 70, 60, 0)])
        palette = Image.new("P", (3, 2))
        palette.putpalette([21, 22, 23, 31, 32, 33] + [0] * 762)
        palette.putdata([0, 1, 0, 1, 0, 1])
        palette.info["transparency"] = bytes([0, 128])
        sources = {
            "rgba": png(rgba), "palette1": png(palette, bits=1), "palette8": png(palette, bits=8),
            "rgb": png(Image.new("RGB", (3, 2), (12, 34, 56))),
            "la": png(Image.new("LA", (3, 2), (98, 0))),
        }
        textures = {f"assets/demo/textures/font/{name}.png": data for name, data in sources.items()}
        providers = [bitmap(chr(0xE000 + index), f"demo:font/{name}.png", height=12, ascent=-4) for index, name in enumerate(sources)]
        files = pack(providers, textures, future_root={"kept": True})
        before = dict(files)

        result, stats = fonts.optimize_fonts(files)

        self.assertEqual(files, before)
        for name, data in before.items():
            if name != FONT:
                self.assertEqual(result[name], data)
        provider = document(result)["providers"][0]
        self.assertEqual({key: value for key, value in provider.items() if key not in ("file", "chars")}, {"type": "bitmap", "height": 12, "ascent": -4})
        self.assertEqual(document(result)["future_root"], {"kept": True})
        self.assertEqual(provider["chars"], ["".join(item["chars"][0] for item in providers)])
        with Image.open(io.BytesIO(result[fonts._texture_path(provider["file"])])) as sheet:
            self.assertEqual(sheet.size, (15, 2))
            for index, data in enumerate(sources.values()):
                with Image.open(io.BytesIO(data)) as original:
                    self.assertEqual(sheet.crop((index * 3, 0, index * 3 + 3, 2)).tobytes(), original.convert("RGBA").tobytes())
            self.assertEqual(sheet.getpixel((0, 0)), (99, 88, 77, 0))
        self.assertEqual((stats["fontProvidersBefore"], stats["fontProvidersAfter"], stats["fontGroupsMerged"], stats["fontSheetsAdded"]), (5, 1, 1, 1))

    def test_compatible_metadata_includes_every_key_and_filter_value(self):
        providers = [
            bitmap("a", filter={"uniform": False}), bitmap("b", filter={"uniform": True}),
            bitmap("c", filter={"uniform": False}), bitmap("d", ascent=6),
            bitmap("e", height=9), bitmap("f", type="minecraft:bitmap"),
        ]
        files = pack(providers)

        result, stats = fonts.optimize_fonts(files)

        actual = document(result)["providers"]
        self.assertEqual([item["chars"] for item in actual], [["ac"], ["b"], ["d"], ["e"], ["f"]])
        self.assertEqual(actual[0]["filter"], {"uniform": False})
        self.assertEqual(actual[1:], providers[1:2] + providers[3:])
        self.assertEqual(stats["fontProvidersAfter"], 5)

    def test_duplicate_codepoints_reference_space_unknown_and_external_are_barriers(self):
        reference = {"type": "reference", "id": "minecraft:include/default"}
        space = {"type": "space", "advances": {" ": 4}}
        unknown = bitmap("i", future_field=True)
        external = bitmap("k", "minecraft:item/compass_00.png")
        providers = [
            bitmap("a"), bitmap("b"), bitmap("a"), bitmap("c"), bitmap("d"),
            reference, bitmap("e"), space, bitmap("f"), unknown, bitmap("g"), external, bitmap("h"),
        ]

        result, stats = fonts.optimize_fonts(pack(providers))

        actual = document(result)["providers"]
        self.assertEqual(actual[0]["chars"], ["ab"])
        self.assertEqual(actual[1], providers[2])
        self.assertEqual(actual[2]["chars"], ["cd"])
        self.assertEqual(actual[3:], providers[5:])
        self.assertEqual(stats["fontSkipReasons"]["duplicateCharacter"], 1)
        self.assertEqual(stats["fontGroupsMerged"], 2)

    def test_unknown_multiglyph_unproven_encoding_and_failed_decode_remain_exact(self):
        valid = png(Image.new("RGBA", (3, 2), (1, 2, 3, 0)))
        textures = {
            "assets/demo/textures/font/cell.png": valid,
            "assets/demo/textures/font/gray16.png": png(Image.new("I;16", (3, 2), 32768)),
            "assets/demo/textures/font/broken.png": valid[:-10],
        }
        providers = [
            bitmap("a"), bitmap("b", chars=["bc"]), bitmap("d"),
            bitmap("e", "demo:font/gray16.png"), bitmap("f"),
            bitmap("g", "demo:font/broken.png"), bitmap("h"),
            bitmap("i", "../unsafe.png"), bitmap("j"),
            bitmap("\x00"), bitmap("k"), bitmap("l", height=True), bitmap("m"),
        ]
        files = pack(providers, textures)

        result, stats = fonts.optimize_fonts(files)

        self.assertEqual(result, files)
        self.assertEqual(stats["fontSkipReasons"]["pngEncoding"], 1)
        self.assertEqual(stats["fontSkipReasons"]["decodeFailed"], 1)
        self.assertEqual(stats["fontGroupsMerged"], 0)

    def test_repairs_protected_decoding_copy_and_keeps_original_asset_bytes(self):
        original = png(Image.new("RGBA", (3, 2), (71, 72, 73, 0)))
        protected = protected_png(original)
        files = pack([bitmap("a"), bitmap("b")], {"assets/demo/textures/font/cell.png": protected})

        result, stats = fonts.optimize_fonts(files)

        provider = document(result)["providers"][0]
        with Image.open(io.BytesIO(result[fonts._texture_path(provider["file"])])) as sheet:
            self.assertEqual(sheet.tobytes(), bytes([71, 72, 73, 0]) * 12)
        self.assertEqual(result["assets/demo/textures/font/cell.png"], protected)
        self.assertEqual(stats["fontProvidersAfter"], 1)

    def test_deterministic_idempotent_and_reuses_same_sheet_for_default_and_uniform(self):
        providers = [bitmap("\U000F0000"), bitmap("\U000F0001")]
        files = pack(providers)
        files[fonts.FONT_PATHS[1]] = files[FONT]
        files["assets/demo/font/untouched.json"] = files[FONT]

        first, stats = fonts.optimize_fonts(files)
        second, _ = fonts.optimize_fonts(files)
        repeated, _ = fonts.optimize_fonts(first)

        self.assertEqual(first, second)
        self.assertEqual(first, repeated)
        self.assertEqual(first[FONT], first[fonts.FONT_PATHS[1]])
        self.assertEqual(first["assets/demo/font/untouched.json"], files[FONT])
        self.assertEqual((stats["fontGroupsMerged"], stats["fontSheetsAdded"], stats["fontsOptimized"]), (2, 1, 2))

    def test_prunes_only_reviewed_cells_packed_in_both_fonts_after_pixel_checks(self):
        ids = ["arc:font/lul", "arc_pepe:emoji/pepe_sad", "arc:glyphs/coin", "arc:item/axe", "demo:font/icon"]
        paths = [fonts._texture_path(name + ".png") for name in ids]
        textures = {
            path: protected_png(png(Image.new("RGBA", (3, 2), (n, 83, 47, 0))))
            for n, path in enumerate(paths)
        }
        providers = [bitmap(char, name + ".png") for char, name in zip("abcde", ids, strict=True)]
        files = pack(providers, textures)
        files[fonts.FONT_PATHS[1]] = files[FONT]
        files["assets/arc/textures/font/unlisted.png"] = textures[paths[0]]
        before = dict(files)

        kept, _ = fonts.optimize_fonts(files)
        result, stats = fonts.optimize_fonts(files, prune_font_sources=True)

        self.assertEqual(files, before)
        self.assertEqual(set(kept) - set(result), set(paths[:3]))
        self.assertEqual(result, {n: data for n, data in kept.items() if n not in paths[:3]})
        self.assertEqual(stats["fontSourceCopiesRemoved"], 3)
        self.assertEqual(stats["fontSourceBytesRemoved"], sum(len(textures[p]) for p in paths[:3]))
        self.assertEqual(stats["warhammerOriginalTexturesRemoved"], 0)
        self.assertEqual(result, fonts.optimize_fonts(result, prune_font_sources=True)[0])
        for path in fonts.FONT_PATHS:
            provider, = document(result, path)["providers"]
            self.assertEqual(provider["chars"], ["abcde"])
            with Image.open(io.BytesIO(result[fonts._texture_path(provider["file"])])) as sheet:
                for n, original in enumerate(paths):
                    with fonts._decode_bitmap(textures[original]) as cell:
                        self.assertEqual(sheet.crop((n * 3, 0, (n + 1) * 3, 2)).tobytes(), cell.tobytes())

    def test_pruning_retains_sidecars_other_consumers_and_unknown_json(self):
        ids = ["arc:font/lul", "arc_pepe:emoji/pepe_sad"]
        paths = [fonts._texture_path(name + ".png") for name in ids]
        image = png(Image.new("RGBA", (3, 2), (1, 2, 3, 255)))
        providers = [bitmap("a", ids[0] + ".png"), bitmap("b", ids[1] + ".png")]
        files = pack(providers, dict.fromkeys(paths, image))
        files[fonts.FONT_PATHS[1]] = files[FONT]
        for name, data, retained in (
            ("assets/demo/font/other.json", json.dumps({"providers": [providers[0]]}).encode(), paths[:1]),
            ("assets/demo/models/other.json", b'{"textures":{"a":"arc:font/lul"}}', paths[:1]),
            ("assets/demo/atlases/items.json", b'{"sources":[{"type":"single","resource":"arc_pepe:emoji/pepe_sad"}]}', paths[1:]),
            ("custom.json", b'{"arc:merged/arc_pepe/emoji/pepe_sad.png":1}', paths[1:]),
            ("custom.json", b'{"file":"assets/arc/textures/font/lul.png"}', paths[:1]),
            ("custom.mcmeta", b'{"file":"arc:textures/font/lul.png"}', paths[:1]),
            (paths[1] + ".mcmeta", b'{"texture":{"blur":true}}', paths[1:]),
            ("unknown.json", b'{"broken":', paths),
            ("unknown.mcmeta", b'{"a":1,"a":2}', paths),
            (fonts.FONT_PATHS[1], b'{"providers":[]}', paths),
            (fonts.FONT_PATHS[1], json.dumps({"providers": [providers[0]]}).encode(), paths),
        ):
            with self.subTest(name=name, data=data):
                result, stats = fonts.optimize_fonts({**files, name: data}, prune_font_sources=True)
                self.assertEqual(set(paths).intersection(result), set(retained))
                self.assertEqual(stats["fontSourceCopiesRemoved"], len(paths) - len(retained))

    def test_only_resolved_variants_prune_and_expanded_atlas_entries_keep_their_source(self):
        client = variants.Client("26.3", 777, [97, 1], (97, 1), frozenset())
        ids = ["arc:font/lul.png", "arc:glyphs/coin.png"]
        paths = [fonts._texture_path(name) for name in ids]
        image = png(Image.new("RGBA", (3, 2), (1, 2, 3, 255)))
        files = pack([bitmap("a", ids[0]), bitmap("b", ids[1])], dict.fromkeys(paths, image))
        files[fonts.FONT_PATHS[1]] = files[FONT]
        for extra, sources, retained in (
            ({}, [], []),
            ({}, [{"type": "directory", "source": "font", "prefix": "demo/"}], paths[:1]),
            ({}, [{"type": "future"}], paths),
            ({"filter": {"block": []}}, [], paths),
        ):
            with self.subTest(extra=extra, sources=sources):
                metadata = {"pack": {"pack_format": 97, "min_format": [97, 1], "max_format": [97, 1]}, **extra}
                original = {
                    **files, "pack.mcmeta": json.dumps(metadata).encode(),
                    "assets/demo/atlases/icons.json": json.dumps({"sources": sources}).encode(),
                }
                result, stats = variants._variant_files(original, metadata, client)
                self.assertEqual(set(paths).intersection(result), set(retained))
                self.assertEqual(stats["fontSourceCopiesRemoved"], len(paths) - len(retained))
                self.assertTrue(all(original[p] == image for p in paths))

    def test_splits_sheets_to_dimension_limit_and_keeps_last_single_provider(self):
        files = pack([bitmap(character) for character in "abcde"], {
            "assets/demo/textures/font/cell.png": png(Image.new("RGBA", (3, 5), (0, 255, 0, 255))),
        })

        with patch.object(fonts, "MAX_SHEET_SIZE", 8):
            result, stats = fonts.optimize_fonts(files)

        providers = document(result)["providers"]
        self.assertEqual([item["chars"] for item in providers], [["ab"], ["cd"], ["e"]])
        self.assertEqual(stats["fontGroupsMerged"], 2)
        for path, data in result.items():
            if "/font/optimized/" in path:
                with Image.open(io.BytesIO(data)) as image:
                    self.assertLessEqual(max(image.size), 8)

    def test_validation_aborts_if_copy_changes_a_cell(self):
        paste = Image.Image.paste

        def corrupt_copy(image, cell, box, *args, **kwargs):
            paste(image, cell, box, *args, **kwargs)
            paste(image, (0, 0, 0, 0), (box[0], box[1], box[0] + 1, box[1] + 1))

        with patch.object(Image.Image, "paste", corrupt_copy):
            with self.assertRaisesRegex(fonts.FontOptimizationError, "source RGBA cell"):
                fonts.optimize_fonts(pack([bitmap("a"), bitmap("b")]))

    def test_invalid_font_document_is_preserved(self):
        for data in (b"not json", b'{"providers":[],"providers":[]}', b'{"providers":{}}'):
            files = {FONT: data}
            result, stats = fonts.optimize_fonts(files)
            self.assertEqual(result, files)
            self.assertEqual(stats["fontFilesSkipped"], 1)

    def test_png_inflation_is_bounded(self):
        files = pack([bitmap("a"), bitmap("b")])
        with patch.object(fonts, "MAX_PNG_DECODE_BYTES", 8):
            result, stats = fonts.optimize_fonts(files)
        self.assertEqual(result, files)
        self.assertEqual(stats["fontSkipReasons"]["decodeFailed"], 2)

    def test_rejects_pillow_versions_outside_the_tested_api_range(self):
        for version in ("9.0.0", "13.0.0", "unrecognized"):
            with self.subTest(version=version), patch.object(fonts, "PILLOW_VERSION", version):
                with self.assertRaisesRegex(fonts.FontOptimizationError, "Pillow >=9.0.1,<13"):
                    fonts.optimize_fonts({})
        for version in ("9.0.1", "12.3.0"):
            with self.subTest(version=version), patch.object(fonts, "PILLOW_VERSION", version):
                self.assertEqual(fonts.optimize_fonts({})[0], {})


if __name__ == "__main__":
    unittest.main()

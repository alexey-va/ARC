#!/usr/bin/env python3
"""Build deterministic, format-specific variants of an ItemsAdder resource pack."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import stat
import sys
import tempfile
import zipfile
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from resourcepack_fonts import FONT_PATHS, PROVIDER_FIELDS, FontOptimizationError, _texture_path, optimize_fonts


SUPPORTED_TARGETS = ("1.21.11", "26.1", "26.2", "26.3")
OVERLAY_CLIENT = "26.4.1"
CATALOG_TARGETS = (*SUPPORTED_TARGETS, OVERLAY_CLIENT)
MODERN_FORMAT_MAJOR = 75
MAX_ARCHIVE_ENTRIES = 100_000
MAX_ENTRY_BYTES = 128 * 1024 * 1024
MAX_ARCHIVE_BYTES = 512 * 1024 * 1024
MAX_REPEATED_BLOCK_WIDTH = 64
BLOCKS_ATLAS = "assets/minecraft/atlases/blocks.json"
ITEMS_ATLAS = "assets/minecraft/atlases/items.json"
IA_OVERLAY_PREFIX = [
    {"directory": "ia_overlay_1_21_2_plus", "formats": [42, 64], "min_format": 42, "max_format": 9999},
    {"directory": "ia_overlay_1_21_4_to_5", "formats": [46, 55], "min_format": 46, "max_format": 55},
    {"directory": "ia_overlay_1_21_4_plus", "formats": [46, 64], "min_format": 46, "max_format": 9999},
    {"directory": "ia_overlay_1_21_6_plus", "formats": [63, 64], "min_format": 63, "max_format": 9999},
]
FONT_SHEET_ROOT = "assets/arc/textures/font/optimized/"
ITEM_ONLY_TEXTURES = ("freeminecraftmodels:entity/", "elitemobs:items/")
PORTAL_ITEM_SPRITES = frozenset(
    f"arc:item/merged/origin_gate_portals/portal_{gate}_{size}"
    for gate in ("astral", "origin", "void") for size in ("big", "middle", "small")
)
# The blocks declarations in the pinned clients import only these entity
# textures. GUI and other entity textures have separate native consumers.
VANILLA_BLOCK_ENTITY_TEXTURES = frozenset({
    "minecraft:entity/bell/bell_body", "minecraft:entity/enchanting_table_book",
    "minecraft:entity/enchantment/enchanting_table_book",
})


class PackError(ValueError):
    """The input cannot be transformed without risking pack contents."""


class UnsupportedAtlas(PackError):
    """An atlas source cannot be evaluated without changing its semantics."""


@dataclass(frozen=True)
class Client:
    version: str
    protocol: int | None
    format_value: Any
    format_key: tuple[int, int]
    textures: frozenset[str]


def _unique_object(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise PackError(f"duplicate JSON key: {key}")
        result[key] = value
    return result


def _load_json(data: bytes, label: str) -> Any:
    try:
        return json.loads(data.decode("utf-8"), object_pairs_hook=_unique_object)
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise PackError(f"invalid UTF-8 JSON in {label}: {exc}") from exc


def _format_key(value: Any) -> tuple[int, int]:
    if isinstance(value, bool):
        raise PackError("boolean is not a pack format")
    if isinstance(value, int):
        key = (value, 0)
    elif isinstance(value, (list, tuple)) and 1 <= len(value) <= 2:
        numbers = list(value) + [0] * (2 - len(value))
        if any(isinstance(number, bool) or not isinstance(number, int) for number in numbers):
            raise PackError(f"invalid pack format tuple: {value!r}")
        key = (numbers[0], numbers[1])
    elif isinstance(value, dict):
        if "major" in value:
            major = value["major"]
            minor = value.get("minor", 0)
        elif "pack_format" in value:
            major = value["pack_format"]
            minor = value.get("minor", 0)
        else:
            raise PackError(f"invalid pack format object: {value!r}")
        if any(isinstance(number, bool) or not isinstance(number, int) for number in (major, minor)):
            raise PackError(f"invalid pack format object: {value!r}")
        key = (major, minor)
    else:
        raise PackError(f"invalid pack format: {value!r}")
    if key[0] < 0 or key[1] < 0:
        raise PackError(f"negative pack format: {value!r}")
    return key


def _legacy_formats_range(value: Any) -> tuple[tuple[int, int], tuple[int, int]]:
    if isinstance(value, dict):
        for low_name, high_name in (
            ("min_format", "max_format"),
            ("min", "max"),
            ("min_inclusive", "max_inclusive"),
        ):
            if low_name in value and high_name in value:
                return _format_key(value[low_name]), _format_key(value[high_name])
        exact = _format_key(value)
        return exact, exact
    if isinstance(value, int) and not isinstance(value, bool):
        exact = _format_key(value)
        return exact, exact
    if isinstance(value, (list, tuple)):
        if len(value) == 1:
            exact = _format_key(value[0])
            return exact, exact
        if len(value) != 2:
            raise PackError(f"invalid legacy formats value: {value!r}")
        first, second = value
        # In the legacy `formats` field, a two-element scalar list is a range.
        # Modern major/minor tuples belong in `min_format` / `max_format`.
        scalar_pair = all(isinstance(item, int) and not isinstance(item, bool) for item in (first, second))
        if scalar_pair:
            if first > second:
                raise PackError(f"reversed legacy formats range: {value!r}")
            return (first, 0), (second, 0)
        return _format_key(first), _format_key(second)
    raise PackError(f"invalid legacy formats value: {value!r}")


def _validate_resource_id(value: Any, *, catalog: bool = False) -> str:
    if not isinstance(value, str) or not value or value.strip() != value:
        raise PackError(f"invalid texture resource id: {value!r}")
    if catalog and (value.startswith("textures/") or value.endswith(".png")):
        raise PackError(f"catalog texture must omit textures/ and .png: {value!r}")
    if ":" in value:
        namespace, path = value.split(":", 1)
    else:
        namespace, path = "minecraft", value
    if not re.fullmatch(r"[a-z0-9_.-]+", namespace) or not re.fullmatch(r"[a-z0-9_./-]+", path):
        raise PackError(f"invalid texture resource id: {value!r}")
    if not path or "//" in path or any(part in (".", "..") for part in path.split("/")):
        raise PackError(f"invalid texture resource id: {value!r}")
    return f"{namespace}:{path}"


def _load_catalog(path: Path) -> tuple[list[Client], set[str]]:
    value = _load_json(path.read_bytes(), str(path))
    if not isinstance(value, dict) or not isinstance(value.get("clients"), list):
        raise PackError("catalog must contain a clients array")
    clients_by_version: dict[str, Client] = {}
    all_textures: set[str] = set()
    for row in value["clients"]:
        if not isinstance(row, dict):
            raise PackError("catalog clients must be objects")
        version = row.get("version")
        if version not in CATALOG_TARGETS:
            continue
        if version in clients_by_version:
            raise PackError(f"duplicate catalog client version: {version}")
        protocol = row.get("protocol")
        if protocol is not None and (isinstance(protocol, bool) or not isinstance(protocol, int)):
            raise PackError(f"invalid protocol for {version}: {protocol!r}")
        if "format" not in row:
            raise PackError(f"missing format for {version}")
        texture_values = row.get("textures", [])
        if not isinstance(texture_values, list):
            raise PackError(f"textures must be an array for {version}")
        textures = frozenset(_validate_resource_id(item, catalog=True) for item in texture_values)
        format_value = row["format"]
        client = Client(version, protocol, format_value, _format_key(format_value), textures)
        clients_by_version[version] = client
        all_textures.update(textures)
    return [clients_by_version[v] for v in CATALOG_TARGETS if v in clients_by_version], all_textures


def _safe_zip_path(name: str) -> bool:
    if not name or "\\" in name or "\x00" in name or name.startswith("/"):
        return False
    parts = name.split("/")
    return not any(part in ("", ".", "..") for part in parts) and ":" not in parts[0]


def _has_file_parent(name: str, paths: set[str]) -> bool:
    parts = name.split("/")
    return any("/".join(parts[:index]) in paths for index in range(1, len(parts)))


def _read_archive(path: Path) -> dict[str, bytes]:
    if path.stat().st_size > MAX_ARCHIVE_BYTES:
        raise PackError(f"input ZIP exceeds {MAX_ARCHIVE_BYTES} bytes")
    try:
        archive = zipfile.ZipFile(path, "r")
    except (OSError, zipfile.BadZipFile) as exc:
        raise PackError(f"cannot open input ZIP: {exc}") from exc
    with archive as source:
        infos = source.infolist()
        if len(infos) > MAX_ARCHIVE_ENTRIES:
            raise PackError(f"archive has too many entries: {len(infos)}")
        seen: set[str] = set()
        file_names: set[str] = set()
        total = 0
        for info in infos:
            name = info.filename
            if getattr(info, "orig_filename", name) != name:
                raise PackError(f"ZIP path contains a null byte: {name!r}")
            normalized = name[:-1] if name.endswith("/") else name
            if not _safe_zip_path(normalized):
                raise PackError(f"unsafe ZIP path: {name!r}")
            if normalized in seen:
                raise PackError(f"duplicate ZIP path: {name}")
            seen.add(normalized)
            if info.flag_bits & 0x1:
                raise PackError(f"encrypted ZIP entry is not supported: {name}")
            mode = info.external_attr >> 16
            if stat.S_ISLNK(mode):
                raise PackError(f"symlink ZIP entry is not supported: {name}")
            if info.file_size > MAX_ENTRY_BYTES:
                raise PackError(f"ZIP entry is too large: {name} ({info.file_size} bytes)")
            total += info.file_size
            if total > MAX_ARCHIVE_BYTES:
                raise PackError(f"archive expands beyond {MAX_ARCHIVE_BYTES} bytes")
            if not info.is_dir():
                file_names.add(name)
        for name in file_names:
            if _has_file_parent(name, file_names):
                raise PackError(f"ZIP file path is also used as a parent directory: {name}")
        try:
            bad_member = source.testzip()
        except (OSError, RuntimeError, NotImplementedError, zipfile.BadZipFile, zlib.error) as exc:
            raise PackError(f"ZIP CRC validation failed: {exc}") from exc
        if bad_member is not None:
            raise PackError(f"ZIP CRC validation failed at {bad_member}")
        result: dict[str, bytes] = {}
        for info in infos:
            if not info.is_dir():
                result[info.filename] = source.read(info)
        return result


def _overlay_directory(entry: Any) -> str:
    if not isinstance(entry, dict) or not isinstance(entry.get("directory"), str):
        raise PackError("overlay entry must contain a directory string")
    directory = entry["directory"]
    if directory.endswith("/"):
        directory = directory[:-1]
    if not _safe_zip_path(directory):
        raise PackError(f"unsafe overlay directory: {entry['directory']!r}")
    return directory


def _overlay_entries(metadata: dict[str, Any]) -> list[dict[str, Any]]:
    overlays = metadata.get("overlays", {})
    if overlays is None:
        return []
    if not isinstance(overlays, dict):
        raise PackError("pack.mcmeta overlays must be an object")
    entries = overlays.get("entries", [])
    if not isinstance(entries, list):
        raise PackError("pack.mcmeta overlays.entries must be an array")
    result: list[dict[str, Any]] = []
    roots: list[str] = []
    for entry in entries:
        root = _overlay_directory(entry)
        if root in roots:
            raise PackError(f"duplicate overlay directory: {root}")
        roots.append(root)
        result.append(entry)
    for left in roots:
        if any(right.startswith(left + "/") or left.startswith(right + "/") for right in roots if right != left):
            raise PackError("nested overlay directories are ambiguous")
    return result


def _overlay_is_active(entry: dict[str, Any], target: tuple[int, int]) -> bool:
    if "min_format" in entry or "max_format" in entry:
        lower = _format_key(entry["min_format"]) if entry.get("min_format") is not None else None
        upper = _format_key(entry["max_format"]) if entry.get("max_format") is not None else None
    elif "formats" in entry:
        lower, upper = _legacy_formats_range(entry["formats"])
    else:
        raise PackError(f"overlay has no supported format range: {entry!r}")
    if lower is not None and upper is not None and lower > upper:
        raise PackError(f"overlay format range is inverted: {entry!r}")
    return (lower is None or lower <= target) and (upper is None or target <= upper)


def _active_layers(
    files: dict[str, bytes], metadata: dict[str, Any], target: tuple[int, int]
) -> tuple[dict[str, bytes], list[str], int]:
    overlays = _overlay_entries(metadata)
    roots = [_overlay_directory(entry) for entry in overlays]
    active = [(entry, root) for entry, root in zip(overlays, roots) if _overlay_is_active(entry, target)]
    effective = {
        name: data
        for name, data in files.items()
        if not any(name.startswith(root + "/") or name == root for root in roots)
    }
    for _, root in active:
        prefix = root + "/"
        for name, data in files.items():
            if name.startswith(prefix):
                relative = name[len(prefix):]
                if not relative.startswith("assets/"):
                    continue
                effective[relative] = data
    return effective, [root for _, root in active], len(active) + 1


def _texture_ids(files: dict[str, bytes]) -> set[str]:
    result: set[str] = set()
    for name in files:
        if not name.startswith("assets/") or not name.endswith(".png"):
            continue
        parts = name.split("/", 3)
        if len(parts) == 4 and parts[2] == "textures" and parts[3]:
            result.add(_validate_resource_id(parts[1] + ":" + parts[3][:-4]))
    return result


def _source_kind(source: dict[str, Any]) -> str | None:
    value = source.get("type")
    if value in ("directory", "minecraft:directory"):
        return "directory"
    if value in ("single", "minecraft:single"):
        return "single"
    if value in ("filter", "minecraft:filter"):
        return "filter"
    return None


def _source_is_pure(source: Any) -> bool:
    if not isinstance(source, dict):
        return False
    kind = _source_kind(source)
    if kind == "directory":
        return set(source) <= {"type", "source", "prefix"} and isinstance(source.get("source"), str) and isinstance(source.get("prefix"), str)
    if kind == "single":
        return set(source) <= {"type", "resource", "sprite"} and isinstance(source.get("resource"), str)
    if kind == "filter":
        pattern = source.get("pattern")
        return (
            set(source) <= {"type", "pattern"}
            and isinstance(pattern, dict)
            and set(pattern) <= {"namespace", "path"}
            and all(isinstance(value, str) for value in pattern.values())
        )
    return False


def _directory_singles(source: dict[str, Any], textures: set[str]) -> list[dict[str, str]]:
    if not _source_is_pure(source) or _source_kind(source) != "directory":
        raise UnsupportedAtlas("unsupported directory source fields")
    directory = source["source"].strip("/")
    prefix = source["prefix"]
    if "\\" in directory or any(part in (".", "..") for part in directory.split("/")):
        raise PackError(f"unsafe atlas directory source: {source!r}")
    singles: list[tuple[str, str, dict[str, str]]] = []
    for texture in textures:
        namespace, path = texture.split(":", 1)
        if directory:
            base = directory + "/"
            if not path.startswith(base):
                continue
            relative = path[len(base):]
        else:
            relative = path
        if not relative:
            continue
        sprite = f"{namespace}:{prefix}{relative}"
        item = {"type": "minecraft:single", "resource": texture}
        if sprite != texture:
            item["sprite"] = sprite
        singles.append((sprite, texture, item))
    singles.sort(key=lambda row: (row[0], row[1]))
    return [item for _, _, item in singles]


def _filter_regex(pattern: Any, key: str) -> re.Pattern[str] | None:
    if key not in pattern:
        return None
    try:
        return re.compile(pattern[key])
    except re.error as exc:
        raise PackError(f"invalid atlas {key} filter: {exc}") from exc


def _evaluate_sources(sources: list[Any], textures: set[str]) -> dict[str, str]:
    sprites: dict[str, str] = {}
    for source in sources:
        if not isinstance(source, dict):
            raise UnsupportedAtlas("atlas source is not an object")
        kind = _source_kind(source)
        if kind == "directory":
            for single in _directory_singles(source, textures):
                sprite = _validate_resource_id(single.get("sprite", single["resource"]))
                sprites[sprite] = single["resource"]
        elif kind == "single":
            resource = _validate_resource_id(source.get("resource"))
            sprite = _validate_resource_id(source.get("sprite", resource))
            if resource in textures:
                sprites[sprite] = resource
        elif kind == "filter":
            if not _source_is_pure(source):
                raise UnsupportedAtlas("unsupported atlas filter fields")
            pattern = source["pattern"]
            namespace_filter = _filter_regex(pattern, "namespace")
            path_filter = _filter_regex(pattern, "path")
            for sprite in list(sprites):
                namespace, path = sprite.split(":", 1)
                if namespace_filter is not None and namespace_filter.fullmatch(namespace) is None:
                    continue
                if path_filter is not None and path_filter.fullmatch(path) is None:
                    continue
                del sprites[sprite]
        else:
            raise UnsupportedAtlas(f"unknown atlas source type: {source.get('type')!r}")
    return sprites


def _repeated_block_width(sources: list[Any], start: int) -> tuple[int, int] | None:
    available = (len(sources) - start) // 2
    # ponytail: block search is capped at 64 sources; increase only if a real atlas repeats larger blocks.
    for width in range(min(available, MAX_REPEATED_BLOCK_WIDTH), 0, -1):
        block = sources[start:start + width]
        if all(_source_is_pure(source) for source in block) and block == sources[start + width:start + 2 * width]:
            repeats = 2
            while start + (repeats + 1) * width <= len(sources) and block == sources[start + repeats * width:start + (repeats + 1) * width]:
                repeats += 1
            return width, repeats
    return None


def _deduplicate_repeated_blocks(sources: list[Any]) -> tuple[list[Any], int]:
    result: list[Any] = []
    removed = 0
    index = 0
    while index < len(sources):
        match = _repeated_block_width(sources, index)
        if match is None:
            result.append(sources[index])
            index += 1
            continue
        width, repeats = match
        result.extend(sources[index:index + width])
        removed += width * (repeats - 1)
        index += width * repeats
    return result, removed


def _atlas_path(name: str, overlay_roots: list[str]) -> bool:
    relative = name
    for root in sorted(overlay_roots, key=len, reverse=True):
        prefix = root + "/"
        if name.startswith(prefix):
            relative = name[len(prefix):]
            break
    return relative.startswith("assets/") and "/atlases/" in relative and relative.endswith(".json")


def _rewrite_atlas(
    data: bytes,
    textures: set[str],
    *,
    expand_directories: bool,
    strict: bool,
) -> tuple[bytes, dict[str, int]]:
    stats = {"directoriesExpanded": 0, "emptyDirectories": 0, "duplicateSourcesRemoved": 0, "atlasesSkipped": 0}
    try:
        document = _load_json(data, "atlas")
    except PackError:
        if strict:
            raise
        stats["atlasesSkipped"] = 1
        return data, stats
    if not isinstance(document, dict) or not isinstance(document.get("sources"), list):
        if strict:
            raise PackError("atlas JSON must contain a sources array")
        stats["atlasesSkipped"] = 1
        return data, stats
    original = document["sources"]
    if any(not _source_is_pure(source) for source in original):
        stats["atlasesSkipped"] = 1
        return data, stats
    has_directories = any(_source_kind(source) == "directory" for source in original)
    if not has_directories and not original:
        return data, stats
    if not expand_directories and not any(_repeated_block_width(original, index) for index in range(len(original))):
        return data, stats
    try:
        before = _evaluate_sources(original, textures)
        sources, removed = _deduplicate_repeated_blocks(original)
        stats["duplicateSourcesRemoved"] = removed
        after_dedup = _evaluate_sources(sources, textures)
        if before != after_dedup:
            if strict:
                raise PackError("atlas source deduplication changed the sprite map")
            stats["duplicateSourcesRemoved"] = 0
            return data, stats
        if expand_directories:
            expanded: list[Any] = []
            for source in sources:
                if _source_kind(source) != "directory":
                    expanded.append(source)
                    continue
                singles = _directory_singles(source, textures)
                if singles:
                    stats["directoriesExpanded"] += 1
                    expanded.extend(singles)
                else:
                    stats["emptyDirectories"] += 1
            if _evaluate_sources(expanded, textures) != before:
                raise PackError("atlas directory expansion changed the sprite map")
            sources = expanded
    except UnsupportedAtlas:
        stats["atlasesSkipped"] = 1
        return data, stats
    except PackError:
        if strict:
            raise
        stats["duplicateSourcesRemoved"] = 0
        stats["atlasesSkipped"] = 1
        return data, stats
    if sources == original:
        return data, stats
    document["sources"] = sources
    encoded = (json.dumps(document, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8")
    return encoded, stats


def _universal_files(files: dict[str, bytes], metadata: dict[str, Any], textures: set[str]) -> tuple[dict[str, bytes], dict[str, int]]:
    result = dict(files)
    roots = [_overlay_directory(entry) for entry in _overlay_entries(metadata)]
    totals = {"directoriesExpanded": 0, "emptyDirectories": 0, "duplicateSourcesRemoved": 0, "atlasesOptimized": 0, "atlasesSkipped": 0}
    for name, data in files.items():
        if not _atlas_path(name, roots):
            continue
        rewritten, stats = _rewrite_atlas(data, textures, expand_directories=False, strict=False)
        result[name] = rewritten
        totals["duplicateSourcesRemoved"] += stats["duplicateSourcesRemoved"]
        totals["atlasesSkipped"] += stats["atlasesSkipped"]
        totals["atlasesOptimized"] += int(rewritten != data)
    return result, totals


# Reviewed model/texture collections only. Public item namespaces, tooltip
# sprites and model IDs used by the event validators stay at their old paths.
MERGEABLE_NAMESPACES = frozenset("""
    advancedenchantments arc_pepe arc_workshop autumn_festival bear_set betterranks
    bonekeeper_set boxpixstudio cosmetics darkworldpack deceaseset dragonsoulset
    dreadknight ender_eye_set fallenset fantasy_npc food_and_produce furnituresplus
    galaxy_set gardenplus halloween23 heads iageneric itemshopplus karozpack
    lemon_vfxdrop littlecatset lzranks lztooltips lztooltips_items mccomputericons
    mcicons moshields origin_gate_portals park_plus royal ruscrafting_cosmetics
    spectra_shopgui_plus valerieset voxelspawns_lich voxelspawns_thorns
""".split())


def _merged_path(namespace: str, folder: str, path: str) -> str:
    # Preserve vanilla's automatic atlas discovery under these directories.
    head, slash, tail = path.partition("/")
    if folder == "textures" and slash and head in {"item", "block", "entity", "particle", "mob_effect"}:
        return f"{head}/merged/{namespace}/{tail}"
    return f"merged/{namespace}/{path}"


def _merge_namespaces(files: dict[str, bytes], vanilla: frozenset[str]) -> tuple[dict[str, bytes], list[str]]:
    """Move private files only after all overlays, atlas directories and fonts are resolved."""
    owners: dict[str, str] = {}
    moves: dict[str, str] = {}
    models: dict[str, str] = {}
    textures: dict[str, str] = {}
    excluded: set[str] = set()
    for name in files:
        parts = name.split("/", 3)
        if len(parts) < 3 or parts[0] != "assets" or parts[1] not in MERGEABLE_NAMESPACES:
            continue
        ns, folder = parts[1:3]
        path = parts[3] if len(parts) == 4 else ""
        if folder == "models" and path.endswith(".json"):
            table, suffix = models, ".json"
        elif folder == "textures" and path.startswith(("gui/", "models/armor/", "trims/")):
            excluded.add(ns)
            continue
        elif folder == "textures" and path.endswith(".png"):
            table, suffix = textures, ".png"
        elif folder == "textures" and path.endswith(".png.mcmeta") and name[:-7] in files:
            table, suffix = None, ""
        else:
            excluded.add(ns)
            continue
        relative = _merged_path(ns, folder, path)
        target = f"assets/arc/{folder}/{relative}"
        if target in files or (suffix == ".png" and target + ".mcmeta" in files):
            excluded.add(ns)
            continue
        owners[name], moves[name] = ns, target
        if table is not None:
            table[f"{ns}:{path[:-len(suffix)]}"] = f"arc:{relative[:-len(suffix)]}"

    candidates = set(owners.values()) - excluded
    if not candidates:
        return files, []
    # Record only typed references. An unfamiliar consumer pins its entire
    # source namespace, even if some of its references were already seen.
    edits: list[tuple[str, Any, dict, str, str, str]] = []

    def inspect(node: Any, kind: str, name: str, root: Any, field: str = "") -> None:
        if isinstance(node, list):
            for value in node:
                inspect(value, kind, name, root, field)
        elif isinstance(node, dict):
            for key, value in node.items():
                if ":" in key:
                    candidates.discard(key.partition(":")[0])
                if not isinstance(value, str):
                    inspect(value, kind, name, root, key)
                    continue
                ns = value.partition(":")[0]
                if ":" not in value or ns not in candidates:
                    continue
                replacement = None
                if (
                    (kind == "models" and key == "parent" and node is root)
                    or (kind == "models" and field == "overrides" and key == "model")
                    or (kind in {"items", "blockstates"} and key == "model")
                ):
                    replacement = models.get(value)
                elif kind == "atlases" and _source_kind(node) == "single":
                    if key == "sprite":
                        continue  # Sprite names are the public side of the atlas.
                    if key == "resource":
                        replacement = textures.get(value)
                elif kind == "font" and key == "file" and node.get("type") in ("bitmap", "minecraft:bitmap"):
                    if value.endswith(".png") and value[:-4] in textures:
                        replacement = textures[value[:-4]] + ".png"
                if replacement is None:
                    candidates.discard(ns)
                else:
                    edits.append((name, root, node, key, ns, replacement))
        elif isinstance(node, str) and ":" in node:
            candidates.discard(node.partition(":")[0])

    for name, data in files.items():
        if not name.endswith((".json", ".mcmeta")):
            continue
        try:
            document = _load_json(data, name)
        except PackError:
            return files, []
        parts = name.split("/", 3)
        kind = parts[2] if len(parts) == 4 and parts[0] == "assets" else ""
        inspect(document, kind, name, document)
    if not candidates:
        return files, []

    changed = {}
    for name, root, node, key, ns, replacement in edits:
        if ns in candidates:
            if key == "resource":
                node.setdefault("sprite", node[key])
            node[key] = replacement
            changed[name] = root
    result = {moves[name] if owners.get(name) in candidates else name: data for name, data in files.items()}
    if len(result) != len(files):
        raise PackError("namespace merge would overwrite an asset")
    restored = {new: old for old, new in textures.items() if old.partition(":")[0] in candidates}
    before = vanilla | _texture_ids(files)
    after = vanilla | _texture_ids(result)
    for name, root in changed.items():
        if _atlas_path(name, []):
            prior = _evaluate_sources(_load_json(files[name], name)["sources"], before)
            current = _evaluate_sources(root["sources"], after)
            if {sprite: restored.get(resource, resource) for sprite, resource in current.items()} != prior:
                raise PackError(f"namespace merge changed sprite resolution in {name}")
        target = moves[name] if owners.get(name) in candidates else name
        result[target] = json.dumps(root, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return result, sorted(candidates)


def _resolve_atlases(effective: dict[str, bytes], client: Client) -> tuple[set[str], dict[str, int]]:
    """Resolve sources in a private, already flattened view of the selected client."""
    optimized_atlases: set[str] = set()
    textures = set(client.textures)
    textures.update(_texture_ids(effective))
    totals = {"directoriesExpanded": 0, "emptyDirectories": 0, "duplicateSourcesRemoved": 0, "atlasesOptimized": 0, "atlasesSkipped": 0}
    totals["unusedVanillaBlockSourcesRemoved"] = 0
    unused_textures = _unused_vanilla_block_textures(effective, client.textures)
    for name, data in list(effective.items()):
        if not _atlas_path(name, []):
            continue
        rewritten, stats = _rewrite_atlas(data, textures, expand_directories=True, strict=True)
        if name == BLOCKS_ATLAS and not stats["atlasesSkipped"]:
            rewritten, removed = _omit_unused_directory_sprites(data, rewritten, unused_textures, textures)
            totals["unusedVanillaBlockSourcesRemoved"] += removed
        effective[name] = rewritten
        for key in ("directoriesExpanded", "emptyDirectories", "duplicateSourcesRemoved", "atlasesSkipped"):
            totals[key] += stats[key]
        if rewritten != data:
            optimized_atlases.add(name)
    return optimized_atlases, totals


def _variant_files(
    files: dict[str, bytes],
    metadata: dict[str, Any],
    client: Client,
) -> tuple[dict[str, bytes], dict[str, Any]]:
    source_pack = metadata.get("pack")
    if not isinstance(source_pack, dict):
        raise PackError("pack.mcmeta must contain a pack object")
    _validate_declared_pack_range(source_pack, client.format_key)
    effective, active_overlays, layers_before = _active_layers(files, metadata, client.format_key)
    files_before = len(effective)
    optimized_atlases, totals = _resolve_atlases(effective, client)
    # Expand atlas directories first so generated font sheets cannot enter them.
    resolved = not totals["atlasesSkipped"] and "filter" not in metadata
    try:
        effective, font_stats = optimize_fonts(
            effective, prune_warhammer_sources=not totals["atlasesSkipped"], prune_font_sources=resolved,
        )
    except FontOptimizationError as exc:
        raise PackError(f"font optimization failed: {exc}") from exc
    merged = []
    if resolved:
        effective, merged = _merge_namespaces(effective, client.textures)
    metadata_copy = json.loads(json.dumps(metadata))
    metadata_copy.pop("overlays", None)
    pack = metadata_copy.get("pack")
    if not isinstance(pack, dict):
        raise PackError("pack.mcmeta must contain a pack object")
    pack["pack_format"] = client.format_key[0]
    if client.format_key[0] >= MODERN_FORMAT_MAJOR:
        pack["min_format"] = client.format_value
        pack["max_format"] = client.format_value
        pack.pop("supported_formats", None)
        metadata_copy.pop("supported_formats", None)
    effective["pack.mcmeta"] = (json.dumps(metadata_copy, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    totals["unusedItemAliasBlockSpritesRemoved"] = totals["unusedItemAliasBlockSourcesRemoved"] = 0
    totals["unusedPortalItemSpritesRemoved"] = 0
    if resolved:
        effective, alias_stats = _omit_unused_item_alias_sprites(effective, client)
        totals.update(alias_stats)
        if alias_stats["unusedItemAliasBlockSpritesRemoved"]:
            optimized_atlases.add(BLOCKS_ATLAS)
        if alias_stats["unusedPortalItemSpritesRemoved"]:
            optimized_atlases.add(ITEMS_ATLAS)
    totals["atlasesOptimized"] = len(optimized_atlases)
    stats: dict[str, Any] = {
        "activeOverlays": active_overlays,
        "mergedNamespaces": merged,
        "layersBefore": layers_before,
        "layersAfter": 1,
        "filesBefore": files_before,
        "filesAfter": len(effective),
        **totals,
        **font_stats,
    }
    return effective, stats


def _discard_texture_references(value: Any, candidates: set[str]) -> None:
    if isinstance(value, str):
        candidates.discard(value)
        if value.startswith("assets/") and "/textures/" in value:
            value = value.removeprefix("assets/").replace("/textures/", ":", 1)
        namespace, resource = value.split(":", 1) if ":" in value else ("minecraft", value)
        resource = resource.removeprefix("textures/").removesuffix(".mcmeta").removesuffix(".png")
        candidates.discard(namespace + ":" + resource)
    elif isinstance(value, list):
        for item in value:
            _discard_texture_references(item, candidates)
    elif isinstance(value, dict):
        for key, item in value.items():
            _discard_texture_references(key, candidates)
            _discard_texture_references(item, candidates)


def _collect_item_models(node: Any, models: set[str]) -> None:
    """Follow only model-bearing branches of item definitions we understand."""
    if not isinstance(node, dict) or not isinstance(node.get("type"), str):
        return
    kind = node["type"].removeprefix("minecraft:")
    if kind == "model" and isinstance(node.get("model"), str):
        models.add(_validate_resource_id(node["model"]))
    elif kind == "condition":
        _collect_item_models(node.get("on_true"), models)
        _collect_item_models(node.get("on_false"), models)
    elif kind in ("select", "range_dispatch"):
        entries = node.get("cases" if kind == "select" else "entries")
        if isinstance(entries, list):
            for entry in entries:
                if isinstance(entry, dict):
                    _collect_item_models(entry.get("model"), models)
        _collect_item_models(node.get("fallback"), models)


def _filter_portal_items(document: dict[str, Any], items: dict[str, str], textures: set[str]) -> bytes | None:
    sources = document["sources"]
    if len(items) != len(sources) or any(_source_kind(source) != "single" for source in sources):
        return None  # Preserve existing filters, overrides and incomplete declarations.
    if sum(resource in PORTAL_ITEM_SPRITES for resource in items.values()) != len(PORTAL_ITEM_SPRITES):
        return None
    # Vanilla's item directory precedes the pack's explicit aliases. Filter only
    # its implicit copies, then verify every surviving mapping including the aliases.
    native = {"type": "minecraft:directory", "source": "item", "prefix": "item/"}
    exclude = {"type": "minecraft:filter", "pattern": {
        "namespace": "^arc$",
        "path": "^item/merged/origin_gate_portals/portal_(?:astral|origin|void)_(?:big|middle|small)$",
    }}
    before = _evaluate_sources([native, *sources], textures)
    after = _evaluate_sources([native, exclude, *sources], textures)
    if after != {sprite: resource for sprite, resource in before.items() if sprite not in PORTAL_ITEM_SPRITES}:
        raise PackError("portal item filter changed another item sprite")
    return json.dumps({**document, "sources": [exclude, *sources]}, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


def _omit_unused_item_alias_sprites(
    files: dict[str, bytes], client: Client,
) -> tuple[dict[str, bytes], dict[str, int]]:
    """Drop redundant sprite registrations only in a resolved, single-client pack."""
    stats = {
        "unusedItemAliasBlockSpritesRemoved": 0,
        "unusedItemAliasBlockSourcesRemoved": 0,
        "unusedPortalItemSpritesRemoved": 0,
    }
    if client.version not in CATALOG_TARGETS or not {BLOCKS_ATLAS, ITEMS_ATLAS, "pack.mcmeta"}.issubset(files):
        return files, stats
    pngs = _texture_ids(files)
    candidates = {texture for texture in pngs if texture.startswith(ITEM_ONLY_TEXTURES) or texture in PORTAL_ITEM_SPRITES}
    if not candidates:
        return files, stats

    atlases = {}
    declarations = {}
    ambiguous: set[str] = set()
    models: set[str] = set()
    aliases: dict[str, set[str]] = {}
    animations: set[str] = set()
    try:
        for name, data in files.items():
            if not name.endswith((".json", ".mcmeta")):
                continue
            document = _load_json(data, name)
            if name == "pack.mcmeta":
                if not isinstance(document, dict) or "filter" in document or "overlays" in document:
                    return files, stats
                pack = document.get("pack")
                if not isinstance(pack, dict) or any(
                    _format_key(pack.get(key)) != client.format_key for key in ("min_format", "max_format")
                ):
                    return files, stats
            parts = name.split("/", 3)
            kind = parts[2] if len(parts) == 4 and parts[0] == "assets" and name.endswith(".json") else ""
            if kind == "atlases":
                if not isinstance(document, dict) or not isinstance(document.get("sources"), list):
                    return files, stats
                atlases[name] = document
                for source in document["sources"]:
                    if not _source_is_pure(source) or _source_kind(source) == "directory":
                        return files, stats
                    if _source_kind(source) == "single":
                        resource = _validate_resource_id(source["resource"])
                        sprite = _validate_resource_id(source.get("sprite", resource))
                        # Even a hidden override or a missing PNG can make the name ambiguous.
                        if declarations.setdefault(sprite, (name, resource)) != (name, resource):
                            ambiguous.add(sprite)
                continue
            _discard_texture_references(document, candidates)
            if not isinstance(document, dict):
                continue
            if name.startswith("assets/arc/textures/") and name.endswith(".png.mcmeta"):
                if isinstance(document.get("animation"), dict):
                    animations.add("arc:" + parts[3].removesuffix(".png.mcmeta"))
            if kind == "items":
                _collect_item_models(document.get("model"), models)
            elif kind == "models" and isinstance(document.get("textures"), dict):
                model = parts[1] + ":" + parts[3][:-5]
                aliases[model] = {
                    value for value in document["textures"].values() if isinstance(value, str) and value.startswith("ia:")
                }

        textures = pngs | client.textures
        blocks = atlases[BLOCKS_ATLAS]
        before = _evaluate_sources(blocks["sources"], textures)
        items = _evaluate_sources(atlases[ITEMS_ATLAS]["sources"], textures)
    except (PackError, RecursionError):
        return files, stats

    active = {alias for model in models for alias in aliases.get(model, ())} - ambiguous
    candidates.intersection_update(resource for sprite, resource in items.items() if sprite in active)
    if PORTAL_ITEM_SPRITES <= candidates & animations and PORTAL_ITEM_SPRITES.isdisjoint(declarations):
        filtered = _filter_portal_items(atlases[ITEMS_ATLAS], items, textures)
        if filtered is not None:
            files = {**files, ITEMS_ATLAS: filtered}
            stats["unusedPortalItemSpritesRemoved"] = len(PORTAL_ITEM_SPRITES)
    candidates.difference_update(PORTAL_ITEM_SPRITES)
    removable = {key for key in candidates - ambiguous if before.get(key) == key}
    if not removable:
        return files, stats
    kept = [
        source for source in blocks["sources"]
        if not (source.get("resource") in removable and source.get("sprite", source["resource"]) == source["resource"])
    ]
    after = _evaluate_sources(kept, textures)
    if after != {sprite: resource for sprite, resource in before.items() if sprite not in removable}:
        raise PackError("item alias omission changed another block sprite")
    stats["unusedItemAliasBlockSpritesRemoved"] = len(removable)
    stats["unusedItemAliasBlockSourcesRemoved"] = len(blocks["sources"]) - len(kept)
    blocks["sources"] = kept
    rewritten = json.dumps(blocks, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return {**files, BLOCKS_ATLAS: rewritten}, stats


def _unused_vanilla_block_textures(files: dict[str, bytes], vanilla_textures: frozenset[str]) -> set[str]:
    candidates = {
        texture for texture in vanilla_textures
        if texture.startswith(("minecraft:gui/", "minecraft:entity/"))
        and not texture.startswith("minecraft:entity/conduit/")
        and texture not in VANILLA_BLOCK_ENTITY_TEXTURES
    } - _texture_ids(files)

    for name, data in files.items():
        if name.startswith("assets/") and name.endswith(".json") and not _atlas_path(name, []):
            try:
                _discard_texture_references(_load_json(data, name), candidates)
            except PackError:
                return set()
    return candidates


def _omit_unused_directory_sprites(
    original: bytes, rewritten: bytes, candidates: set[str], textures: set[str]
) -> tuple[bytes, int]:
    original_sources = _load_json(original, "blocks atlas")["sources"]
    # An explicitly declared sprite is intentional, including a custom alias.
    explicit = {
        _validate_resource_id(source.get("sprite", source["resource"]))
        for source in original_sources if _source_kind(source) == "single"
    }
    document = _load_json(rewritten, "blocks atlas")
    sources = document["sources"]
    aliases = {
        _validate_resource_id(source.get("sprite", source["resource"]))
        for source in sources if _source_kind(source) == "single"
        and _validate_resource_id(source.get("sprite", source["resource"])) != _validate_resource_id(source["resource"])
    }
    removable = candidates - explicit - aliases
    if not removable:
        return rewritten, 0
    kept = [
        source for source in sources
        if not (
            _source_kind(source) == "single"
            and _validate_resource_id(source.get("resource")) in removable
            and _validate_resource_id(source.get("sprite", source["resource"])) == _validate_resource_id(source["resource"])
        )
    ]
    if kept == sources:
        return rewritten, 0
    before = _evaluate_sources(sources, textures)
    after = _evaluate_sources(kept, textures)
    if after != {sprite: resource for sprite, resource in before.items() if sprite not in removable}:
        raise PackError("unused vanilla texture omission changed another block sprite")
    document["sources"] = kept
    return (json.dumps(document, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8"), len(sources) - len(kept)


def _omit_scroll_copies(files: dict[str, bytes], textures: set[str], original_blocks: bytes) -> int:
    """Keep IA's scroll sprites in the items atlas used by its generated GUI models."""
    blocks = _load_json(files[BLOCKS_ATLAS], BLOCKS_ATLAS)
    items = _load_json(files[ITEMS_ATLAS], ITEMS_ATLAS)
    before = _evaluate_sources(blocks["sources"], textures)
    item_map = _evaluate_sources(items["sources"], textures)
    candidates = {
        key for key, texture in before.items()
        if texture == key == item_map.get(key)
        and key.startswith(("_iainternal:gui/scroll_track/", "_iainternal:gui/scrollable/buttons/"))
    }
    if not candidates:
        return 0
    for source in _load_json(original_blocks, BLOCKS_ATLAS)["sources"]:
        if _source_kind(source) == "single":
            candidates.discard(_validate_resource_id(source["resource"]))
            candidates.discard(_validate_resource_id(source.get("sprite", source["resource"])))
    # Aliased or overridden entries are not proven duplicates.
    for source in blocks["sources"] + items["sources"]:
        if _source_kind(source) == "single" and source.get("sprite", source["resource"]) != source["resource"]:
            candidates.discard(_validate_resource_id(source["resource"]))
            candidates.discard(_validate_resource_id(source["sprite"]))
    generated = set()
    for path, data in files.items():
        if not path.endswith(".json") or _atlas_path(path, []):
            continue
        if path.startswith("assets/minecraft/font/") or path == "assets/_iainternal/scrollable_gui_v1.json":
            continue  # These read the PNG directly.
        doc = _load_json(data, path)
        if path.startswith("assets/_iainternal/models/item/") and isinstance(doc, dict):
            layers = doc.get("textures")
            if doc.get("parent") == "minecraft:item/generated" and isinstance(layers, dict):
                key = layers.get("layer0")
                if isinstance(key, str) and layers == {"layer0": key, "particle": "#layer0"}:
                    generated.add(key)
                    doc = {k: v for k, v in doc.items() if k != "textures"}
        _discard_texture_references(doc, candidates)
    removable = candidates & generated
    if not removable:
        return 0
    blocks["sources"] = [s for s in blocks["sources"] if s.get("resource") not in removable]
    if _evaluate_sources(blocks["sources"], textures) != {k: v for k, v in before.items() if k not in removable}:
        raise PackError("omitting scroll copies changed another block sprite")
    files[BLOCKS_ATLAS] = json.dumps(blocks, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return len(removable)


def _block_overlay_104(
    files: dict[str, bytes], metadata: dict[str, Any], client: Client,
) -> tuple[dict[str, bytes], dict[str, int]]:
    """Narrow only the block atlas on 26.4 / 26.4.1. Older and future formats use the original layers."""
    directory = "arc_format_104"
    if (client.version != OVERLAY_CLIENT or client.protocol != 779 or client.format_key != (104, 0)
            or not client.textures or "filter" in metadata or not isinstance(metadata.get("overlays"), dict)
            or any(path == directory or path.startswith(directory + "/") for path in files)):
        return files, {}
    entries = _overlay_entries(metadata)
    if any(_overlay_directory(e).split("/")[0] == directory for e in entries):
        return files, {}
    try:
        _validate_declared_pack_range(metadata["pack"], client.format_key)
        view, _, _ = _active_layers(files, metadata, client.format_key)
        if not {BLOCKS_ATLAS, ITEMS_ATLAS}.issubset(view):
            return files, {}
        original_blocks = view[BLOCKS_ATLAS]
        _, counts = _resolve_atlases(view, client)
        if counts["atlasesSkipped"] or not counts["unusedVanillaBlockSourcesRemoved"]:
            return files, {}
        scroll = _omit_scroll_copies(view, set(client.textures) | _texture_ids(view), original_blocks)
    except (PackError, UnsupportedAtlas, RecursionError):
        return files, {}  # This optional overlay must not narrow an unknown stack.

    # Check aliases against every resolved atlas and non-atlas consumer. Only
    # the block atlas goes into the ZIP. Leave all the other assets untouched.
    version = list(client.format_key)
    view["pack.mcmeta"] = json.dumps({"pack": {"min_format": version, "max_format": version}}).encode()
    view, aliases = _omit_unused_item_alias_sprites(view, client)
    layer = {"directory": directory, "formats": [104, 104], "min_format": version, "max_format": version}
    header = {**metadata, "overlays": {**metadata["overlays"], "entries": [*entries, layer]}}
    result = {
        **files,
        "pack.mcmeta": json.dumps(header, ensure_ascii=False, separators=(",", ":")).encode("utf-8"),
        directory + "/" + BLOCKS_ATLAS: view[BLOCKS_ATLAS],
    }
    return result, {
        "unusedVanillaBlockSourcesRemoved": counts["unusedVanillaBlockSourcesRemoved"],
        "unusedItemAliasBlockSpritesRemoved": aliases["unusedItemAliasBlockSpritesRemoved"],
        "duplicateScrollSpritesRemoved": scroll,
    }


def _universal_font_additions(
    files: dict[str, bytes], roots: list[str], overrides: set[str],
) -> tuple[dict[str, bytes], dict[str, Any]]:
    """Only copy base glyphs when every overlay reads the same cells."""
    if any(path.startswith(FONT_SHEET_ROOT) for path in files.keys() | overrides):
        return {}, {}
    for path in FONT_PATHS:
        if path not in files or path in overrides or path + ".mcmeta" in overrides:
            return {}, {}
        font = _load_json(files[path], path)
        if not isinstance(font, dict) or set(font) != {"providers"} or not isinstance(font["providers"], list):
            return {}, {}
        for provider in font["providers"]:
            if not isinstance(provider, dict):
                return {}, {}
            kind = provider.get("type")
            if kind in ("reference", "minecraft:reference", "space", "minecraft:space"):
                continue
            texture = _texture_path(provider.get("file"))
            if (kind not in ("bitmap", "minecraft:bitmap") or not set(provider) <= PROVIDER_FIELDS or texture is None
                    or texture in overrides or texture + ".mcmeta" in overrides):
                return {}, {}

    optimized, stats = optimize_fonts(files)
    if not stats["fontsOptimized"]:
        return {}, stats
    additions = {name: data for name, data in optimized.items() if files.get(name) != data}
    if any(name not in FONT_PATHS and not (name.startswith(FONT_SHEET_ROOT) and name.endswith(".png"))
           for name in additions):
        return {}, {}
    sheets = _texture_ids(additions)
    # Universal atlases still contain directory imports. Check every source
    # independently, even if a later filter or alias would hide the sprite.
    for name, data in files.items():
        if not _atlas_path(name, roots):
            continue
        atlas = _load_json(data, name)
        if not isinstance(atlas, dict) or set(atlas) != {"sources"} or not isinstance(atlas["sources"], list):
            return {}, {}
        if any(not _source_is_pure(source) or _evaluate_sources([source], sheets) for source in atlas["sources"]):
            return {}, {}
    return additions, stats


def _optimize_universal_overlays(files: dict[str, bytes]) -> tuple[dict[str, bytes], dict[str, Any]]:
    """Keep the original legacy resources and serve two fewer layers from format 63."""
    try:
        metadata = _load_json(files.get("pack.mcmeta", b""), "pack.mcmeta")
        if not isinstance(metadata, dict) or not isinstance(metadata.get("pack"), dict):
            return files, {}
        entries = _overlay_entries(metadata)
    except (PackError, RecursionError):
        return files, {}
    if ("filter" in metadata or entries[:4] != IA_OVERLAY_PREFIX
            or set(metadata["overlays"]) != {"entries"}
            or any(type(n) is not int for e in entries[:4] for n in (*e["formats"], e["min_format"], e["max_format"]))):
        return files, {}
    roots = [_overlay_directory(entry) for entry in entries]
    if any("/" in root or root == "assets" or root in files for root in roots):
        return files, {}
    layers: dict[str, dict[str, bytes]] = {root: {} for root in roots}
    for name, data in files.items():
        root, _, relative = name.partition("/")
        if root in layers:
            layers[root][relative] = data

    # The intervening 1.21.4–5 layer ends at 55. All later layers retain
    # their priority, and no copied path may already exist in the target.
    target = roots[3]
    additions: dict[str, bytes] = {}
    for index in (0, 2):
        layer = layers[roots[index]]
        if not layer or any(not name.startswith("assets/") or name in additions for name in layer):
            return files, {}
        additions.update(layer)
        entries[index]["formats"][1] = 62
        entries[index]["max_format"] = 62
    occupied = layers[target].keys() | additions.keys()
    if not layers[target].keys().isdisjoint(additions) or any(_has_file_parent(name, occupied) for name in occupied):
        return files, {}

    stats: dict[str, Any] = {"assetsCopied": len(additions)}
    overrides = {name for layer in layers.values() for name in layer}
    try:
        fonts, font_stats = _universal_font_additions(files, roots, overrides)
    except FontOptimizationError as exc:
        raise PackError(f"font optimization failed: {exc}") from exc
    except (PackError, RecursionError):
        fonts, font_stats = {}, {}  # Unknown font/atlas data need not prevent the lossless layer copy.
    with_fonts = occupied | fonts.keys()
    if not any(_has_file_parent(name, with_fonts) for name in with_fonts):
        additions.update(fonts)
        stats.update(font_stats)
    return {
        **files,
        "pack.mcmeta": json.dumps(metadata, ensure_ascii=False, separators=(",", ":")).encode("utf-8"),
        **{target + "/" + name: data for name, data in additions.items()},
    }, stats


def _validate_declared_pack_range(pack: dict[str, Any], target: tuple[int, int]) -> None:
    if "min_format" in pack or "max_format" in pack:
        lower = _format_key(pack["min_format"]) if pack.get("min_format") is not None else None
        upper = _format_key(pack["max_format"]) if pack.get("max_format") is not None else None
    elif "supported_formats" in pack:
        lower, upper = _legacy_formats_range(pack["supported_formats"])
    elif "pack_format" in pack:
        lower = upper = _format_key(pack["pack_format"])
    else:
        raise PackError("pack.mcmeta does not declare a supported format range")
    if lower is not None and upper is not None and lower > upper:
        raise PackError("pack.mcmeta declares an inverted format range")
    if (lower is not None and target < lower) or (upper is not None and target > upper):
        raise PackError(f"input pack does not declare support for format {target}")


def _write_reproducible_zip(path: Path, files: dict[str, bytes]) -> None:
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9, allowZip64=True) as archive:
        archive.comment = b""
        for name in sorted(files):
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 3
            info.external_attr = (stat.S_IFREG | 0o644) << 16
            info.flag_bits = 0
            archive.writestr(info, files[name], compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)


def _hash_file(path: Path) -> tuple[str, str, int]:
    sha1 = hashlib.sha1()
    sha256 = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            size += len(chunk)
            sha1.update(chunk)
            sha256.update(chunk)
    return sha1.hexdigest(), sha256.hexdigest(), size


def _valid_upload_name(name: str) -> bool:
    return name == Path(name).name and name not in ("", ".", "..") and name.lower().endswith(".zip") and "\\" not in name


def build_variants(input_path: Path, output_dir: Path, catalog_path: Path, upload_name: str) -> dict[str, Any]:
    if not _valid_upload_name(upload_name):
        raise PackError("upload name must be a simple .zip filename")
    input_path = input_path.resolve()
    output_dir = output_dir.resolve()
    if not input_path.is_file():
        raise PackError(f"input ZIP is missing: {input_path}")
    if input_path == output_dir / upload_name:
        raise PackError("output would overwrite the input ZIP")
    files = _read_archive(input_path)
    if "pack.mcmeta" not in files:
        raise PackError("input ZIP is missing root pack.mcmeta")
    metadata = _load_json(files["pack.mcmeta"], "pack.mcmeta")
    if not isinstance(metadata, dict) or not isinstance(metadata.get("pack"), dict):
        raise PackError("pack.mcmeta must contain a pack object")
    overlay_entries = _overlay_entries(metadata)
    catalog_clients, catalog_textures = _load_catalog(catalog_path)
    universal_textures = set(catalog_textures)
    universal_textures.update(_texture_ids(files))
    universal_files, universal_stats = _universal_files(files, metadata, universal_textures)
    overlay_client = next((c for c in catalog_clients if c.version == OVERLAY_CLIENT), None)
    universal_entries = overlay_entries
    if overlay_client is not None:
        universal_files, overlay_stats = _block_overlay_104(universal_files, metadata, overlay_client)
        if overlay_stats:
            universal_stats["format104"] = overlay_stats
            universal_entries = _overlay_entries(_load_json(universal_files["pack.mcmeta"], "pack.mcmeta"))
    universal_files, combined_stats = _optimize_universal_overlays(universal_files)
    if combined_stats:
        universal_stats["format63Plus"] = combined_stats

    output_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".resourcepack-variants-", dir=output_dir) as temporary:
        stage = Path(temporary)
        pack_specs: list[tuple[str, str | None, int | None, dict[str, bytes], dict[str, Any]]] = [
            (upload_name, None, None, universal_files, {
                "overlayDirectories": [
                    _overlay_directory(entry) for entry in universal_entries
                ],
                "layersBefore": len(overlay_entries) + 1,
                "layersAfter": len(universal_entries) + 1,
                "filesBefore": len(files),
                "filesAfter": len(universal_files),
                **universal_stats,
            })
        ]
        for client in catalog_clients:
            if client.version == OVERLAY_CLIENT:
                continue
            variant_name = f"{Path(upload_name).stem}-{client.version}.zip"
            variant_files, stats = _variant_files(files, metadata, client)
            pack_specs.append((variant_name, client.version, client.protocol, variant_files, stats))
        packs: list[dict[str, Any]] = []
        for name, version, protocol, pack_files, stats in pack_specs:
            staged_path = stage / name
            _write_reproducible_zip(staged_path, pack_files)
            sha1, sha256, size = _hash_file(staged_path)
            packs.append({
                "file": name,
                "version": version,
                "protocol": protocol,
                "sha1": sha1,
                "sha256": sha256,
                "bytes": size,
                "stats": stats,
            })
        manifest = {"schema": 1, "uploadName": upload_name, "packs": packs}
        manifest_path = stage / "variants.json"
        manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        for pack in packs:
            os.replace(stage / pack["file"], output_dir / pack["file"])
        os.replace(manifest_path, output_dir / "variants.json")
    return manifest


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True, type=Path, help="normalized universal input ZIP")
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--catalog", required=True, type=Path)
    parser.add_argument("--upload-name", default="RusCraftingResource.zip")
    args = parser.parse_args(argv)
    try:
        manifest = build_variants(args.input, args.output_dir, args.catalog, args.upload_name)
    except (OSError, PackError, zipfile.BadZipFile) as exc:
        print(f"resourcepack_variants: error: {exc}", file=sys.stderr)
        return 2
    print(json.dumps(manifest, ensure_ascii=False, separators=(",", ":")))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

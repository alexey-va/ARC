#!/usr/bin/env python3
"""Project ContractSigningPreview geometry, packed glyphs and vanilla textures from the reader's eye."""
import argparse
import importlib.util
import hashlib
import io
import json
import math
import sys
import zipfile
from functools import lru_cache
from pathlib import Path

import yaml
from PIL import Image, ImageDraw, ImageOps, ImageEnhance

SIZE = (1280, 720)


def project(image, sprite, quad):
    """The texture origin and unit axes in homogeneous screen coordinates define a 3x3 map."""
    visible = [a for a in quad if a[2] >= .01]
    if not visible:
        return
    for a, b in zip(quad, quad[1:] + quad[:1]):
        if (a[2] < .01) != (b[2] < .01):
            t = (.01 - a[2]) / (b[2] - a[2])
            visible.append(tuple(x + (y-x)*t for x, y in zip(a, b)))
    x0 = max(0, math.floor(min(x / d for x, y, d in visible)))
    y0 = max(0, math.floor(min(y / d for x, y, d in visible)))
    w = min(image.width, math.ceil(max(x / d for x, y, d in visible))) - x0
    h = min(image.height, math.ceil(max(y / d for x, y, d in visible))) - y0
    if w <= 0 or h <= 0:
        return

    def cross(a, b):
        return [a[1]*b[2] - a[2]*b[1], a[2]*b[0] - a[0]*b[2], a[0]*b[1] - a[1]*b[0]]

    origin, horizontal, _, vertical = [(x - x0*d, y - y0*d, d) for x, y, d in quad]
    u = [x - y for x, y in zip(horizontal, origin)]
    v = [x - y for x, y in zip(vertical, origin)]
    # PIL samples the inverse map. The rows of the adjugate are the three cross products.
    normal = cross(u, v)
    if abs(normal[2]) < 1e-8:
        return
    matrix = ([x * sprite.width for x in cross(v, origin)] +
              [x * sprite.height for x in cross(origin, u)] + normal[:2])
    transform = [x / normal[2] for x in matrix]
    image.alpha_composite(sprite.transform((w, h), Image.Transform.PERSPECTIVE, transform), (x0, y0))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--geometry", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--ops-root", type=Path, required=True)
    parser.add_argument("--client-jar", type=Path, required=True)
    parser.add_argument("--pack", type=Path, required=True)
    parser.add_argument("--background", type=Path)
    parser.add_argument("--charter", type=Path)
    parser.add_argument("--seal", type=Path)
    parser.add_argument("--proof", action="store_true")
    parser.add_argument("--step", action="store_true", help="Film from a half-block step at the reader's feet")
    parser.add_argument("--writing-only", action="store_true")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    model = json.loads(args.geometry.read_text())
    path = args.ops_root / ".agents/skills/design-ruscrafting-surfaces/scripts/render_plugin_surface_dump.py"
    spec = importlib.util.spec_from_file_location("signing_surface", path)
    surface = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = surface
    spec.loader.exec_module(surface)
    manifest = yaml.safe_load((Path(__file__).resolve().parents[1] / "visual-preview.yml").read_text())
    # The board runs on 26.3. Keep the older repository pin available for comparing previous captures.
    with zipfile.ZipFile(args.client_jar) as jar:
        version = json.loads(jar.read("version.json"))["id"]
    if version == "26.3":
        manifest.update({"minecraft-version": version, "minecraft-client-sha1": "e877b6a07acd633fb3bb475002175cec036e7b87"})
    client = surface.resolve_client_jar(manifest, args.client_jar, args.output)
    glyphs = [dict(character=char, provider="minecraft:default") for char in ("\ue53d", "\ue5b7", "\ue53c", "💰")]
    stack = surface.create_stack(client, 2, {"glyphs": glyphs}, args.pack)
    background = (ImageOps.fit(Image.open(args.background).convert("RGBA"), SIZE) if args.background
                  else surface.CORE.synthetic_minecraft_scene(SIZE, 3, hud=False))
    archive = zipfile.ZipFile(client)

    # The unmodified FEATHER stack falls through the active ItemsAdder range dispatch.
    with zipfile.ZipFile(args.pack) as pack:
        item_root = "" if version == "26.3" else "ia_overlay_modern_atlas/"
        atlas_root = "" if version == "26.3" else "ia_overlay_26_1_plus/"
        data = {
            "item": pack.read(item_root + "assets/minecraft/items/feather.json"),
            "model": pack.read("assets/minecraft/models/item/feather.json"),
            "atlas": pack.read(atlas_root + "assets/minecraft/atlases/items.json"),
            "parent": archive.read("assets/minecraft/models/item/generated.json"),
            "texture": archive.read("assets/minecraft/textures/item/feather.png"),
        }
        dispatch, feather = json.loads(data["item"])["model"], json.loads(data["model"])
        assert dispatch["fallback"]["model"] == "minecraft:item/feather"
        assert feather["parent"] == "item/generated" and "gui" not in feather["display"]
        assert "gui" not in json.loads(data["parent"])["display"]
        sprite = feather["textures"]["layer0"]
        assert [x["resource"] for x in json.loads(data["atlas"])["sources"] if x.get("sprite") == sprite] == [
            "minecraft:item/feather"]
        assert not any(n.endswith(("textures/item/feather.png", "models/item/generated.json")) for n in pack.namelist())

        h1 = next(p for p in json.loads(pack.read("assets/arc/font/h1.json"))["providers"] if p["type"] == "bitmap")
        font = Image.open(io.BytesIO(pack.read("assets/arc/textures/font/headings.png"))).convert("RGBA")
    art_root = args.ops_root / "assets/itemsadder-sources/charter-20261228"
    art = {"charter": args.charter or art_root / "charter.png", "wax": args.seal or art_root / "seal.png"}
    artwork = {key: Image.open(path).convert("RGBA") for key, path in art.items()}
    assert artwork["charter"].size == (256, 192) and artwork["wax"].size == (40, 44)

    def title_sprite(value, color):
        letters = []
        advance = 0
        for char in value:
            row, col = next((y, line.index(char)) for y, line in enumerate(h1["chars"]) if char in line)
            glyph = font.crop((col*16, row*12, col*16+16, row*12+12)).getchannel("A")
            ink = 0xB42D1C if not letters else color
            painted = Image.new("RGBA", glyph.size, "#%06X" % ink)
            painted.putalpha(glyph)
            letters.append((painted.resize((32, 24), Image.Resampling.NEAREST), advance))
            advance += glyph.getbbox()[2] * 2 + 1
        canvas = Image.new("RGBA", (advance, 24))
        for letter, x in letters:
            canvas.alpha_composite(letter, (x, 0))
        return canvas

    @lru_cache(maxsize=32)
    def texture(path):
        return Image.open(io.BytesIO(archive.read("assets/minecraft/textures/" + path + ".png"))).convert("RGBA")

    def render(name, aim=False, eye=(.5, 1.62, -.30), fixture="table", developer=False, target=None, packed=True):
        parts = model["views"].get(name, [])
        image = background.copy()
        table = model["tables"][fixture]
        ox, oy, oz = table["center"]
        pixel = table["pixel"]
        # Map world to authored right, near, normal. The exported fixture faces south.
        def local(x, y, z):
            return (ox-x)/pixel, (oz-z)/pixel, (y-oy)/pixel

        cx, cy, cz = local(*eye)
        field = -model["aimX"] if name.startswith("customer") else model["aimX"]
        tx, ty, tz = target or ((field, model["aimY"], model["aimZ"]) if aim else (0, 0, .8))
        dx, dy = tx-cx, ty-cy
        horizontal = math.hypot(dx, dy)
        pitch = math.atan2(cz-tz, horizontal)
        cos, sin = math.cos(pitch), math.sin(pitch)
        hx, hy = (dx/horizontal, dy/horizontal) if horizontal else (0, -1)
        focal = SIZE[1] / (2 * math.tan(math.radians(35)))

        def point(x, y, z):
            x, y, z = x-cx, y-cy, z-cz
            side = -x*hy + y*hx
            forward = x*hx + y*hy
            d = forward*cos - z*sin
            return SIZE[0]/2*d + side*focal, SIZE[1]/2*d - (z*cos + forward*sin)*focal, d

        def block(box, sprite, cap=None, surface_texture=None):
            x0, y0, z0, x1, y1, z1 = box
            cap = cap or sprite
            if cy > y1 or cy < y0:
                y = y1 if cy > y1 else y0
                project(image, cap, [point(x, y, z) for x, z in
                    [(x0,z1), (x1,z1), (x1,z0), (x0,z0)]])
            if cx > x1 or cx < x0:
                x = x1 if cx > x1 else x0
                project(image, sprite, [point(x, y, z) for y, z in
                    [(y1,z1), (y0,z1), (y0,z0), (y1,z0)]])
            if cz > z1:
                project(image, surface_texture or sprite, [point(x, y, z1) for x, y in
                    [(x0,y0), (x1,y0), (x1,y1), (x0,y1)]])

        floor = texture("block/dark_oak_planks")
        for i in range(-4, 5):
            for j in range(-3, 5):
                project(image, floor, [point(*local(x, 0, z)) for x,z in
                    [(i+1,j+1), (i,j+1), (i,j), (i+1,j)]])
        wall = ImageEnhance.Brightness(texture("block/spruce_planks")).enhance(.58)
        shelf = ImageEnhance.Brightness(texture("block/bookshelf")).enhance(.62)
        # Background only. Tabletop, obstacles and parchment distances come from the Kotlin fixture.
        for i in range(-6, 6):
            for j in range(4):
                project(image, wall if j < 1 or i % 4 == 0 else shelf,
                    [point(*local(x, y, 3.0)) for x,y in [(i+1,j+1), (i,j+1), (i,j), (i+1,j)]])
        for x in (-2.0, 3.0):
            for i in range(-4, 3):
                for j in range(4):
                    project(image, wall, [point(*local(x, y, z)) for z,y in
                        [(i,j+1), (i+1,j+1), (i+1,j), (i,j)]])
        if fixture == "table":
            if args.step and not developer:
                for i in (-1, 0, 1):
                    block((*local(i+1, 0, 0), *local(i, .5, -1)), texture("block/spruce_planks"))
            for i in (-.8, 1.55):
                block((*local(i+.25, 0, .35), *local(i, .5, .10)), texture("block/stripped_dark_oak_log"))
        for x, y, z, end_x, end_y, end_z in sorted(table["boxes"],
                key=lambda b: -sum((e-(a+c)/2)**2 for e, a, c in zip(eye, b, b[3:]))):
            wood = texture("block/spruce_planks" if end_y <= 1 else "block/stone_bricks")
            block((*local(end_x, y, end_z), *local(x, end_y, z)),
                ImageEnhance.Brightness(wood).enhance(.78), surface_texture=wood)
        if args.writing_only:
            image = Image.new("RGBA", SIZE, "#F5DFAB")
            parts = [p for p in parts if p["key"] in ("signature", "quill", "baseline")]
        for part in sorted(parts, key=lambda p: p["z"] + p.get("d", 0)/2):
            x, y, z = (part[key] for key in ("x", "y", "z"))
            if (part["key"] == "plainTitle" and packed) or (part["key"] == "title" and not packed):
                continue
            if "codepoint" in part:
                if not packed:
                    continue
                sprite = artwork[part["key"]]
                w, h = part["w"], part["h"]
            elif part["key"] == "title":
                sprite = title_sprite(part["value"], part["rgb"])
                w, h = sprite.width * part["size"], sprite.height * part["size"] * part["heightScale"]
            elif "value" in part:
                style = "&#%06X" % part["rgb"]
                text = style + part["value"]
                if part["key"] in ("label", "hint"):
                    text = text.replace("Shift", "&f\ue53d" + style).replace("Пробел", "&f\ue5b7" + style)
                if part["key"] in ("payment", "penalty"):
                    text = text.replace("💰", "&f💰")
                width = int(surface.measured(text, stack))
                sprite = Image.new("RGBA", (2 * (width + 4), 20))
                surface.draw_text(sprite, 2, 1, text, stack, shadow=False)
                if part["italic"]:
                    sprite = sprite.transform(sprite.size, Image.Transform.AFFINE, (1, .25, -2.5, 0, 1, 0))
                w, h = (width + 4) * part["size"], 10 * part["size"] * part["heightScale"]
            elif part["key"] == "quill":
                sprite = texture("item/feather")
                w = h = model["quill"]
                z += w / 32
            else:
                w, h = part["w"], part["h"]
                if "material" in part:
                    path = "block/" + part["material"].lower()
                    sprite = texture(path)
                    cap = texture(path + "_top") if path.endswith("_log") else sprite
                    block((x-w/2, y-h/2, z-part["d"]/2, x+w/2, y+h/2, z+part["d"]/2), sprite, cap)
                    continue
                else:
                    sprite = Image.new("RGBA", (1, 1), "#%06X" % part["rgb"])
            a = part.get("radians", 0)
            c, s = math.cos(a), math.sin(a)
            quad = [point(x + (sx*w*c + sy*h*s)/2, y + (sy*h*c - sx*w*s)/2, z)
                    for sx, sy in [(-1,-1), (1,-1), (1,1), (-1,1)]]
            project(image, sprite, quad)
        if developer:
            return image.convert("RGB")
        draw = ImageDraw.Draw(image)
        cx, cy = SIZE[0]//2, SIZE[1]//2
        for line in [(cx-9,cy,cx+9,cy), (cx,cy-9,cx,cy+9)]:
            draw.line(line, fill=(250, 250, 250), width=2)
        tip = model["hints"][name].replace("Shift", "&f\ue53d&e").replace("Пробел", "&f\ue5b7&e").replace("ПКМ", "&f\ue53c&e")
        tip = "&e" + tip
        surface.center_text(image, SIZE[1]//stack.raster_scale - 68, tip, stack)
        return image.convert("RGB")

    views = model["views"]
    step = .5 if args.step else 0.0
    reading = (.5, 1.62 + step, -.37)
    standing = (.05, 1.62 + step, -.37)
    seated = (standing[0], standing[1] - .35, standing[2])
    # Compare the nib and the just-painted letter in the same fixed crop, at the player's actual scale.
    if not args.proof:
        samples = (1, 4, 5, 6, 8, 9, 10, 12, 14)
        writing = Image.new("RGB", (3 * 660, len(samples) * 82))
        for column, key in enumerate(("ink", "customer", "fullName")):
            for row, tick in enumerate(samples):
                eye = (1 - standing[0], standing[1], standing[2]) if key == "customer" else standing
                frame = render(key + str(tick), True, eye).crop((310, 319, 970, 401))
                writing.paste(frame, (column*660, row*82))
        writing.save(args.output / "writing.png")
    if args.writing_only:
        archive.close()
        return
    render("long", eye=(.5, 2.12, -.37), target=(0, 25, 1)).save(args.output / "long.png")
    render("second", True, seated).save(args.output / "second-eye.png")
    render("read", eye=(-.76, 1.37, -1.05), developer=True).save(args.output / "side.png")
    render("second", eye=(.17, 1.62, -.48), target=(0, 32, 1)).save(args.output / "angle.png")
    for key, name in (("review", "high"), ("second", "signed"), ("signedLong", "signed-long")):
        render(key, eye=(.5, 2.12, -.37), target=(0, 25, 1)).save(args.output / (name + ".png"))
    render("review", eye=(.5, 1.62, -.42), target=(0, 21, 1)).save(args.output / "review.png")
    render("second", eye=(.5,2.52,1.0), developer=True).save(args.output / "top.png")
    render("signedLong", eye=(.5,2.52,1.0), developer=True).save(args.output / "top-long.png")
    render("second", eye=(.5,2.52,1.0), developer=True, packed=False).save(args.output / "fallback.png")
    render("place").save(args.output / "place.png")
    if args.proof:
        archive.close()
        return
    for name in ("read", "wide", "first", "second", "failed", "release", "pending"):
        render(name).save(args.output / (name + ".png"))
    render("aim", True, standing).save(args.output / "aim-eye.png")
    render("read", eye=(.5, 1.62, -.3), fixture="shelf").save(args.output / "shelf.png")
    render("read", eye=(.5, 1.62, -.3), fixture="lower").save(args.output / "lower.png")
    for fixture in ("square", "counter"):
        render("review", eye=(1.0, 1.62, -.30), fixture=fixture).save(args.output / (fixture + ".png"))
    render("review", eye=(.85, 1.62, -.68)).save(args.output / "step.png")


    # Show the world-locked hit plane before and after the eye drops. Aim is reacquired by the player.
    pixel = model["tables"]["table"]["pixel"]
    ox, oy, oz = model["tables"]["table"]["center"]
    origin = ((ox-standing[0])/pixel, (oz-standing[2])/pixel)
    target = (model["aimX"], model["aimY"])
    hit_plane = oy + pixel * model["aimZ"]
    ratio = (seated[1] - hit_plane) / (standing[1] - hit_plane)

    def lowered(weight):
        return (*[o + (a-o)*weight for o, a in zip(origin, target)], model["aimZ"])

    def pan(weight, phase):
        eye = tuple(a + (b-a)*weight for a, b in zip(reading, standing))
        focus = (target[0]*weight, 25 + (target[1]-25)*weight, model["aimZ"])
        return render(phase, eye=eye, target=focus)

    takes = [("place", 18, pan(0, "place")), ("review", 28, pan(0, "review"))]
    for i in range(1, 11):
        takes.append(("review", 1, pan(i/10, "review")))
    takes.append(("aim", 12, render("aim", True, standing)))
    for i in range(1, 5):
        eye = (standing[0], standing[1] - .35*i/4, standing[2])
        takes.append(("align", 1, render("align", True, eye, target=lowered(1 + (ratio-1)*i/4))))
    for i in range(1, 8):
        takes.append(("align", 1, render("align", True, seated, target=lowered(ratio + (1-ratio)*i/7))))
    for tick in range(1, 20):
        name = f"hold{tick}"
        takes.append((name, 1, render(name, True, seated)))
    # A player can release Shift as soon as the server starts checking the proposal.
    takes.append(("pending", 3, render("pending", True, seated)))
    for i in range(1, 5):
        eye = (standing[0], seated[1] + .35*i/4, standing[2])
        takes.append(("pending", 1, render("pending", True, eye)))
    for tick in range(22):
        name = f"ink{tick}"
        takes.append((name, 1, render(name, True, standing)))
    takes.append(("second", 2, render("second", True, standing)))
    for i in range(1, 11):
        takes.append(("second", 1, pan(1-i/10, "second")))
    takes.append(("second", 10, pan(0, "second")))
    for name in ("hold15", "ink8", "ink15", "ink17", "pending"):
        next(frame for key, _, frame in takes if key == name).save(args.output / (name + "-eye.png"))
    frames = [image for _, _, image in takes]
    # The strip includes the final hold, the response from the server, the ink and the stamp impact.
    strip = Image.new("RGB", (880 * 2, 146 * 4))
    for index, name in enumerate(("hold1", "hold19", "pending", "ink6", "ink14", "ink15", "ink17", "second")):
        view = next(frame for key, _, frame in takes if key == name).crop((130, 281, 1010, 427))
        strip.paste(view, ((index % 2)*880, (index // 2)*146))
    strip.save(args.output / "motion.png")
    contacts = []
    for key, table in model["tables"].items():
        px = table["pixel"]
        for name in ("read", "ink8"):
            parts = {p["key"]: p for p in views[name]}
            pen = parts["quill"]
            support = parts["target" if name == "read" else "signature"]["z"]
            dy = (pen["z"] - model["quill"]/32 - support) * px
            rollers = max(abs(p["z"]-p["d"]/2) for p in parts.values() if "material" in p) * px
            assert max(abs(dy), rollers) <= .0001
            contacts.append(dict(status="grounded", fixture=key, action=name, entity=table["center"],
                yaw=table["yaw"], pitch=table["pitch"], scale=model["quill"]*px,
                translation=[pen["x"]*px, -pen["y"]*px, pen["z"]*px], quill_residual=dy, base_residual=rollers))
    inputs = [args.geometry, args.client_jar, args.pack, *art.values()]
    if args.background:
        inputs.append(args.background)
    evidence = dict(scope="Kotlin placement, layout and tick samples. Pinned client font, local pack glyphs. "
                    "Approximate backdrop, lighting and interpolation. No live player or packets.",
                    camera=dict(reading=reading, standing=standing, crouching=seated, fov=70),
                    sha256={path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in inputs},
                    feather=dict(item="minecraft:feather", cmd=None, context="GUI identity", native_yaw=180,
                                 left=[0,1,0,0], right=[0,0,0,1], client=version,
                                 opaque_bounds=texture("item/feather").getbbox(),
                                 sha256={k: hashlib.sha256(b).hexdigest() for k,b in data.items()}, contacts=contacts))
    archive.close()
    (args.output / "evidence.json").write_text(json.dumps(evidence, indent=2))
    frames[0].save(args.output / "signing.gif", save_all=True, append_images=frames[1:],
                   duration=[ticks * 50 for _, ticks, _ in takes], loop=0, optimize=True)


if __name__ == "__main__":
    main()

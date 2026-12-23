"""Draw the Magneto wardrobe's original pixel art and generate its item resources."""

import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "src/main/resources"
ASSETS = RES / "assets/xgeneration"
DATA = RES / "data/xgeneration"
ATLAS = ASSETS / "textures/entity/magneto/suits"
PARTS = ("helmet", "chestplate", "leggings", "boots")
STYLES = {
    "97": ("Classic '97", "red_wool", "purple_wool",
           ("#b32c3c", "#692032", "#ee6070", "#603885", "#a173c3", "#2b1a3e", "#592d78", "#432456")),
    "movie": ("Days of Future Past", "purple_wool", "black_wool",
              ("#61445c", "#38283d", "#aa7b8a", "#2e2a3b", "#8e829e", "#242333", "#45324e", "#5b384b")),
    "apocalypse": ("Apocalypse Film", "red_wool", "iron_nugget",
                   ("#80413e", "#522832", "#cc8e7d", "#4b4b57", "#a3a3b0", "#292630", "#6f262f", "#3a2029")),
    "doomsday": ("Doomsday Film", "red_wool", "black_wool",
                 ("#803644", "#492331", "#b76268", "#2b3444", "#a1c5d5", "#1d202a", "#33323a", "#6b2a3a")),
}
PATTERNS = {
    "helmet": ["PAP", "L L"],
    "chestplate": ["L L", "PAP", "PPP"],
    "leggings": ["PAP", "L L", "P P"],
    "boots": ["A A", "L L", "P P"],
}


def save(image, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path)


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def blend(first, second, fraction):
    values = [round(int(first[i:i + 2], 16) * (1 - fraction) + int(second[i:i + 2], 16) * fraction)
              for i in (1, 3, 5)]
    return "#" + "".join(f"{value:02x}" for value in values)


def box_uv(u, v, width, height, depth):
    return {
        "left": (u, v + depth, depth, height),
        "front": (u + depth, v + depth, width, height),
        "right": (u + depth + width, v + depth, depth, height),
        "back": (u + 2 * depth + width, v + depth, width, height),
        "top": (u + depth, v, width, depth),
        "bottom": (u + depth + width, v, width, depth),
    }


def draw_face(kind, side, width, height, style, palette):
    base, dark, light, trim, edge, fabric, cape, lining = palette
    color = {"helmet": base, "body": base, "arm": base, "leg": base, "boot": trim,
             "cape": lining if side == "front" else cape, "relief": trim}[kind]
    if kind == "leg" and style == "movie":
        color = fabric
    if kind == "boot" and style == "doomsday":
        color = fabric
    im = Image.new("RGBA", (width, height), color)
    d = ImageDraw.Draw(im)
    w, h = width - 1, height - 1

    def box(x0, y0, x1, y1, color):
        d.rectangle((x0, y0, x1, y1), color)

    def line(points, color, size=1):
        d.line(points, fill=color, width=size)

    d.line([(0, h), (w, h), (w, 0)], fill=dark)
    if kind == "helmet":
        if side == "front":
            d.polygon([(0, 0), (w, 0), (w, 7), (w - 2, h), (1, h), (0, 8)], fill=base)
            box(0, 5, 2, h, trim)
            box(w - 2, 5, w, h, trim)
            line([(1, 5), (5, 6), (8, 8), (11, 6), (w - 1, 5)], edge, 2)
            # Eye and lower-face opening reveal the player's equipped skin.
            d.polygon([(3, 7), (5, 8), (10, 8), (w - 3, 7), (w - 4, h), (4, h)], fill=(0, 0, 0, 0))
            if style == "97":
                line([(4, 1), (4, 3), (7, 5), (10, 3), (10, 1)], trim, 2)
                line([(6, 2), (7, 4), (9, 2)], edge)
            elif style == "movie":
                line([(6, 1), (5, 3), (7, 6), (10, 3), (9, 1)], light)
            elif style == "apocalypse":
                box(5, 1, 10, 3, trim)
                box(6, 1, 9, 1, edge)
            else:
                line([(3, 2), (5, 4), (7, 5), (9, 4), (12, 1)], edge)
                box(7, 1, 8, 4, light)
        elif side == "bottom":
            d.rectangle((0, 0, w, h), fill=(0, 0, 0, 0))
        else:
            line([(1, 2), (w - 3, 2), (w - 1, 4), (w - 1, h - 3)], light)
            box(0, h - 3, w, h, trim)
            line([(0, h - 4), (w, h - 4)], edge)
            if side in ("left", "right"):
                x = 1 if side == "left" else w - 2
                box(x, 8, x + 1, h, trim)
                outer = 0 if side == "left" else w
                inner = 4 if side == "left" else w - 4
                line([(outer, 5), (inner, 7), (inner, h - 3)], edge)
    elif kind == "body":
        if side == "front":
            if style == "97":
                box(0, 0, w, 3, trim)
                for x in (2, 5, 10, 13):
                    box(x, 2, x + 1, 3, edge)
                line([(2, 6), (6, 5), (7, 6)], light)
                line([(13, 6), (9, 5), (8, 6)], light)
                line([(3, 10), (6, 12), (9, 12), (12, 10)], dark, 2)
            elif style in ("movie", "apocalypse"):
                plate_lit = blend(base, light, .46)
                plate_dark = blend(base, trim, .27)
                d.polygon([(0, 3), (5, 2), (7, 5), (7, 17), (2, 16), (0, 12)], fill=plate_lit)
                d.polygon([(w, 3), (10, 2), (8, 5), (8, 17), (13, 16), (w, 12)], fill=plate_dark)
                for x in (1, 9):
                    for y in (8, 13, 17):
                        line([(x, y), (x + 5, y + 1)], dark)
                if style == "apocalypse":
                    for y in range(4, 20, 3):
                        box(6, y, 9, y + 1, edge)
                else:
                    line([(0, 1), (5, 3), (10, 3), (w, 1)], edge, 2)
            else:
                line([(7, 0), (7, 20)], dark, 2)
                line([(8, 1), (8, 19)], light)
                for points in ([(0, 5), (4, 10), (4, 18)], [(15, 5), (11, 10), (11, 18)]):
                    line(points, dark, 2)
            box(0, h - 4, w, h - 1, trim)
            box(6, h - 4, 9, h - 1, edge)
            box(7, h - 3, 8, h - 2, dark if style != "97" else base)
        elif side not in ("top", "bottom"):
            line([(1, 4), (w - 1, 8), (w - 1, h - 4)], dark, 2)
            box(0, h - 4, w, h - 1, trim)
    elif kind == "arm" and side not in ("top", "bottom"):
        box(0, 0, w, 3, trim)
        line([(0, 2), (w - 1, 1)], edge)
        line([(1, 4), (1, 12), (w - 1, 15)], dark)
        box(0, 14, w, h, trim)
        line([(1, 15), (w - 1, 15)], edge)
        if style == "97":
            for y in (17, 20):
                box(1, y, w - 1, y + 1, base)
        elif style == "doomsday":
            box(1, h - 1, w - 1, h, (0, 0, 0, 0))
        else:
            line([(w - 2, 16), (w - 2, h - 2)], light)
    elif kind == "leg" and side not in ("top", "bottom"):
        line([(1, 1), (1, h - 3), (2, h - 1)], dark, 2)
        if style == "97":
            box(0, 0, w, 4, trim)
        elif style == "apocalypse":
            d.polygon([(3, 2), (w, 0), (w, 12), (4, 15)], fill=trim)
            line([(4, 3), (w - 1, 2), (w - 1, 11)], light)
        else:
            line([(w - 2, 4), (w - 2, 11), (w - 4, 13)], light)
    elif kind == "boot":
        if side == "top":
            d.rectangle((0, 0, w, h), fill=(0, 0, 0, 0))
        elif side != "bottom":
            top = 8 if style in ("97", "apocalypse") else 12
            box(0, 0, w, top - 1, (0, 0, 0, 0))
            line([(0, top), (w, top)], edge)
            line([(1, top + 2), (1, h - 3), (w - 1, h - 3)],
                 blend(fabric, edge, .26) if style == "doomsday" else light)
            if style == "97":
                for y in (top + 3, top + 7, top + 11):
                    box(2, y, w - 1, y + 1, base)
            box(0, h - 1, w, h, fabric)
    elif kind == "cape" and side not in ("top", "bottom"):
        for x in (3, 9, 16, 21):
            line([(x, 0), (x - 1, h // 2), (x + 1, h)], blend(color, "#11121c", .36), 2)
            line([(x + 1, 2), (x + 1, h // 2), (x + 3, h)], blend(color, light, .18))
        line([(0, 0), (0, h)], blend(color, light, .27))
        for x in range(width):
            cut = (5 if style == "doomsday" else 3) * abs(2 * x - w) // max(1, w)
            if style == "doomsday":
                cut += x % 3
            if cut:
                box(x, h - cut + 1, x, h, (0, 0, 0, 0))
    elif kind == "relief":
        line([(0, 0), (w, 0)], edge)
    return im


def atlas(style, palette, slim=False):
    im = Image.new("RGBA", (128, 192))
    width = 3 if slim else 4
    parts = [
        ("head", "helmet", (32, 0, 8, 8, 8)),
        ("body", "body", (16, 16, 8, 12, 4)),
        ("right_arm", "arm", (40, 16, width, 12, 4)),
        ("left_arm", "arm", (32, 48, width, 12, 4)),
        ("right_leg", "leg", (0, 16, 4, 12, 4)),
        ("left_leg", "leg", (16, 48, 4, 12, 4)),
        ("right_boot", "boot", (32, 64, 4, 12, 4)),
        ("left_boot", "boot", (48, 64, 4, 12, 4)),
        ("cape", "cape", (0, 64, 12, 21, 1)),
        ("yoke", "relief", (32, 86, 8, 1, 1)),
        ("pauldron", "relief", (0, 87, 4, 1, 4)),
    ]
    faces = {}
    for part, kind, dimensions in parts:
        for side, (x, y, w, h) in box_uv(*dimensions).items():
            face = draw_face(kind, side, 2 * w, 2 * h, style, palette)
            im.paste(face, (2 * x, 2 * y))
            faces[part, side] = face
    return im, faces



# Film outfits use silhouette and plate layouts derived from the authored 64px
# geometry, not the legacy generic color swap. All icons retain a 16px grid.
def film_icon(part, style):
    palette = {
        "movie": ("#352a39", "#694b5d", "#885f70", "#ad8999", "#30313c", "#424e61", "#688195"),
        "apocalypse": ("#351f23", "#6f3035", "#a54d4e", "#d08a7c", "#272830", "#4f525a", "#a7a5a5"),
        "doomsday": ("#351e25", "#5b2734", "#803c4b", "#ac5865", "#1c2330", "#3c5264", "#859fb1"),
    }[style]
    outline, dark, base, light, black, steel, shine = palette
    im = Image.new("RGBA", (16, 16))
    d = ImageDraw.Draw(im)
    def rect(box,c): d.rectangle(box, fill=c)
    def poly(points,c): d.polygon(points, fill=c)
    def line(points,c): d.line(points, fill=c, width=1)
    if part == "helmet":
        # Open face, a substantial shell and long side guards; no painted skin.
        poly([(3,2),(6,1),(10,1),(13,3),(14,6),(14,13),(11,14),
              (10,9),(6,9),(5,14),(2,13),(2,5)], outline)
        poly([(4,3),(6,2),(10,2),(12,3),(13,6),(12,12),(11,12),
              (10,7),(6,7),(5,12),(3,12),(3,5)], base)
        line([(4,4),(5,3),(8,2),(10,3)],light)
        line([(12,4),(13,6),(13,12)],dark)
        # Erase the lower front to match the face aperture on the actual model.
        poly([(5,8),(7,9),(9,9),(11,8),(11,13),(10,14),(6,14),(5,13)],(0,0,0,0))
        if style == "movie":
            line([(3,6),(5,7),(7,8),(8,8),(10,7),(12,6)],dark)
            line([(3,5),(5,6),(7,7),(8,7),(10,6),(12,5)],light)
            line([(4,8),(4,12)],light)
            line([(11,8),(11,12)],light)
            line([(7,3),(8,5),(9,3)],dark)
            d.point((8,4),light)
        elif style == "apocalypse":
            line([(4,3),(11,3)],shine)
            line([(3,5),(5,5),(7,7),(8,7),(10,5),(12,5)],light)
            line([(4,6),(6,6),(7,7),(8,7),(9,6),(11,6)],dark)
            line([(3,8),(3,11),(4,12)],light)
            line([(12,8),(12,12)],dark)
            rect((7,5,8,6),base)
        else:
            # Blue-steel cheek guards and three upward prongs on the brow band.
            line([(3,5),(4,7),(6,8),(9,8),(11,7),(12,5)],black)
            line([(3,5),(5,7),(7,7),(8,7),(10,7),(12,5)],steel)
            line([(4,7),(4,12),(5,13)],shine)
            line([(11,7),(11,12),(10,13)],shine)
            line([(3,4),(3,10)],steel)
            line([(12,4),(12,10)],steel)
            line([(5,4),(6,6),(7,7),(8,5),(8,3)],shine)
            line([(10,4),(9,6),(8,7),(7,5),(7,3)],shine)
            d.point((8,6),steel)
    elif part == "chestplate":
        poly([(2,4),(5,2),(7,3),(8,3),(10,2),(13,4),(15,9),(12,10),
              (12,14),(3,14),(3,10),(0,9)],outline)
        poly([(2,5),(5,3),(7,4),(8,4),(10,3),(13,5),(14,8),(12,9),
              (11,13),(4,13),(4,9),(1,8)],base)
        line([(2,5),(4,4),(5,4)],light)
        line([(13,5),(13,7)],dark)
        if style == "movie":
            rect((1,7,3,9),black); rect((12,7,14,9),black)
            line([(1,7),(3,7)],steel); line([(12,7),(14,7)],steel)
            poly([(3,4),(6,4),(7,5),(7,7),(5,8),(4,7)],light)
            poly([(8,5),(9,4),(12,4),(11,7),(9,8),(8,7)],base)
            line([(8,5),(9,4),(11,4)],light)
            for y in (8,10,12):
                rect((4,y,11,y),dark)
                rect((5,y,7,y),base); rect((9,y,10,y),base)
                d.point((5,y),light); d.point((9,y),light)
            line([(8,5),(8,13)],outline)
        elif style == "apocalypse":
            poly([(1,5),(5,3),(6,4),(4,6),(2,7)],light)
            poly([(9,4),(10,3),(14,5),(13,7),(11,6)],base)
            rect((1,7,3,9),black); rect((12,7,14,9),black)
            line([(1,8),(3,8)],steel); line([(12,8),(14,8)],steel)
            # Silver ribbed center with dark red angled raised armor divided into four.
            rect((6,4,9,13),steel)
            for y in (4,7,10,13): line([(7,y),(8,y)],shine)
            poly([(4,4),(6,4),(7,7),(6,8),(4,7)],dark)
            poly([(9,4),(11,4),(11,7),(9,8),(8,7)],dark)
            poly([(4,8),(6,9),(7,10),(6,13),(4,12)],base)
            poly([(9,9),(11,8),(11,12),(9,13),(8,10)],base)
            line([(5,4),(6,7),(5,8)],light)
            line([(10,4),(9,7),(10,8)],light)
            line([(4,9),(5,10),(5,12)],light)
        else:
            # Tailored padded fabric with shoulder cape clasp, a real X belt.
            line([(2,4),(5,3),(6,3)],black)
            line([(9,3),(10,3),(13,4)],black)
            poly([(4,5),(5,5),(7,7),(7,10),(5,10),(5,8)],dark)
            poly([(11,5),(10,5),(8,7),(8,10),(10,10),(10,8)],dark)
            line([(5,6),(6,7),(6,10),(5,11)],light)
            line([(10,6),(9,7),(9,10),(10,11)],dark)
            line([(7,4),(7,11)],dark); line([(8,5),(8,10)],light)
            rect((1,8,3,9),black); rect((12,8,14,9),black)
            rect((4,11,11,13),black)
            rect((6,11,9,14),shine); rect((7,12,8,13),dark)
            # Keep square silver edging legible at 16x.
            d.point((6,11),light); d.point((9,11),light)
            d.point((6,14),light); d.point((9,14),light)
    elif part == "leggings":
        poly([(3,2),(12,2),(13,13),(9,14),(8,7),(7,7),(6,14),(2,13)],outline)
        poly([(4,3),(11,3),(12,12),(10,13),(9,6),(6,6),(5,13),(3,12)],
             steel if style=="movie" else base)
        if style == "movie":
            rect((4,3,11,4),black)
            line([(5,5),(4,9),(4,11)],shine)
            line([(10,5),(11,9),(11,12)],black)
            line([(5,10),(5,12)],black)
            line([(10,10),(10,12)],dark)
        elif style == "apocalypse":
            rect((4,3,11,4),black)
            poly([(4,5),(6,6),(6,11),(4,13),(3,12)],dark)
            poly([(10,5),(11,5),(12,12),(11,13),(9,11),(9,7)],dark)
            line([(4,5),(5,7),(4,11)],light)
            line([(11,5),(10,7),(11,11)],light)
            line([(3,12),(5,11)],steel); line([(10,11),(12,12)],steel)
        else:
            rect((4,3,11,4),black)
            line([(4,5),(4,7),(5,8),(5,10)],light)
            line([(11,5),(11,7),(10,8),(10,10)],dark)
            line([(4,11),(6,11)],light); line([(9,11),(11,11)],dark)
            rect((6,3,9,5),shine); rect((7,4,8,4),base)
    else:
        for x in (2,9):
            poly([(x+1,2),(x+5,2),(x+5,8),(x+4,10),(x+5,12),
                  (x+5,14),(x,14),(x,11),(x+1,8)],outline)
            poly([(x+2,3),(x+4,3),(x+4,8),(x+3,10),(x+4,12),
                  (x+4,13),(x+1,13),(x+1,11),(x+2,8)],black)
            line([(x+2,3),(x+2,10)],steel)
            line([(x+1,12),(x+3,12)],steel)
            if style=="apocalypse":
                line([(x+1,4),(x+5,4)],shine)
                line([(x+1,7),(x+4,7)],steel)
                line([(x+2,8),(x+4,9)],steel)
            elif style=="movie":
                line([(x+2,3),(x+4,4)],steel)
                line([(x+2,8),(x+4,9)],dark)
            else:
                d.point((x+2,4),shine); d.point((x+2,5),steel)
            line([(x+1,14),(x+4,14)],outline)
    return im


def icon(part, palette, style):
    if style != '97':
        return film_icon(part, style)
    base, dark, light, trim, edge, fabric, cape, lining = palette
    im = Image.new("RGBA", (16, 16))
    d = ImageDraw.Draw(im)
    if part == "helmet":
        d.polygon([(3, 13), (2, 6), (4, 2), (7, 1), (11, 2), (13, 5), (13, 13),
                   (10, 14), (9, 9), (6, 9), (5, 14)], base, fabric)
        d.line([(3, 7), (6, 6), (8, 8), (10, 6), (12, 7)], edge, 2)
        d.line([(4, 4), (6, 3), (9, 3)], light)
    elif part == "chestplate":
        d.polygon([(2, 4), (6, 2), (8, 4), (10, 2), (14, 4), (15, 9),
                   (12, 10), (12, 14), (4, 14), (4, 10), (1, 9)], base, fabric)
        d.line([(3, 5), (7, 6), (9, 6), (13, 5)], trim, 2)
        d.line([(5, 8), (8, 9), (11, 8)], light)
        d.line([(5, 12), (11, 12)], trim, 2)
        d.point((8, 12), edge)
    elif part == "leggings":
        d.polygon([(3, 2), (12, 2), (13, 13), (9, 14), (8, 7), (7, 7), (6, 14), (2, 13)],
                  fabric if style == "movie" else base, fabric)
        d.line([(4, 3), (11, 3)], edge)
        d.line([(4, 6), (3, 11)], light)
        d.line([(11, 6), (12, 11)], dark)
    else:
        for x in (2, 9):
            d.polygon([(x + 1, 3), (x + 5, 3), (x + 4, 10), (x + 5, 12),
                       (x + 5, 14), (x, 14), (x, 11)], trim, fabric)
            d.line([(x + 1, 5), (x + 4, 5)], edge)
            d.point((x + 1, 11), light)
    return im


def item_resources(style, part, palette, wool, accent):
    name = f"magneto_suit_{style}_{part}"
    item = f"xgeneration:{name}"
    save(icon(part, palette, style), ASSETS / f"textures/item/{name}.png")
    write_json(ASSETS / f"models/item/{name}.json", {
        "parent": "minecraft:item/generated", "textures": {"layer0": f"xgeneration:item/{name}"},
    })
    write_json(DATA / f"recipes/{name}.json", {
        "type": "minecraft:crafting_shaped", "category": "equipment", "pattern": PATTERNS[part],
        "key": {"P": {"item": f"minecraft:{wool}"}, "A": {"item": f"minecraft:{accent}"},
                "L": {"item": "minecraft:leather"}}, "result": {"item": item},
    })
    write_json(DATA / f"advancements/recipes/equipment/{name}.json", {
        "parent": "minecraft:recipes/root",
        "criteria": {
            "has_wool": {"trigger": "minecraft:inventory_changed",
                         "conditions": {"items": [{"items": [f"minecraft:{wool}"]}]}},
            "has_recipe": {"trigger": "minecraft:recipe_unlocked", "conditions": {"recipe": item}},
        },
        "requirements": [["has_wool", "has_recipe"]],
        "rewards": {"recipes": [item]},
    })


def outfit_view(faces, angle):
    im = Image.new("RGBA", (52, 70))
    if angle == "right":
        cloak = faces["cape", angle].resize((5, 42), Image.Resampling.NEAREST)
        im.alpha_composite(cloak, (31, 18))
        for name, x, y in (("body", 21, 18), ("left_leg", 21, 42), ("left_boot", 21, 42), ("left_arm", 21, 18)):
            im.alpha_composite(faces[name, angle], (x, y))
        im.alpha_composite(Image.new("RGBA", (16, 16), "#bca699"), (17, 2))
        im.alpha_composite(faces["head", angle], (17, 2))
        return im

    if angle == "front":
        im.alpha_composite(faces["cape", angle], (14, 18))
    left, right = ("right", "left") if angle == "front" else ("left", "right")
    for name, x, y in (("body", 18, 18), (left + "_arm", 10, 18), (right + "_arm", 34, 18),
                       (left + "_leg", 18, 42), (right + "_leg", 26, 42),
                       (left + "_boot", 18, 42), (right + "_boot", 26, 42)):
        im.alpha_composite(faces[name, angle], (x, y))
    face = Image.new("RGBA", (16, 16), "#bca699")
    if angle == "front":
        d = ImageDraw.Draw(face)
        d.rectangle((4, 8, 6, 9), "#423a40")
        d.rectangle((9, 8, 11, 9), "#423a40")
    im.alpha_composite(face, (18, 2))
    im.alpha_composite(faces["head", angle], (18, 2))
    if angle == "back":
        im.alpha_composite(faces["cape", angle], (14, 18))
    return im


def preview(outfits):
    sheet = Image.new("RGB", (1100, 790), "#111821")
    d = ImageDraw.Draw(sheet)
    title = ImageFont.load_default(size=24)
    small = ImageFont.load_default(size=13)
    d.text((34, 20), "X-GENERATION  /  MAGNETO WARDROBE", fill="#e6edf3", font=title)
    d.text((36, 55), "Texture previews  /  front, side, back", fill="#a3afbd", font=small)
    for i, (style, faces) in enumerate(outfits.items()):
        x, y = 28 + (i % 2) * 525, 82 + (i // 2) * 345
        english, _, _, palette = STYLES[style]
        d.rounded_rectangle((x, y, x + 512, y + 330), 12, fill="#1d2733", outline="#3b4a5b")
        d.rectangle((x + 18, y + 21, x + 22, y + 43), fill=palette[2])
        d.text((x + 34, y + 17), english, fill="#f4eaf1", font=title)
        for j, angle in enumerate(("front", "right", "back")):
            image = outfit_view(faces, angle).resize((156, 210), Image.Resampling.NEAREST)
            left = x + 8 + 164 * j
            d.line((left + 24, y + 290, left + 132, y + 290), fill="#3b4a5b")
            sheet.paste(image, (left, y + 85), image)
            d.text((left + 59, y + 305), angle.capitalize(), fill="#a3afbd", font=small)
    save(sheet, ROOT / "art/characters/magneto-suits/preview.png")


def main():
    # Authored .geo.json/.png and their previews are the model sources of truth.
    # This generator only maintains item resources; never regenerate their art.
    for style, (_, wool, accent, palette) in STYLES.items():
        for part in PARTS:
            item_resources(style, part, palette, wool, accent)


if __name__ == "__main__":
    main()

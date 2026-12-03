import argparse
import json
import sys
from pathlib import Path

from PIL import Image

TILE = 48
CHARACTER_HEIGHT = 70
FLOOR_INSET = 8
SEAM_BLEND = 20
SEAM_LIMIT = 2.5
PROP_SCALE = TILE / 155
WALL_SCALE = TILE / 125
ALPHA_CUTOFF = 128
PADDING = 2
SHEET_WIDTH = 512

FLOORS = ["floor_wood_terracotta", "floor_wood_sage", "floor_wood_walnut", "floor_wood_slate", "floor_checker_bw"]
WALLS = ["wall_horizontal", "wall_vertical", "wall_corner_tr"]
FURNITURE = [
    "desk_single",
    "desk_cluster_4",
    "chair_dark_front",
    "chair_dark_back",
    "chair_blue_front",
    "conference_table",
    "bookshelf",
    "sofa_front",
    "sofa_side",
    "coffee_table",
]
DECOR = ["rug_cream", "plant_small", "plant_tall"]
BASE_POSES = ["idle", "walk", "work"]
BASE_ROLES = ["cat", "shiba", "penguin"]
DIRECTIONS = ["down", "up", "left", "right"]
FOUR_DIR_FRAMES = ["idle", "walk_1", "walk_2"]


def crisp_resize(image, size):
    rgba = image.convert("RGBA")
    premultiplied = Image.new("RGBA", rgba.size)
    pixels = rgba.load()
    target = premultiplied.load()
    for y in range(rgba.height):
        for x in range(rgba.width):
            r, g, b, a = pixels[x, y]
            target[x, y] = (r * a // 255, g * a // 255, b * a // 255, a)
    small = premultiplied.resize(size, Image.LANCZOS)
    out = Image.new("RGBA", size)
    source = small.load()
    result = out.load()
    for y in range(size[1]):
        for x in range(size[0]):
            r, g, b, a = source[x, y]
            if a < ALPHA_CUTOFF:
                result[x, y] = (0, 0, 0, 0)
            else:
                result[x, y] = (min(255, r * 255 // a), min(255, g * 255 // a), min(255, b * 255 // a), 255)
    return out


def scaled(image, factor):
    size = (max(1, round(image.width * factor)), max(1, round(image.height * factor)))
    return crisp_resize(image, size)


def floor_tile(image, blend_horizontal_seam):
    rgba = image.convert("RGBA")
    blend = SEAM_BLEND if blend_horizontal_seam else 0
    side = min(rgba.size) - 2 * FLOOR_INSET - blend
    left = (rgba.width - side - blend) // 2
    top = (rgba.height - side) // 2
    wide = rgba.crop((left, top, left + side + blend, top + side))
    tile = wide.crop((0, 0, side, side))
    if blend > 0:
        head = tile.crop((0, 0, blend, side))
        tail = wide.crop((side, 0, side + blend, side))
        mask = Image.new("L", (blend, side))
        mask.putdata([round(255 * x / (blend - 1)) for _ in range(side) for x in range(blend)])
        tile.paste(Image.composite(head, tail, mask), (0, 0))
    return tile.resize((TILE, TILE), Image.LANCZOS)


def pixel_distance(first, second):
    return sum(abs(a - b) for a, b in zip(first[:3], second[:3])) / 3


def seam_ratio(tile):
    pixels = tile.convert("RGB").load()
    wrap = sum(pixel_distance(pixels[0, y], pixels[TILE - 1, y]) for y in range(TILE)) / TILE
    inside = sum(pixel_distance(pixels[x, y], pixels[x + 1, y]) for x in range(TILE - 1) for y in range(TILE)) / ((TILE - 1) * TILE)
    return wrap / inside if inside > 0 else 0.0


def load_tileset(source):
    groups = {"floors": FLOORS, "walls": WALLS, "furniture": FURNITURE, "decor": DECOR}
    sprites = {}
    for group, names in groups.items():
        for name in names:
            sprites[name] = (group, Image.open(source / "tileset" / group / f"{name}.png"))
    return sprites


def corner_variants(corner_top_right):
    return {
        "wall_corner_tr": corner_top_right,
        "wall_corner_tl": corner_top_right.transpose(Image.FLIP_LEFT_RIGHT),
        "wall_corner_br": corner_top_right.transpose(Image.FLIP_TOP_BOTTOM),
        "wall_corner_bl": corner_top_right.transpose(Image.FLIP_LEFT_RIGHT).transpose(Image.FLIP_TOP_BOTTOM),
    }


def character_factor(reference):
    bounds = reference.getbbox()
    return CHARACTER_HEIGHT / (bounds[3] - bounds[1])


def build_characters(source):
    frames = {}
    for role in BASE_ROLES:
        reference = Image.open(source / "characters" / "uniform" / f"{role}_idle.png").convert("RGBA")
        factor = character_factor(reference)
        for pose in BASE_POSES:
            image = Image.open(source / "characters" / "uniform" / f"{role}_{pose}.png")
            frames[f"{role}_{pose}"] = ("characters", scaled(image, factor))
    penguin_directory = source / "characters-4dir" / "penguin" / "uniform"
    reference = Image.open(penguin_directory / "down_idle.png").convert("RGBA")
    factor = character_factor(reference)
    for direction in DIRECTIONS:
        for frame in FOUR_DIR_FRAMES:
            image = Image.open(penguin_directory / f"{direction}_{frame}.png")
            frames[f"penguin_{direction}_{frame}"] = ("characters", scaled(image, factor))
    return frames


def build_sprites(source):
    tileset = load_tileset(source)
    sprites = {}
    for name in FLOORS:
        sprites[name] = ("floors", floor_tile(tileset[name][1], name.startswith("floor_wood")))
    for name in ("wall_horizontal", "wall_vertical"):
        sprites[name] = ("walls", scaled(tileset[name][1], WALL_SCALE))
    corners = corner_variants(scaled(tileset["wall_corner_tr"][1], WALL_SCALE))
    for name, image in corners.items():
        sprites[name] = ("walls", image)
    for name in FURNITURE + DECOR:
        group, image = tileset[name]
        sprites[name] = (group, scaled(image, PROP_SCALE))
    sprites.update(build_characters(source))
    return sprites


def pack(sprites):
    order = sorted(sprites.items(), key=lambda item: (-item[1][1].height, item[0]))
    placements = {}
    x = PADDING
    y = PADDING
    row_height = 0
    for name, (group, image) in order:
        if x + image.width + PADDING > SHEET_WIDTH:
            x = PADDING
            y += row_height + PADDING
            row_height = 0
        placements[name] = (x, y)
        x += image.width + PADDING
        row_height = max(row_height, image.height)
    sheet_height = y + row_height + PADDING
    sheet = Image.new("RGBA", (SHEET_WIDTH, sheet_height), (0, 0, 0, 0))
    for name, (group, image) in sprites.items():
        sheet.paste(image, placements[name])
    return sheet, placements


def build_atlas(sprites, placements, sheet):
    frames = {}
    for name in sorted(sprites):
        group, image = sprites[name]
        x, y = placements[name]
        entry = {"group": group, "x": x, "y": y, "w": image.width, "h": image.height}
        if group == "characters":
            entry["anchor"] = {"x": image.width // 2, "y": image.height}
        frames[name] = entry
    return {
        "image": "office-sheet.png",
        "size": {"w": sheet.width, "h": sheet.height},
        "tile": TILE,
        "characterHeight": CHARACTER_HEIGHT,
        "frames": frames,
        "walkCycle": [0, 1, 0, 2],
        "penguinFourDirection": {
            "directions": DIRECTIONS,
            "frames": FOUR_DIR_FRAMES,
            "name": "penguin_{direction}_{frame}",
        },
        "basePoses": BASE_POSES,
        "roles": BASE_ROLES,
    }


def write_floor_check(sprites, path):
    check = Image.new("RGBA", (TILE * 4 * len(FLOORS) + (len(FLOORS) - 1) * 8, TILE * 4), (32, 32, 36, 255))
    for index, name in enumerate(FLOORS):
        tile = sprites[name][1]
        offset = index * (TILE * 4 + 8)
        for column in range(4):
            for row in range(4):
                check.paste(tile, (offset + column * TILE, row * TILE))
    check.save(path)


def main():
    parser = argparse.ArgumentParser(description="Build the live office sprite sheet and atlas from the original assets")
    parser.add_argument("source", type=Path, help="original asset directory (live-office-assets)")
    parser.add_argument("--out", type=Path, default=Path(__file__).resolve().parents[2] / "public" / "office")
    parser.add_argument("--check", type=Path, default=Path(__file__).resolve().parent / "floor-tiling-check.png")
    arguments = parser.parse_args()
    if not (arguments.source / "tileset").is_dir():
        sys.exit(f"{arguments.source} has no tileset directory")
    sprites = build_sprites(arguments.source)
    sheet, placements = pack(sprites)
    arguments.out.mkdir(parents=True, exist_ok=True)
    sheet.save(arguments.out / "office-sheet.png", optimize=True)
    atlas = build_atlas(sprites, placements, sheet)
    (arguments.out / "office-atlas.json").write_text(json.dumps(atlas, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    write_floor_check(sprites, arguments.check)
    for name in FLOORS:
        ratio = seam_ratio(sprites[name][1])
        print(f"{name}: seam ratio {ratio:.2f}")
        if name.startswith("floor_wood") and ratio > SEAM_LIMIT:
            sys.exit(f"{name} still shows a seam when tiled horizontally")
    print(f"{len(sprites)} sprites, sheet {sheet.width}x{sheet.height}")


if __name__ == "__main__":
    main()

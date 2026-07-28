"""Builds MagicaVoxel .vox rune stones from the pixel-art reference sprites.

The same geometry is emitted at two resolutions. Everything is defined in
continuous units scaled off a 64-cube master, and the runes are normalised
polylines rasterised to single-voxel strokes, so the glyphs stay crisp at 32
instead of turning to mush the way a straight 2x downsample would.

Outputs, per size:
    rune_stone_<n>.vox          - open in MagicaVoxel
    rune_stone_<n>_preview.png  - isometric preview render
    rune_stone_<n>_front.png    - straight-on front render
"""

import math
import os
import struct

# Set per build by configure(); every dimension derives from the 64-cube master.
W = D = H = 0
SLAB_TOP = STONE_Z0 = STONE_Z1 = 0
S = 1.0

# Palette sampled from the reference sprites (index -> hex).
PALETTE = {
    1:  "D2DCE8",  # stone highlight
    2:  "B9C6D6",  # stone light
    3:  "A3B2C7",  # stone mid-light
    4:  "8896AD",  # stone base
    5:  "76849C",  # stone mid
    6:  "5D6A83",  # stone dark
    7:  "4A5570",  # stone shadow
    8:  "3D5067",  # stone deep shadow

    10: "7E8CA4",  # slab top
    11: "6A7590",  # slab upper course
    12: "545F79",  # slab lower course
    13: "3B4459",  # slab bottom edge

    14: "6FCB7C",  # grass light
    15: "46A45C",  # grass mid
    16: "2E7042",  # grass dark

    17: "DFFBFF",  # rune core
    18: "8CE6F7",  # rune halo
    19: "4FC6E0",  # rune outer halo
    20: "2E93B0",  # faint glow

    22: "C1E0E8",  # sparkle
    23: "4E7C93",  # slab lit by rune glow
}

STONE_RAMP = [1, 2, 3, 4, 5, 6, 7, 8]
GLOW_INDICES = {17: 4.0, 18: 2.4, 19: 1.4, 20: 0.7, 22: 2.0}

FACE_DIRS = {"front": (0, -1, 0), "back": (0, 1, 0), "left": (-1, 0, 0), "right": (1, 0, 0)}

# Runes as normalised polylines: x in [-1, 1], z in [0, 1] measured from the
# baseline. Rasterised to single-voxel strokes at whatever size is asked for.
OTHALA = [
    ((0.0, 1.00), (-1.0, 0.62)), ((0.0, 1.00), (1.0, 0.62)),
    ((-1.0, 0.62), (0.0, 0.28)), ((1.0, 0.62), (0.0, 0.28)),
    ((0.0, 0.28), (-0.85, 0.0)), ((0.0, 0.28), (0.85, 0.0)),
]
FEHU = [
    ((-0.6, 0.0), (-0.6, 1.0)),
    ((-0.6, 0.98), (0.7, 0.64)),
    ((-0.6, 0.62), (0.7, 0.28)),
]
LAGUZ = [
    ((-0.35, 0.0), (-0.35, 1.0)),
    ((-0.35, 1.0), (0.6, 0.62)),
]

# Per-resolution tuning. At 32 the glyph gaps are only a few voxels wide, so the
# big rune gets one dim halo step instead of two and the small ones get none.
VARIANTS = {
    64: dict(othala=(17, 23), laguz=(6, 11), fehu=(8, 13),
             big_halo=(18, 20), small_halo=(20,),
             shoulder=(15.0, 21.0), tufts=34, blades=3, blade_h=3, ring=3, glow_r=4,
             preview_scale=4, front_scale=6),
    # The shoulder rock sits further outboard below 64, where the two
    # silhouettes would otherwise merge into one lump.
    32: dict(othala=(11, 15), laguz=(5, 9), fehu=(6, 10),
             big_halo=(19,), small_halo=(),
             shoulder=(12.0, 18.0), tufts=17, blades=2, blade_h=2, ring=2, glow_r=2,
             preview_scale=8, front_scale=11),
    28: dict(othala=(10, 13), laguz=(4, 8), fehu=(5, 9),
             big_halo=(19,), small_halo=(),
             shoulder=(12.0, 18.0), tufts=15, blades=2, blade_h=2, ring=2, glow_r=2,
             preview_scale=9, front_scale=12),
    24: dict(othala=(9, 12), laguz=(4, 7), fehu=(4, 8),
             big_halo=(19,), small_halo=(),
             shoulder=(11.0, 17.0), tufts=13, blades=2, blade_h=2, ring=2, glow_r=2,
             preview_scale=10, front_scale=14),
}


def configure(size):
    global W, D, H, SLAB_TOP, STONE_Z0, STONE_Z1, S
    S = size / 64.0
    W = D = size
    H = round(80 * S)
    SLAB_TOP = round(5 * S)
    STONE_Z0 = SLAB_TOP + 1
    STONE_Z1 = round(70 * S)


def hash3(x, y, z, salt=0):
    n = (x * 73856093) ^ (y * 19349663) ^ (z * 83492791) ^ (salt * 2654435761)
    n &= 0xFFFFFFFF
    n = (n ^ (n >> 13)) * 1274126177 & 0xFFFFFFFF
    return (n ^ (n >> 16)) / 0xFFFFFFFF


def smooth_noise(x, y, z, cell, salt=0):
    """Trilinearly interpolated value noise - broad tonal patches, no speckle."""
    cell *= S
    gx, gy, gz = x / cell, y / cell, z / cell
    x0, y0, z0 = math.floor(gx), math.floor(gy), math.floor(gz)
    fx, fy, fz = gx - x0, gy - y0, gz - z0
    fx, fy, fz = (f * f * (3 - 2 * f) for f in (fx, fy, fz))

    def corner(i, j, k):
        return hash3(x0 + i, y0 + j, z0 + k, salt)

    c00 = corner(0, 0, 0) + (corner(1, 0, 0) - corner(0, 0, 0)) * fx
    c10 = corner(0, 1, 0) + (corner(1, 1, 0) - corner(0, 1, 0)) * fx
    c01 = corner(0, 0, 1) + (corner(1, 0, 1) - corner(0, 0, 1)) * fx
    c11 = corner(0, 1, 1) + (corner(1, 1, 1) - corner(0, 1, 1)) * fx
    c0 = c00 + (c10 - c00) * fy
    c1 = c01 + (c11 - c01) * fy
    return c0 + (c1 - c0) * fz


class Model:
    def __init__(self):
        self.v = {}

    def set(self, x, y, z, c):
        if 0 <= x < W and 0 <= y < D and 0 <= z < H and c:
            self.v[(x, y, z)] = c

    def get(self, x, y, z):
        return self.v.get((x, y, z), 0)

    def solid(self, x, y, z):
        return (x, y, z) in self.v

    def exposed(self, x, y, z):
        return any(not self.solid(x + a, y + b, z + c)
                   for a, b, c in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)))


# ---------------------------------------------------------------- geometry

def blob(model, cx, cy, z0, z1, rx0, ry0, taper, dome, power=2.7, wobble=0.0):
    """A tapering standing stone with a domed cap and softly irregular sides."""
    cells = set()
    span = float(z1 - z0)
    for z in range(z0, z1 + 1):
        t = (z - z0) / span
        shrink = 1.0 - taper * (t ** 1.3)
        rx, ry = rx0 * shrink, ry0 * shrink
        dome_start = z1 - dome
        if z > dome_start:
            k = (z - dome_start) / float(dome + 0.35)
            cap = math.sqrt(max(0.0, 1.0 - k * k))
            rx, ry = rx * cap, ry * cap
        if rx < 1.0 or ry < 1.0:
            continue
        for x in range(W):
            for y in range(D):
                u = (x + 0.5 - cx) / rx
                v = (y + 0.5 - cy) / ry
                d = abs(u) ** power + abs(v) ** power
                if wobble:
                    d += wobble * (smooth_noise(x, y, z, 11.0, 7) - 0.5)
                if d <= 1.0:
                    cells.add((x, y, z))
    for c in cells:
        model.v.setdefault(c, STONE_RAMP[4])
    return cells


def flatten_front(model, allowed, cx, cz, rx, rz):
    """Shave the front bulge into a flat oval panel so a rune can read on it."""
    columns = []
    for x in range(W):
        for z in range(H):
            u, v = (x + 0.5 - cx) / rx, (z + 0.5 - cz) / rz
            r = math.sqrt(u * u + v * v)
            if r > 1.0:
                continue
            ys = [y for y in range(D) if (x, y, z) in allowed]
            if ys:
                columns.append((x, z, min(ys), r))
    if not columns:
        return
    # Shave only the bulge in front of the panel centre, feathered to the border
    # so the panel blends into the rock instead of leaving a shelf.
    centre = min(columns, key=lambda c: c[3])
    y_flat = centre[2] + 1
    for x, z, y0, r in columns:
        w = 0.5 * (1.0 + math.cos(math.pi * min(1.0, r)))
        target = int(round(y0 + (y_flat - y0) * w))
        for y in range(y0, target):
            model.v.pop((x, y, z), None)
            allowed.discard((x, y, z))


def shade_stone(model, cells):
    """Bake directional light into the palette ramp, light from front-upper-left."""
    lx, ly, lz = -0.46, -0.60, 0.66
    n = math.sqrt(lx * lx + ly * ly + lz * lz)
    lx, ly, lz = lx / n, ly / n, lz / n
    top = len(STONE_RAMP) - 1

    for (x, y, z) in cells:
        nx = ny = nz = 0.0
        for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
            if not model.solid(x + dx, y + dy, z + dz):
                nx += dx
                ny += dy
                nz += dz
        length = math.sqrt(nx * nx + ny * ny + nz * nz)
        if length < 1e-6:
            model.v[(x, y, z)] = STONE_RAMP[4]
            continue
        nx, ny, nz = nx / length, ny / length, nz / length
        lam = nx * lx + ny * ly + nz * lz
        level = 1.7 + (1.0 - lam) * 0.5 * (top - 2.4)

        # Only the crown catches the sky; broad facets break up the body.
        level -= 1.3 * max(0.0, nz)
        level += (smooth_noise(x, y, z, 13.0, 11) - 0.5) * 1.6

        # The sprite reads through its dark outline. Voxels have no outline, so
        # darken silhouette rims (few neighbours) and creases (many) instead.
        occ = sum(1 for a in (-1, 0, 1) for b in (-1, 0, 1) for c in (-1, 0, 1)
                  if (a or b or c) and model.solid(x + a, y + b, z + c))
        if occ <= 11:
            level += 1.2
        elif occ >= 21:
            level += 0.8

        model.v[(x, y, z)] = STONE_RAMP[max(0, min(top, int(round(level))))]

    # Contact shadow where the rock meets the slab.
    for (x, y, z) in cells:
        if z <= STONE_Z0 + max(1, round(2 * S)) and model.exposed(x, y, z):
            cur = STONE_RAMP.index(model.v[(x, y, z)])
            model.v[(x, y, z)] = STONE_RAMP[min(top, cur + 2)]


def build_slab(model):
    """Stepped plinth: a wide bottom course with a narrower course on top."""
    step = max(1, round(2 * S))
    for z in range(0, SLAB_TOP + 1):
        if z == 0:
            inset, side = 1, 13
        elif z <= SLAB_TOP - step:
            inset, side = 0, 12
        else:
            inset, side = step, 11
        for x in range(inset, W - inset):
            for y in range(inset, D - inset):
                corner = (x < inset + 1 or x >= W - inset - 1) and (y < inset + 1 or y >= D - inset - 1)
                if corner and z != 0:
                    continue
                model.set(x, y, z, 10 if z == SLAB_TOP else side)
    # Block joints across the top face, like the sprite's segmented base.
    for i in range(W):
        model.set(W // 2, i, SLAB_TOP, 11)
        model.set(i, D // 2, SLAB_TOP, 11)


# ------------------------------------------------------------------- runes

def rasterise(strokes, rw, rh):
    """Rasterise normalised polylines into single-voxel strokes on a rw x rh grid."""
    cells = set()
    for (x0, z0), (x1, z1) in strokes:
        ax, az = (x0 + 1) * 0.5 * (rw - 1), z0 * (rh - 1)
        bx, bz = (x1 + 1) * 0.5 * (rw - 1), z1 * (rh - 1)
        steps = int(max(abs(bx - ax), abs(bz - az))) + 1
        for i in range(steps + 1):
            t = i / float(steps)
            cells.add((int(round(ax + (bx - ax) * t)), int(round(az + (bz - az) * t))))
    return cells


def paint_rune(model, strokes, size, anchor, face):
    """Project a rune onto the outermost stone voxels of a face."""
    rw, rh = size
    painted = set()
    for col, row in rasterise(strokes, rw, rh):
        if face in ("front", "back"):
            x = anchor[0] + col - rw // 2
            z = anchor[1] + row
            order = range(D) if face == "front" else range(D - 1, -1, -1)
            hit = next((y for y in order if model.get(x, y, z) in STONE_RAMP), None)
            if hit is not None:
                painted.add((x, hit, z))
        else:
            y = anchor[0] + col - rw // 2
            z = anchor[1] + row
            order = range(W) if face == "left" else range(W - 1, -1, -1)
            hit = next((x for x in order if model.get(x, y, z) in STONE_RAMP), None)
            if hit is not None:
                painted.add((hit, y, z))
    for p in painted:
        model.v[p] = 17
    return {(p, face) for p in painted}


def bleed_glow(model, painted, colours=(18, 20)):
    """Fade the rune light into the rock, staying in the plane of its own face."""
    seen = {p for p, _ in painted}
    frontier = set(painted)
    for colour in colours:
        nxt = set()
        for (x, y, z), face in frontier:
            fx, fy, fz = FACE_DIRS[face]
            for da in (-1, 0, 1):
                for db in (-1, 0, 1):
                    # Step only across the face, never into or along its normal.
                    if face in ("front", "back"):
                        p = (x + da, y, z + db)
                    else:
                        p = (x, y + da, z + db)
                    if p in seen or model.get(*p) not in STONE_RAMP:
                        continue
                    if model.solid(p[0] + fx, p[1] + fy, p[2] + fz):
                        continue
                    nxt.add((p, face))
        for p, _ in nxt:
            model.v[p] = colour
            seen.add(p)
        frontier = nxt
        if not frontier:
            break


def light_the_slab(model, stone_cells, radius):
    foot = {(x, y) for (x, y, z) in stone_cells if z == STONE_Z0}
    reach = radius * radius + radius
    for (x, y) in foot:
        for dx in range(-radius, radius + 1):
            for dy in range(-radius, radius + 1):
                p = (x + dx, y + dy, SLAB_TOP)
                if model.get(*p) in (10, 11) and (dx * dx + dy * dy) <= reach:
                    model.v[p] = 23


# ------------------------------------------------------------------- props

BLADE_OFFSETS = ((0, 0), (1, 0), (0, 1), (-1, 1), (1, -1), (-1, -1), (2, 1))
PEBBLES = ((10, 14), (52, 16), (14, 50), (50, 48), (32, 8), (8, 34), (56, 32), (30, 56))
SPARKLES = ((12, 12, 52), (52, 18, 60), (18, 48, 44), (48, 44, 66),
            (8, 28, 36), (56, 30, 48), (34, 10, 74), (26, 52, 30))


def build_grass(model, stone_cells, cfg):
    """Discrete tufts hugging the base of the rock, not a carpet."""
    foot = {(x, y) for (x, y, z) in stone_cells if z == STONE_Z0}
    cx = sum(x for x, _ in foot) / len(foot)
    cy = sum(y for _, y in foot) / len(foot)
    reach = cfg["ring"]

    ring = []
    for (x, y) in foot:
        for dx in range(-reach, reach + 1):
            for dy in range(-reach, reach + 1):
                p = (x + dx, y + dy)
                if p in foot or not (0 <= p[0] < W and 0 <= p[1] < D):
                    continue
                if model.solid(p[0], p[1], STONE_Z0):
                    continue
                ring.append(p)
    ring = sorted(set(ring), key=lambda p: math.atan2(p[1] - cy, p[0] - cx))

    anchors = []
    step = max(1, len(ring) // cfg["tufts"])
    spacing = max(2, round(2 * S))
    for i in range(0, len(ring), step):
        p = ring[min(len(ring) - 1, i + int(hash3(i, 0, 0, 21) * step))]
        if all(abs(p[0] - q[0]) + abs(p[1] - q[1]) > spacing for q in anchors):
            anchors.append(p)

    for ai, (ax, ay) in enumerate(anchors):
        ox = 1 if ax > cx else -1
        oy = 1 if ay > cy else -1
        blades = cfg["blades"] + int(hash3(ax, ay, 1, 33) * 3)
        for bi in range(blades):
            bx, by = BLADE_OFFSETS[bi % len(BLADE_OFFSETS)]
            gx, gy = ax + bx * ox, ay + by * oy
            if model.solid(gx, gy, STONE_Z0):
                continue
            height = cfg["blade_h"] + int(hash3(gx, gy, ai, 45) * (cfg["blade_h"] + 1))
            for i in range(height):
                lean = 1 if i >= height - 1 and hash3(gx, gy, i, 57) > 0.45 else 0
                c = 16 if i == 0 else (15 if i < height - 1 else 14)
                model.set(gx + lean * ox, gy, STONE_Z0 + i, c)

    for (px, py) in PEBBLES:
        px, py = round(px * S), round(py * S)
        for (dx, dy) in ((0, 0), (1, 0), (0, 1)):
            if hash3(px, py, dx + dy, 63) > 0.35 and not model.solid(px + dx, py + dy, STONE_Z0):
                model.set(px + dx, py + dy, STONE_Z0, 6)


def add_sparkles(model):
    for (x, y, z) in SPARKLES:
        x, y, z = round(x * S), round(y * S), round(z * S)
        if not model.solid(x, y, z):
            model.set(x, y, z, 22)


# ------------------------------------------------------------- .vox writer

def chunk(cid, content=b"", children=b""):
    return cid + struct.pack("<ii", len(content), len(children)) + content + children


def vox_string(s):
    b = s.encode("utf-8")
    return struct.pack("<i", len(b)) + b


def vox_dict(d):
    out = struct.pack("<i", len(d))
    for k, v in d.items():
        out += vox_string(k) + vox_string(v)
    return out


def write_vox(path, model):
    voxels = sorted(model.v.items())
    size = chunk(b"SIZE", struct.pack("<iii", W, D, H))
    xyzi = chunk(b"XYZI", struct.pack("<i", len(voxels)) + b"".join(
        bytes((x, y, z, c)) for (x, y, z), c in voxels))

    rgba = b""
    for i in range(1, 257):
        hexcol = PALETTE.get(i)
        if hexcol:
            r, g, b = (int(hexcol[j:j + 2], 16) for j in (0, 2, 4))
            rgba += bytes((r, g, b, 255))
        else:
            rgba += bytes((0, 0, 0, 255))
    rgba = chunk(b"RGBA", rgba)

    matls = b""
    for idx, flux in GLOW_INDICES.items():
        matls += chunk(b"MATL", struct.pack("<i", idx) + vox_dict({
            "_type": "_emit",
            "_weight": "1",
            "_rough": "0.1",
            "_spec": "0.5",
            "_ior": "0.3",
            "_emit": "0.9",
            "_flux": str(flux),
            "_ldr": "0",
        }))

    body = size + xyzi + rgba + matls
    data = b"VOX " + struct.pack("<i", 150) + chunk(b"MAIN", b"", body)
    with open(path, "wb") as fh:
        fh.write(data)
    return len(voxels)


# ---------------------------------------------------------------- previews

def _rgb(idx, mul=1.0):
    hexcol = PALETTE[idx]
    return tuple(min(255, int(int(hexcol[j:j + 2], 16) * mul)) for j in (0, 2, 4))


def render_preview(path, model, scale):
    from PIL import Image, ImageDraw

    hw, hh, vz = 2 * scale, scale, 2 * scale
    iw = (W + D) * hw + 4 * scale
    ih = (W + D) * hh + H * vz + 4 * scale
    ox, oy = D * hw + 2 * scale, 2 * scale

    img = Image.new("RGB", (iw, ih), (209, 209, 209))
    dr = ImageDraw.Draw(img)

    order = sorted(model.v.items(), key=lambda kv: kv[0][0] + (D - 1 - kv[0][1]) + kv[0][2])
    for (x, y, z), c in order:
        yr = D - 1 - y
        px = ox + (x - yr) * hw
        py = oy + (x + yr) * hh + (H - z) * vz
        t0, t1, t2, t3 = (px, py), (px + hw, py + hh), (px, py + 2 * hh), (px - hw, py + hh)
        if not model.solid(x, y, z + 1):
            dr.polygon([t0, t1, t2, t3], fill=_rgb(c))
        if not model.solid(x, y - 1, z):
            dr.polygon([t3, t2, (t2[0], t2[1] + vz), (t3[0], t3[1] + vz)], fill=_rgb(c, 0.80))
        if not model.solid(x + 1, y, z):
            dr.polygon([t2, t1, (t1[0], t1[1] + vz), (t2[0], t2[1] + vz)], fill=_rgb(c, 0.62))

    img.save(path)


def render_front(path, model, scale):
    from PIL import Image

    img = Image.new("RGB", (W, H), (209, 209, 209))
    px = img.load()
    for x in range(W):
        for z in range(H):
            hit = next((model.get(x, y, z) for y in range(D) if model.solid(x, y, z)), 0)
            if hit:
                px[x, H - 1 - z] = _rgb(hit)
    img.resize((W * scale, H * scale), Image.NEAREST).save(path)


def build(size, out_dir):
    configure(size)
    cfg = VARIANTS[size]
    model = Model()

    build_slab(model)

    main_stone = blob(model, cx=32.0 * S, cy=33.0 * S, z0=STONE_Z0, z1=STONE_Z1,
                      rx0=19.5 * S, ry0=16.0 * S, taper=0.30,
                      dome=round(17 * S), power=2.9, wobble=0.16)
    sx, sy = cfg["shoulder"]
    shoulder = blob(model, cx=sx * S, cy=sy * S, z0=STONE_Z0, z1=round(36 * S),
                    rx0=11.5 * S, ry0=9.5 * S, taper=0.30,
                    dome=round(13 * S), power=2.5, wobble=0.16)

    flatten_front(model, main_stone, cx=32.0 * S, cz=42.0 * S, rx=15.0 * S, rz=17.0 * S)
    flatten_front(model, shoulder, cx=sx * S, cz=22.0 * S, rx=8.0 * S, rz=9.0 * S)
    stone_cells = main_stone | shoulder

    shade_stone(model, stone_cells)

    othala_z = round(42 * S) - cfg["othala"][1] // 2
    bleed_glow(model, paint_rune(model, OTHALA, cfg["othala"], (round(32 * S), othala_z), "front"),
               colours=cfg["big_halo"])
    small = set()
    small |= paint_rune(model, LAGUZ, cfg["laguz"], (round(sx * S), round(17 * S)), "front")
    small |= paint_rune(model, FEHU, cfg["fehu"], (round(38 * S), round(42 * S)), "left")
    small |= paint_rune(model, FEHU, cfg["fehu"], (round(28 * S), round(40 * S)), "right")
    bleed_glow(model, small, colours=cfg["small_halo"])

    light_the_slab(model, stone_cells, cfg["glow_r"])
    build_grass(model, stone_cells, cfg)
    add_sparkles(model)

    vox_path = os.path.join(out_dir, f"rune_stone_{size}.vox")
    count = write_vox(vox_path, model)
    render_preview(os.path.join(out_dir, f"rune_stone_{size}_preview.png"), model, cfg["preview_scale"])
    render_front(os.path.join(out_dir, f"rune_stone_{size}_front.png"), model, cfg["front_scale"])
    print(f"{size}^3: {count} voxels -> {vox_path}  ({W}x{D}x{H})")


def main():
    out_dir = os.path.dirname(os.path.abspath(__file__))
    for size in (64, 32, 28, 24):
        build(size, out_dir)


if __name__ == "__main__":
    main()

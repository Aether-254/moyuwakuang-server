"""Build the deterministic Moyu Quarry map and Java 1.21.11 Anvil chunks."""

import hashlib
import io
import json
import math
import random
import shutil
import struct
import sys
import time
import uuid
import zlib
import zipfile
from collections import Counter, deque
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "local/map-tools/deps"))
import nbtlib as nbt
import numpy as np
from PIL import Image, ImageDraw, ImageFont
from java_nbt import install

install()

HERE = Path(__file__).resolve().parent
WORLD = HERE / "world"
X0, X1, Z0, Z1 = -96, 127, -64, 175
Y0, Y1 = -64, 319
SEED = 20261107
rng = random.Random(SEED)
blocks = np.zeros((Y1 - Y0 + 1, Z1 - Z0 + 1, X1 - X0 + 1), dtype=np.uint16)
states = ["air"]
ids = {"air": 0}
labels = []
landmarks = []


def bid(state):
    if state not in ids:
        ids[state] = len(states)
        states.append(state)
    return ids[state]


def put(x, y, z, state):
    if X0 <= x <= X1 and Z0 <= z <= Z1 and Y0 <= y <= Y1:
        blocks[y - Y0, z - Z0, x - X0] = bid(state)


def box(xa, ya, za, xb, yb, zb, state):
    xa, xb = sorted((xa, xb)); ya, yb = sorted((ya, yb)); za, zb = sorted((za, zb))
    xa, xb = max(X0, xa), min(X1, xb)
    ya, yb = max(Y0, ya), min(Y1, yb)
    za, zb = max(Z0, za), min(Z1, zb)
    if xa <= xb and ya <= yb and za <= zb:
        blocks[ya - Y0:yb - Y0 + 1, za - Z0:zb - Z0 + 1, xa - X0:xb - X0 + 1] = bid(state)


def get(x, y, z):
    if not (X0 <= x <= X1 and Z0 <= z <= Z1 and Y0 <= y <= Y1):
        return "air"
    return states[int(blocks[y - Y0, z - Z0, x - X0])]


def label(x, y, z, title, detail="", color="gold", scale=1.0):
    labels.append({"x": x, "y": y, "z": z, "title": title, "detail": detail,
                   "color": color, "scale": scale})


def pad(xa, za, xb, zb, y=64, state="stone_bricks"):
    box(xa, 0, za, xb, y - 1, zb, "stone")
    box(xa, y, za, xb, y, zb, state)
    box(xa, y + 1, za, xb, 102, zb, "air")


def lamp(x, y, z, material="spruce_fence"):
    put(x, y, z, material)
    put(x, y + 1, z, material)
    put(x, y + 2, z, "lantern[hanging=false,waterlogged=false]")


def safe_plaza(cx, cz, accent):
    pad(cx - 10, cz - 10, cx + 10, cz + 10, state="polished_andesite")
    for dz in range(-9, 10):
        for dx in range(-9, 10):
            r = math.hypot(dx, dz)
            if r <= 8:
                put(cx + dx, 64, cz + dz, "smooth_stone" if (dx + dz) % 3 else "calcite")
            elif r <= 9:
                put(cx + dx, 64, cz + dz, accent)
    for dx, dz in [(-6, -5), (6, -5), (-6, 5), (6, 5)]:
        lamp(cx + dx, 65, cz + dz)
    for dx in [-1, 0, 1]:
        put(cx + dx, 64, cz, accent)
    for dz in [-1, 1]:
        put(cx, 64, cz + dz, accent)


def house(xa, za, xb, zb, wall="white_terracotta", roof="dark_oak_planks"):
    pad(xa - 1, za - 1, xb + 1, zb + 1, state="cobblestone")
    box(xa, 65, za, xb, 70, zb, wall)
    box(xa + 1, 65, za + 1, xb - 1, 70, zb - 1, "air")
    box(xa + 1, 64, za + 1, xb - 1, 64, zb - 1, "spruce_planks")
    for x in [xa, xb]:
        for z in [za, zb]:
            box(x, 65, z, x, 71, z, "stripped_spruce_log[axis=y]")
    for x in range(xa + 2, xb - 1, 4):
        for z in [za, zb]:
            box(x, 67, z, x + 1, 68, z, "light_blue_stained_glass")
    for z in range(za + 2, zb - 1, 4):
        for x in [xa, xb]:
            box(x, 67, z, x, 68, z + 1, "light_blue_stained_glass")
    mid = (xa + xb) // 2
    for x in [mid, mid + 1]:
        box(x, 65, zb, x, 67, zb, "air")
    for x in range(xa - 1, xb + 2):
        rise = min(x - (xa - 1), xb + 1 - x) // 2
        box(x, 71 + rise, za - 1, x, 71 + rise, zb + 1, roof)
    box(xb - 2, 71, za + 2, xb - 1, 78, za + 3, "bricks")
    put(xb - 2, 79, za + 2, "campfire[lit=true,signal_fire=false,waterlogged=false,facing=north]")
    put(mid, 69, zb - 2, "lantern[hanging=true,waterlogged=false]")
    for x in [xa + 2, xb - 2]:
        put(x, 65, za + 2, "spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]")
    return mid, zb


def road(xa, za, xb, zb, y=64):
    pad(xa, za, xb, zb, y, "gravel")
    for z in range(min(za, zb), max(za, zb) + 1):
        for x in range(min(xa, xb), max(xa, xb) + 1):
            if (x * 7 + z * 11) % 9 == 0:
                put(x, y, z, "cobblestone")


def ramp(x, z, dx, dz, length, top, bottom, width=5, enclosed=False):
    facing = {(-1, 0): "east", (1, 0): "west", (0, -1): "south", (0, 1): "north"}[(dx, dz)]
    for i in range(length + 1):
        floor = top - min(top - bottom, (i * (top - bottom)) // length)
        px, pz = x + dx * i, z + dz * i
        for side in range(-(width // 2), width // 2 + 1):
            qx, qz = px + dz * side, pz + dx * side
            box(qx, 30, qz, qx, floor - 1, qz, "stone_bricks")
            material = "stone_bricks" if i == 0 else f"stone_brick_stairs[facing={facing},half=bottom,shape=straight,waterlogged=false]"
            put(qx, floor, qz, material)
            box(qx, floor + 1, qz, qx, floor + (5 if enclosed else 22), qz, "air")
        if i % 8 == 0:
            for side in [-(width // 2 + 1), width // 2 + 1]:
                qx, qz = px + dz * side, pz + dx * side
                box(qx, floor, qz, qx, floor + 2, qz, "polished_andesite")
                put(qx, floor + 3, qz, "lantern")


def tunnel(xa, za, xb, zb, floor=45):
    box(xa, floor, za, xb, floor, zb, "gravel")
    box(xa, floor + 1, za, xb, floor + 5, zb, "air")
    for x in range(xa, xb + 1, 7):
        for z in [za, zb]:
            box(x, floor + 1, z, x, floor + 4, z, "stripped_spruce_log[axis=y]")
        box(x, floor + 5, za, x, floor + 5, zb, "spruce_planks")
        put(x, floor + 4, (za + zb) // 2, "lantern[hanging=true,waterlogged=false]")
    for x in range(xa + 1, xb):
        put(x, floor + 1, (za + zb) // 2, "rail[shape=east_west,waterlogged=false]")


def bridge(xa, za, xb, zb, floor):
    box(xa, floor, za, xb, floor, zb, "spruce_planks")
    if xb - xa > zb - za:
        for z in [za, zb]:
            box(xa, floor + 1, z, xb, floor + 1, z, "spruce_fence[east=true,west=true]")
        for x in range(xa, xb + 1, 10):
            for z in [za, zb]:
                box(x, floor, z, x, floor + 4, z, "stripped_spruce_log[axis=y]")
                put(x, floor + 5, z, "lantern")
    else:
        for x in [xa, xb]:
            box(x, floor + 1, za, x, floor + 1, zb, "spruce_fence[north=true,south=true]")
        for z in range(za, zb + 1, 10):
            for x in [xa, xb]:
                box(x, floor, z, x, floor + 3, z, "stripped_spruce_log[axis=y]")
                put(x, floor + 4, z, "lantern")


def tree(x, z, h=10):
    column = blocks[:, z - Z0, x - X0]
    ground = int(np.flatnonzero(column)[-1]) + Y0
    if ground < 64:
        return
    box(x, ground + 1, z, x, ground + h, z, "spruce_log[axis=y]")
    for y in range(ground + 4, ground + h + 2):
        radius = max(1, (ground + h + 2 - y) // 3)
        for dx in range(-radius, radius + 1):
            for dz in range(-radius, radius + 1):
                if abs(dx) + abs(dz) <= radius + 1 and (dx or dz):
                    put(x + dx, y, z + dz, "spruce_leaves[persistent=true,distance=1]")


def terrain():
    xx, zz = np.meshgrid(np.arange(X0, X1 + 1), np.arange(Z0, Z1 + 1))
    radius = np.hypot(xx - 20, (zz - 92) * 1.03)
    rough = 1.3 * np.sin(xx * .19) * np.cos(zz * .13) + .6 * np.sin(zz * .43)
    height = np.full(radius.shape, 64, dtype=np.int16)
    distance = np.minimum.reduce([xx - X0, X1 - xx, zz - Z0, Z1 - zz])
    hills = np.clip((23 - distance) * .8, 0, 22) + 2 * np.sin(xx * .08) * np.cos(zz * .1)
    height += np.maximum(0, hills.astype(np.int16))
    height[(radius + rough) < 66] = 57
    height[(radius + rough) < 49] = 45
    height[(radius + rough) < 31] = 33
    for y in range(-64, int(height.max()) + 1):
        layer = blocks[y - Y0]
        mask = height >= y
        layer[mask] = bid("bedrock" if y == -64 else ("deepslate" if y < 36 else "stone"))
    for z in range(Z0, Z1 + 1):
        for x in range(X0, X1 + 1):
            y = int(height[z - Z0, x - X0])
            if y >= 64:
                put(x, y - 1, z, "dirt")
                put(x, y, z, "grass_block")
            else:
                patch = math.sin(x*.16) + math.cos(z*.18) + .6*math.sin((x+z)*.32)
                if y == 33:
                    material = "tuff" if patch > 1.7 else ("cobbled_deepslate" if patch < -.8 else "deepslate")
                else:
                    material = "coarse_dirt" if patch > 1.4 else ("gravel" if patch < -1.3 else "stone")
                    if (x*73856093 ^ z*19349663) % 29 == 0:
                        material = "andesite"
                put(x, y, z, material)
    # A rock-backed boundary is supplemented by the saved world border.
    for x in [X0 + 2, X1 - 2]:
        box(x, 33, Z0 + 2, x, 100, Z1 - 2, "barrier")
    for z in [Z0 + 2, Z1 - 2]:
        box(X0 + 2, 33, z, X1 - 2, 100, z, "barrier")


def town():
    road(-44, -4, 60, 4)
    road(-3, 5, 3, 24)
    road(37, 5, 43, 24)
    road(-30, -9, -24, 22)
    road(16, -17, 23, -5)
    road(52, -5, 58, 24)
    road(88, -4, 98, 79)
    safe_plaza(0, 0, "waxed_oxidized_copper")
    safe_plaza(40, 0, "cyan_glazed_terracotta[facing=north]")
    house(-8, -25, 8, -13)
    house(-40, -20, -26, -8, "mud_bricks", "spruce_planks")
    house(13, -29, 27, -16, "bricks")
    house(33, -19, 47, -8, "white_terracotta", "waxed_oxidized_copper")
    house(-41, 9, -27, 21, "cracked_stone_bricks")
    # Compact awnings and service counters remain within the fish-market safe circle.
    for cx in [35, 45]:
        for dx in [-2, 2]:
            for z in [-3, 3]:
                box(cx + dx, 65, z, cx + dx, 68, z, "spruce_fence")
        for x in range(cx - 2, cx + 3):
            box(x, 69, -3, x, 69, 3, "cyan_wool" if x % 2 else "white_wool")
        box(cx, 65, -2, cx, 65, 2, "spruce_planks")
    # Harbor canal and two footbridges.
    pad(61, -37, 77, 21, state="stone_bricks")
    box(64, 61, -35, 74, 64, 19, "air")
    box(64, 60, -35, 74, 60, 19, "clay")
    box(64, 61, -35, 74, 62, 19, "water[level=0]")
    for z in [-4, 12]:
        box(57, 64, z - 2, 91, 64, z + 2, "spruce_planks")
        for x in range(60, 91, 5):
            for dz in [-3, 3]:
                lamp(x, 65, z + dz)
    # Dockside cargo avoids interactive inventories and free equipment.
    for x, z in [(58, -18), (59, -24), (79, -19), (-20, 8), (-21, 16)]:
        pad(x, z, x + 3, z + 3, state="gravel")
        box(x, 65, z, x + 2, 67, z + 2, "spruce_planks")
        box(x, 66, z, x + 2, 66, z, "stripped_spruce_log[axis=x]")
    for x in [-19, 19, 53, 86]:
        for z in [-6, 7]:
            lamp(x, 65, z)
    label(0.5, 69, -7, "摸鱼矿港", "SPAWN · 圆环内安全区", "green", 1.3)
    label(40.5, 69, -6, "见好就收 · 鱼市", "/sell all   /shop   /cashout", "aqua", 1.1)
    label(40.5, 72, -8, "装备行", "升级消耗本局 🐟", "yellow", .8)
    label(0.5, 69, 11, "南行进入矿坑", "离开绿色圆环即可 PVP", "gold", .8)
    label(20.5, 69, 0, "← 出生    鱼市 →", "两座安全岛之间仍有风险", "yellow", .7)
    label(-33, 70, 20, "废弃工坊", "侧洞入口往南", "gray", .8)
    landmarks.extend([("spawn", (0, 65, 0)), ("market", (40, 65, 0))])


def quarry():
    for x in [0, 40]:
        ramp(x, 23, 0, 1, 22, 64, 57, 5)
        for dx in [-4, 4]:
            box(x + dx, 64, 22, x + dx, 71, 22, "stripped_spruce_log[axis=y]")
        box(x - 4, 72, 22, x + 4, 72, 22, "dark_oak_planks")
    ramp(-40, 86, 1, 0, 24, 57, 45)
    ramp(80, 102, -1, 0, 24, 57, 45)
    ramp(18, 50, 0, 1, 24, 45, 33)
    ramp(30, 136, 0, -1, 24, 45, 33)
    tunnel(-64, 72, -19, 78)
    ramp(-60, 46, 0, 1, 28, 64, 45, enclosed=True)
    road(-64, 19, -56, 46)
    road(-59, 18, -28, 23)
    tunnel(59, 110, 98, 116)
    ramp(94, 77, 0, 1, 36, 64, 45, enclosed=True)
    bridge(-43, 90, 83, 94, 57)
    bridge(20, 51, 24, 134, 45)
    # Clear bridge landings without opening the handrails along the spans.
    for x in [-43, -42, 82, 83]:
        box(x, 58, 91, x, 60, 93, "air")
    for z in [51, 52, 133, 134]:
        box(21, 46, z, 23, 48, z, "air")
    for x, z, floor in [(-23, 51, 57), (60, 53, 57), (-36, 119, 57), (76, 125, 57),
                         (-10, 65, 45), (53, 78, 45), (-16, 117, 45), (43, 129, 45),
                         (4, 87, 33), (36, 87, 33), (14, 105, 33), (40, 106, 33)]:
        box(x - 1, floor + 1, z - 1, x + 1, floor + 4, z + 1,
            "deepslate_tiles" if floor == 33 else "andesite")
        put(x, floor + 5, z, "lantern")
    # Short staggered walls break long sightlines on the bottom floor.
    for xa, za, xb, zb in [(0, 99, 8, 100), (29, 81, 38, 82), (25, 109, 26, 115)]:
        box(xa, 34, za, xb, 35, zb, "cobbled_deepslate")
    for x, z in [(6, 84), (38, 100), (11, 108), (34, 80)]:
        box(x, 34, z, x + 1, 37, z + 1, "amethyst_block")
        put(x, 38, z, "sea_lantern")
    for radius, floor in [(61, 57), (42, 45), (24, 33)]:
        for angle in range(5, 360, 35):
            x = round(20 + radius * math.cos(math.radians(angle)))
            z = round(92 + radius * math.sin(math.radians(angle)))
            if get(x, floor + 1, z) == "air" and get(x, floor, z) != "air":
                lamp(x, floor + 1, z, "polished_deepslate_wall" if floor == 33 else "spruce_fence")
    label(20, 73, 25, "裂潮矿场", "I 浅层 → II 中层 → III 深层", "gold", 1.4)
    label(-38, 62, 82, "II · 铸造层", "双坡道进出 / 侧洞可撤退", "yellow", .8)
    label(78, 62, 106, "II · 铸造层", "绕行侧洞可返回鱼市", "yellow", .8)
    label(18, 50, 54, "III · 晶脉层", "钻石 / 绿宝石 · 注意身后", "aqua", .8)
    label(20, 65, 92, "风井吊桥", "暴露路线 · 可以绕行", "white", .8)
    label(-59, 70, 46, "西侧旧矿道", "通往中层 / 可原路返回", "yellow", .8)
    label(94, 70, 77, "东侧排水道", "向北返回鱼市", "aqua", .8)
    landmarks.extend([("upper", (0, 58, 45)), ("middle_west", (-16, 46, 86)),
                      ("middle_east", (56, 46, 102)), ("deep_north", (18, 34, 74)),
                      ("deep_south", (30, 34, 112)), ("west_tunnel", (-54, 46, 75)),
                      ("east_tunnel", (85, 46, 113))])


def structures():
    # East-bank headframe and unloaded crane: landmark visible from all three tiers.
    pad(88, 46, 100, 62, state="polished_andesite")
    for x in [89, 98]:
        for z in [48, 60]:
            box(x, 65, z, x, 89, z, "dark_oak_log[axis=y]")
    for y in [70, 78, 86]:
        box(89, y, 48, 98, y, 48, "waxed_oxidized_copper")
        box(89, y, 60, 98, y, 60, "waxed_oxidized_copper")
    box(42, 88, 53, 100, 89, 55, "waxed_weathered_copper")
    box(44, 69, 54, 44, 87, 54, "iron_chain[axis=y]")
    box(42, 66, 52, 46, 68, 56, "stripped_spruce_log[axis=y]")
    # West overlook uses a broad external stair; the deck is reachable in survival.
    pad(-70, -4, -54, 12, state="stone_bricks")
    for x in [-69, -55]:
        for z in [-3, 11]:
            box(x, 65, z, x, 81, z, "spruce_log[axis=y]")
    box(-70, 81, -4, -54, 81, 12, "spruce_planks")
    for x in [-70, -54]:
        box(x, 82, -4, x, 82, 12, "spruce_fence[north=true,south=true]")
    for z in [-4, 12]:
        box(-70, 82, z, -54, 82, z, "spruce_fence[east=true,west=true]")
    # Descending south from the deck to the town-side footpath.
    ramp(-62, 12, 0, 1, 24, 81, 64, 5)
    box(-64, 82, 12, -60, 84, 12, "air")
    label(-62, 86, 4, "瞭望台", "矿港全景", "white", .8)
    landmarks.append(("overlook", (-62, 82, 4)))
    for x, z in [(-80,-37),(-63,-44),(-44,-40),(-18,-43),(10,-48),(37,-43),(88,-40),(110,-21),
                 (-83,34),(-80,69),(-78,114),(-59,151),(-31,161),(0,163),(44,161),(72,158),(108,142),
                 (112,107),(115,33),(-53,-25),(84,26)]:
        tree(x, z, rng.randint(9, 14))
    # Sparse pine copses, rock outcrops and a ruined perimeter establish the old mine setting.
    for _ in range(145):
        x, z = rng.randint(-85,116), rng.randint(-53,164)
        edge = min(x-X0,X1-x,z-Z0,Z1-z)
        if edge < 29 and math.hypot(x-20,z-92) > 72:
            tree(x,z,rng.randint(8,15))
    for x,z in [(-77,55),(-70,130),(-27,154),(66,151),(105,124),(102,6),(-50,-33),(44,-40)]:
        column=blocks[:,z-Z0,x-X0]
        floor=int(np.flatnonzero(column)[-1])+Y0
        if floor > 90:
            continue
        for dx in range(-3,4):
            for dz in range(-3,4):
                height=max(0,4-(abs(dx)+abs(dz))//2)
                box(x+dx,floor,z+dz,x+dx,floor+height,z+dz,"mossy_cobblestone" if (dx+dz)%4 else "andesite")
    for x in range(-47,55):
        if x%19 > 3:
            box(x,65,-35,x,66 if x%7 else 68,-35,"mossy_stone_bricks")
    # Ore-haul rails and timber stacks on the rim, leaving the circulation ring open.
    for x in range(-18,55):
        if get(x,58,40)=="air" and get(x,57,40)!="air":
            put(x,58,40,"rail[shape=east_west,waterlogged=false]")
    for x,z in [(-26,48),(65,61),(-33,134),(64,139)]:
        floor=57
        for dz in range(3):
            box(x,floor+1,z+dz,x+5,floor+1,z+dz,"spruce_log[axis=x]")
        box(x+1,floor+2,z+1,x+4,floor+2,z+1,"spruce_log[axis=x]")
    # Sealed lobby high above the map, with a small viewing window.
    box(-4, 299, -4, 4, 304, 4, "tinted_glass")
    box(-3, 300, -3, 3, 303, 3, "air")
    box(-4, 299, -4, 4, 299, 4, "smooth_quartz")
    for x in [-3, 3]:
        for z in [-3, 3]:
            put(x, 303, z, "sea_lantern")
    label(.5, 302, -2.5, "摸鱼矿港", "在网页拿码后输入 /login 登录码", "aqua", .5)


def ores():
    counts = Counter()
    assignments = {
        57: [("coal_ore", 96), ("copper_ore", 48), ("iron_ore", 64)],
        45: [("redstone_ore", 28), ("lapis_ore", 20), ("gold_ore", 16), ("iron_ore", 24)],
        33: [("deepslate_diamond_ore", 8), ("deepslate_emerald_ore", 12), ("deepslate_gold_ore", 12)],
    }
    natural = {"stone", "deepslate", "tuff", "andesite", "cobbled_deepslate"}
    for floor, entries in assignments.items():
        candidates = []
        for z in range(28, 157):
            for x in range(-48, 89):
                for y in [floor + 1, floor + 2]:
                    if get(x, y, z) not in natural:
                        continue
                    for dx, dz in [(1,0),(-1,0),(0,1),(0,-1)]:
                        if (get(x+dx, floor+1, z+dz) == "air" and get(x+dx, floor+2, z+dz) == "air"
                                and get(x+dx, floor, z+dz) not in ["air", "water[level=0]"]):
                            candidates.append((x,y,z)); break
        rng.shuffle(candidates)
        assert len(candidates) >= sum(n for _,n in entries), (floor, len(candidates))
        offset = 0
        for material, count in entries:
            for x,y,z in candidates[offset:offset+count]:
                put(x,y,z,material)
                counts[material] += 1
            offset += count
    return dict(counts)


def path_checks():
    solid = np.ones(len(states), dtype=bool)
    safe_floor = np.ones(len(states), dtype=bool)
    for i, state in enumerate(states):
        name = state.split("[")[0]
        if name in ["air", "rail", "torch", "wall_torch"]:
            solid[i] = False
        if not solid[i] or name in ["water", "lava", "barrier", "campfire"] or any(s in name for s in ["fence", "wall", "lantern", "chain"]):
            safe_floor[i] = False
    occupied = solid[blocks]
    viable = safe_floor[blocks[:-2]] & ~occupied[1:-1] & ~occupied[2:]
    start = (0,65,0)
    def walkable(p):
        x,y,z = p
        return X0 < x < X1 and Z0 < z < Z1 and Y0+1 <= y < Y1-1 and bool(viable[y-Y0-1,z-Z0,x-X0])
    assert walkable(start)
    distances = {start:0}
    queue = deque([start])
    while queue:
        x,y,z = queue.popleft()
        for dx,dz in [(1,0),(-1,0),(0,1),(0,-1)]:
            for dy in [0,1,-1]:
                p=(x+dx,y+dy,z+dz)
                if p not in distances and walkable(p):
                    distances[p]=distances[(x,y,z)]+1
                    queue.append(p)
    results = {}
    for name,p in landmarks:
        candidates=[(distances[q],q) for dx in range(-2,3) for dz in range(-2,3)
                    if (q:=(p[0]+dx,p[1],p[2]+dz)) in distances]
        assert candidates, f"Unreachable landmark: {name} {p}"
        length,actual=min(candidates)
        results[name]={"position":list(actual),"walking_steps_from_spawn":length}
    ore_ids=[i for i,state in enumerate(states) if state.split("[")[0].endswith("_ore")]
    accessible=0
    for iy,iz,ix in np.argwhere(np.isin(blocks,ore_ids)):
        x,y,z=int(ix)+X0,int(iy)+Y0,int(iz)+Z0
        reachable=any((x+dx,y+dy,z+dz) in distances for dx,dz in [(1,0),(-1,0),(0,1),(0,-1)] for dy in [-1,0])
        assert reachable, f"Ore has no reachable mining position: {(x,y,z)}"
        accessible+=1
    results["accessible_ore_blocks"] = accessible
    results["reachable_standing_positions"] = len(distances)
    return results


def palette_entry(state):
    name, _, suffix = state.partition("[")
    value = nbt.Compound({"Name": nbt.String("minecraft:"+name)})
    if suffix:
        value["Properties"] = nbt.Compound({k:nbt.String(v) for k,v in (p.split("=",1) for p in suffix.rstrip("]").split(","))})
    return value


def packed(values, bits):
    per = 64 // bits
    result = []
    flat = values.reshape(-1)
    for start in range(0,len(flat),per):
        word = 0
        for i,value in enumerate(flat[start:start+per]):
            word |= int(value) << (i*bits)
        result.append(word if word < 1<<63 else word-(1<<64))
    return nbt.LongArray(result)


def chunk(cx, cz):
    sections=[]
    for sy in range(-4,20):
        data=blocks[sy*16-Y0:sy*16-Y0+16,cz*16-Z0:cz*16-Z0+16,cx*16-X0:cx*16-X0+16]
        unique, inverse=np.unique(data,return_inverse=True)
        block_states=nbt.Compound({"palette":nbt.List[nbt.Compound]([palette_entry(states[int(i)]) for i in unique])})
        if len(unique)>1:
            block_states["data"]=packed(inverse,max(4,(len(unique)-1).bit_length()))
        sections.append(nbt.Compound({"Y":nbt.Byte(sy),"block_states":block_states,
            "biomes":nbt.Compound({"palette":nbt.List[nbt.String](["minecraft:taiga"])})}))
    return nbt.File({"DataVersion":nbt.Int(4671),"xPos":nbt.Int(cx),"zPos":nbt.Int(cz),"yPos":nbt.Int(-4),
        "Status":nbt.String("minecraft:full"),"isLightOn":nbt.Byte(0),"LastUpdate":nbt.Long(0),
        "InhabitedTime":nbt.Long(0),"sections":nbt.List[nbt.Compound](sections),
        "block_entities":nbt.List[nbt.Compound](),"block_ticks":nbt.List[nbt.Compound](),
        "fluid_ticks":nbt.List[nbt.Compound](),"PostProcessing":nbt.List[nbt.List[nbt.Short]]([[] for _ in range(24)]),
        "structures":nbt.Compound({"References":nbt.Compound(),"starts":nbt.Compound()}),
        "Heightmaps":nbt.Compound()})


def entity_record(item, number):
    raw=uuid.uuid5(uuid.NAMESPACE_DNS,f"moyu-prod-v1-label-{number}").bytes
    return nbt.Compound({"id":nbt.String("minecraft:text_display"),
        "UUID":nbt.IntArray(struct.unpack(">4i",raw)),
        "Pos":nbt.List[nbt.Double]([item["x"],item["y"],item["z"]]),
        "Motion":nbt.List[nbt.Double]([0,0,0]),"Rotation":nbt.List[nbt.Float]([0,0]),
        "Tags":nbt.List[nbt.String](["moyu_prod_label"]),"Invulnerable":nbt.Byte(1),
        "NoGravity":nbt.Byte(1),"billboard":nbt.String("center"),"alignment":nbt.String("center"),
        "view_range":nbt.Float(1.5),"line_width":nbt.Int(280),"text_opacity":nbt.Byte(-1),
        "background":nbt.Int(1073741824),"default_background":nbt.Byte(0),"shadow":nbt.Byte(1),
        "brightness":nbt.Compound({"sky":nbt.Int(15),"block":nbt.Int(15)}),
        "transformation":nbt.Compound({"translation":nbt.List[nbt.Float]([0,0,0]),
            "scale":nbt.List[nbt.Float]([item["scale"]]*3),
            "left_rotation":nbt.List[nbt.Float]([0,0,0,1]),"right_rotation":nbt.List[nbt.Float]([0,0,0,1])}),
        "text":nbt.Compound({"text":nbt.String(item["title"]+"\n"+item["detail"]),
                            "color":nbt.String(item["color"])})})


def region_write(folder, records):
    folder.mkdir(parents=True,exist_ok=True)
    regions={}
    for (cx,cz),record in records:
        regions.setdefault((cx//32,cz//32),[]).append((cx,cz,record))
    for (rx,rz),entries in regions.items():
        header=bytearray(8192); payload=bytearray(); sector=2
        for cx,cz,record in entries:
            stream=io.BytesIO(); record.write(stream)
            compressed=zlib.compress(stream.getvalue(),6)
            chunk_bytes=struct.pack(">I",len(compressed)+1)+b"\x02"+compressed
            count=math.ceil(len(chunk_bytes)/4096)
            assert count<256
            index=(cx%32)+(cz%32)*32
            header[index*4:index*4+4]=struct.pack(">I",sector<<8|count)
            header[4096+index*4:4100+index*4]=struct.pack(">I",int(time.time()))
            payload.extend(chunk_bytes); payload.extend(b"\0"*(count*4096-len(chunk_bytes)))
            sector+=count
        (folder/f"r.{rx}.{rz}.mca").write_bytes(header+payload)


def write_world():
    WORLD.mkdir(parents=True,exist_ok=False)
    template=HERE/"template-level.dat"
    level=nbt.load(template); data=level["Data"]
    data["LevelName"]=nbt.String("Moyu Quarry - PROD v1")
    data["GameType"]=nbt.Int(0); data["allowCommands"]=nbt.Byte(0)
    data["LastPlayed"]=nbt.Long(int(time.time()*1000)); data["DayTime"]=nbt.Long(4500)
    data["spawn"]=nbt.Compound({"pos":nbt.IntArray([0,65,0]),"pitch":nbt.Float(0),"yaw":nbt.Float(0),"dimension":nbt.String("minecraft:overworld")})
    data["BorderCenterX"]=nbt.Double(16); data["BorderCenterZ"]=nbt.Double(56)
    data["BorderSize"]=nbt.Double(220); data["BorderSizeLerpTarget"]=nbt.Double(220)
    data["BorderSizeLerpTime"]=nbt.Long(0); data["BorderWarningBlocks"]=nbt.Double(2)
    data["WorldGenSettings"]["seed"]=nbt.Long(SEED)
    data["game_rules"]["minecraft:respawn_radius"]=nbt.Int(0)
    data["game_rules"]["minecraft:advance_time"]=nbt.Byte(0)
    data["game_rules"]["minecraft:spawn_mobs"]=nbt.Byte(0)
    for key in ["Player","Bukkit.Version","ServerBrands","paperSpawnDimension"]:
        data.pop(key,None)
    level.save(WORLD/"level.dat")
    print("Writing 210 terrain chunks",flush=True)
    region_write(WORLD/"region",(((cx,cz),chunk(cx,cz)) for cz in range(Z0//16,(Z1+1)//16) for cx in range(X0//16,(X1+1)//16)))
    entities={}
    for index,item in enumerate(labels):
        coord=(math.floor(item["x"])//16,math.floor(item["z"])//16)
        entities.setdefault(coord,[]).append(entity_record(item,index))
    region_write(WORLD/"entities",((coord,nbt.File({"DataVersion":nbt.Int(4671),"Position":nbt.IntArray(coord),
                        "Entities":nbt.List[nbt.Compound](items)})) for coord,items in entities.items()))
    resource=HERE/"moyu-emoji-plus-2.0-mc1.21.11.zip"
    shutil.copy2(resource,WORLD/"resources.zip")


COLORS={"air":"#0c1821","stone":"#777b7e","andesite":"#929999","tuff":"#6b7467","deepslate":"#414952",
    "cobbled_deepslate":"#4e565b","deepslate_tiles":"#37454d","grass_block":"#63804d","dirt":"#775b42",
    "coarse_dirt":"#816c50","gravel":"#9b9589","spruce_planks":"#997143","dark_oak_planks":"#4e392d",
    "spruce_log":"#60462e","stripped_spruce_log":"#a18258","stone_bricks":"#8a9192","polished_andesite":"#969f9f",
    "smooth_stone":"#b0b7b8","calcite":"#dddac9","smooth_quartz":"#ddd9c9","waxed_oxidized_copper":"#429384",
    "waxed_weathered_copper":"#65958a","cyan_glazed_terracotta":"#258891","cyan_wool":"#25808a","white_wool":"#e3e4d7",
    "white_terracotta":"#c3a18c","bricks":"#986c5c","mud_bricks":"#947253","cracked_stone_bricks":"#737b75",
    "spruce_leaves":"#37594b","water":"#377786","clay":"#74888d","amethyst_block":"#9d7eb5","sea_lantern":"#bce3d7",
    "lantern":"#f3bd62","campfire":"#f5b35b","coal_ore":"#5b5e5f","iron_ore":"#ae9581","copper_ore":"#bc936e",
    "gold_ore":"#c6b15b","lapis_ore":"#4d74aa","redstone_ore":"#a65c50","deepslate_diamond_ore":"#60c1ba",
    "deepslate_emerald_ore":"#49b38e","deepslate_gold_ore":"#a89350","mossy_cobblestone":"#687c5c","mossy_stone_bricks":"#71816c"}


def rgb(state):
    name=state.split("[")[0]
    value=COLORS.get(name)
    if value is None:
        value=COLORS.get(name.replace("_stairs","_bricks"),"#75664e")
    return tuple(int(value[i:i+2],16) for i in [1,3,5])


def render():
    # These views are rendered directly from the generated blocks, not concept art.
    visible=blocks[:160-Y0].copy()
    for i,state in enumerate(states):
        if state.split("[")[0] in ["barrier","iron_chain","tinted_glass"]:
            visible[visible==i]=0
    tops=visible.shape[0]-1-np.argmax(visible[::-1]!=0,axis=0)
    zz,xx=np.indices(tops.shape)
    topids=visible[tops,zz,xx]
    palette=np.array([rgb(s) for s in states],dtype=np.uint8)
    image=palette[topids].astype(float)
    slope=np.clip((np.roll(tops,1,0).astype(float)-tops)*.06,-.3,.3)
    image*=np.clip(.85+slope+(tops+Y0-33)/180,.45,1.15)[:,:,None]
    overview=Image.fromarray(np.clip(image,0,255).astype(np.uint8)).resize((896,960),Image.Resampling.NEAREST)
    canvas=Image.new("RGB",(1160,1100),"#101e25"); canvas.paste(overview,(36,94))
    draw=ImageDraw.Draw(canvas)
    font=ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf",18)
    title=ImageFont.truetype("C:/Windows/Fonts/seguisb.ttf",32)
    draw.text((36,24),"MOYU QUARRY / PROD v1",font=title,fill="#e3dfcc")
    draw.text((36,65),"Java 1.21.11  |  Block-derived map  |  North is up",font=font,fill="#99b0b4")
    markers=[("01",0,0,"SPAWN"),("02",40,0,"FISH MARKET"),("03",0,45,"UPPER RIM"),
             ("04",-16,86,"MID GALLERY"),("05",18,100,"DEEP VEINS"),("06",-60,74,"WEST ADIT"),
             ("07",94,113,"EAST DRAIN"),("08",-62,4,"LOOKOUT")]
    for index,(number,x,z,name) in enumerate(markers):
        px=36+(x-X0)*4; pz=94+(z-Z0)*4
        draw.ellipse((px-13,pz-13,px+13,pz+13),fill="#14262d",outline="#e6c38c",width=2)
        draw.text((px,pz),number,font=font,fill="#f4e7ca",anchor="mm")
        draw.text((950,120+index*65),number+" /",font=font,fill="#d7b16a")
        draw.text((950,145+index*65),name,font=font,fill="#c9d5d2")
    draw.text((950,710),"3 mine tiers",font=font,fill="#c9d5d2")
    draw.text((950,745),"2 exit routes",font=font,fill="#c9d5d2")
    draw.text((950,780),"2 crossings",font=font,fill="#c9d5d2")
    draw.text((950,860),"SAFE RADIUS",font=font,fill="#d7b16a")
    draw.text((950,891),"9 blocks",font=font,fill="#c9d5d2")
    draw.text((36,1065),"Authoring preview - generated from saved block layout, not an in-game screenshot",font=font,fill="#91a4a6")
    canvas.save(HERE/"overview.png")
    overview.resize((64,64),Image.Resampling.LANCZOS).save(WORLD/"icon.png")
    np.savez_compressed(HERE/"layout.npz",blocks=blocks,states=np.array(states))


def main():
    if WORLD.exists():
        raise FileExistsError("World already exists; preserve it before rebuilding")
    print("Building quarry terrain and harbor",flush=True)
    terrain(); town(); quarry(); structures()
    ore_counts=ores()
    with zipfile.ZipFile(ROOT/"local/minecraft-client/versions/1.21.11/1.21.11.jar") as client:
        registered=set(client.namelist())
        for state in states:
            name=state.split("[")[0]
            assert name=="air" or f"assets/minecraft/blockstates/{name}.json" in registered, name
    print("Checking walking routes",flush=True)
    paths=path_checks()
    write_world(); render()
    manifest={"name":"Moyu Quarry / PROD v1","seed":SEED,"minecraft":"1.21.11","data_version":4671,
        "bounds":{"x":[X0,X1],"z":[Z0,Z1]},"chunks":210,"block_states":len(states),"labels":len(labels),
        "ore_counts":ore_counts,"routes":paths,"spawn":[.5,65,.5],"sell":[40.5,65,.5],
        "limbo":[.5,300,.5],"safe_radius":9,"tier_floor_heights":[57,45,33]}
    (HERE/"manifest.json").write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding="utf-8")
    print(json.dumps(manifest,ensure_ascii=True,indent=2),flush=True)


if __name__=="__main__":
    main()

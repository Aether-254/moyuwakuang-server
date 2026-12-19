"""Build a Nether foundry, an independently placed gate, and Java Anvil data."""

import hashlib
import io
import json
import math
import random
import struct
import sys
import time
import uuid
import zipfile
from collections import Counter, deque
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT / "local/map-tools/deps"))
sys.path.insert(0, str(ROOT / "maps/prod-v1"))
import nbtlib as nbt
import numpy as np
from build_map import palette_entry, packed, region_write, entity_record
from java_nbt import install

install()
X0, X1, Z0, Z1 = -96, 95, -48, 159
blocks = np.zeros((256, Z1-Z0+1, X1-X0+1), dtype=np.uint16)
states = ["air"]
ids = {"air": 0}
rng = random.Random(202611071)
labels = []
ORE_NAMES = {"nether_quartz_ore", "nether_gold_ore", "ancient_debris"}
PORTAL = "nether_portal[axis=x]"


def bid(state):
    if state not in ids:
        ids[state] = len(states)
        states.append(state)
    return ids[state]


def put(x, y, z, state):
    if X0 <= x <= X1 and Z0 <= z <= Z1 and 0 <= y < 256:
        blocks[y, z-Z0, x-X0] = bid(state)


def get(x, y, z):
    if not (X0 <= x <= X1 and Z0 <= z <= Z1 and 0 <= y < 256):
        return "barrier"
    return states[int(blocks[y, z-Z0, x-X0])]


def box(xa, ya, za, xb, yb, zb, state):
    xa, xb = sorted((xa, xb)); ya, yb = sorted((ya, yb)); za, zb = sorted((za, zb))
    xa, xb = max(X0, xa), min(X1, xb)
    za, zb = max(Z0, za), min(Z1, zb)
    ya, yb = max(0, ya), min(255, yb)
    if xa <= xb and za <= zb and ya <= yb:
        blocks[ya:yb+1, za-Z0:zb-Z0+1, xa-X0:xb-X0+1] = bid(state)


def label(x, y, z, title, detail, color="gold", scale=1):
    labels.append(dict(x=x, y=y, z=z, title=title, detail=detail, color=color, scale=scale))


def floor_patch(xa, za, xb, zb, y, material="polished_blackstone_bricks", head=6):
    box(xa, y-2, za, xb, y-1, zb, "blackstone")
    box(xa, y, za, xb, y, zb, material)
    box(xa, y+1, za, xb, y+head, zb, "air")


def lamp(x, y, z, soul=False):
    put(x, y, z, "polished_blackstone_bricks")
    put(x, y+1, z, "polished_blackstone_wall")
    put(x, y+2, z, "soul_lantern[hanging=false,waterlogged=false]" if soul else "lantern[hanging=false,waterlogged=false]")


def ramp(x, z, dx, dz, length, top, bottom, width=5, enclosed=False):
    facing = {(-1,0):"east", (1,0):"west", (0,-1):"south", (0,1):"north"}[(dx,dz)]
    for i in range(length+1):
        y = top - (i*(top-bottom)//length)
        px, pz = x+dx*i, z+dz*i
        for k in range(-width//2+1, width//2+1):
            qx, qz = px+dz*k, pz+dx*k
            box(qx, y-3, qz, qx, y-1, qz, "blackstone")
            mat = "polished_blackstone_bricks"
            if 0 < i < length and (i*(top-bottom)//length) != ((i-1)*(top-bottom)//length):
                mat = f"polished_blackstone_brick_stairs[facing={facing},half=bottom,shape=straight,waterlogged=false]"
            put(qx, y, qz, mat)
            box(qx, y+1, qz, qx, y+(5 if enclosed else 15), qz, "air")
            if enclosed:
                put(qx, y+6, qz, "polished_basalt[axis=y]")
        if i % 10 == 0:
            for side in [-width//2-1, width//2+2]:
                lamp(px+dz*side, y+1, pz+dx*side, soul=x>0)


def terrain():
    box(X0, 0, Z0, X1, 0, Z1, "bedrock")
    box(X0, 1, Z0, X1, 63, Z1, "netherrack")
    for z in range(Z0, Z1+1):
        for x in range(X0, X1+1):
            outer = (x/68)**2+((z-86)/65)**2
            middle = (x/47)**2+((z-86)/46)**2
            deep = (x/29)**2+((z-86)/28)**2
            y = 64
            if outer < 1: y = 56
            if middle < 1: y = 44
            if deep < 1: y = 32
            if outer >= 1 and (abs(x)>82 or z>148 or z<-29):
                y = 68+int(5*math.sin(x*.17)+4*math.cos(z*.15))+rng.randrange(0,5)
            box(x, 1, z, x, y, z, "netherrack")
            box(x, y+1, z, x, 110, z, "air")
            if y == 64:
                mat = "crimson_nylium" if x<0 else "warped_nylium"
                if abs(x)<24 or z<-20: mat = "blackstone"
            elif y == 56:
                mat = rng.choice(["netherrack"]*5+["blackstone","basalt[axis=y]"])
            elif y == 44:
                mat = rng.choice(["blackstone"]*5+["basalt[axis=y]","netherrack"])
            else:
                mat = rng.choice(["polished_basalt[axis=y]"]*5+["blackstone","soul_soil"])
            put(x,y,z,mat)
            # Low glowing strata keep all three galleries legible underground.
            if y in [32,44,56] and (x*13+z*7)%83 == 0:
                put(x,y,z,"shroomlight")
    box(X0, 115, Z0, X1, 126, Z1, "netherrack")
    box(X0, 127, Z0, X1, 127, Z1, "bedrock")
    for _ in range(110):
        x, z = rng.randrange(-91,91), rng.randrange(-43,155)
        length = rng.randrange(3,12)
        box(x-1,115-length,z-1,x+1,115,z+1,"basalt[axis=y]")
        put(x,114-length,z,"glowstone" if rng.random()<.22 else "pointed_dripstone[vertical_direction=down,thickness=tip,waterlogged=false]")
    # A protected perimeter avoids leaving the authored arena through unbuilt terrain.
    for x in [X0,X1]: box(x,1,Z0,x,126,Z1,"barrier")
    for z in [Z0,Z1]: box(X0,1,z,X1,126,z,"barrier")
    for z in range(62,113):
        cx = round(4*math.sin((z-62)/9))
        for x in range(cx-3,cx+4):
            box(x,29,z,x,110,z,"air")
            put(x,28,z,"blackstone")
            put(x,29,z,"lava[level=0]")
            put(x,30,z,"lava[level=0]")
    # Two contained lava curtains, with stone-lined reservoirs.
    for x,z in [(-54,119),(56,116)]:
        box(x-3,48,z-2,x+3,70,z+2,"blackstone")
        box(x-2,49,z-1,x+2,66,z+1,"lava[level=0]")
        box(x-3,49,z-2,x+3,66,z-2,"orange_stained_glass")


def gate():
    """Return local YZX blocks; region origin is the northwest bottom corner."""
    g = np.zeros((34,23,37),dtype=np.uint16)
    def gb(xa,ya,za,xb,yb,zb,state):
        # Geometry coordinates: x -18..18, y 62..95, z -10..12.
        assert -18<=xa<=xb<=18 and 62<=ya<=yb<=95 and -10<=za<=zb<=12
        g[ya-62:yb-61,za+10:zb+11,xa+18:xb+19] = bid(state)
    gb(-18,62,-10,18,63,12,"polished_blackstone_bricks")
    gb(-18,64,-10,18,64,12,"polished_blackstone")
    for x in range(-18,19):
        for z in [-10,12]: gb(x,64,z,x,64,z,"chiseled_polished_blackstone")
    for x in [-18,18]: gb(x,64,-10,x,64,12,"chiseled_polished_blackstone")
    for x in [-7,7]:
        gb(x,64,-9,x,64,11,"gold_block")
    for z in range(-8,12,4):
        gb(-6,64,z,6,64,z,"smooth_quartz")
    for side in [-1,1]:
        cx = side*13
        gb(cx-4,65,-5,cx+4,67,5,"polished_blackstone_bricks")
        gb(cx-3,68,-4,cx+3,85,4,"polished_blackstone_bricks")
        gb(cx-2,68,-3,cx+2,84,3,"air")
        for x in [cx-3,cx+3]:
            for z in [-4,4]: gb(x,68,z,x,87,z,"polished_basalt[axis=y]")
        for y in [69,77,85]:
            gb(cx-4,y,-5,cx+4,y,5,"smooth_quartz")
            if y < 85: gb(cx-2,y,-3,cx+2,y,3,"air")
        for z in [-4,4]:
            gb(cx-1,71,z,cx+1,75,z,"cyan_stained_glass" if side>0 else "red_stained_glass")
            gb(cx-1,79,z,cx+1,83,z,"cyan_stained_glass" if side>0 else "red_stained_glass")
        for y in [72,80]: gb(cx,y,0,cx,y,0,"shroomlight")
        gb(cx-3,86,-4,cx+3,87,4,"polished_blackstone_bricks")
        for y,r in [(88,3),(89,2),(90,2),(91,1),(92,1)]:
            gb(cx-r,y,-r,cx+r,y,r,"polished_blackstone_bricks")
        gb(cx,93,0,cx,94,0,"gold_block")
        gb(cx,95,0,cx,95,0,"soul_lantern[hanging=false,waterlogged=false]")
        # Side buttresses and suspended lights.
        for z in [-8,8]:
            gb(cx-2,65,z-1,cx+2,66,z+1,"smooth_quartz")
            gb(cx,67,z,cx,72,z,"polished_basalt[axis=y]")
            gb(cx-1,73,z,cx+1,73,z,"gold_block")
            gb(cx,74,z,cx,74,z,"soul_lantern[hanging=false,waterlogged=false]")
    # The inner frame remains ordinary obsidian so vanilla portal ignition works.
    gb(-6,65,-1,-6,78,1,"chiseled_polished_blackstone")
    gb(6,65,-1,6,78,1,"chiseled_polished_blackstone")
    gb(-5,64,0,5,64,0,"obsidian")
    gb(-5,78,0,5,78,0,"obsidian")
    gb(-5,65,0,-5,77,0,"obsidian")
    gb(5,65,0,5,77,0,"obsidian")
    gb(-4,65,0,4,77,0,PORTAL)
    gb(-8,79,-2,8,80,2,"polished_blackstone_bricks")
    gb(-8,81,-2,8,81,2,"smooth_quartz")
    for y,r in [(82,7),(83,6),(84,5),(85,4),(86,3),(87,2),(88,1)]:
        gb(-r,y,-1,r,y,1,"polished_blackstone_bricks")
        gb(-r,y,2,r,y,2,"gold_block" if y%2==0 else "chiseled_polished_blackstone")
    gb(0,89,0,0,90,0,"gold_block")
    gb(0,91,0,0,91,0,"soul_lantern[hanging=false,waterlogged=false]")
    for x in [-8,8]:
        gb(x,65,5,x,71,5,"polished_basalt[axis=y]")
        gb(x,72,4,x,72,7,"polished_blackstone_bricks")
        gb(x,69,7,x,71,7,"iron_chain[axis=y,waterlogged=false]")
        gb(x,68,7,x,68,7,"lantern[hanging=true,waterlogged=false]")
    return g


def buildings(g):
    floor_patch(-28,-25,28,20,64,head=45)
    for x in [-23,23]:
        box(x,64,-23,x,64,18,"gold_block")
        for z in [-21,-10,2,15]: lamp(x,65,z,soul=x>0)
    blocks[62:96,-15-Z0:8-Z0,-18-X0:19-X0] = g
    floor_patch(-79,-6,79,-1,64,head=8)
    # Keep the gate's rear apron connected; the long road crosses behind its frame.
    blocks[62:96,-15-Z0:8-Z0,-18-X0:19-X0] = g
    floor_patch(-9,8,9,27,64,"polished_blackstone_bricks",head=35)
    for x in [-10,10]:
        box(x,65,10,x,65,23,"polished_blackstone_wall")
    for x in [-15,15]:
        floor_patch(x-3,18,x+3,21,64,head=20)
        ramp(x,21,0,1,22,64,56)
    for side in [-1,1]:
        ramp(side*63,70,-side,0,24,56,44)
        ramp(side*76,-3,0,1,40,64,44,enclosed=True)
        floor_patch(side*76-2,37,side*76+2,107,44,head=5)
        box(side*76-2,50,37,side*76+2,50,107,"polished_blackstone_bricks")
        floor_patch(min(side*76,side*35),103,max(side*76,side*35),107,44,head=5)
        for z in range(44,104,12):
            put(side*76,49,z,"soul_lantern[hanging=true,waterlogged=false]")
        # Open ribs and suspended chains visually identify the side galleries.
        for z in [49,70,127]:
            x=side*57
            box(x-1,57,z-1,x+1,75,z+1,"polished_basalt[axis=y]")
            box(x-4,76,z,x+4,77,z,"polished_blackstone_bricks")
            box(x,78,z,x,82,z,"iron_chain[axis=y,waterlogged=false]")
            put(x,83,z,"shroomlight")
    for z,y,extent,mat in [(86,44,47,"crimson_planks"),(112,56,62,"warped_planks"),(94,32,27,"polished_blackstone_bricks")]:
        box(-extent,y-1,z-2,extent,y-1,z+2,"blackstone")
        box(-extent,y,z-2,extent,y,z+2,mat)
        box(-extent,y+1,z-2,extent,y+4,z+2,"air")
        for zz in [z-3,z+3]:
            box(-extent,y,zz,extent,y,zz,"polished_blackstone_bricks")
            box(-extent+3,y+1,zz,extent-3,y+1,zz,"polished_blackstone_wall")
        for x in range(-extent+5,extent-4,14):
            for zz in [z-3,z+3]: lamp(x,y+1,zz,soul=z==112)
    ramp(-17,54,0,1,24,44,32)
    ramp(17,117,0,-1,24,44,32)
    # Two working-height furnaces flank a broad return plaza, without inventories.
    for x in [-35,35]:
        floor_patch(x-6,5,x+6,17,64,"polished_blackstone_bricks",head=25)
        box(x-4,65,6,x+4,72,12,"cracked_polished_blackstone_bricks")
        box(x-2,66,12,x+2,69,12,"orange_stained_glass")
        box(x-2,66,11,x+2,69,11,"shroomlight")
        box(x-3,73,7,x+3,74,11,"polished_basalt[axis=y]")
        box(x-1,75,8,x+1,87,10,"polished_blackstone_bricks")
        for z in [7,11]: box(x-3,71,z,x+3,71,z,"gold_block")
    label(0.5,82,-2.5,"玄炉矿域 · 归港之门","穿过此门返回主世界",color="gold",scale=1.1)
    label(0.5,68,18.5,"三层矿场 / 双侧回廊","红侧石英 · 青侧金脉 · 深层残骸",color="yellow")
    label(-39.5,60,52.5,"I · 赤岩采场","石英与金矿 / 向下探索",color="red")
    label(38.5,48,70.5,"II · 玄石环廊","横桥交火点 / 两侧可撤离",color="aqua")
    label(-17.5,36,76.5,"III · 熔心深井","远古残骸 / 熔岩危险",color="gold")
    label(-75.5,48,101.5,"西侧回廊 → 门厅","沿灯带北行上坡",color="red")
    label(76.5,48,101.5,"东侧回廊 → 门厅","沿灯带北行上坡",color="aqua")
    label(0.5,61,112.5,"青铜高桥","上层横穿 / 另有中层与井底桥",color="aqua")


def vegetation():
    for side in [-1,1]:
        for x,z in [(side*48,-13),(side*63,15),(side*44,29),(side*82,124),(side*57,142)]:
            if get(x,64,z) not in ["crimson_nylium","warped_nylium"]: continue
            h=rng.randint(6,10)
            stem="crimson_stem[axis=y]" if side<0 else "warped_stem[axis=y]"
            crown="nether_wart_block" if side<0 else "warped_wart_block"
            box(x,65,z,x,64+h,z,stem)
            for y,r in [(64+h,3),(65+h,3),(66+h,2)]:
                box(x-r,y,z-r,x+r,y,z+r,crown)
            for dx,dz in [(-2,0),(2,0),(0,-2),(0,2)]: put(x+dx,63+h,z+dz,"shroomlight")


def standable(x,y,z):
    def free(s): return s in ["air",PORTAL,"crimson_roots","warped_roots"]
    below=get(x,y-1,z)
    bad=["air","lava","magma_block","fire","soul_fire","barrier","nether_portal","iron_chain"]
    return free(get(x,y,z)) and free(get(x,y+1,z)) and below.split("[")[0] not in bad and "wall" not in below and "lantern" not in below


def walk_routes():
    start=(0,65,4)
    assert standable(*start), start
    distance={start:0}; queue=deque([start])
    while queue:
        x,y,z=queue.popleft()
        for dx,dz in [(1,0),(-1,0),(0,1),(0,-1)]:
            for dy in [0,1,-1]:
                q=(x+dx,y+dy,z+dz)
                if q not in distance and standable(*q):
                    distance[q]=distance[(x,y,z)]+1; queue.append(q)
                    break
    waypoints={"upper_west":(-39,57,52),"middle_east":(38,45,70),
               "deep_west":(-17,33,78),"west_return":(-76,45,103),
               "east_return":(76,45,103),"upper_bridge":(0,57,112),
               "middle_bridge":(0,45,86),"lower_bridge":(0,33,94)}
    result={}
    for name,p in waypoints.items():
        if p not in distance:
            nearby=[q for q in distance if abs(q[0]-p[0])+abs(q[1]-p[1])+abs(q[2]-p[2])<=3]
            assert nearby, f"Unreachable {name}: {p} ({get(*p)})"
            p=min(nearby,key=lambda q:sum(abs(a-b) for a,b in zip(p,q)))
        result[name]={"feet":p,"walking_steps":distance[p]}
    return distance,result


def ores(reachable):
    counts=Counter()
    for material,amount,heights in [("nether_quartz_ore",104,[56,44]),("nether_gold_ore",72,[56,44,32]),("ancient_debris",6,[32])]:
        candidates=[]
        for x,y,z in reachable:
            if y-1 not in heights or not (-65<x<65 and 35<z<144): continue
            if get(x,y-1,z) not in ["netherrack","blackstone","basalt[axis=y]","polished_basalt[axis=y]","soul_soil"]: continue
            if not any((x+dx,y,z+dz) in reachable for dx,dz in [(1,0),(-1,0),(0,1),(0,-1)]): continue
            candidates.append((x,y-1,z))
        rng.shuffle(candidates)
        assert len(candidates)>=amount
        for x,y,z in candidates[:amount]: put(x,y,z,material); counts[material]+=1
    return dict(counts)


def chunk(cx,cz):
    sections=[]
    for sy in range(16):
        data=blocks[sy*16:sy*16+16,cz*16-Z0:cz*16-Z0+16,cx*16-X0:cx*16-X0+16]
        unique,inverse=np.unique(data,return_inverse=True)
        value=nbt.Compound({"palette":nbt.List[nbt.Compound]([palette_entry(states[int(i)]) for i in unique])})
        if len(unique)>1: value["data"]=packed(inverse,max(4,(len(unique)-1).bit_length()))
        biome="crimson_forest" if cx<0 else "warped_forest"
        if cz>=3: biome="nether_wastes" if abs(cx)>2 else "basalt_deltas"
        sections.append(nbt.Compound({"Y":nbt.Byte(sy),"block_states":value,
            "biomes":nbt.Compound({"palette":nbt.List[nbt.String](["minecraft:"+biome])})}))
    return nbt.File({"DataVersion":nbt.Int(4671),"xPos":nbt.Int(cx),"zPos":nbt.Int(cz),"yPos":nbt.Int(0),
        "Status":nbt.String("minecraft:full"),"isLightOn":nbt.Byte(0),"LastUpdate":nbt.Long(0),"InhabitedTime":nbt.Long(0),
        "sections":nbt.List[nbt.Compound](sections),"block_entities":nbt.List[nbt.Compound](),
        "block_ticks":nbt.List[nbt.Compound](),"fluid_ticks":nbt.List[nbt.Compound](),
        "PostProcessing":nbt.List[nbt.List[nbt.Short]]([[] for _ in range(16)]),
        "structures":nbt.Compound({"References":nbt.Compound(),"starts":nbt.Compound()}),"Heightmaps":nbt.Compound()})


def compact_longs(values,bits):
    values=values.reshape(-1)
    words=[0]*math.ceil(len(values)*bits/64)
    for i,v in enumerate(values):
        offset=i*bits; index=offset//64; shift=offset%64
        words[index] |= (int(v)<<shift)&((1<<64)-1)
        if shift+bits>64: words[index+1] |= int(v)>>(64-shift)
    return nbt.LongArray([v if v<1<<63 else v-(1<<64) for v in words])


def schematic(g):
    unlit=g.copy(); unlit[unlit==bid(PORTAL)]=0
    unique,inverse=np.unique(unlit,return_inverse=True)
    height,length,width=unlit.shape
    pos=lambda x,y,z:nbt.Compound(dict(x=nbt.Int(x),y=nbt.Int(y),z=nbt.Int(z)))
    now=int(time.time()*1000)
    region=nbt.Compound({"Position":pos(0,0,0),"Size":pos(width,height,length),
        "BlockStatePalette":nbt.List[nbt.Compound]([palette_entry(states[int(i)]) for i in unique]),
        "BlockStates":compact_longs(inverse,max(2,(len(unique)-1).bit_length())),
        "Entities":nbt.List[nbt.Compound](),"TileEntities":nbt.List[nbt.Compound](),
        "PendingBlockTicks":nbt.List[nbt.Compound](),"PendingFluidTicks":nbt.List[nbt.Compound]()})
    root=nbt.File({"Version":nbt.Int(7),"SubVersion":nbt.Int(1),"MinecraftDataVersion":nbt.Int(4671),
        "Metadata":nbt.Compound({"Name":nbt.String("Moyu Grand Gate - Overworld"),"Author":nbt.String("Moyu Quarry"),
            "Description":nbt.String("Origin -18 62 -50; rotation NONE; mirror NONE; front +Z. Ignite the obsidian frame after building."),
            "EnclosingSize":pos(width,height,length),"TimeCreated":nbt.Long(now),"TimeModified":nbt.Long(now),
            "RegionCount":nbt.Int(1),"TotalVolume":nbt.Int(unlit.size),"TotalBlocks":nbt.Int(int(np.count_nonzero(unlit)))}),
        "Regions":nbt.Compound({"GrandGate":region})},gzipped=True)
    path=HERE/"Moyu-GrandGate-Overworld-1.21.11.litematic"
    root.save(path)
    sys.path.insert(0,str(ROOT/"local/litematic-check"))
    from litemapy import Schematic
    loaded=Schematic.load(path); reg=loaded.regions["GrandGate"]
    for y,z,x in np.ndindex(unlit.shape):
        expected=palette_entry(states[int(unlit[y,z,x])])
        assert reg[x,y,z].to_nbt()==expected,(x,y,z)
    materials=Counter(states[int(i)].split("[")[0] for i in unlit.reshape(-1) if i)
    (HERE/"gate-materials.json").write_text(json.dumps(dict(materials.most_common()),indent=2),encoding="utf-8")
    return {"file":path.name,"sha256":hashlib.sha256(path.read_bytes()).hexdigest(),"version":7,
        "origin":[-18,62,-50],"size":[width,height,length],"rotation":"NONE","mirror":"NONE","front":"south (+Z)",
        "portal_plane":{"overworld":[0,65,-40],"nether":[0,65,-5]},"non_air_blocks":int(np.count_nonzero(unlit)),
        "independent_reader":"litemapy 0.11.0b0; all 28,934 cells compared"}


def main():
    dimension=HERE/"raw-DIM-1"
    if dimension.exists(): raise FileExistsError(dimension)
    print("Building foundry terrain and gate",flush=True)
    terrain(); g=gate(); buildings(g); vegetation()
    print("Checking routes",flush=True)
    reachable,routes=walk_routes(); ore_counts=ores(reachable)
    client=ROOT/"local/minecraft-client/versions/1.21.11/1.21.11.jar"
    with zipfile.ZipFile(client) as jar:
        names=set(jar.namelist())
        for state in states:
            name=state.split("[")[0]
            assert name=="air" or f"assets/minecraft/blockstates/{name}.json" in names,name
    print("Writing 156 terrain chunks",flush=True)
    region_write(dimension/"region",(((cx,cz),chunk(cx,cz)) for cz in range(-3,10) for cx in range(-6,6)))
    records={}
    for i,item in enumerate(labels):
        e=entity_record(item,i)
        e["UUID"]=nbt.IntArray(struct.unpack(">4i",uuid.uuid5(uuid.NAMESPACE_DNS,f"moyu-nether-v1-label-{i}").bytes))
        e["Tags"]=nbt.List[nbt.String](["moyu_nether_label"])
        coord=(math.floor(item["x"])//16,math.floor(item["z"])//16)
        records.setdefault(coord,[]).append(e)
    region_write(dimension/"entities",((coord,nbt.File({"DataVersion":nbt.Int(4671),"Position":nbt.IntArray(coord),
        "Entities":nbt.List[nbt.Compound](items)})) for coord,items in records.items()))
    print("Writing and independently reading Litematica schematic",flush=True)
    gate_info=schematic(g)
    np.savez_compressed(HERE/"layout.npz",blocks=blocks,states=np.array(states),gate=g)
    manifest={"name":"Moyu Nether Foundry / v1","minecraft":"1.21.11","data_version":4671,
        "bounds":{"x":[X0,X1],"z":[Z0,Z1],"y":[0,255]},"chunks":156,"states":len(states),
        "labels":len(labels),"portal_landing":[0.5,65,3.5],"tier_floors":[56,44,32],
        "ore_counts":ore_counts,"walkable_positions":len(reachable),"routes":routes,"overworld_gate":gate_info}
    (HERE/"manifest.json").write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding="utf-8")
    print(json.dumps(manifest,ensure_ascii=True,indent=2),flush=True)


if __name__=="__main__": main()

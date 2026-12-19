"""Build two furnished merchant cottages and independently validate their Litematica files."""

from collections import Counter, deque
import hashlib
import json
import math
from pathlib import Path
import shutil
import sys
import time
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "local/map-tools/deps"))
sys.path.insert(0, str(ROOT / "local/litematic-check"))
sys.path.insert(0, str(ROOT / "maps/prod-v1"))
import nbtlib as nbt
import numpy as np
from PIL import Image, ImageDraw, ImageFont
from java_nbt import install
from litemapy import Schematic

install()
CLIENT = ROOT / "local/minecraft-client/versions/1.21.11"


def block_name(state):
    return state.split("[")[0]


def properties(state):
    return dict(p.split("=", 1) for p in state.partition("[")[2].rstrip("]").split(",") if p)


def entry(state):
    value = nbt.Compound({"Name": nbt.String("minecraft:" + block_name(state))})
    props = properties(state)
    if props:
        value["Properties"] = nbt.Compound({k: nbt.String(v) for k, v in props.items()})
    return value


def stairs(material, facing, half="bottom"):
    return f"{material}_stairs[facing={facing},half={half},shape=straight,waterlogged=false]"


def slab(material, kind="bottom"):
    return f"{material}_slab[type={kind},waterlogged=false]"


def trapdoor(facing, opened=True, half="bottom"):
    return f"spruce_trapdoor[facing={facing},half={half},open={str(opened).lower()},powered=false,waterlogged=false]"


class Hut:
    def __init__(self, key, title, size, origin):
        self.key, self.title, self.origin = key, title, origin
        self.blocks = np.zeros((size[1], size[2], size[0]), dtype=np.uint16)
        self.states, self.ids = ["air"], {"air": 0}
        self.roof_start = 6
        self.npc = None
        self.walk_in = None

    def put(self, x, y, z, state):
        if state not in self.ids:
            self.ids[state] = len(self.states)
            self.states.append(state)
        assert 0 <= y < self.blocks.shape[0] and 0 <= z < self.blocks.shape[1] and 0 <= x < self.blocks.shape[2], (self.key,x,y,z)
        self.blocks[y,z,x] = self.ids[state]

    def box(self, xa, ya, za, xb, yb, zb, state):
        for y in range(ya,yb+1):
            for z in range(za,zb+1):
                for x in range(xa,xb+1):
                    self.put(x,y,z,state)

    def get(self, x, y, z):
        return self.states[int(self.blocks[y,z,x])]

    def floor(self):
        h,d,w = self.blocks.shape
        for z in range(d):
            for x in range(w):
                self.put(x,0,z,"stone_bricks" if (x+z)%5 else "mossy_stone_bricks")
                self.put(x,1,z,"polished_andesite" if x in (0,w-1) or z in (0,d-1) else "spruce_planks")

    def beam(self, xa,ya,za,xb,yb,zb):
        axis = "x" if xa != xb else "z" if za != zb else "y"
        self.box(xa,ya,za,xb,yb,zb,f"stripped_spruce_log[axis={axis}]")

    def lantern(self,x,y,z,hanging=True):
        self.put(x,y,z,f"lantern[hanging={str(hanging).lower()},waterlogged=false]")

    def crate(self,x,y,z):
        self.put(x,y,z,"barrel[facing=south,open=false]")


def ore_hut():
    hut=Hut("OreBuyback","矿港收矿所",(11,13,11),(35,63,-4))
    hut.floor()
    for z in range(7,11):
        for x in range(11):
            hut.put(x,1,z,"stone_bricks" if (x+z)%3 else "polished_andesite")
    hut.box(1,2,1,9,5,7,"white_terracotta")
    hut.box(2,2,2,8,5,6,"air")
    for x in (1,9):
        for z in (1,7): hut.beam(x,2,z,x,6,z)
        hut.beam(x,5,1,x,5,7)
    for z in (1,7): hut.beam(1,5,z,9,5,z)
    # Broad front counter; the stock room remains accessible from the west side.
    hut.box(3,2,7,7,4,7,"air")
    hut.box(3,2,7,7,2,7,"spruce_planks")
    for x in range(3,8): hut.put(x,2,8,trapdoor("south",False,"top"))
    hut.box(1,2,3,1,4,4,"air")
    hut.box(9,3,3,9,4,5,"light_blue_stained_glass")
    hut.box(4,3,1,6,4,1,"light_blue_stained_glass")
    for z in (2,6): hut.put(10,3,z,trapdoor("east"))
    hut.box(2,2,2,3,2,2,"spruce_planks")
    hut.crate(2,2,3); hut.crate(3,2,2); hut.crate(3,3,2)
    hut.box(7,2,2,8,2,2,"polished_andesite")
    hut.put(8,3,2,slab("smooth_stone"))
    hut.put(7,3,2,"heavy_weighted_pressure_plate[power=0]")
    hut.put(2,2,6,stairs("spruce","west"))
    hut.beam(1,6,4,9,6,4)
    hut.lantern(5,5,4)
    for x in (1,9):
        hut.beam(x,2,10,x,4,10)
        hut.put(x,5,10,stairs("waxed_oxidized_cut_copper","north"))
    for z in (8,9,10):
        y=6 if z<10 else 5
        for x in range(1,10):
            hut.put(x,y,z,slab("waxed_oxidized_cut_copper") if z<10 else stairs("waxed_oxidized_cut_copper","north"))
    for x in (2,8):
        hut.put(x,5,9,"iron_chain[axis=y,waterlogged=false]")
        hut.lantern(x,4,9)
    hut.crate(9,2,8)
    for x in range(11):
        y=6+min(x,10-x)
        for z in range(9):
            roof="dark_oak" if z in (0,8) or x in (0,10) else "spruce"
            hut.put(x,y,z,"dark_oak_planks" if x==5 else stairs(roof,"east" if x<5 else "west"))
        if 1<x<9:
            for z in (1,7): hut.box(x,6,z,x,y-1,z,"white_terracotta")
    hut.beam(5,6,1,5,10,1); hut.beam(5,6,7,5,10,7)
    # A copper diamond motif identifies ore buying without adding mineable ore stock.
    for x,y in ((5,7),(4,8),(6,8),(5,9)):
        hut.put(x,y,7,"waxed_oxidized_cut_copper")
    hut.put(5,8,7,"sea_lantern")
    for z in range(1,8): hut.put(5,12,z,slab("dark_oak"))
    hut.npc=(5,2,5)
    hut.walk_in=(0,2,3)
    return hut


def adventurer_hut():
    hut=Hut("Adventurer","远行者补给屋",(15,17,19),(84,63,-27))
    hut.roof_start=7
    hut.floor()
    hut.box(2,2,2,12,6,12,"white_terracotta")
    hut.box(3,2,3,11,6,11,"air")
    for x in (2,12):
        for z in (2,7,12): hut.beam(x,2,z,x,7,z)
        hut.beam(x,6,2,x,6,12)
    for z in (2,12): hut.beam(2,6,z,12,6,z)
    for x in (2,12):
        for z in (4,9): hut.box(x,3,z,x,4,z+1,"light_blue_stained_glass")
    hut.box(5,3,2,9,4,2,"light_blue_stained_glass")
    hut.box(6,2,12,8,4,12,"air")
    for x in (5,9): hut.beam(x,2,12,x,5,12)
    hut.box(6,5,12,8,5,12,"stripped_spruce_log[axis=x]")
    for x in (3,11):
        hut.box(x,3,12,x,4,12,"light_blue_stained_glass")
    for z in (4,5,9,10):
        hut.put(1,2,z,slab("spruce","top")); hut.put(13,2,z,slab("spruce","top"))
    # Equipment display, a map table and an empty luggage loft.
    for z in (3,4,5): hut.crate(3,2,z)
    hut.box(3,4,3,3,4,5,slab("spruce","top"))
    hut.put(3,5,3,"bookshelf"); hut.put(3,5,4,"bookshelf")
    hut.put(3,5,5,"potted_fern")
    hut.put(5,2,8,"cartography_table")
    hut.put(4,2,8,"cartography_table")
    hut.put(4,2,7,stairs("spruce","south"))
    hut.put(5,2,7,stairs("spruce","south"))
    hut.box(9,2,8,11,2,8,"spruce_planks")
    for x in range(9,12): hut.put(x,3,8,slab("spruce"))
    hut.box(4,2,10,5,2,10,"green_carpet")
    hut.box(9,6,3,11,6,5,"spruce_planks")
    hut.crate(9,7,3); hut.crate(9,7,4)
    hut.beam(11,2,5,11,6,5)
    for y in range(2,7): hut.put(11,y,6,"ladder[facing=south,waterlogged=false]")
    hut.beam(2,7,6,12,7,6)
    hut.lantern(7,6,6)
    # Compact chimney uses a lighted campfire only at its exposed cap.
    hut.box(10,2,3,11,14,4,"bricks")
    hut.box(10,2,5,11,3,5,"cobblestone")
    hut.put(10,15,3,"campfire[facing=south,lit=true,signal_fire=false,waterlogged=false]")
    hut.put(11,15,3,slab("cobblestone"))
    hut.put(10,15,4,slab("cobblestone")); hut.put(11,15,4,slab("cobblestone"))
    # Green travel awning and open porch, leaving a three-wide entrance.
    for x in (3,11): hut.beam(x,2,16,x,4,16)
    for z,y in ((13,7),(14,7),(15,6),(16,5)):
        for x in range(3,12): hut.put(x,y,z,"green_wool" if x%2 else "white_wool")
    for x in (4,10):
        hut.put(x,5,15,"iron_chain[axis=y,waterlogged=false]")
        hut.lantern(x,4,15)
    for x in (1,13):
        for z in (14,17): hut.beam(x,2,z,x,2,z)
        for z in (15,16): hut.put(x,2,z,"spruce_fence[north=true,east=false,south=true,west=false,waterlogged=false]")
    hut.crate(2,2,14); hut.crate(2,3,14); hut.crate(2,2,15)
    hut.put(12,2,14,"hay_block[axis=y]"); hut.put(12,2,15,"hay_block[axis=y]")
    hut.put(12,3,14,"hay_block[axis=x]")
    hut.put(2,2,17,"flower_pot"); hut.put(12,2,17,"potted_spruce_sapling")
    for x in range(1,14):
        y=7+min(x-1,13-x)
        for z in range(1,14):
            if x in (10,11) and z in (3,4): continue
            roof="dark_oak" if z in (1,13) or x in (1,13) else "spruce"
            hut.put(x,y,z,"dark_oak_planks" if x==7 else stairs(roof,"east" if x<7 else "west"))
        if 2<x<12:
            for z in (2,12): hut.box(x,7,z,x,y-1,z,"white_terracotta")
    for z in (2,12):
        hut.beam(7,7,z,7,12,z)
        hut.box(6,9,z,8,10,z,"light_blue_stained_glass")
        hut.beam(7,9,z,7,10,z)
    for z in range(2,13): hut.put(7,14,z,slab("dark_oak"))
    # Small compass rose on the gable, in terracotta and brass-like copper.
    hut.put(7,8,12,"waxed_cut_copper")
    hut.put(6,8,12,"green_terracotta"); hut.put(8,8,12,"green_terracotta")
    hut.npc=(10,2,7)
    hut.walk_in=(7,2,18)
    return hut


def compact(values,bits):
    words=[0]*math.ceil(len(values)*bits/64)
    for i,value in enumerate(values):
        index,shift=divmod(i*bits,64)
        words[index]|=(int(value)<<shift)&((1<<64)-1)
        if shift+bits>64: words[index+1]|=int(value)>>(64-shift)
    return nbt.LongArray([n if n<1<<63 else n-(1<<64) for n in words])


def walk_check(hut):
    def walkable(x,y,z):
        h,d,w=hut.blocks.shape
        if not (0<=x<w and 1<=y<h-1 and 0<=z<d): return False
        return hut.get(x,y,z) in ("air","green_carpet") and hut.get(x,y+1,z)=="air" and hut.get(x,y-1,z)!="air"
    q=deque([hut.walk_in]); reached={hut.walk_in}
    assert walkable(*hut.walk_in), (hut.key,"blocked entrance")
    while q:
        x,y,z=q.popleft()
        for dx,dz in ((1,0),(-1,0),(0,1),(0,-1)):
            nxt=(x+dx,y,z+dz)
            if nxt not in reached and walkable(*nxt): reached.add(nxt); q.append(nxt)
    assert hut.npc in reached,(hut.key,"NPC location unreachable")
    return len(reached)


def validate_client_states(hut,jar):
    validated=[]
    for state in hut.states:
        name=block_name(state); props=properties(state)
        spec=json.loads(jar.read(f"assets/minecraft/blockstates/{name}.json"))
        model_properties={}
        def collect(condition):
            for key,value in condition.items():
                if key in ("OR","AND"):
                    for item in value: collect(item)
                else:
                    model_properties.setdefault(key,set()).update(str(value).split("|"))
        if "variants" in spec:
            choices=[properties("x["+k+"]") for k in spec["variants"]]
            for choice in choices: collect(choice)
            assert any(all(k not in props or props[k]==v for k,v in choice.items()) for choice in choices),(name,props)
        for part in spec.get("multipart",[]):
            if "when" in part: collect(part["when"])
        hidden={"waterlogged":{"false","true"}}
        if name.endswith("trapdoor"): hidden["powered"]={"false","true"}
        if name=="campfire": hidden["signal_fire"]={"false","true"}
        for key,value in props.items():
            allowed=model_properties.get(key,hidden.get(key))
            if name.endswith("fence") and key in ("north","east","south","west"):
                allowed={"false","true"}
            assert allowed is not None and value in allowed,(name,key,value,allowed)
        validated.append(state)
    return len(validated)


def export(hut,jar):
    h,d,w=hut.blocks.shape
    unique,inverse=np.unique(hut.blocks,return_inverse=True)
    palette=[entry(hut.states[int(i)]) for i in unique]
    pos=lambda x,y,z:nbt.Compound(dict(x=nbt.Int(x),y=nbt.Int(y),z=nbt.Int(z)))
    region=nbt.Compound({"Position":pos(0,0,0),"Size":pos(w,h,d),"BlockStatePalette":nbt.List[nbt.Compound](palette),
                         "BlockStates":compact(inverse.reshape(-1),max(2,(len(unique)-1).bit_length())),
                         "Entities":nbt.List[nbt.Compound](),"TileEntities":nbt.List[nbt.Compound](),
                         "PendingBlockTicks":nbt.List[nbt.Compound](),"PendingFluidTicks":nbt.List[nbt.Compound]()})
    now=int(time.time()*1000)
    file=nbt.File({"Version":nbt.Int(7),"SubVersion":nbt.Int(1),"MinecraftDataVersion":nbt.Int(4671),
                   "Metadata":nbt.Compound({"Name":nbt.String(hut.title),"Author":nbt.String("Moyu Quarry"),
                       "Description":nbt.String(f"Origin {hut.origin}; rotation NONE; mirror NONE; front south +Z. Empty containers. NPC not included."),
                       "EnclosingSize":pos(w,h,d),"TimeCreated":nbt.Long(now),"TimeModified":nbt.Long(now),
                       "RegionCount":nbt.Int(1),"TotalVolume":nbt.Int(hut.blocks.size),"TotalBlocks":nbt.Int(int(np.count_nonzero(hut.blocks)))}),
                   "Regions":nbt.Compound({hut.key:region})},gzipped=True)
    path=HERE/f"Moyu-{hut.key}-Hut-1.21.11.litematic"
    file.save(path)
    loaded=Schematic.load(path); decoded=loaded.regions[hut.key]
    for y,z,x in np.ndindex(hut.blocks.shape):
        assert decoded[x,y,z].to_nbt()==entry(hut.get(x,y,z)),(hut.key,x,y,z)
    assert not decoded.entities and not decoded.tile_entities
    states_checked=validate_client_states(hut,jar)
    reachable=walk_check(hut)
    materials=Counter(block_name(hut.states[int(i)]) for i in hut.blocks.ravel() if i)
    (HERE/f"{hut.key}-materials.json").write_text(json.dumps(dict(materials.most_common()),indent=2)+"\n",encoding="utf-8")
    np.savez_compressed(HERE/f"{hut.key}-layout.npz",blocks=hut.blocks,states=np.array(hut.states))
    ox,oy,oz=hut.origin
    nx,ny,nz=hut.npc
    result={"name":hut.title,"file":path.name,"sha256":hashlib.sha256(path.read_bytes()).hexdigest(),
            "origin":list(hut.origin),"size_xyz":[w,h,d],"bounds":{"min":[ox,oy,oz],"max":[ox+w-1,oy+h-1,oz+d-1]},
            "rotation":"NONE","mirror":"NONE","front":"south (+Z)","subregion_origin":[0,0,0],
            "floor_block_y":oy+1,"standing_feet_y":oy+2,"npc_position":[ox+nx+.5,oy+ny,oz+nz+.5],
            "npc_yaw":0,"npc_pitch":0,"non_air_blocks":int(np.count_nonzero(hut.blocks)),"all_cells_independently_compared":hut.blocks.size,
            "states_checked_in_client_assets":states_checked,"reachable_floor_positions":reachable,
            "entities":0,"block_entity_payloads":0,"npc_included":False,"roof_start_local_y":hut.roof_start}
    return result


def site_check(hut,saved):
    x,y,z=hut.origin; h,d,w=hut.blocks.shape; blocks=saved["blocks"]; names=saved["names"].tolist()
    volume=blocks[y+64:y+64+h,z+64:z+64+d,x+96:x+96+w]
    assert volume.shape==hut.blocks.shape
    existing=np.array([n not in ("minecraft:air","minecraft:cave_air","minecraft:void_air") for n in names])[volume]
    # Foundation and paving replace ground; all space above the floor must be clear.
    assert not existing[2:].any(),(hut.key,"existing blocks above ground",int(existing[2:].sum()))
    return {"above_ground_existing_blocks":int(existing[2:].sum()),
            "ground_materials":dict(Counter(names[int(i)] for i in volume[1].ravel())),
            "snapshot_only":True,"live_world_written":False}


def main():
    saved=np.load(HERE/"reference/layout.npz")
    huts=[ore_hut(),adventurer_hut()]
    manifest={"minecraft":"1.21.11","data_version":4671,"format":"Litematica v7 subversion 1","buildings":[]}
    with zipfile.ZipFile(CLIENT/"1.21.11.jar") as jar:
        for hut in huts:
            result=export(hut,jar)
            result["placement_check"]=site_check(hut,saved)
            manifest["buildings"].append(result)
    (HERE/"manifest.json").write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(manifest,ensure_ascii=False,indent=2))


if __name__=="__main__": main()

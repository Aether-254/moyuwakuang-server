"""Install verified, previously unvisited Nether chunks without touching Overworld."""

import hashlib
import io
import json
import math
import os
import shutil
import struct
import sys
import time
import zlib
from collections import Counter
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
HERE=Path(__file__).resolve().parent
INSTANCE=ROOT/"local/minecraft-client/versions/1.21.11"
SAVE=INSTANCE/"saves/MoyuQuarry-PROD-v1"
RUNTIME=ROOT/"local/nether-map-check/world_nether/DIM-1"
sys.path.insert(0,str(ROOT/"local/map-tools/deps"))
sys.path.insert(0,str(ROOT/"maps/prod-v1"))
import nbtlib as nbt
import numpy as np
from build_map import region_write
from java_nbt import install

install()


def digest(path): return hashlib.sha256(path.read_bytes()).hexdigest()


def records(folder):
    for file in sorted(folder.glob("*.mca")):
        _,rx,rz,_=file.name.split("."); rx,rz=int(rx),int(rz)
        raw=file.read_bytes()
        for slot in range(1024):
            location=struct.unpack_from(">I",raw,slot*4)[0]
            if not location: continue
            offset=(location>>8)*4096; sectors=location&255
            size=struct.unpack_from(">I",raw,offset)[0]
            assert sectors and 1<size<=sectors*4096-4,(file,slot)
            assert raw[offset+4]==2,(file,slot,"compression")
            record=nbt.File.parse(io.BytesIO(zlib.decompress(raw[offset+5:offset+4+size])))
            coord=(rx*32+slot%32,rz*32+slot//32)
            yield coord,record


def section_counts(section):
    data=section["block_states"]; palette=data["palette"]
    if "data" not in data: return Counter({str(palette[0]["Name"]):4096})
    bits=max(4,(len(palette)-1).bit_length()); per=64//bits
    words=np.array(data["data"],dtype=np.int64).view(np.uint64)
    values=((words[:,None]>>np.arange(per,dtype=np.uint64)*bits)&((1<<bits)-1)).reshape(-1)[:4096]
    counts=np.bincount(values.astype(np.int64),minlength=len(palette))
    result=Counter()
    for p,n in zip(palette,counts): result[str(p["Name"])]+=int(n)
    return result


def prepare():
    validation=json.loads((HERE/"runtime-validation.json").read_text(encoding="utf-8"))
    assert validation["exit_code"]==0 and not validation["errors"]
    assert all(p in validation["checks"] for p in ["OUTBOUND_TRAVEL","RETURN_TRAVEL","OVERWORLD_IGNITION"])
    destination=HERE/"DIM-1"
    if destination.exists(): raise FileExistsError(destination)
    expected={(x,z) for z in range(-3,10) for x in range(-6,6)}
    counts=Counter(); core_counts=Counter(); chunks=set(); poi=[]; entity_count=0; removed_probes=0
    for kind in ["region","entities","poi"]:
        selected=[]
        for coord,record in records(RUNTIME/kind):
            if coord not in expected: continue
            assert int(record["DataVersion"])==4671,(kind,coord)
            if kind=="region":
                chunks.add(coord)
                assert str(record["Status"])=="minecraft:full"
                assert int(record["xPos"])==coord[0] and int(record["zPos"])==coord[1]
                for section in record["sections"]:
                    if "block_states" in section:
                        section_totals=section_counts(section)
                        counts.update(section_totals)
                        if -5<=coord[0]<=4 and -2<=coord[1]<=8: core_counts.update(section_totals)
            elif kind=="entities":
                kept=[]
                for entity in record["Entities"]:
                    if any(tag in entity.get("Tags",[]) for tag in ["moyu_probe_out","moyu_probe_back"]):
                        removed_probes+=1
                        continue
                    assert str(entity["id"])=="minecraft:text_display",entity["id"]
                    assert "moyu_nether_label" in entity["Tags"]
                    entity_count+=1
                    kept.append(entity)
                record["Entities"]=nbt.List[nbt.Compound](kept)
            elif kind=="poi":
                for section in record["Sections"].values():
                    for item in section.get("Records",[]):
                        if str(item["type"])=="minecraft:nether_portal":
                            poi.append([int(v) for v in item["pos"]])
            selected.append((coord,record))
        region_write(destination/kind,selected)
    assert chunks==expected,(len(chunks),expected-chunks)
    assert counts["minecraft:nether_portal"]==117,counts["minecraft:nether_portal"]
    assert len(poi)==117,len(poi)
    assert all(-4<=x<=4 and 65<=y<=77 and z==-5 for x,y,z in poi)
    assert entity_count==8,entity_count
    manifest=json.loads((HERE/"manifest.json").read_text(encoding="utf-8"))
    for ore,count in manifest["ore_counts"].items():
        assert core_counts["minecraft:"+ore]==count,(ore,core_counts["minecraft:"+ore])
    result={"terrain_chunks":len(chunks),"text_displays":entity_count,"nether_portal_blocks":117,
        "nether_portal_poi_records":len(poi),"removed_validation_probes":removed_probes,"ore_counts":manifest["ore_counts"],
        "outer_edge_ores_added_by_neighbor_generation":{ore:counts["minecraft:"+ore]-count for ore,count in manifest["ore_counts"].items()},
        "saved_total_ore_counts":{ore:counts["minecraft:"+ore] for ore in manifest["ore_counts"]},
        "files":{str(p.relative_to(destination)):digest(p) for p in sorted(destination.rglob("*.mca"))}}
    (HERE/"artifact-validation.json").write_text(json.dumps(result,indent=2),encoding="utf-8")
    print(json.dumps(result,indent=2),flush=True)
    return destination,result


def inspect_target():
    level=nbt.load(SAVE/"level.dat")
    assert str(level["Data"]["LevelName"])=="摸鱼矿港 · PROD v1（编辑版）"
    dimension=SAVE/"DIM-1"
    assert dimension.exists()
    if list(dimension.rglob("*.mca")):
        raise RuntimeError("Nether terrain appeared; stop instead of replacing newly created chunks")
    for kind in ["region","entities","poi"]:
        if (dimension/kind).exists(): raise FileExistsError(dimension/kind)
    checked=0
    for playerfile in (SAVE/"playerdata").glob("*.dat"):
        player=nbt.load(playerfile)
        assert str(player["Dimension"])=="minecraft:overworld","A saved player is in a different dimension"
        checked+=1
    if "Player" in level["Data"]:
        assert str(level["Data"]["Player"]["Dimension"])=="minecraft:overworld"
    return dimension,checked


def main():
    source,verified=prepare()
    dimension,players=inspect_target()
    stamp=time.strftime("%Y%m%d-%H%M%S")
    backup=ROOT/"local/backups"/("nether-before-v1-"+stamp)
    shutil.copytree(dimension,backup/"DIM-1")
    before={str(p.relative_to(dimension)):digest(p) for p in dimension.rglob("*") if p.is_file()}
    staging=ROOT/"local"/("nether-install-staging-"+stamp)
    shutil.copytree(source,staging)
    for rel,sha in verified["files"].items(): assert digest(staging/rel)==sha
    # Recheck immediately before the first mutation of the running world's Nether.
    inspect_target()
    installed=[]
    try:
        for kind in ["region","entities","poi"]:
            os.rename(staging/kind,dimension/kind)
            installed.append(kind)
    except Exception:
        # Keep the installed subset and backup for review instead of deleting live data.
        (HERE/"install-partial.json").write_text(json.dumps({"installed":installed,"backup":str(backup)},indent=2),encoding="utf-8")
        raise
    for rel,sha in verified["files"].items(): assert digest(dimension/rel)==sha,(rel,"installed digest")
    retained={rel:digest(dimension/rel) for rel in before}
    assert retained==before,"An existing Nether data file changed concurrently"
    schematic=HERE/"Moyu-GrandGate-Overworld-1.21.11.litematic"
    schematic_dir=INSTANCE/"schematics"; schematic_dir.mkdir(exist_ok=True)
    target=schematic_dir/schematic.name
    if target.exists() and digest(target)!=digest(schematic): raise FileExistsError(target)
    shutil.copy2(schematic,target)
    result={"installed_at":time.strftime("%Y-%m-%d %H:%M:%S %z"),"save":str(SAVE),
        "nether_dimension":str(dimension),"backup":str(backup),"installed_directories":installed,
        "preserved_nether_data":before,"saved_players_in_overworld":players,
        "schematic":str(target),"schematic_sha256":digest(target),"installed_files":verified["files"],
        "overworld_writes":[],"level_dat_writes":[],"runtime_settings_writes":[],
        "verification":"Installation digests matched. Real two-way travel was tested in an isolated Paper copy; the live player's first portal entry remains a user check."}
    (HERE/"installation.json").write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding="utf-8")
    print(json.dumps(result,ensure_ascii=True,indent=2),flush=True)


if __name__=="__main__": main()

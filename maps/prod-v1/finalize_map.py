"""Verify the Paper-saved map, preserve the generated source, and install an edit copy."""

import hashlib
import io
import json
import shutil
import sys
import time
import zipfile
import zlib
from collections import Counter
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"local/map-tools/deps"))
import nbtlib as nbt
import numpy as np
from java_nbt import install
install()

HERE=Path(__file__).resolve().parent
NORMALIZED=ROOT/"local/prod-map-check/world"
CLIENT=ROOT/"local/minecraft-client/versions/1.21.11/saves/MoyuQuarry-PROD-v1"


def records(directory):
    for region in sorted(directory.glob("*.mca")):
        raw=region.read_bytes()
        assert len(raw)>=8192,region
        for index in range(1024):
            location=int.from_bytes(raw[index*4:index*4+4],"big")
            if not location:
                continue
            sector,count=location>>8,location&255
            start=sector*4096
            length=int.from_bytes(raw[start:start+4],"big")
            assert sector>=2 and count and 1<=length<=count*4096-4 and start+4+length<=len(raw)
            assert raw[start+4]==2,region
            yield nbt.File.parse(io.BytesIO(zlib.decompress(raw[start+5:start+4+length])))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def copy_world(source,target):
    target.mkdir(parents=True,exist_ok=False)
    for name in ["region","entities","poi","data","datapacks"]:
        if (source/name).exists():
            shutil.copytree(source/name,target/name)
    for name in ["level.dat","resources.zip","icon.png"]:
        shutil.copy2(source/name,target/name)


def archive(folder,destination,prefix):
    with zipfile.ZipFile(destination,"x",zipfile.ZIP_DEFLATED) as z:
        for source in sorted(folder.rglob("*")):
            if source.is_file():
                z.write(source,(Path(prefix)/source.relative_to(folder)).as_posix())
    with zipfile.ZipFile(destination) as z:
        assert z.testzip() is None


def main():
    runtime=json.loads((HERE/"runtime-validation.json").read_text(encoding="utf-8"))
    assert runtime["exit_code"]==0 and not runtime["errors"]
    manifest=json.loads((HERE/"manifest.json").read_text(encoding="utf-8"))
    ore_counts=Counter(); handcrafted=0; all_chunks=0
    for chunk in records(NORMALIZED/"region"):
        all_chunks+=1
        cx,cz=int(chunk["xPos"]),int(chunk["zPos"])
        if not (-6<=cx<=7 and -4<=cz<=10):
            continue
        handcrafted+=1
        for section in chunk["sections"]:
            state=section.get("block_states")
            if not state:
                continue
            names=[str(p["Name"]).removeprefix("minecraft:") for p in state["palette"]]
            relevant=[i for i,name in enumerate(names) if name.endswith("_ore")]
            if not relevant:
                continue
            if len(names)==1:
                ore_counts[names[0]]+=4096
                continue
            bits=max(4,(len(names)-1).bit_length()); per=64//bits
            data=np.asarray(state["data"],dtype=np.int64).view(np.uint64)
            positions=np.arange(4096)
            indices=((data[positions//per]>>((positions%per)*bits).astype(np.uint64))&np.uint64((1<<bits)-1))
            assert int(indices.max())<len(names)
            for i in relevant:
                ore_counts[names[i]]+=int(np.count_nonzero(indices==i))
    assert handcrafted==210,handcrafted
    assert dict(ore_counts)==manifest["ore_counts"],dict(ore_counts)
    text=[]
    for chunk in records(NORMALIZED/"entities"):
        for entity in chunk["Entities"]:
            if "moyu_prod_label" in entity.get("Tags",[]):
                text.append(str(entity["text"]["text"]))
    assert len(text)==15,len(text)
    assert any("\U0001f41f" in value for value in text)
    border=nbt.load(NORMALIZED/"data/world_border.dat")
    assert "220" in border.snbt(),border
    raw_backup=ROOT/"local/prod-map-generated-world"
    staging=ROOT/"local/prod-map-edit-staging"
    assert not raw_backup.exists() and not staging.exists() and not CLIENT.exists()
    assert (HERE/"world").resolve().is_relative_to(ROOT.resolve())
    (HERE/"world").rename(raw_backup)
    copy_world(NORMALIZED,HERE/"world")
    level=nbt.load(HERE/"world/level.dat"); data=level["Data"]
    data["LevelName"]=nbt.String("Moyu Quarry - PROD v1")
    data["GameType"]=nbt.Int(0); data["allowCommands"]=nbt.Byte(0)
    data.pop("Player",None)
    level.save()
    copy_world(HERE/"world",staging)
    edit=nbt.load(staging/"level.dat"); ed=edit["Data"]
    ed["LevelName"]=nbt.String("\u6478\u9c7c\u77ff\u6e2f \u00b7 PROD v1\uff08\u7f16\u8f91\u7248\uff09")
    ed["GameType"]=nbt.Int(1); ed["allowCommands"]=nbt.Byte(1)
    ed["LastPlayed"]=nbt.Long(int(time.time()*1000)); ed.pop("Player",None)
    edit.save()
    CLIENT.parent.mkdir(parents=True,exist_ok=True)
    staging.rename(CLIENT)
    compared=0
    for source in (HERE/"world").rglob("*"):
        if source.is_file() and source.name!="level.dat":
            assert digest(source)==digest(CLIENT/source.relative_to(HERE/"world"))
            compared+=1
    check=nbt.load(CLIENT/"level.dat")["Data"]
    assert int(check["GameType"])==1 and int(check["allowCommands"])==1
    for folder in [HERE/"world",CLIENT]:
        assert not any((folder/name).exists() for name in ["session.lock","uid.dat","playerdata"])
    server_zip=HERE/"MoyuQuarry-PROD-v1-server.zip"
    edit_zip=HERE/"MoyuQuarry-PROD-v1-edit.zip"
    archive(HERE/"world",server_zip,"world")
    archive(CLIENT,edit_zip,CLIENT.name)
    result={"generated_chunks":handcrafted,"total_saved_chunks":all_chunks,"ore_blocks":sum(ore_counts.values()),
            "saved_labels":len(text),"fish_text_survived_java_roundtrip":True,"matching_files":compared,
            "creative":True,"commands":True,"client_save":str(CLIENT),"server_world":str(HERE/"world"),
            "server_zip":str(server_zip),"edit_zip":str(edit_zip),
            "server_sha256":digest(server_zip),"edit_sha256":digest(edit_zip)}
    (HERE/"artifact-validation.json").write_text(json.dumps(result,indent=2),encoding="utf-8")
    print(json.dumps(result,indent=2))


if __name__=="__main__":
    main()

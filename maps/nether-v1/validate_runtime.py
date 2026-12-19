"""Verify generated chunks and real portal travel in a disposable Paper copy."""

import json
import queue
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
HERE=Path(__file__).resolve().parent
RUNTIME=ROOT/"local/nether-map-check"
JAVA=Path(r"C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot\bin\java.exe")
sys.path.insert(0,str(ROOT/"local/map-tools/deps"))
sys.path.insert(0,str(ROOT/"maps/prod-v1"))
import numpy as np
import build_map as overworld


def prepare():
    if RUNTIME.exists(): raise FileExistsError(RUNTIME)
    with socket.socket() as test: test.bind(("127.0.0.1",25585))
    RUNTIME.mkdir()
    shutil.copytree(ROOT/"maps/prod-v1/world",RUNTIME/"world")
    source=np.load(ROOT/"maps/prod-v1/layout.npz")
    generated=np.load(HERE/"layout.npz")
    overworld.blocks=source["blocks"].copy()
    overworld.states=list(source["states"])
    overworld.ids={s:i for i,s in enumerate(overworld.states)}
    translation=np.array([overworld.bid(str(s)) for s in generated["states"]],dtype=np.uint16)
    gate=translation[generated["gate"]]
    gate[gate==overworld.bid("nether_portal[axis=x]")]=0
    overworld.blocks[62-overworld.Y0:96-overworld.Y0,-50-overworld.Z0:-27-overworld.Z0,-18-overworld.X0:19-overworld.X0]=gate
    overworld.region_write(RUNTIME/"world/region",(((cx,cz),overworld.chunk(cx,cz)) for cz in range(-4,11) for cx in range(-6,8)))
    shutil.copytree(HERE/"raw-DIM-1",RUNTIME/"world/DIM-1")
    for name in ["paper.jar","eula.txt"]: shutil.copy2(ROOT/"test-server"/name,RUNTIME/name)
    for name in ["cache","libraries","versions"]: shutil.copytree(ROOT/"test-server"/name,RUNTIME/name)
    (RUNTIME/"server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=25585\nonline-mode=false\nenforce-secure-profile=false\n"
        "level-name=world\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
        'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:stone","height":127},{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:taiga","features":false,"lakes":false}\n'
        "view-distance=3\nsimulation-distance=3\nmax-players=1\nspawn-protection=0\n"
        "enable-rcon=false\nallow-nether=true\nmax-tick-time=120000\n"
        "motd=Moyu isolated Nether validation\ngamemode=creative\n",encoding="ascii")
    (RUNTIME/"bukkit.yml").write_text("settings:\n  allow-end: false\n",encoding="ascii")


def main():
    prepare()
    proc=subprocess.Popen([str(JAVA),"-Xms512M","-Xmx2G","-Dfile.encoding=UTF-8",
        "-Dterminal.jline=false","-Dterminal.ansi=false","-jar","paper.jar","nogui"],cwd=RUNTIME,
        stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,
        encoding="utf-8",errors="replace",creationflags=subprocess.CREATE_NO_WINDOW)
    (RUNTIME/"validation.pid").write_text(str(proc.pid),encoding="ascii")
    lines=[]; events=queue.Queue()
    def reader():
        with (RUNTIME/"validation.log").open("w",encoding="utf-8") as output:
            for line in proc.stdout:
                lines.append(line); output.write(line); output.flush(); events.put(line)
    thread=threading.Thread(target=reader,daemon=True); thread.start()
    def command(value):
        proc.stdin.write(value+"\n"); proc.stdin.flush()
    def wait_for(marker,timeout=100):
        end=time.monotonic()+timeout
        while time.monotonic()<end:
            if proc.poll() is not None: raise RuntimeError("Validation server exited")
            try: line=events.get(timeout=1)
            except queue.Empty: continue
            if marker in line:
                print(line.strip(),flush=True); return
        raise TimeoutError(marker)
    nether="execute in minecraft:the_nether run "
    checks=[("FRAME",5,70,-5,"obsidian"),("ACTIVE_PORTAL",0,65,-5,"nether_portal"),
        ("MID_BRIDGE",0,44,86,"crimson_planks"),("HIGH_BRIDGE",0,56,112,"warped_planks"),
        ("DEEP_BRIDGE",0,32,94,"polished_blackstone_bricks"),
        ("WEST_RETURN",-76,44,103,"polished_blackstone_bricks"),
        ("EAST_RETURN",76,44,103,"polished_blackstone_bricks"),("ROOF",0,127,0,"bedrock")]
    try:
        wait_for("Done (")
        command("forceload add -96 -64 127 175")
        command(nether+"forceload add -96 -48 95 159")
        command(nether+"worldborder set 59999968")
        command("say NETHER_LOAD_REQUESTED"); wait_for("NETHER_LOAD_REQUESTED")
        time.sleep(8)
        for name,x,y,z,block in checks:
            command(f"execute in minecraft:the_nether if block {x} {y} {z} minecraft:{block} run say NETHER_CHECK_{name}_OK")
        command("scoreboard objectives add nether_check dummy")
        command("scoreboard players set labels nether_check 0")
        command("execute in minecraft:the_nether as @e[type=minecraft:text_display,tag=moyu_nether_label] run scoreboard players add labels nether_check 1")
        command("execute if score labels nether_check matches 8 run say NETHER_CHECK_LABELS_OK")
        command("setblock 0 65 -40 minecraft:fire")
        command("say NETHER_IGNITION_REQUESTED"); wait_for("NETHER_IGNITION_REQUESTED")
        time.sleep(2)
        command("execute if block 0 65 -40 minecraft:nether_portal run say NETHER_CHECK_OVERWORLD_IGNITION_OK")
        command('summon minecraft:pig 0.5 65.1 -39.5 {NoAI:1b,NoGravity:1b,Silent:1b,Invulnerable:1b,Tags:["moyu_probe_out"]}')
        command(nether+'summon minecraft:pig 0.5 65.1 -4.5 {NoAI:1b,NoGravity:1b,Silent:1b,Invulnerable:1b,Tags:["moyu_probe_back"]}')
        command("say NETHER_TRAVEL_REQUESTED"); wait_for("NETHER_TRAVEL_REQUESTED")
        time.sleep(8)
        command("execute in minecraft:the_nether if entity @e[tag=moyu_probe_out,x=-6,y=64,z=-7,dx=12,dy=16,dz=5] run say NETHER_CHECK_OUTBOUND_TRAVEL_OK")
        command("execute in minecraft:overworld if entity @e[tag=moyu_probe_back,x=-6,y=64,z=-42,dx=12,dy=16,dz=5] run say NETHER_CHECK_RETURN_TRAVEL_OK")
        command("execute in minecraft:the_nether run data get entity @e[tag=moyu_probe_out,limit=1] Pos")
        command("execute in minecraft:overworld run data get entity @e[tag=moyu_probe_back,limit=1] Pos")
        command("say NETHER_CHECKS_FINISHED"); wait_for("NETHER_CHECKS_FINISHED")
        expected=[p[0] for p in checks]+["LABELS","OVERWORLD_IGNITION","OUTBOUND_TRAVEL","RETURN_TRAVEL"]
        for name in expected:
            assert any(f"NETHER_CHECK_{name}_OK" in line for line in lines),name
        for dimension in ["overworld","the_nether"]:
            for tag in ["moyu_probe_out","moyu_probe_back"]:
                command(f"execute in minecraft:{dimension} run kill @e[tag={tag}]")
            command(f"execute in minecraft:{dimension} run kill @e[type=minecraft:item]")
            command(f"execute in minecraft:{dimension} run forceload remove all")
        command("scoreboard objectives remove nether_check")
        command("save-all flush"); command("say NETHER_SAVED"); wait_for("NETHER_SAVED")
    finally:
        if proc.poll() is None:
            command("stop"); proc.wait(timeout=90)
        thread.join(timeout=5)
    errors=[l.strip() for l in lines if re.search(r"\bERROR\b|Failed to (?:load|parse|read)|Unknown block|Invalid palette|Exception",l)]
    assert not errors,errors
    result={"paper":"1.21.11 build 132","exit_code":proc.returncode,"checks":expected,
        "errors":errors,"nether_dimension":str(RUNTIME/"world_nether/DIM-1"),"log":str(RUNTIME/"validation.log"),
        "method":"Copied mother map, inserted the Overworld schematic only in this isolated copy, ignited ordinary obsidian, observed two tagged pigs traverse opposite portals."}
    (HERE/"runtime-validation.json").write_text(json.dumps(result,indent=2),encoding="utf-8")
    print(json.dumps(result,indent=2),flush=True)


if __name__=="__main__": main()

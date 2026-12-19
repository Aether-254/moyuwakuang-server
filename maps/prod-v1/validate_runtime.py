"""Load a copy in the installed Paper runtime, probe it, and save the normalized map."""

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

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
RUNTIME = ROOT / "local/prod-map-check"
JAVA = Path(r"C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot\bin\java.exe")


def main():
    if RUNTIME.exists():
        raise FileExistsError(RUNTIME)
    with socket.socket() as test:
        test.bind(("127.0.0.1",25585))
    RUNTIME.mkdir()
    shutil.copytree(HERE/"world",RUNTIME/"world")
    for filename in ["paper.jar","eula.txt"]:
        shutil.copy2(ROOT/"test-server"/filename,RUNTIME/filename)
    # Separate writable libraries/cache preserve the active test server's runtime.
    for directory in ["cache","libraries","versions"]:
        shutil.copytree(ROOT/"test-server"/directory,RUNTIME/directory)
    (RUNTIME/"server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=25585\nonline-mode=false\nenforce-secure-profile=false\n"
        "level-name=world\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
        'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:stone","height":127},{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:taiga","features":false,"lakes":false}\n'
        "view-distance=4\nsimulation-distance=4\nmax-players=1\nspawn-protection=0\n"
        "enable-rcon=false\nallow-nether=false\nmax-tick-time=120000\n"
        "motd=Moyu map validation\ngamemode=survival\n",encoding="ascii")
    (RUNTIME/"bukkit.yml").write_text("settings:\n  allow-end: false\n",encoding="ascii")
    proc=subprocess.Popen([str(JAVA),"-Xms512M","-Xmx2G","-Dfile.encoding=UTF-8",
        "-Dterminal.jline=false","-Dterminal.ansi=false","-jar","paper.jar","nogui"],
        cwd=RUNTIME,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,
        text=True,encoding="utf-8",errors="replace",creationflags=subprocess.CREATE_NO_WINDOW)
    (RUNTIME/"validation.pid").write_text(str(proc.pid),encoding="ascii")
    lines=[]; events=queue.Queue()
    def reader():
        with (RUNTIME/"validation.log").open("w",encoding="utf-8") as log:
            for line in proc.stdout:
                lines.append(line); log.write(line); log.flush(); events.put(line)
    thread=threading.Thread(target=reader,daemon=True); thread.start()
    def wait_for(marker,timeout=100):
        end=time.monotonic()+timeout
        while time.monotonic()<end:
            if proc.poll() is not None:
                raise RuntimeError("Validation server exited early")
            try: line=events.get(timeout=1)
            except queue.Empty: continue
            if marker in line:
                print(line.strip(),flush=True); return
        raise TimeoutError(marker)
    def command(value):
        proc.stdin.write(value+"\n"); proc.stdin.flush()
    try:
        wait_for("Done (")
        command("forceload add -96 -64 127 175")
        command("worldborder center 16 56")
        command("worldborder set 220")
        command("gamerule minecraft:respawn_radius 0")
        command("say MOYU_LOAD_REQUESTED")
        wait_for("MOYU_LOAD_REQUESTED")
        time.sleep(8)
        layout=json.loads((HERE/"manifest.json").read_text(encoding="utf-8"))
        probes=[("SPAWN",0,64,0,"waxed_oxidized_copper"),
                ("SELL",40,64,0,"cyan_glazed_terracotta"),
                ("LOWER_BRIDGE",22,45,92,"spruce_planks"),
                ("UPPER_BRIDGE",20,57,92,"spruce_planks"),
                ("LOBBY",0,299,0,"smooth_quartz"),
                ("WATER",68,62,0,"water"),
                ("CRANE_CHAIN",44,75,54,"iron_chain")]
        for name,x,y,z,block in probes:
            command(f"execute if block {x} {y} {z} minecraft:{block} run say MOYU_CHECK_{name}_OK")
        command("execute if entity @e[type=minecraft:text_display,tag=moyu_prod_label] run say MOYU_CHECK_LABELS_OK")
        command("scoreboard objectives add moyu_validation dummy")
        command("scoreboard players set labels moyu_validation 0")
        command("execute as @e[type=minecraft:text_display,tag=moyu_prod_label] run scoreboard players add labels moyu_validation 1")
        command(f"execute if score labels moyu_validation matches {layout['labels']} run say MOYU_CHECK_ALL_LABELS_OK")
        command("say MOYU_CHECKS_FINISHED")
        wait_for("MOYU_CHECKS_FINISHED")
        for name,*_ in probes:
            assert any(f"MOYU_CHECK_{name}_OK" in line for line in lines), name
        assert any("MOYU_CHECK_LABELS_OK" in line for line in lines)
        assert any("MOYU_CHECK_ALL_LABELS_OK" in line for line in lines)
        command("scoreboard objectives remove moyu_validation")
        command("forceload remove all")
        command("save-all flush")
        command("say MOYU_SAVED")
        wait_for("MOYU_SAVED")
    finally:
        if proc.poll() is None:
            command("stop")
            proc.wait(timeout=90)
        thread.join(timeout=5)
    errors=[line.strip() for line in lines if re.search(r"\bERROR\b|Failed to (?:load|parse|read)|Unknown block|Invalid palette|Exception",line)]
    assert not errors, errors
    result={"paper":"1.21.11 build 132","exit_code":proc.returncode,
            "probes_passed":[p[0] for p in probes]+["ALL_15_LABELS"],"errors":errors,
            "normalized_world":str(RUNTIME/"world"),"log":str(RUNTIME/"validation.log")}
    (HERE/"runtime-validation.json").write_text(json.dumps(result,indent=2),encoding="utf-8")
    print(json.dumps(result,indent=2),flush=True)


if __name__=="__main__":
    main()

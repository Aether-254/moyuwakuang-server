# Moyu Zones 0.3.2 verification

- Unit tests: 24 Fabric/shared tests and 6 Paper wire tests passed.
- Fabric integrated server: `fabric-result.json`, 213 checks passed.
- Paper 1.21.11 on the isolated `127.0.0.1:25567` server: `paper-result.json`, 213 checks passed.
- Covered source-type replacement through Axiom selection, inclusive Y=34..43, unchanged Y=32/33/44, unchanged nonmatching types, irregular selection holes, undo/redo, single-Y mode, box, brush positions, bounded connected air, zero-match feedback, and v4 compatibility.
- The new Fabric and Paper artifacts were built; package checksums are in `result.json` and `local/zones-0.3.2-release.json`.
- The installer was parsed successfully with the PowerShell AST parser, then installed both artifacts after the user exited Minecraft and authorized a saved restart. Production RCON reports MoyuZonesBridge 0.3.2 on port 25566. Installed package hashes match the release artifacts; the zone file hash equals the backup made after shutdown. See `installed.json`.
- The local Minecraft status query succeeded and the existing cloudflared readiness endpoint returned HTTP 200. Ports 25565, 25567 and 25578 were closed at verification. The user must relaunch their normal client to load the installed mod; runtime feature checks above used the isolated client.

Commands from the repository root, with JAVA_HOME set to the local Java 21 installation:

```powershell
.\zones-mod\gradlew.bat -p zones-mod --offline test build smokeTestClasses --console=plain
.\gradlew.bat --offline :zones-paper:test :zones-paper:build --console=plain
.\zones-mod\gradlew.bat -p zones-mod --offline runZoneSmoke '-Pzone_replacement_smoke' --console=plain
.\zones-mod\gradlew.bat -p zones-mod --offline runZoneSmoke '-Pzone_replacement_smoke' '-Pzone_smoke_server=127.0.0.1:25567' --console=plain
```

The smoke harness refuses non-QA directories and multiplayer addresses other than the isolated QA endpoint. It is excluded from the release jar. `fabric-initial-attempt.log` records an early test-harness timing failure: the harness submitted in the same tick as opening Axiom. Waiting for its editing state before submission resolved that harness failure; the passing rerun is `fabric-run.log`.

`replacement-receipt.png` captures Minecraft's successful ten-cell replacement receipt. It is not a screenshot of the Axiom options panel.

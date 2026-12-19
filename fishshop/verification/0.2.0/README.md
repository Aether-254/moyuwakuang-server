# FishShop 0.2.0 verification

Verified on 2026-11-08 against Paper 1.21.11 build 132 and FancyDialogs 1.4.0.

- Gradle `:fishshop:build :fishshop:smokeJar :plugin:build` passed. Current JUnit XML reports contain 65 passing tests (4 shop ledger, 61 main plugin).
- `paper-result.json` records 173 passing checks in an isolated Paper server. These cover catalog validation, actual inventory delivery and balances, potion types, effective firework components, non-enchanted merchandise, limits, permissions, repair metadata preservation, full inventories, invalid configuration handling, and menu price refresh.
- `client-run.log` records all eight menus opened through the isolated Minecraft client. `shop-*.png` are game screenshots. The final repair page displays its price list and action buttons at the tested 1280-wide client layout.
- The editing server was saved, stopped, backed up and restarted with FishShop 0.2.0. `installed.json` records the installed checksum, configuration preservation and read-back checks. Real activity payments and OAuth were not exercised; this server uses test fish.
- All six existing merchant NPCs have exactly one matching RIGHT_CLICK `open_dialog` action, checked through RCON and persisted with `fancynpcs save`. Their saved positions and rotations match the pre-update backup. `maoxianjia` has a menu but no placed NPC.
- FancyNpcs 2.12.1 console binding uses NPC UUIDs. Name-based console lookup failed for player-owned NPCs; the installer now generates UUID commands and requires an explicit success response before reporting success.
- Original price fields and `world/moyu/zones.dat` match the saved backup after installation. Existing test balances were retained; players subsequently made successful purchases recorded by the live server.
- The old 25565 server and isolated 25567/25578 QA server remain stopped. The editing server listens on 127.0.0.1:25566; RCON uses 127.0.0.1:25577.
- At the user's subsequent request, tunnel cloudflared was stopped and its startup/reconnect path removed from `Start-Moyu.cmd` / `local/start-moyu.ps1`. The revised launcher reused the running editing server and passed its Minecraft status query. The user's frp is managed separately and was not modified or externally tested.

Backup: `D:\moyuwakuang\local\backups\fishshop-before-0.2.0-20261108-164740`.

This backup contains the old plugin, closed FishShop database and configuration, dialogs, NPC configuration, zone metadata and the original launcher. It is not a complete world-directory backup; the worlds were saved normally before restart.

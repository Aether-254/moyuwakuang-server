# FishShop 0.3.0 verification

- Built FishShop and the MoyuMine integration against the installed Paper 1.21.11 API and FancyDialogs 1.4.0.
- Passed 17 FishShop JUnit tests: 13 forge state transitions and 4 ledger/money tests. The activity plugin's existing 61 tests also passed the Gradle build.
- Passed 229 checks in an isolated Paper 1.21.11 build 132 server on ports 25567/25578, using the real `MoyuZoneQA` client inventory and SQLite test ledger.
- Checked upgrade success, the current-level-three downgrade boundary, shared cumulative failures across enchantments, fifth-failure breakage, three-success repairs, preserved progress on failed repairs, repeated break/repair cycles, item metadata/serialization, ordinary durability repair separation, material provenance, insufficient funds/material, full inventory, conflicting enchantments, maximum levels, starter equipment, swapped slots/items, reload invalidation, and duplicate confirmation.
- Executed real FancyDialogs custom actions for quote and confirmation. Duplicate confirm actions charged once.
- Checked category buyback for storage/offhand items, starter-item exclusion, repeated sale, per-trade limits, and the prices on all eleven buyback buttons.
- Captured 13 menus with the isolated game API harness. The final UI-only capture reconnected to the same server after its 229-check run. No Computer Use was used.
- Forge/buyback equipment labels use Minecraft translation keys; they follow the player's language. The QA client's language is English.
- The first UI rerun exposed a race when reading a partially written QA result file. The client harness now waits for a complete success/failure marker. The final client log ends with `SHOP_CLIENT_PASS`.
- `release.json` identifies the exact checked package and default configurations. `binding-preview.json` records the three existing NPC identities and staged bindings; it is not proof of installation.
- Runtime install evidence, if present, is in `installed.json`. Existing prices, unrelated merchants, NPC positions, map files, and activity balances are not part of this change.

The editor test economy was exercised here. A live activity/payout session was not launched; the new services use the existing `LiveEconomy.trade` interface and snapshot path.

Installed on the editing server at 2026-11-08 19:19 (+08:00) after the user approved a saved restart. Status reported FishShop 0.3.0, test mode, view distance 32 in all three worlds, and a successful Minecraft status response on 25566. The initial fumo binding did not confirm and was absent on readback; it was added once after checking the list. All three NPCs now have exactly one matching right-click dialog action, saved and read back. The installer now waits for the NPC action list to become available before adding bindings. `installed.json` confirms matching package hashes, unchanged prices and existing merchants, and unchanged positions for every NPC. QA ports 25567/25578 were stopped afterward; 25565 remains closed.

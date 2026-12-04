# EasyME

A lightweight, zero-cable, Applied Energistics-inspired digital storage network plugin for **PaperMC 26.3** (Java 25).

## Features

- **Storage Drives (No 63-Item-Type Limit)** — Enforces `max_stack_size = 1` via Paper's Data Component API and tracks each drive by a unique `me_drive_uuid` in its PersistentDataContainer (PDC).
  - **2k Drive**: 2,048 items (32 stacks)
  - **8k Drive**: 8,192 items (128 stacks)
  - **32k Drive**: 32,768 items (512 stacks)
  - **256k Drive**: 262,144 items (4,096 stacks)
- **Non-Destructive Drive Upgrades** — Upgrading a drive in a crafting table preserves its `me_drive_uuid` and updates its tier/capacity in place. Works even when a drive is 100% full with zero item migration or data loss.
- **Zero-Cable Linking** — Shift-right-click any placed **ME Drive Bay** with an **ME Terminal** or **Wireless Terminal** to link them. Place Terminals anywhere within range (default: 64 blocks) or access remotely with a Wireless Terminal.
- **Native Paper 26.3 Search Dialog & Row-Scrolling Terminal** — Per-viewer sessions with multi-word AND search (`#enchant`, `$lore`, `@material` prefixes), 3 sort modes (`Quantity`, `A–Z`, `Item Type`), page & single-row scrolling, Quick-Dump, and live multi-viewer sync.
- **Block Protection** — ME blocks are protected from pistons, explosions, and hoppers, while behaving like normal chests for player access.
- **Dropped Item Protection** — Dropped Storage Drives, Range Boosters, and Dimensional Cards are immune to fire, lava, explosions, and the void, and by default never despawn.
- **Wireless Network Upgrades** — Extend Wireless Terminal range with Range Boosters, or unlock unlimited cross-dimension access with a Dimensional Wireless Card.
- **FreeRPG Reborn Integration** *(optional)* — Unlock Wireless Auto-Restock through the Building skill. See [FreeRPG Reborn Integration](#freerpg-reborn-integration).
- **Zero-Config SQLite + Optional MySQL/MariaDB** — Powered by HikariCP with in-memory caching, periodic async flushing, and synchronous flush on shutdown.

## Requirements

- **Server**: PaperMC 26.3+
- **Java**: Java 25+
- **Optional**: [FreeRPG Reborn](https://github.com/PieterGeschiere/Minecraft_FreeRPG) for Wireless Auto-Restock

## FreeRPG Reborn Integration

EasyME connects to [FreeRPG Reborn](https://github.com/PieterGeschiere/Minecraft_FreeRPG) automatically when both plugins are installed. It is a soft dependency: without it, EasyME works normally and only Auto-Restock is unavailable.

**Wireless Auto-Restock** unlocks at **Building level 100**:

1. Link a **Wireless Terminal** to your ME Drive Bay.
2. Sneak + left-click while holding the terminal to toggle Auto-Restock on or off.
3. Keep the terminal in your inventory or offhand while building. When you place the last block of a stack, a new stack of that exact block is withdrawn from your network.

Auto-Restock follows the normal wireless range and dimension rules (including Range Boosters and the Dimensional Wireless Card) and does not apply in Creative mode. FreeRPG Reborn also shows your Auto-Restock status in the Building skill tree.

Both settings can be changed in `config.yml`:

```yaml
integrations:
  freerpg:
    enabled: true
    auto-restock-building-level: 100
```

> FreeRPG Reborn registers itself as `FreeRPG` on the server, so the startup log and config keys use that name.

## Building from Source

```bash
./gradlew build
```

On Windows PowerShell:

```powershell
.\gradlew.bat build
```

The shaded plugin JAR is output to `build/libs/EasyME-1.0.0.jar`.

## Installation & Configuration

1. Drop `EasyME-1.0.0.jar` into your Paper 26.3 server's `plugins/` folder.
2. Start the server. SQLite (`plugins/EasyME/easyme.db`) works out of the box with zero configuration.
3. Optionally edit `plugins/EasyME/config.yml` to switch to MySQL/MariaDB, adjust `network.terminal-range`, enable `network.wireless-cross-dimension`, tune `persistence.flush-interval-seconds`, toggle `protection.dropped-items-never-despawn`, or adjust the [FreeRPG Reborn integration](#freerpg-reborn-integration).

## Crafting Recipes

All recipes are shaped 3×3 crafting table recipes:

- **ME Drive Bay**: Iron Ingots on sides, Redstone Block top-center, Chest center, Diamond bottom-center.
- **ME Terminal**: Iron Ingots in corners, Glass Pane top-center, Redstone left/right, Crafting Table center, Ender Pearl bottom-center.
- **Wireless Terminal**: Eye of Ender top-center, Iron Ingot + **ME Terminal** + Iron Ingot middle row, Redstone Block bottom-center.
- **2k Storage Drive**: Glass + Redstone + Glass / Redstone + Chest + Redstone / 3× Iron Ingot.
- **8k Storage Drive**: Redstone corners, Gold Ingot edges, **2k Drive** center.
- **32k Storage Drive**: Glowstone corners, Diamond edges, **8k Drive** center.
- **256k Storage Drive**: Amethyst Shard corners, Netherite Ingot top, Diamond sides, Nether Star bottom, **32k Drive** center.
- **Wireless Range Booster** *(+64 blocks per booster, up to 16 per Drive Bay)*: Netherite Scrap corners, Eye of Ender top-center, Echo Shards left/right, Diamond Block center, Redstone Block bottom-center.
- **Dimensional Wireless Card** *(unlimited cross-dimension access for one network)*: Netherite Ingot corners, Nether Stars top/bottom, End Crystals left/right, **Wireless Range Booster** center.

## Commands & Permissions

| Command | Description | Permission |
| --- | --- | --- |
| `/easyme guide` *(or `/easyme help` / `/easyme`)* | Open the in-game interactive EasyME Recipe & Quick-Start Guide GUI | `easyme.use` |
| `/easyme give <player> <item>` | Give an EasyME block, terminal, or storage drive | `easyme.admin` |
| `/easyme drives [orphaned\|all]` | List unmounted/orphaned (or all) drives with clickable recovery suggestions | `easyme.admin` |
| `/easyme recover <uuid_prefix> [player] [--force]` | Re-issue a Storage Drive item by UUID or prefix (`--force` detaches a mounted drive) | `easyme.admin` |
| `/easyme reload` | Reload `config.yml` and flush interval | `easyme.admin` |
| `/easyme info` | Display plugin version, DB backend, and range settings | `easyme.admin` |

- `easyme.use` *(default: true)* — Allows crafting and using EasyME blocks, drives, and terminals.
- `easyme.admin` *(default: op)* — Admin commands (`/easyme give`, `drives`, `recover`, `reload`, `info`).

## Search Syntax (Terminal GUI)

Click the **Search Compass (Slot 47)** in the Terminal GUI to open Paper's native search dialog (or right-click to clear):

| Prefix | Matches | Example |
| --- | --- | --- |
| *(none)* | Material, display name, lore, enchantments, potions, armor trims | `dia pick` |
| `#` | Enchantments & stored book enchantments only | `#fortune` |
| `$` | Item lore lines only | `$soulbound` |
| `@` | Material / item group keyword | `@log`, `@wool` |

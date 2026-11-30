# EasyME

A lightweight, zero-cable, Applied Energistics-inspired digital storage network plugin for **PaperMC 26.3** (Java 25).

## Features

- **Storage Drives (No 63-Item-Type Limit)** — Enforces `max_stack_size = 1` via Paper's Data Component API and tracks each drive by a unique `me_drive_uuid` in its PersistentDataContainer (PDC).
  - **16k Drive**: 16,384 items (256 stacks)
  - **64k Drive**: 65,536 items (1,024 stacks)
  - **256k Drive**: 262,144 items (4,096 stacks)
  - **1M Drive**: 1,048,576 items (16,384 stacks)
- **Non-Destructive Drive Upgrades** — Upgrading a drive in a crafting table preserves its `me_drive_uuid` and updates its tier/capacity in place. Works even when a drive is 100% full with zero item migration or data loss.
- **Zero-Cable Linking** — Shift-right-click any placed **ME Drive Bay** with an **ME Terminal** or **Wireless Terminal** to link them. Place Terminals anywhere within range (default: 64 blocks) or access remotely with a Wireless Terminal.
- **Native Paper 26.3 Search Dialog & Row-Scrolling Terminal** — Per-viewer sessions with multi-word AND search (`#enchant`, `$lore`, `@material` prefixes), 3 sort modes (`Quantity`, `A–Z`, `Item Type`), page & single-row scrolling, Quick-Dump, and live multi-viewer sync.
- **Trust Manager & Block Protection** — Built-in Trust Manager GUI on every Drive Bay; ME blocks are protected from pistons, explosions, and hoppers.
- **Zero-Config SQLite + Optional MySQL/MariaDB** — Powered by HikariCP with in-memory caching, periodic async flushing, and synchronous flush on shutdown.

## Requirements

- **Server**: PaperMC 26.3+
- **Java**: Java 25+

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
3. Optionally edit `plugins/EasyME/config.yml` to switch to MySQL/MariaDB, adjust `network.terminal-range`, enable `network.wireless-cross-dimension`, or tune `persistence.flush-interval-seconds`.

## Crafting Recipes

All recipes are shaped 3×3 crafting table recipes:

- **ME Drive Bay**: Iron Ingots on sides, Redstone Block top-center, Chest center, Diamond bottom-center.
- **ME Terminal**: Iron Ingots in corners, Glass Pane top-center, Redstone left/right, Crafting Table center, Ender Pearl bottom-center.
- **Wireless Terminal**: Eye of Ender top-center, Iron Ingot + **ME Terminal** + Iron Ingot middle row, Redstone Block bottom-center.
- **16k Storage Drive**: Glass + Redstone + Glass / Redstone + Chest + Redstone / 3× Iron Ingot.
- **64k Storage Drive**: Redstone corners, Gold Ingot edges, **16k Drive** center.
- **256k Storage Drive**: Glowstone corners, Diamond edges, **64k Drive** center.
- **1M Storage Drive**: Amethyst Shard corners, Netherite Ingot top, Diamond sides, Nether Star bottom, **256k Drive** center.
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
- `easyme.admin` *(default: op)* — Admin commands, breaking any ME Drive Bay, and managing any network's trust list.

## Search Syntax (Terminal GUI)

Click the **Search Compass (Slot 47)** in the Terminal GUI to open Paper's native search dialog (or right-click to clear):

| Prefix | Matches | Example |
| --- | --- | --- |
| *(none)* | Material, display name, lore, enchantments, potions, armor trims | `dia pick` |
| `#` | Enchantments & stored book enchantments only | `#fortune` |
| `$` | Item lore lines only | `$soulbound` |
| `@` | Material / item group keyword | `@log`, `@wool` |

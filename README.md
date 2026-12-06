# NEI Kit

[简体中文](README.zh-CN.md)

NEI Kit adds live crafting-tree tracking, world machine markers, and recipe tab controls to GTNH's NotEnoughItems.

![NEI Kit in a GTNH workshop and the same crafting plan in the mobile LAN tracker](docs/images/overview.png)

## Install

Put `nei-kit-1.1.1.jar` in the client's `mods` folder. This release targets GTNH 2.9.2 on Minecraft 1.7.10 with NEI 2.8.176-GTNH and UniMixins 0.3.1. [Download v1.1.1](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.1.1)

Open **Mods → NEI Kit → Config** or run `/neikit` in a world. Changes apply when you save. Run `/neikit help` for the command list.

## Crafting tracker

Open a bookmark group's crafting tree in NEI, enable **Inventory Snapshot** in the toolbar, and return to the world. The HUD updates from your inventory and lists crafts in dependency order. Set its corner, margins, width, and row limit in **Crafting HUD**.

Once your inventory contains the requested crafting targets, the HUD and world markers clear. Editing or reopening the crafting tree starts a new tracking session.

Pink marks materials to gather, green marks crafts with inputs ready, and yellow marks crafts still waiting on inputs. When every remaining step can be finished at a crafting table with the materials on hand, the HUD turns blue. GregTech programmed circuits appear beside the machine name using the item icon for the required setting.

[See the machine markers in the GTNH workshop screenshot](docs/images/workshop.png)

### Machine markers

The active tree marks nearby compatible machines through walls. Each marker shows the product, remaining output, craft count, and recipe category. **Machine markers** has a range setting (24 blocks by default), a world marker scale (0.5×–2×), and a toggle for outlines in the marker's readiness color. The outlines are off by default. Automatic mode hides both crafting-table categories by default.

Multiblock outlines follow the outer silhouette from the current viewing angle.

World markers count available items and fluids in supported machine inputs alongside the player's inventory. Validated GregTech multiblocks are marked at their center, with range measured from their nearest structure block. Aim at a multiblock to reveal the ports that need loading. A combined input shows whether it needs items, fluids, or both. A shared input gets one label and links to the targeted structures in view. Machine data is available in singleplayer and on multiplayer servers running the same NEI Kit build as the client. Without server support, world markers use the player's inventory and point to individual machine blocks or controllers. The fixed crafting HUD and LAN tracker use the player's inventory.

| Command | Action |
| --- | --- |
| `/neikit handler display <category ID> <true\|false>` | Set a category's visibility in automatic mode. |
| `/neikit handler manual_assign <true\|false>` | Switch between manual and automatic matching. |
| `/neikit handler assign <category ID>` | Assign the machine you're looking at to a category. |
| `/neikit handler revoke` | Remove the assignment from the block you're looking at. |

Hold Shift over an NEI category tab to see its ID, or look it up in `config/neikit-recipe-tabs.txt`. Manual assignments are stored locally per world or server and dimension.

### LAN tracker

Turn on **Share crafting plan** under **LAN sharing**, then open the URL from chat in a browser on the same network. The page fits phones and desktops, updates about once a second, and follows the game's language. It shows circuit settings as text, such as `Assembler[24]`. Sharing is off by default and uses port `8765` when enabled.

## Recipe tabs

NEI Kit writes `config/neikit-recipe-tabs.txt` with the ID and localized name of each category. The list updates as NEI registers categories and when the game language changes.

Edit **Recipe tabs** in the config screen or the `recipetabs` section of `config/neikit.cfg`. The `order` list puts matching tabs first and keeps NEI's order for the rest. The `hidden` list takes precedence. The rules apply after NEI's filters and affect the tabs themselves, so recipes and bookmarks remain available.

- `/neikit recipetabs diagnose` reports unknown IDs and entries in both lists.
- `/neikit recipetabs reload` applies edits from disk.

## Build

Install JDK 25 and JDK 8. Use JDK 25 to run `./gradlew build` or `gradlew.bat build` on Windows. The build uses the Java 8 toolchain and puts the release JAR in `build/libs/`.

## License

[MIT](LICENSE)

## AI Usage Disclosure

This mod was coded by GPT Sol 6.2.

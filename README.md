# NEI Kit

[简体中文](README.zh-CN.md)

NEI Kit extends GTNH's NotEnoughItems with a Preparation Area, a crafting HUD, in-world machine markers, a live LAN tracker, and recipe tab controls.

![NEI Kit in a GTNH workshop and the same crafting plan on a phone](docs/images/overview.png)

## Install

Put the JAR in your client's `mods` folder. NEI Kit targets GTNH 2.9.2 on Minecraft 1.7.10 with NEI 2.8.176-GTNH and UniMixins 0.3.1 or newer. [Download 1.3.0](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.3.0)

The Preparation Area needs ModularUI2. In multiplayer, install NEI Kit and ModularUI2 on both sides to use it. A matching NEI Kit build on the server also enables machine inventory checks, multiblock outlines, and input hints.

Open **Mods → NEI Kit → Config** or run `/neikit` for settings. Use `/neikit help` for commands.

## Pull materials and craft

Hover over a bookmark crafting chain in a supported container. Use `V` for all materials, `Shift+V` for missing materials, or `Ctrl+V` for steps you can craft with the stock already available. If a chest holds diamonds and logs and you still need to make planks and sticks for a diamond pickaxe, `Ctrl+V` pulls only the logs.

Click the chest above NEI's wrench to open the Preparation Area. Vanilla chests unlock 27 storage slots each, up to 32 chests. Ctrl-click the button to choose where pulled items go first. The chat reports how many went into the area.

With a crafting tree active, materials are grouped by recipe and each stack shows the output it is for. Green means the ingredient is ready for that step. Yellow means more is needed. Hover over a stack to see the shortage and what the ingredient makes.

![The Preparation Area in game, with recipe icons, color-coded material slots, and a shortage tooltip](docs/images/preparation-area.png)

Click **Take** or press `Ctrl+V` to move staged materials for ready steps into your inventory. Both actions count fluid already in nearby compatible machines. Shift-click **Fill** to fill your inventory, or Ctrl+Shift-click **Empty** to drop anything that will not fit. Use `Shift+C` at the built-in workbench to craft from both inventories.

## Track a crafting tree

Open an NEI bookmark group's crafting tree and enable **Inventory Snapshot**. The HUD shows the remaining steps in dependency order. Purple marks steps that are ready once you take their materials from the Preparation Area. When the rest of the tree can be made at a crafting table, steps ready from your inventory turn blue. Once you obtain the requested outputs, the HUD and world markers stay clear until you reopen or edit the tree.

Nearby compatible machines are marked through walls. Each category is shown once below its recipes, and each craft count shows that step's readiness color. GregTech circuit configurations appear as icons beside the count. With server support, markers count items and fluids already in machine inputs. Aim at a multiblock to see where to add missing materials.

![GregTech assembly line outlined through a glass wall, with item and fluid inputs marked](docs/images/multiblock-outline.png)

Adjust the HUD and machine markers independently in the config screen. Use `/neikit handler` commands to hide categories or assign machines by hand. Hold Shift over a recipe tab to find its category ID.

Enable **Share crafting plan** and open the link from chat on any device on the same network. The page updates live and follows the game's language.

## Recipe tabs

Pin categories to the left in your chosen order or hide them under **Recipe tabs**. The remaining tabs keep their original order. Find category IDs in `config/neikit-recipe-tabs.txt`. Use `/neikit recipetabs diagnose` to check the lists and `/neikit recipetabs reload` to apply changes from disk.

## Build and license

Run `./gradlew build` with JDK 25 and a Java 8 toolchain. On Windows, run `gradlew.bat build`. The JAR is in `build/libs/`. [MIT license](LICENSE)

## AI Usage Disclosure

This mod was coded by GPT Sol 6.2.

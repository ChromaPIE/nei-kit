# NEI Kit

[简体中文](README.zh-CN.md)

NEI Kit adds a crafting HUD, in-world machine markers, a LAN tracker, and recipe tab controls to GTNH's NotEnoughItems.

![NEI Kit in a GTNH workshop and the same crafting plan on a phone](docs/images/overview.png)

## Install

Place the NEI Kit JAR in the client's `mods` folder. NEI Kit targets GTNH 2.9.2 on Minecraft 1.7.10 with NEI 2.8.176-GTNH and UniMixins 0.3.1. [Releases](https://github.com/ChromaPIE/nei-kit/releases)

Open **Mods → NEI Kit → Config** or run `/neikit` in a world. Changes apply when you save. Run `/neikit help` for commands.

## Preparation Area

Click the chest above NEI's wrench to open the Preparation Area. Add up to 32 vanilla chests to unlock 27 slots each. Ctrl-click the chest button to cycle between preparation first, inventory first, and inventory only.

Use `V`, `Shift+V`, or `Ctrl+V` on a bookmark crafting chain to pull all, missing, or currently craftable materials. The chat reports how many items reached the area. Materials run across the grid in recipe order. Shared ingredients are split by recipe, and each stack shows its step's output in the upper right.

`Ctrl+V` checks your inventory, the Preparation Area, and the open compatible storage container. It pulls only the items needed for complete batches. In the Preparation Area, `Ctrl+V` and **Take** move staged materials into your inventory. Both actions count fluid already in the inputs of a compatible machine within range.

Green slots indicate that the ingredient is ready for the step. Yellow indicates a shortage. Hover over a stack to see how many more are needed, along with the step's recipe category and output. If the tree includes a recipe for the ingredient, the second line shows whether its inputs are ready. Otherwise, it reads “Base material”.

Fluid use and shortages appear in mB. When several steps share a partially drainable container, each shows its own usage. Taking the container from any step removes all its entries. Fixed-volume cells split into whole units by recipe.

Shift-click **Fill** to fill your inventory, or Ctrl+Shift-click **Empty** to also drop the overflow. Use the NEI workbench recipe's transfer button to fill the crafting grid from both inventories, or use `Shift+C` to craft. Closing the area returns the grid contents to your inventory and drops any overflow.

The Preparation Area uses ModularUI2 and requires NEI Kit on both sides in multiplayer.

## Crafting HUD

Open a bookmark group's crafting tree in NEI and turn on **Inventory Snapshot**. Back in the world, the HUD lists the remaining crafts in dependency order. Pink marks materials to gather, green marks ready crafts, purple marks ready crafts that need materials from the Preparation Area, and yellow marks crafts that still need inputs. Ready workbench steps turn blue when all remaining steps can be made at a crafting table. GregTech circuit settings appear as item icons.

Once you have the requested outputs, the HUD and world markers stay clear even if you use the items. Reopen or edit the tree to resume tracking. You can configure the HUD's position, width, and row limit independently of the world markers.

## Machine markers

The active tree marks compatible machines through walls. Each panel shows the output, remaining craft count, and recipe category. Adjust range and scale under **Machine markers** and turn on **Outlines** to highlight machines in their readiness color. Multiblocks are marked at their center and outlined along their silhouette.

World markers count items and fluids already in supported machine inputs. Aim at a multiblock to see where to add missing items or fluids, including combined inputs. On multiplayer servers, install the same NEI Kit build on both sides to enable machine inventory, structure outlines, and input hints. On a server without NEI Kit, markers use your inventory and point to individual machines or controllers.

![GregTech assembly line outlined through a glass wall, with the targeted item and fluid inputs marked](docs/images/multiblock-outline.png)

Automatic matching uses NEI's recipe categories and hides crafting-table categories by default. Hold Shift over an NEI category tab to find its ID.

| Command | Action |
| --- | --- |
| `/neikit handler display <category ID> <true\|false>` | Show or hide a category in automatic mode. |
| `/neikit handler manual_assign <true\|false>` | Switch between manual and automatic matching. |
| `/neikit handler assign <category ID>` | Assign the block you are looking at. |
| `/neikit handler revoke` | Remove the assignment from the block you are looking at. |

## LAN tracker

Enable **Share crafting plan** and open the chat link on a device on the same network. The page updates live, fits phones and desktops, and follows the game's language. Circuit settings appear as text, such as `Assembler[24]`.

## Recipe tabs

Use **Recipe tabs** in the config screen to pin categories to the left in your chosen order or hide them. Hidden categories take precedence, and the remaining tabs keep their NEI order. Find category IDs in `config/neikit-recipe-tabs.txt`.

- `/neikit recipetabs diagnose` reports unknown IDs and entries in both lists.
- `/neikit recipetabs reload` applies edits from `config/neikit.cfg`.

## Build and license

Run `./gradlew build` with JDK 25 and a Java 8 toolchain. On Windows, use `gradlew.bat build`. The mod JAR is in `build/libs/`. [MIT license](LICENSE)

Run `./gradlew -PtestInstance runObfClient` to launch the release build with the test mods in `run/test-instance/`.

## AI Usage Disclosure

This mod was coded by GPT Sol 6.2.

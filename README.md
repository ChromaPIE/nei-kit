# NEI Kit

[简体中文](README.zh-CN.md)

NEI Kit adds crafting tree tracking, machine markers, a Preparation Area, automatic GregTech machine filling, and recipe tab management to GTNH’s NotEnoughItems.

![NEI Kit in a GTNH workshop and the same crafting plan on a phone](docs/images/overview.png)

## Install

Put the JAR in your client's `mods` folder. NEI Kit targets GTNH 2.9.3 on Minecraft 1.7.10 and requires NEI 2.8.178 or newer and UniMixins 0.3.1 or newer. [Download 1.3.3](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.3.3)

The Preparation Area and recipe tab manager require ModularUI2. In multiplayer, install the same version of NEI Kit on the client and server to enable machine inventory checks, multiblock outlines, input hints, and automatic machine filling. The Preparation Area also requires ModularUI2 on both sides.

Run `/neikit` for settings or `/neikit help` for commands.

## Track a crafting tree

Open an NEI bookmark group’s crafting tree and enable **Inventory Snapshot**. The HUD shows the remaining steps and materials, prioritizing the focused recipe and steps you can craft from carried items. World markers point to nearby compatible machines. Enable **Share crafting plan** to follow progress on another device on your local network.

![GregTech assembly line outlined through a glass wall, with item and fluid inputs marked](docs/images/multiblock-outline.png)

Aim at a machine or multiblock controller and run `/neikit fav` to mark it as a favorite or `/neikit unfav` to remove it. Once a recipe category has favorites, only those machines get markers.

## Pull and prepare materials

In a supported container, hover over a bookmarked crafting chain and press `Ctrl+V` to pull only the materials for steps you can craft now.

Click the chest above NEI’s settings button to open the Preparation Area. Ctrl-click it to choose whether pulled materials go there or to your inventory first. The Preparation Area groups materials by recipe and supplies them directly for crafting and machine filling.

When the current bookmark page has a single crafting tree, opening the Preparation Area restores it automatically. Use the dropdown above your inventory to filter recipes by machine.

- Click **Take** or press `Ctrl+V` over a crafting chain to collect materials for all craftable recipes matching the filter.
- Hold Ctrl and click **Batch** to collect as many whole crafts as will fit for the first eligible recipe in dependency order. The HUD and web tracker show the batch size alongside the remaining craft count.
- Shift-click to fill your inventory or Ctrl-Shift-click to take all staged items, including hidden items. Excess items drop on the ground.

With AE2 and AE2 Fluid Crafting, press `V` over a fluid icon or bookmark group in an ME terminal to stage native fluids for GregTech machine inputs. `Shift+V` subtracts staged fluid and `Ctrl+V` over a crafting group selects materials for complete crafts. Each group of up to 64,000 mB of the same fluid and NBT uses one capacity slot. Click a fluid with an empty container to fill it, or Shift-click with an empty cursor to return it to the selected ME network. With no network selected, a manual terminal pull provides a return destination. The server checks insertion permission separately.

### Connect to ME storage

**Auto-refill from the selected ME network** is on by default. Enable **Inventory Snapshot** for the tracked tree. In an ME terminal, press `Shift+V` over its bookmark group or in the tree to pull everything missing from the chain. The regular group pull (`V`) and craftable-only pull (`Ctrl+V`) also select the network. Pulling a single icon leaves the selection intact.

You can also aim at an ME component and run `/neikit me bind`. Click **ME** in the Preparation Area to inspect pending amounts, retry, switch between networks verified this session or disconnect. Use `/neikit me status` to check the connection and `/neikit me unbind` to disconnect.

The server checks your permissions and network power on each operation. After connecting through a physical, wireless or Entangled terminal, you can close it and move on. The selection lasts until you disconnect or leave the server. As outputs arrive, NEI Kit stages only the intermediates needed by later steps. The current machine waits only if delivery can unlock another craft there. Final products stay in ME storage and the HUD and LAN page update when they are confirmed.

![The Preparation Area in game, with recipe icons, color-coded material slots, and a shortage tooltip](docs/images/preparation-area.png)

## Fill a GregTech machine

Open a machine while tracking a crafting tree to see which recipes are ready and what to insert. Input hints count items and fluids in your inventory and the machine.

Enable **Bookmark recipe reference** under Machine markers in `/neikit` to show the current recipe and its category beside or below bookmarks. **Machine input hints** show animated borders and quantities for a selected recipe that needs hand loading or a batch you took for hand loading. The hints pause during automatic crafting. Use NEI’s `S` or `+` to choose the recipe, and press `S` over an empty area to clear the choice. Bind **Sort by recipe** in Controls to arrange the 27 backpack slots in recipe input order while a machine is open.

![The extruder highlights two sets of materials and requests 12 steel ingots for steel gears](docs/images/machine-input-hints.png)

Open a basic electric or steam machine, or an input bus or hatch on a formed multiblock. Click `+` on an NEI recipe or press `S` to preview it.

- Shift-click `+` or press `Shift+S` to load as many crafts as fit.
- Ctrl-Shift-click `+` to add one craft.
- Press `Ctrl+Shift+S` over a bookmark to add the bookmarked number of crafts, up to 64.
- Use NEI’s **Craft Items** key on a bookmarked crafting chain to run the steps this machine can handle in dependency order.

NEI Kit supplies the missing items and fluids and sets the programmed circuit and GTNR virtual mold for the recipe. Multiblocks respect input separation and paint colors. Each dual input hatch works independently. Assembly lines follow recipe order.

## Recipe tabs

Run `/neikit tabmanager` to pin, reorder, or hide recipe tabs. NEI Guess and NECH add pinyin search.

![The recipe tab manager with pinned tabs on the left and a searchable list on the right](docs/images/recipe-tab-manager.png)

## Build and license

Run `./gradlew build` with JDK 25 and a Java 8 toolchain. On Windows, run `gradlew.bat build`. The JAR is in `build/libs/`. [MIT license](LICENSE)

## AI Usage Disclosure

This mod was coded by GPT Sol 6.2.

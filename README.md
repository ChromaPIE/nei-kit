# NEI Kit

[简体中文](README.zh-CN.md)

NEI Kit adds crafting tree tracking, machine markers, a Preparation Area, automatic GregTech machine filling, and recipe tab management to GTNH’s version of NotEnoughItems (NEI).

![NEI Kit in a GTNH workshop and the same crafting plan on a phone](docs/images/overview.png)

## Install

Put the JAR in your client's `mods` folder. NEI Kit targets GTNH 2.9.3 on Minecraft 1.7.10 and requires NEI 2.8.178 or newer and UniMixins 0.3.1 or newer. [Download 1.3.3](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.3.3)

The Preparation Area and recipe tab manager require ModularUI2. In multiplayer, install the same version of NEI Kit on the client and server to enable machine inventory checks, multiblock outlines, input hints, and automatic machine filling. The Preparation Area also requires ModularUI2 on both sides.

Run `/neikit` for settings or `/neikit help` for commands.

## Track a crafting tree

Open a crafting tree from an NEI bookmark group and enable **Inventory Snapshot** to start tracking your progress.

The HUD shows unfinished crafting steps and how much of each material you still need. Steps you can complete with the materials on hand appear first. In-world markers point to nearby machines that can perform these steps.

Enable **Share crafting plan** to follow your progress in real time on a phone or computer connected to the same local network.

![GregTech assembly line outlined through a glass wall, with item and fluid inputs marked](docs/images/multiblock-outline.png)

## Pull and prepare materials

Open a supported container and hover over a crafting chain in your NEI bookmarks. Use the following shortcuts to pull materials from the container.

| Shortcut | Action |
| --- | --- |
| `Shift+V` | Pull the missing materials for the entire crafting chain. |
| `Ctrl+V` | Pull only the materials needed for the steps you can perform now. |

Click the chest icon above NEI’s settings button to open the **Preparation Area**. Here you can filter recipes by machine type and pull materials in batches.

NEI Kit can use materials directly from the Preparation Area when crafting or filling machines.

![The Preparation Area in game, with recipe icons, color-coded material slots, and a shortage tooltip](docs/images/preparation-area.png)

## GregTech machine filling and automatic crafting

### Automatically fill a machine from a crafting chain

Open the interface of a GregTech machine or a multiblock’s input bus or hatch. Hover over a crafting chain in your NEI bookmarks and press NEI’s **Craft Items** key. NEI Kit follows the recipe dependencies to run the steps the current machine can perform.

When filling a machine automatically, NEI Kit compares the recipe requirements with the items and fluids already in the machine, supplies the missing amounts, and sets the programmed circuit and GTNR virtual mold as required by the recipe.

For multiblocks, NEI Kit supports input bus separation, color-coded input routing, and dual input hatches. It also loads assembly line inputs in the order specified by the recipe.

### Fill a machine for a single recipe

On an NEI recipe page, use the following controls to fill a machine for a single recipe.

| Control | Action |
| --- | --- |
| Click the `+` button or press `S` | Preview how the recipe’s inputs will be loaded. |
| Press `Shift+S` | Load as much as the machine can hold in the proportions required by the recipe. |

When filling a machine manually, you can see which materials the current recipe still needs and how much of each to add.

![The extruder highlights two sets of materials and requests 12 steel ingots for steel gears](docs/images/machine-input-hints.png)

## Automatically refill from an ME network

### Link an ME network

You can link an ME network in either of two ways.

- Pull materials for the crafting chain you’re tracking from an ME terminal.
- Aim at a component of the ME network and run `/neikit me bind`.

### Automatically retrieve intermediate products

When a machine sends its outputs directly to the linked ME network, the Preparation Area automatically retrieves the intermediate products needed for later crafting steps.

Open the next machine to continue crafting with the intermediate products in the Preparation Area. The final products of the crafting chain stay in the ME network.

### Extract fluids

With AE2 Fluid Crafting installed, NEI Kit can also extract the fluids required by a recipe directly from the ME network and transfer them into GregTech machines.

## Recipe tabs

Run `/neikit tabmanager` to pin, reorder, or hide recipe tabs. NEI Guess and NECH add pinyin search.

![The recipe tab manager with pinned tabs on the left and a searchable list on the right](docs/images/recipe-tab-manager.png)

## Build and license

Run `./gradlew build` with JDK 25 and a Java 8 toolchain. On Windows, run `gradlew.bat build`. The JAR is in `build/libs/`. [MIT license](LICENSE)

## AI Usage Disclosure

This mod was coded by GPT Sol 6.2.

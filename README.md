# NEI Kit

[简体中文](README.zh-CN.md)

NEI Kit adds features to GTNH's version of NotEnoughItems.

- Follow your crafting tree live on the HUD or on another device on your local network.
- Find the machines you need for each crafting step with in-world markers.
- Send crafting materials to an expandable Preparation Area in one action. Take them out at any time or use them directly for crafting.
- Hide or reorder NEI recipe tabs in the config.

![NEI Kit in a GTNH workshop and the same crafting plan on a phone](docs/images/overview.png)

## Install

Put the JAR in your client's `mods` folder. NEI Kit targets GTNH 2.9.3 on Minecraft 1.7.10 and requires NEI 2.8.178 or newer and UniMixins 0.3.1 or newer. [Download 1.3.3](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.3.3)

The Preparation Area requires ModularUI2 (2.3.99-1.7.10 in GTNH 2.9.3). To use it in multiplayer, install both NEI Kit and ModularUI2 on the client and server. A matching NEI Kit build on the server also enables machine inventory checks, multiblock outlines, and input hints.

Open **Mods → NEI Kit → Config** or run `/neikit` for settings. Use `/neikit help` for commands.

## Pull materials and craft

In a supported container, hover over a bookmarked crafting chain and press `Ctrl+V` to pull only the materials for steps you can craft now. This saves inventory space for the steps you can do first, even on large crafting jobs.

Click the chest button above NEI's settings wrench to open the Preparation Area. Ctrl-click the button to choose whether materials pulled from crafting chains go to the area or your inventory first.

With a crafting tree active, the Preparation Area groups materials by recipe. An icon on each stack shows what it is used to craft.

![The Preparation Area in game, with recipe icons, color-coded material slots, and a shortage tooltip](docs/images/preparation-area.png)

Click **Take** or press `Ctrl+V` to move materials for ready steps from the Preparation Area into your inventory. Shift-click **Fill** to fill your inventory. Ctrl+Shift-click **Empty** to clear the area and drop anything that will not fit.

## Track a crafting tree

Open an NEI bookmark group's crafting tree and enable **Inventory Snapshot**. The HUD shows the remaining steps in the order you need to do them.

- **Green** means the materials are ready and you can craft the recipe now.
- **Yellow** means some materials are missing.
- **Purple** means the materials are ready, with some or all of them in the Preparation Area.
- **Blue** marks steps you can craft from your inventory when all remaining steps can be done at a crafting table.

Once you obtain the requested outputs, the HUD and world markers stay clear until you reopen or edit the tree.

Markers and optional outlines show nearby compatible machines through walls. Each craft count takes the color of that step's material status. With server support, the markers count items and fluids already in machine inputs.

![GregTech assembly line outlined through a glass wall, with item and fluid inputs marked](docs/images/multiblock-outline.png)

Adjust the HUD and machine markers independently in the config screen. Use `/neikit handler` commands to hide categories or assign machines manually.

Enable **Share crafting plan** and open the link from chat on a device on the same local network to follow the plan live.

## Recipe tabs

Pin categories to the left in your chosen order or hide them under **Recipe tabs**. The remaining tabs keep their original order. Find category IDs in `config/neikit-recipe-tabs.txt`. Use `/neikit recipetabs diagnose` to check the lists and `/neikit recipetabs reload` to apply changes from disk.

## Build and license

Run `./gradlew build` with JDK 25 and a Java 8 toolchain. On Windows, run `gradlew.bat build`. The JAR is in `build/libs/`. [MIT license](LICENSE)

## AI Usage Disclosure

This mod was coded by GPT Sol 6.2.

# NEI Kit

[简体中文](README.zh-CN.md)

NEI Kit adds features to GTNH's version of NotEnoughItems.

- Follow your crafting tree live on the HUD or on another device on your local network.
- Find the machines you need for each crafting step with in-world markers.
- Send crafting materials to an expandable Preparation Area in one action. Take them out at any time or use them directly for crafting.
- Drag to reorder NEI recipe tabs and hide tabs you don’t use.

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

The HUD and machine markers show reusable items to the right of circuits by default. You can turn these icons off under **Crafting HUD**.

Aim at a machine or multiblock controller and run `/neikit fav` to mark it as a favorite or `/neikit unfav` to remove it. A recipe category can have several favorites. Once set, only those machines get markers for that category. Use `/neikit unfav all` to clear the category or `/neikit unfav allother` to remove its other favorites.

Use `/neikit handler display <id> <true|false>` to show or hide machine markers for a category.

Enable **Share crafting plan** and open the link from chat on a device on the same local network to follow the plan live.

## Fill a GregTech machine

Open a basic electric or steam machine, or an input bus or hatch on a formed multiblock. Click `+` on an NEI recipe or press `S` over an item or bookmark to preview the recipe in the machine’s slots. In multiplayer, install a version of NEI Kit that supports machine filling on both the client and server.

- Shift-click `+` or press `Shift+S` to load as many crafts as fit.
- Ctrl-Shift-click `+` to add one craft.
- Press `Ctrl+Shift+S` over a bookmark to add the bookmarked number of crafts, up to 64.
- Use NEI’s **Craft Items** key on a bookmarked crafting chain to run the steps this machine can handle in dependency order.

The machine uses items from its output slots first, then the Preparation Area, then your inventory. It sets or clears the programmed circuit to match the recipe and loads reusable items such as molds and lenses only once. Machines with a GTNR virtual mold selector select the mold automatically.

Fluid comes from the output tank first, then from the least full containers. The machine drains only what it needs from adjustable containers and takes whole buckets only when the tank has room. The transfer is canceled if unrelated inputs won’t fit back in your inventory, the input tank holds a different fluid, or there isn’t enough material for one more craft.

Multiblocks prioritize the open bus or hatch and respect input separation and paint colors. NEI Kit counts the items and fluids already in the selected group before adding materials. Each dual input hatch works independently. Assembly lines follow recipe order. Add-on buses and hatches can supply physical slots and tanks. GTNR’s Super Crafting Input ME hatch uses its manual slots and virtual mold slot.

## Machine input hints

Open a machine while tracking a crafting tree. When your inventory and the machine’s inputs together cover a step, matching stacks in your inventory get a colored border. Each step has its own color. Hover over a highlighted stack to see how many items to insert and what they will make.

![The extruder highlights two sets of materials and requests 12 steel ingots for steel gears](docs/images/machine-input-hints.png)

Items already loaded reduce the amount shown. Hover over a fluid container to see the fluid icon and the remaining volume in liters (L). With NEI Kit on the server, the check includes the multiblock’s other input buses and hatches. Manual input hints count materials in your inventory and the machine. You can turn off **Machine input hints** under **Machine markers**.

## Recipe tabs

With ModularUI2 installed, run `/neikit tabmanager`. Drag tabs to the left to pin them or back to the right to unpin them. Click the eye to toggle visibility. An empty left list restores NEI’s original order. Search the right list or clear the search to reorder it. NEI Guess and NECH add pinyin search.

![The recipe tab manager with pinned tabs on the left and a searchable list on the right](docs/images/recipe-tab-manager.png)

Find category IDs in `config/neikit-recipe-tabs.txt`. Use `/neikit recipetabs diagnose` to check the lists and `/neikit recipetabs reload` to apply changes from disk.

## Build and license

Run `./gradlew build` with JDK 25 and a Java 8 toolchain. On Windows, run `gradlew.bat build`. The JAR is in `build/libs/`. [MIT license](LICENSE)

## AI Usage Disclosure

This mod was coded by GPT Sol 6.2.

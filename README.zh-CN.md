# NEI Kit

[English](README.md)

NEI Kit 为 GTNH 版 NotEnoughItems 增加合成树跟踪、机器定位、集中备料、格雷机器自动入料和配方标签管理。

![GTNH 实机中的 NEI Kit 与手机上同步的合成计划](docs/images/overview.png)

### 聊天，玩服，交流新特性，欢迎加入【CHROOM - ON GTNH】：https://qm.qq.com/q/UAhkeZgGw8

## 安装

将 JAR 放入客户端的 `mods` 文件夹。适用于 GTNH 2.9.3（Minecraft 1.7.10），需要 NEI 2.8.178 或更高版本及 UniMixins 0.3.1 或更高版本。[下载 1.3.3](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.3.3)

备料区和配方标签管理器需要 ModularUI2。联机时，双端安装同版本的 NEI Kit 可启用机器库存读取、多方块轮廓、入料提示和自动入料。使用备料区还需双端安装 ModularUI2。

输入 `/neikit` 打开设置，`/neikit help` 查看命令。

## 跟踪合成树

打开 NEI 书签组的合成树并启用**物品栏快照**。HUD 按依赖顺序列出剩余步骤和备料状态，并在世界中标记附近可用的机器。启用**共享合成列表**后，可在同一局域网的其他设备上实时查看合成进度。

![格雷装配线隔着玻璃墙显示外轮廓，物品和流体输入仓均有标记](docs/images/multiblock-outline.png)

对准机器或多方块控制器，输入 `/neikit fav` 设为首选，`/neikit unfav` 取消首选。设有首选机器的配方类别只标记首选机器。

## 取料与备料

在支持的容器中，将鼠标指向书签合成链，按 `Ctrl+V` 只取当前可制作步骤所需的材料。

点击 NEI 设置按钮上方的箱子打开备料区，按住 `Ctrl` 点击可设置取料时优先放入备料区或背包。备料区按配方整理材料，可直接参与合成和机器入料。

![游戏内的备料区，显示产物图标、材料槽位颜色和缺料提示](docs/images/preparation-area.png)

## 格雷机器入料

跟踪合成树时打开机器，可查看当前能做的配方和还需投入的材料。入料提示会计入背包和机器中已有的物品与流体。

![挤压机中两组材料按颜色区分，悬停在钢锭上显示制作钢齿轮还需投入 12 个钢锭](docs/images/machine-input-hints.png)

打开电力或蒸汽基础机器，或已成型多方块的输入总线或输入仓。点击 NEI 配方页的 `+` 或按 `S` 预览配方。

- `Shift` 点击 `+` 或按 `Shift+S` 尽可能装满。
- `Ctrl+Shift` 点击 `+` 追加一次合成所需的材料。
- 在书签上按 `Ctrl+Shift+S` 按书签数量追加，最多 64 次。
- 对书签合成链使用 NEI 的“合成物品”快捷键，按依赖顺序执行当前机器能完成的步骤。

自动入料会补足缺少的物品和流体，并按配方设置编程电路和 GTNR 虚拟模具。多方块按总线输入隔离和染色设置选择仓室，双输入仓独立配料，装配线按配方顺序入料。

## 配方标签

输入 `/neikit tabmanager` 打开标签管理器，可置顶、重排或隐藏配方标签。安装 NEI Guess 或 NECH 后支持拼音搜索。

![配方标签管理器，左侧为置顶标签，右侧可搜索其余标签并切换显隐](docs/images/recipe-tab-manager.png)

## 构建与许可证

使用 JDK 25 和 Java 8 工具链运行 `./gradlew build`，Windows 下运行 `gradlew.bat build`。JAR 位于 `build/libs/`。[MIT 许可证](LICENSE)

## AI 使用声明

本模组由 GPT Sol 6.2 编码。

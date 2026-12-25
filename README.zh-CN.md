# NEI Kit

[English](README.md)

GTNH 版 NotEnoughItems 特性增强模组
- 用常驻于主视角的 HUD 叠加层实时跟踪合成树。也可借助局域网设备进行屏外跟踪
- 为世界中的机器显示指示标记，指导你完成合成
- 将合成材料一键暂存入可拓展的“备料区”，随时拿取并参与合成
- 拖拽重排 NEI 配方标签，按需隐藏标签

![GTNH 实机中的 NEI Kit 与手机上同步的合成计划](docs/images/overview.png)

### 聊天，玩服，交流新特性，欢迎加入【CHROOM - ON GTNH】：https://qm.qq.com/q/UAhkeZgGw8

## 安装

将 JAR 放入客户端的 `mods` 文件夹。适用于 GTNH 2.9.3（Minecraft 1.7.10），需要 NEI 2.8.178 或更高版本及 UniMixins 0.3.1 或更高版本。[下载 1.3.3](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.3.3)

备料区特性需额外安装 ModularUI2（GTNH 2.9.3 使用 2.3.99-1.7.10），且联机时双端均需安装 NEI Kit 和 ModularUI2。服务端安装同版本的 NEI Kit 后，还可读取机器库存、显示多方块轮廓和入料提示。

通过**模组 → NEI Kit → 配置**或 `/neikit` 打开设置。输入 `/neikit help` 查看命令。

## 取料与合成

在支持的容器界面中，鼠标指向书签合成链时，现可按 `Ctrl+V` **只拿取**当前可制作步骤所需的材料，避免在处理大体量的合成任务时，后续合成步骤的材料挤占背包空间，影响最近步骤的合成。

使用 NEI 配置按钮（“扳手”按钮）上方新增的备料区按钮打开备料区，合成链的物品拿取操作均可优先进入备料区而非玩家物品栏（可通过 CTRL 点击备料区按钮来配置）。

合成树激活后，备料区内的材料按配方分组，各堆叠均标有对应的产物图标。

![游戏内的备料区，显示产物图标、材料槽位颜色和缺料提示](docs/images/preparation-area.png)

点击**提取**或按 `Ctrl+V`，可将备料区中当前可制作步骤的材料移入背包。按住 Shift 点击可**填满**背包，按住 Ctrl+Shift 点击以**清空**备料区。

## 跟踪合成树

打开 NEI 书签组的合成树并启用**物品栏快照**。HUD 中的叠加层会按依赖顺序列出剩余步骤。

- 绿色：材料已备齐，可直接合成；
- 黄色：材料缺失
- 紫色：材料已齐，但部分或全部位于备料区
- 蓝色：剩余步骤都能在工作台完成。

取得所需数量的目标产物后，HUD 和世界标记会保持清空，直到重新打开或编辑合成树。

附近兼容的机器会透视显示高亮描边和标记，每步的合成次数也会以备料状态的指示色显示；服务端支持时，标记会考虑到机器输入仓内现存的物品和流体。

![格雷装配线隔着玻璃墙显示外轮廓，物品和流体输入仓均有标记](docs/images/multiblock-outline.png)

HUD 和世界机器标记默认在电路右侧显示其他不消耗物品，可在**合成叠加层**中关闭。

对准机器或多方块控制器，输入 `/neikit fav` 设为首选，`/neikit unfav` 取消首选。同一配方类别可设多台首选机器，设置后该类别只标记首选机器。`/neikit unfav all` 清空该类别的首选，`/neikit unfav allother` 取消该类别的其他首选。

用 `/neikit handler display <ID> <true|false>` 显示或隐藏指定类别的机器标记。

启用**共享合成列表**后，用同一局域网内的设备打开聊天栏里的链接即可实时查看。

## 入料提示

跟踪合成树时打开机器界面，若背包和当前机器的输入槽已备齐某一步的全部材料，背包中需要投入的物品就会亮起外框。不同步骤用不同颜色区分。悬停在高亮物品上，可查看还需投入的数量和将要制作的产物。

![挤压机中两组材料按颜色区分，悬停在钢锭上显示制作钢齿轮还需投入 12 个钢锭](docs/images/machine-input-hints.png)

提示数量会扣除已投入的材料。服务端安装 NEI Kit 后，还会计入同一多方块的其他输入总线和输入仓。备料区和 AE 存储中的材料需先取到背包或放入机器。可在**世界机器标记**中关闭**入料提示**。

## 配方标签

安装 ModularUI2 后，用 `/neikit tabmanager` 打开标签管理器。将标签拖到左侧置顶，拖回右侧取消置顶，点击眼睛图标切换显示。左侧为空时沿用 NEI 原顺序。右侧可搜索，清空搜索框后可拖拽排序。安装 NEI Guess 或 NECH 后支持拼音搜索。

![配方标签管理器，左侧为置顶标签，右侧可搜索其余标签并切换显隐](docs/images/recipe-tab-manager.png)

类别 ID 可在 `config/neikit-recipe-tabs.txt` 查询。用 `/neikit recipetabs diagnose` 检查列表，用 `/neikit recipetabs reload` 应用本地文件的修改。

## 构建与许可证

使用 JDK 25 和 Java 8 工具链运行 `./gradlew build`，Windows 下运行 `gradlew.bat build`。JAR 位于 `build/libs/`。[MIT 许可证](LICENSE)

## AI 使用声明

本模组由 GPT Sol 6.2 编码。

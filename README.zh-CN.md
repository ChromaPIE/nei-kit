# NEI Kit

[English](README.md)

NEI Kit 为 GTNH 版 NotEnoughItems 增加实时合成树跟踪、世界机器标记和配方标签管理。

![GTNH 实机中的 NEI Kit 与手机浏览器中同步的合成计划](docs/images/overview.png)

## 安装

将 `nei-kit-1.1.1.jar` 放入客户端的 `mods` 目录。适用版本为 GTNH 2.9.2（Minecraft 1.7.10、NEI 2.8.176-GTNH 和 UniMixins 0.3.1）。[下载 v1.1.1](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.1.1)

通过 **模组 → NEI Kit → 配置**或在世界内输入 `/neikit` 打开设置。保存后即时生效。输入 `/neikit help` 可查看命令列表。

## 合成跟踪

在 NEI 打开书签组的合成树，启用工具栏里的**物品栏快照**，然后回到游戏主视角。叠加层根据物品栏更新，并按依赖顺序排列配方。可在**合成叠加层**中调整锚点、边距、宽度和显示条目数。

粉红色表示待取原料，绿色表示材料齐全，黄色表示还缺材料。当现有材料足够在工作台完成全部剩余配方时，叠加层统一标蓝。需要格雷科技编程电路的步骤会在机器名右侧显示实际档位的电路图标。

[查看 GTNH 工作间机器标记实机截图](docs/images/workshop.png)

### 世界机器标记

当前合成树会给附近的兼容机器加上穿墙可见的标记，显示产物、剩余产量、合成次数和配方类别。可在**世界机器标记**中设置半径（默认 24 格）、缩放倍率（0.5×–2×），并开启与备料状态同色的穿墙轮廓。轮廓默认关闭，自动模式默认隐藏两种工作台合成类别。

多方块轮廓随当前视角勾勒整个结构的投影外缘。

世界标记会将支持的机器输入仓内的物品和流体纳入备料判断。已通过结构校验的格雷多方块以结构中心为标记锚点，并从最近的结构方块计算距离。准星指向多方块时，显示该结构需要补料的仓室。物品流体合一端口在同一位置显示需要补充的材料类型。共用仓室只显示一个标签，并连向准星选中的相关结构。单人游戏可直接读取机器数据。联机时，客户端和服务端需安装同一构建版本的 NEI Kit 才能同步机器数据。仅客户端安装时，世界标记依照玩家物品栏备料，并指向单方块或控制器。固定合成 HUD 和局域网跟踪依照玩家物品栏更新。

| 命令 | 用途 |
| --- | --- |
| `/neikit handler display <类别 ID> <true\|false>` | 设置自动模式下的类别可见性。 |
| `/neikit handler manual_assign <true\|false>` | 在手动指派和自动匹配之间切换。 |
| `/neikit handler assign <类别 ID>` | 将视线所指的机器指派给该类别。 |
| `/neikit handler revoke` | 移除视线所指方块的指派。 |

按住 Shift 悬停 NEI 类别标签可查看 ID，也可以查阅 `config/neikit-recipe-tabs.txt`。手动指派按存档或服务器及维度保存在本地。

### 局域网跟踪

在**局域网共享**中开启**共享合成列表**，用同一网络上的设备访问聊天栏显示的网址。网页适配手机和桌面，约每秒更新一次，界面语言跟随游戏。编程电路在网页上以 `组装机[24]` 这样的文字显示。共享默认关闭，开启后的默认端口为 `8765`。

## 配方标签

NEI Kit 会把类别 ID 与当前语言的名称写入 `config/neikit-recipe-tabs.txt`。NEI 注册类别或游戏切换语言后，列表会自动更新。

通过设置中的**配方标签**，或编辑 `config/neikit.cfg` 的 `recipetabs` 区段来调整标签。`order` 按填写顺序置顶匹配的标签，其余沿用 NEI 原有顺序。`hidden` 优先隐藏匹配的标签。设置在 NEI 筛选后应用，只影响标签，配方和书签仍可访问。

- `/neikit recipetabs diagnose` 检查无效 ID 和同时出现在两个列表中的条目。
- `/neikit recipetabs reload` 应用磁盘上的修改。

## 构建

安装 JDK 25 和 JDK 8。用 JDK 25 运行 `./gradlew build`，Windows 下运行 `gradlew.bat build`。Gradle 使用 Java 8 工具链编译，发行 JAR 位于 `build/libs/`。

## 许可证

[MIT](LICENSE)

## AI 使用声明

本模组由 GPT Sol 6.2 编码。

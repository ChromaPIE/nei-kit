# NEI Kit

[English](README.md)

NEI Kit 为 GTNH 版 NotEnoughItems 增加合成 HUD、世界机器标记、局域网跟踪和配方标签管理。

![GTNH 实机中的 NEI Kit 与手机上同步的合成计划](docs/images/overview.png)

## 安装

将 `nei-kit-1.2.0.jar` 放入客户端的 `mods` 目录。适用于 GTNH 2.9.2（Minecraft 1.7.10、NEI 2.8.176-GTNH 和 UniMixins 0.3.1）。[下载 v1.2.0](https://github.com/ChromaPIE/nei-kit/releases/tag/v1.2.0)

通过 **模组 → NEI Kit → 配置**或在世界内输入 `/neikit` 打开设置，保存后即时生效。输入 `/neikit help` 可查看命令列表。

## 合成 HUD

打开 NEI 书签组的合成树，启用**物品栏快照**，然后回到游戏主视角。HUD 按依赖顺序列出剩余步骤。粉红色表示待取原料，绿色表示材料齐全，黄色表示还缺材料。手头的材料足够在工作台完成全部剩余步骤时，列表标蓝。格雷编程电路以对应档位的物品图标显示。

取得所需数量的目标产物后，合成 HUD 和世界标记会保持清空，即使用掉产物也不会重新出现。重新打开或编辑合成树即可恢复跟踪。HUD 的位置、宽度和显示条目数可单独调整。

## 世界机器标记

当前合成树会在附近兼容的机器上显示穿墙标记，标出产物、剩余合成次数和配方类别。可在**世界机器标记**中调整半径和缩放，并开启与备料状态同色的轮廓。多方块机器在结构中心显示标记，轮廓随视角描出投影外缘。

世界标记会将支持的机器输入仓内的物品和流体计入备料。将准星对准多方块机器即可查看需要补料的仓室，物品流体合一端口也会标明所需的材料类型。联机时，客户端和服务端安装同一构建版本即可启用机器库存、结构轮廓和入料提示。仅在客户端安装时，标记根据玩家物品栏判断备料，并指向单方块或控制器。

![格雷装配线隔着玻璃墙显示投影外轮廓，并在准星对准时标出物品和流体输入仓](docs/images/multiblock-outline.png)

自动模式按 NEI 配方类别匹配，默认隐藏工作台类别。按住 Shift 悬停在 NEI 的类别标签上可查看 ID。

| 命令 | 用途 |
| --- | --- |
| `/neikit handler display <类别 ID> <true\|false>` | 在自动模式下显示或隐藏类别。 |
| `/neikit handler manual_assign <true\|false>` | 切换手动指派和自动匹配。 |
| `/neikit handler assign <类别 ID>` | 指派准星所指的方块。 |
| `/neikit handler revoke` | 移除准星所指方块的指派。 |

## 局域网跟踪

启用**共享合成列表**，用同一网络上的设备打开聊天栏中的链接。网页实时更新，适配手机和桌面，语言跟随游戏。电路档位以 `组装机[24]` 这样的文字显示。

## 配方标签

在**配方标签**设置中按指定顺序将类别置于左侧，或隐藏指定类别。隐藏优先，其余标签沿用 NEI 的原有顺序。类别 ID 可在 `config/neikit-recipe-tabs.txt` 查询。

- `/neikit recipetabs diagnose` 检查无效 ID 和同时出现在两个列表中的条目。
- `/neikit recipetabs reload` 应用 `config/neikit.cfg` 中的修改。

## 构建与许可证

使用 JDK 25 和 Java 8 工具链运行 `./gradlew build`，Windows 下运行 `gradlew.bat build`。JAR 位于 `build/libs/`。 [MIT 许可证](LICENSE)

## AI 使用声明

本模组由 GPT Sol 6.2 编码。

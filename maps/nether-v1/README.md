# 玄炉矿域 v1 · 下界地图与双塔传送门

适用版本：Minecraft Java 1.21.11，DataVersion 4671

这是与「摸鱼矿港 · PROD v1」配套的下界矿场。地图已经安装到当前单人存档的下界；主世界建筑单独提供 Litematica 蓝图，由存档编辑者决定何时摆放。

## 已安装位置

当前实例：`D:\moyuwakuang\local\minecraft-client\versions\1.21.11`

当前存档：`D:\moyuwakuang\local\minecraft-client\versions\1.21.11\saves\MoyuQuarry-PROD-v1`

下界目录：`D:\moyuwakuang\local\minecraft-client\versions\1.21.11\saves\MoyuQuarry-PROD-v1\DIM-1`

本次只新增了下界的 `region`、`entities`、`poi` 三个目录。主世界区块、主世界 POI、玩家数据、`level.dat`、游戏规则与主世界边界均未由本次安装程序写入。下界已有的三个 `data` 文件保留，并逐一核对了安装前后的 SHA-256。

安装前备份：`D:\moyuwakuang\local\backups\nether-before-v1-20261107-210433\DIM-1`

详细文件校验记录见同目录的 `installation.json` 与 `artifact-validation.json`。

## 主世界投影的准确位置

蓝图文件：`Moyu-GrandGate-Overworld-1.21.11.litematic`

已复制到当前实例的 `schematics` 文件夹：

`D:\moyuwakuang\local\minecraft-client\versions\1.21.11\schematics\Moyu-GrandGate-Overworld-1.21.11.litematic`

| 设置 | 值 |
| --- | --- |
| 整体投影原点 X / Y / Z | **-18 / 62 / -50** |
| 旋转 Rotation | **NONE / 0°** |
| 镜像 Mirror | **NONE** |
| 子区域 GrandGate 的相对位置 | **0 / 0 / 0** |
| 建筑正面 | **南方，+Z** |
| 建筑尺寸 X × Y × Z | **37 × 34 × 23** |
| 占用范围（含两端） | X=-18…18，Y=62…95，Z=-50…-28 |
| 门厅地板高度 | 方块 Y=64，站立脚部 Y=65 |
| 门洞所在平面 | Z=-40，沿 X 展开，axis=x |
| 门洞内部 | X=-4…4，Y=65…77，9 格宽、13 格高 |

**原点是整个蓝图包围盒的西北下角，不是门洞中心。** 正面朝 +Z；站在建筑南侧向北看，才能看到主立面。

1. 用与 Minecraft 1.21.11 匹配的 Litematica 客户端加载该文件并创建投影。当前运行的 1.21.11 实例没有检测到 Litematica，因此仅复制蓝图不会自动显示投影，也不会自动建造。
2. 将整体投影原点设为 `-18 62 -50`，旋转与镜像均设为 `NONE`，保持 `GrandGate` 子区域偏移为 `0 0 0`。
3. 检查投影是否碰到近期手工修改的建筑；蓝图没有自动改动存档。若要移动主世界门，建议同步重新计算下界位置并重新验证配对。
4. 按投影建造，或在自己选择的创造模式编辑流程中粘贴。文件含包围盒内部的空气；批量粘贴时检查空气替换选项，避免清掉包围盒内原有建筑。
5. 在黑曜石框内使用打火石点燃，例如门洞最底行的 `0 65 -40`。蓝图有意不包含不可正常放置的传送门方块，内框全部使用普通黑曜石。
6. 主世界门点燃后再测试往返。**主世界门尚未建好时，从下界穿门返回可能触发原版自动建门，进而改变主世界地形。**

材料清单见 `gate-materials.json`，建筑共有 5,758 个非空气方块。预览图展示的是点燃后的效果。

## 下界门与地图

下界门已建成并激活，门洞位于 `X=-4…4、Y=65…77、Z=-5`。推荐落脚点为 `0.5 65 3.5`，在门的南侧。

主世界门中线 `X=0、Z=-40` 与下界门中线 `X=0、Z=-5` 按 8:1 坐标关系对齐。当前预设已在独立服务器中验证双向传送；如果以后新增附近的其他传送门，原版寻门结果可能变化。

需要仅查看下界建筑时，可以在有命令权限的游戏内使用：

```mcfunction
execute in minecraft:the_nether run tp @s 0.5 65 3.5 180 0
```

该命令只移动执行者；使用前确保主世界门的建造安排已明确，避免误走尚无配对的回程门。

地图范围 X=-96…95、Z=-48…159，共 192 × 208 格、156 个区块。下界顶部有 Y=127 的基岩顶板，外围有屏障边界。

- 双塔门厅：黑石、玄武岩、石英与金色饰边，左右分别采用绯红与诡异配色
- 上层采场：地板 Y=56，主要为石英与下界金矿
- 中层环廊：地板 Y=44，连接中央交火桥与两侧回廊
- 深层熔心：地板 Y=32，设远古残骸与熔岩裂隙
- 三座横桥：分别位于上、中、深层，提供多个穿越方向
- 东西回廊：沿侧边灯带向北上坡，返回门厅
- 八个浮空路牌：标识门、矿层、回廊与高桥

人工布置的可达矿点为 104 个下界石英矿、72 个下界金矿、6 个远古残骸。独立服务器加载外围邻居区块时，在最外围又自然补入了 36 个石英矿与 6 个金矿；安装版本的存储总数因此为 140 / 78 / 6。矿场核心区域的人工配额保持一致。后续原版邻居生成、玩家挖掘与服务器重置逻辑仍可能改变总数。

本次交付提供地形、建筑、矿点与传送门。矿石售价、矿区重置、奖励结算、升级、PVP 和安全区保护仍需由游戏服务器插件配置；该地图不会自行增加这些规则。石镐不能采集远古残骸，正式活动需要结合既有升级流程配置工具与收益。

## 验证证据与限制

- 使用 Java 21、Paper 1.21.11 build 132，在独立的 `127.0.0.1:25585` 测试服加载地图，测试服已停止
- 通过主世界母图副本摆放蓝图，普通黑曜石框用火点燃成功
- 两个带独立标签的测试实体完成相反方向的传送，实际落点分别为下界 `[0.5, 65.1, -4.5]` 与主世界 `[0.5, 65.1, -39.5]`
- 12 项运行时检查通过，涵盖门、框、三座桥、两侧回廊、顶板、八个文字实体、点燃和双向通行；未发现加载或解析错误
- 安装包中有 117 个有效传送门方块及 117 条对应 POI 记录，测试实体已在导出时过滤
- 使用独立的 litemapy 读取库逐格核对 Litematica 文件的 28,934 个格子，蓝图格式为 Version 7 / SubVersion 1
- 方块布局的步行连通检查覆盖 32,201 个可站立位置，三层采场、三座桥和两侧回廊均与门厅连通；这属于静态几何检查，不代表实机操作难度或 PVP 平衡已经试玩确认
- 安装前确认目标下界没有区域文件，存档中的两名玩家维度均为主世界，并在写入前再次检查
- 安装后九个区域文件与蓝图的 SHA-256 全部与交付副本一致

真实游戏客户端尚未由本次操作进入下界验收，也没有在客户端中实际加载 Litematica 投影。用户当前游戏保持运行。如果首次进入未显示新地图，应先正常保存并重新进入存档再检查，保留现场文件，不要重复覆盖已生成或被玩家修改的下界。

## 文件与可复现构建

- `DIM-1/`：最终可安装的下界数据，不含主世界或全局 `level.dat`
- `raw-DIM-1/`：生成器直接产出的原始数据
- `Moyu-GrandGate-Overworld-1.21.11.litematic`：主世界未点燃的建筑蓝图
- `layout.npz`、`manifest.json`：作者布局与坐标、路线、矿点统计
- `overview.png`、`perspective.png`、`gate-preview.png`：由实际方块数组渲染的设计预览，形状经过简化，不是游戏截图；全图预览隐藏了下界顶板
- `runtime-validation.json`、`artifact-validation.json`、`installation.json`：验证与安装记录
- `build_nether.py`、`validate_runtime.py`、`install_nether.py`、`render_preview.py`：生成、隔离验证、受限安装与预览脚本

生成器依赖项目已有的 `maps/prod-v1/build_map.py` 与 `java_nbt.py`，使用项目本地的 nbtlib、NumPy、Pillow、litemapy，以及已安装的 1.21.11 客户端方块注册表。脚本遇到已有输出或已有下界区块时会停止，防止把编辑过的版本覆盖。不要在现有产物上直接重复运行安装脚本。

Litematica 编码依据：[LitematicaSchematic.java](https://github.com/maruohon/litematica/blob/pre-rewrite/fabric/1.21.1-masa/src/main/java/fi/dy/masa/litematica/schematic/LitematicaSchematic.java) 与 [LitematicaBitArray.java](https://github.com/maruohon/litematica/blob/pre-rewrite/fabric/1.21.1-masa/src/main/java/fi/dy/masa/litematica/schematic/container/LitematicaBitArray.java)。Litematica 的紧密位数组与现代 Anvil 分节的填充位数组采用不同打包方式，生成器分别实现并进行了独立读取核对。

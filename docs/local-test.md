# 本机试玩入口

2026-11-07 已启动独立的 `test-server/`，使用 Paper 1.21.11 build 132 和插件 0.1.0。该目录与生产配置、数据库隔离，所有服务仅监听本机。

## 连接

1. 用 Minecraft **Java 1.21.11** 连接 `127.0.0.1:25565`。
2. 打开 <http://127.0.0.1:8765/>，点击登录。此测试实例会跳转本机模拟授权页，不会访问真实 LINUX DO。
3. 选择“测试玩家 1”（另有 2、3、4 号供测试），取得一次性登录码。
4. 在游戏输入 `/login 登录码`。

重连时重新拿码，并选择原来的测试玩家，继续保存的进度。已经收手的账号本场不能重新开始，可换另一测试账号体验新一局。

## Windows 客户端找不到主类

2026-11-07 在本机 PCL 启动 Java 1.21.11 时复现：

```text
Error: Could not find or load main class net.minecraft.client.main.Main
Caused by: java.lang.ClassNotFoundException: net.minecraft.client.main.Main
```

该实例位于 `D:\桌面\.minecraft`。客户端 JAR 的 SHA-1 与版本 JSON 中的下载记录一致，且包含 `net/minecraft/client/main/Main.class`。使用 PCL 选择的 Java 21 和原始 classpath 做不初始化游戏的类加载检查时，Java 的 `native.encoding` 是 `Cp1252`，76 个 classpath 路径全部无法找到。仅把 `file.encoding` 从 `COMPAT` 改成 `UTF-8` 仍然失败。

已建立目录联接 `D:\moyuwakuang\local\minecraft-client`，目标为原来的 `D:\桌面\.minecraft`。只将 classpath 中的根目录换成此英文路径，保持 Java、JAR 和 `COMPAT` 参数不变，检查结果为：

```text
missing.classpath.entries=0
Main.class loaded without initialization
```

在 PCL 的游戏目录管理中添加并选择 `D:\moyuwakuang\local\minecraft-client`，然后重新选择其中的 `1.21.11` 启动。目录联接与原路径访问同一份文件和存档；使用期间应保留这个联接和它的父目录。无需删除版本或重下客户端。

类加载检查已通过；PCL 窗口操作被工具权限检查阻止，尚未验证从 PCL 完整启动到游戏主菜单。诊断用源码保留在 `local/debug/ClientClasspathProbe.java`。

## 地图

- 绿色出生平台：`0, 65, 0`，附近为安全区。
- 青色出售平台：`40, 65, 0`，附近为安全区，在这里 `/sell all`、`/shop`。
- 矿区：从出生点朝 Z 增大的方向沿黄色路走，矿块在 `Z=21..41`。
- 第一排煤、铁、铜可以用石镐开始挖；后排贵重矿需要对应工具。
- 出生与出售区域的保护半径在测试配置中设为 9 格，其余区域可 PVP。
- `/cashout` 收手；背包还有矿或余额为零时需要 `/cashout confirm`。

测试仍使用 30 分钟、共享 50.00 🐟、死亡掉落当前余额 15%。**所有金额是模拟账目，没有真实充值或付款**。本地模拟接口在 `127.0.0.1:8766`。

## 启停与日志

服务在后台运行，没有可关闭的前台控制台窗口。检查状态：

```powershell
py -3 local\server_admin.py "moyu status"
```

正常关闭 Paper 并保存世界：

```powershell
py -3 local\server_admin.py "stop"
```

重新启动 Paper：

```powershell
.\local\start-test-server.ps1
```

模拟 OAuth/红包服务独立运行；如果未运行，可在另一终端启动：

```powershell
py -3 local\test_services.py
```

游戏日志：`test-server/logs/latest.log`；模拟接口日志：`local/test-services.stdout.log`。本机 RCON 的随机密码保存在被 Git 忽略的测试服配置中，不应发布该文件。

已验证：Paper 启动、插件加载、账本守恒、矿区方块和区域生成、网页登录入口与本地授权选择页。未代用户完成测试登录，未验证真人客户端的实际移动、战斗和交互。

## 提供的 MCJS 归档

原文件：`D:\下载\mcjs-main-sanitized.tar.xz`，99,999,276 字节，已只读检查，未执行其中脚本。

归档包含 `vendor/eaglercraft-26.2-u2/` 源码，版本文件为 `26.2`、协议 `776`、Java 25，另有旧的 1.8.8 Bingo 分支及农场定制代码。归档交接说明明确表示完整生成的 JS/WASM 不随源码迁移；检查也没有找到完整 `classes.js`、游戏 Wasm 或 EPW 产物，只有小型加载器、反混淆工具等。

因此本次开放的是 **Java 1.21.11 试玩**。该归档可用于后续网页客户端移植，但还需要重新构建、关闭不相关玩法，以及对接浏览器网关和服务端协议；没有将旧版 Bingo 入口冒充高版本挖矿客户端。

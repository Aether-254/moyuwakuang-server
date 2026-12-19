# 自行开服

开服包 `moyuwakuang-server-pack.zip` 在 [Releases 页面](https://github.com/Aether-254/moyuwakuang-server/releases)，包含主世界、下界、末地、区域标注、商人 NPC、对话框、配置模板和两个自有插件。存档已移除玩家背包、统计和进度。

## 需要准备

- Java 25。FancyDialogs 1.4.0 按 Java 25 编译。
- [Paper 1.21.11](https://papermc.io/downloads/paper)
- [FancyNpcs 2.12.1](https://modrinth.com/plugin/EeyAn23L/version/LigxTtVw)
- [FancyDialogs 1.4.0](https://modrinth.com/plugin/Sx6YwpnK/version/Gcis9ccs)
- 自己的 LINUX DO Connect 应用，以及自己的红包站 API Key

第三方插件不包含在开服包内，请从上面的官方页面下载。

## 步骤

1. 新建空目录，解压开服包，放入 Paper，并命名为 `paper.jar`。
2. 将 FancyNpcs 和 FancyDialogs 的 jar 放入 `plugins/`。
3. 编辑 `plugins/MoyuMine/config.yml`：
   - `event.id`：每场活动使用从未用过的新值。
   - `event.pool`、`minutes-per-player`、`deadline`：按活动安排填写。奖池只在首次启动时读取。
   - `web.public-url`、`client-id`：填写自己的 HTTPS 地址和应用 ID。回调地址为 `<public-url>/callback`。
   - `java-help`、`web-help`：填写玩家实际使用的连接方式。
   - `game-server`：可选，填写自己的 `wss://` 地址后启用网页版一键进服，见下文。
4. 在服务进程的环境变量中设置 `LINUXDO_CLIENT_SECRET` 和 `HB_API_KEY`。不要把它们写进会公开的文件。
5. 运行 `java -Xmx2G -jar paper.jar nogui`。首次运行后阅读并接受 `eula.txt`，再重新启动。

未设置 `HB_API_KEY` 时服务器可以启动，但网页登录不可用，付款暂停。

## 网页版一键进服

在 `plugins/MoyuMine/config.yml` 的 `web` 下填写：

```yaml
game-server: "wss://你的域名/ws"
```

重启后，登录页会显示“打开网页版，直接进服”按钮。也可以直接分享 `<public-url>/play`。玩家打开后，TuffClient 会自动连接服务器，不需要进入多人游戏填写地址。进服后仍需输入登录页提供的 `/login` 登录码。

`game-server` 必须是玩家能访问的 WebSocket 地址，仅有本开服包不会提供该入口。一种可用的搭配：

- 前面放 [Velocity](https://papermc.io/downloads/velocity) 代理，安装 [EaglerXServer 1.1.1](https://modrinth.com/plugin/Gtsn3SWv/version/PN1bJIda)，由它接收 WebSocket 连接。
- Paper 安装 [ViaVersion 5.12.2](https://modrinth.com/plugin/P1OZGk5p/version/cVhZ1kgN)、[ViaBackwards 5.12.2](https://modrinth.com/plugin/NpvuJQoq/version/1xHfYAKG) 和 [TuffXPlus 1.1.1](https://modrinth.com/plugin/ZgGTlstW/version/Re07rBWt)。
- 用反向代理或隧道提供 HTTPS，将 `/ws` 转发到 Velocity，其余路径转发到登录页端口。
- Velocity 设置 `online-mode = false` 和 `player-info-forwarding-mode = "legacy"`，Paper 的 `server.properties` 设置 `online-mode=false`，`spigot.yml` 设置 `bungeecord: true`。
- 这种搭配的 Paper 后端为离线模式，必须只监听 `127.0.0.1`，不能直接公开。

`game-client` 默认指向 TuffClient 1.1UT15 的 WASM 版。官方 JS 版页面不支持链接直连。TuffClient 更新后，如果旧页面失效，需要改成新版本的路径。

## 正式发放前

- 模板默认 `hb.dry-run: true`，不会真实转账。
- 模板奖池为 `unlimited`，此时总支出只受红包站 Key 的每日限额约束。请设置固定奖池，并在红包站设置限额。
- 先完成一次小额真实到账测试。正式活动需要关闭 dry-run，同时更换 `event.id`，并使用新的 `moyu.db`。
- 仅 Java 版玩家使用时，保持 `online-mode=true`。使用代理和离线模式后端时，必须限制后端端口只允许代理访问，否则他人可以冒用管理员名字。
- 主世界有告示牌写着原活动网址 `moyu.abnt.it`，请在游戏内改成自己的地址。

## 从源码构建

安装 JDK 21 和 JDK 25，将 `JAVA_HOME` 指向 JDK 21。把 `FancyDialogs-1.4.0.jar` 放到 `build-server/plugins/`，然后运行：

```text
gradlew.bat --no-daemon :plugin:test :plugin:jar :fishshop:test :fishshop:jar
```

根目录的 `Start-Moyu.cmd` 和 `Update-*.cmd` 依赖原作者电脑上的本地脚本，不适用于自行开服。构建 `zones-mod` 另需自行取得 Axiom，并通过 `axiom_jar` 属性指定路径。

## 许可证

本项目的源码和地图使用 [AGPL-3.0](../LICENSE)。第三方内容保留各自的许可证，其中世界附带的 Emoji+ 资源包使用 MIT，许可文件在 `resources.zip` 内。

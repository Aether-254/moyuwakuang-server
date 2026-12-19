# 自行开服

开服包在 [Releases 页面](https://github.com/Aether-254/moyuwakuang-server/releases)，包含主世界、下界、末地、区域标注、商人 NPC、对话框、配置模板、两个自有插件和启动脚本。存档已移除玩家背包、统计和进度。

## 快速开始

Linux（x64 或 arm64，不支持 Alpine 等 musl 系统），建议使用普通用户：

```bash
curl -fsSL https://github.com/Aether-254/moyuwakuang-server/releases/latest/download/install.sh | bash
```

脚本会把开服包解压到当前目录下的 `moyuwakuang-server/`，然后开始设置。以后启动：

```bash
cd moyuwakuang-server && ./start.sh
```

Windows 10 或更高版本（x64）：下载 `moyuwakuang-server-pack.zip`，完整解压到纯英文路径，例如 `C:\moyu`，再双击 `start.bat`。

首次运行会询问是否同意 [Minecraft EULA](https://aka.ms/MinecraftEULA)、域名、LINUX DO 应用、红包站 Key、奖池和内存，然后自动下载并校验所需文件，生成配置并启动。域名留空时只监听本机，可以先用来试玩地图。

控制台输入 `stop` 停服。需要重新填写设置时，停服后运行 `./start.sh setup` 或 `start.bat setup`。

## 需要自己准备

- 内存：默认 Paper 2 GB，代理 512 MB，机器建议至少 4 GB。首次下载约 300 MB，已有 JDK 25 时约 170 MB。
- 域名，解析到这台机器。防火墙放行 TCP 80、443 和 25565。25568 和 8765 只供本机内部使用，不要放行。
- [LINUX DO Connect](https://connect.linux.do/) 应用，回调地址为 `https://你的域名/callback`。
- 红包站 API Key。不填 LINUX DO 应用或红包站 Key 时服务器可以启动，但玩家无法登录。

## HTTPS

设置时有两种选择：

- `caddy`：自动下载 [Caddy](https://caddyserver.com/) 并申请证书。域名必须已解析到本机，且公网能访问 80 和 443 端口。Linux 普通用户默认不能使用这两个端口，脚本会提示需要执行的 `sudo setcap` 命令，执行一次后重新启动即可。
- `external`：使用自己的反向代理或隧道，适合没有公网 IP，或已有 Nginx 的机器。将 `/ws` 转发到 `127.0.0.1:25565`，需要支持 WebSocket，其余路径转发到 `127.0.0.1:8765`。

Java 版玩家连接 `你的域名:25565`，不经过 HTTPS。使用 Cloudflare 代理或隧道时，普通 Java 客户端不能直接使用该域名进服，需要另外提供 TCP 入口。

## 启动脚本会安装什么

| 组件 | 版本 | 位置 |
| --- | --- | --- |
| [Paper](https://papermc.io/downloads/paper) | 1.21.11 build 132 | `paper.jar` |
| [FancyNpcs](https://modrinth.com/plugin/EeyAn23L/version/LigxTtVw) | 2.12.1 | `plugins/` |
| [FancyDialogs](https://modrinth.com/plugin/Sx6YwpnK/version/Gcis9ccs) | 1.4.0 | `plugins/` |
| [ViaVersion](https://modrinth.com/plugin/P1OZGk5p/version/Fkfcr89K) | 5.12.2 | `plugins/` |
| [ViaBackwards](https://modrinth.com/plugin/NpvuJQoq/version/WFO37e8T) | 5.12.2 | `plugins/` |
| [TuffXPlus](https://modrinth.com/plugin/ZgGTlstW/version/Re07rBWt) | 1.1.1 | `plugins/` |
| [Velocity](https://papermc.io/downloads/velocity) | 3.5.1 build 615 | `proxy/` |
| [EaglerXServer](https://modrinth.com/plugin/Gtsn3SWv/version/PN1bJIda) | 1.1.1 | `proxy/plugins/` |
| [Temurin JDK](https://adoptium.net/) | 25，仅在系统没有 JDK 25 时 | `runtime/jdk/` |
| [Caddy](https://caddyserver.com/) | 2.11.9，仅在选择 `caddy` 时 | `runtime/` |

文件从各项目的官方来源下载，地址和校验值在 `setup/files.tsv`。下载失败时，可以按其中的地址手动下载到对应位置。已有文件不会被替换。

版本固定为经过测试的组合。其中 Velocity 3.5.1 已被上游标记为停止支持，升级前请自行测试。

玩家经 Velocity 连接，Paper 为离线模式，只监听 `127.0.0.1`。不要修改 `server.properties` 的 `server-ip`，否则他人可以绕过代理，冒用任意玩家名，启动脚本检测到后会拒绝启动。

## 网页版一键进服

设置完成后，登录页会显示“打开网页版，直接进服”按钮，也可以直接分享 `https://你的域名/play`。玩家打开后，TuffClient 会自动连接服务器，不需要填写地址。进服后仍需输入登录页提供的 `/login` 登录码。

对应的配置是 `plugins/MoyuMine/config.yml` 中的 `game-server`。`game-client` 默认指向 TuffClient 1.1UT15 的 WASM 版，官方 JS 版页面不支持链接直连。TuffClient 更新后，如果旧页面失效，需要改成新版本的路径。

## 配置和密钥

- 活动配置在 `plugins/MoyuMine/config.yml`，包括截止时间 `deadline`、每人时长、矿价和商店。
- `event.id` 和奖池只在首次设置时写入。账本与它们绑定，下一场活动请使用新目录重新安装。
- LINUX DO Client Secret 和红包站 Key 保存在 `moyu.env`，只传给 Paper 进程。不要公开这个文件。
- 日志在 `logs/`，其中 `proxy-console.log` 是代理，`caddy.log` 是 Caddy。

## 在 Linux 后台运行

先用 `./start.sh` 完成首次设置，再创建 `/etc/systemd/system/moyuwakuang.service`，替换其中的用户和路径：

```ini
[Unit]
Description=moyuwakuang Minecraft server
After=network-online.target
Wants=network-online.target

[Service]
User=你的用户名
WorkingDirectory=/home/你的用户名/moyuwakuang-server
ExecStart=/home/你的用户名/moyuwakuang-server/start.sh
KillMode=mixed
TimeoutStopSec=180
SuccessExitStatus=143
Restart=on-failure

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now moyuwakuang
```

停服使用 `sudo systemctl stop moyuwakuang`，会先保存世界和账本。也可以在 `screen` 或 `tmux` 中运行，以便输入控制台命令。

## 非交互设置

以下环境变量可以代替提问：`MOYU_EULA=true`、`MOYU_DOMAIN`、`MOYU_HTTPS`、`LINUXDO_CLIENT_ID`、`LINUXDO_CLIENT_SECRET`、`HB_API_KEY`、`MOYU_OWNER_ID`、`MOYU_ADMIN_ID`、`MOYU_MEMORY`、`MOYU_POOL`。没有终端时，未设置的项目使用默认值，EULA 除外。`MOYU_JAVA` 可以指定 JDK 25 的 `java` 路径。

## 正式发放前

- 模板默认 `hb.dry-run: true`，不会真实转账。
- 奖池默认为 50。设为 `unlimited` 时，总支出只受红包站 Key 的每日限额约束。无论哪种方式，都请在红包站设置限额。
- 先完成一次小额真实到账测试。正式活动需要关闭 dry-run，同时更换 `event.id`，并使用新的 `moyu.db`。
- 主世界有告示牌写着原活动网址 `moyu.abnt.it`，请在游戏内改成自己的地址。

## 从源码构建

安装 JDK 21 和 JDK 25，将 `JAVA_HOME` 指向 JDK 21。把 `FancyDialogs-1.4.0.jar` 放到 `build-server/plugins/`，然后运行：

```text
gradlew.bat --no-daemon :plugin:test :plugin:jar :fishshop:test :fishshop:jar
```

根目录的 `Start-Moyu.cmd` 和 `Update-*.cmd` 依赖原作者电脑上的本地脚本，不适用于自行开服。构建 `zones-mod` 另需自行取得 Axiom，并通过 `axiom_jar` 属性指定路径。

## 许可证

本项目的源码和地图使用 [AGPL-3.0](../LICENSE)。第三方内容保留各自的许可证，其中世界附带的 Emoji+ 资源包使用 MIT，许可文件在 `resources.zip` 内。

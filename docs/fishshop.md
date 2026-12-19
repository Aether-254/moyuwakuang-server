# 村民商店与测试鱼币

`MoyuFishShop` 为 FancyDialogs、FancyNpcs 和控制台提供指定数量的交易命令。编辑服使用独立的测试账本；正式模式通过 MoyuMine 的活动账本记账，最终结算仍沿用原来的红包 API 流程。

0.2.0 增加七个分类商店、药水和烟花属性、主手装备修理、自动更新价格的对话框。商品清单、修理说明和 NPC 绑定命令见 [七个 NPC 商店](merchant-shops.md)。新增商品不会覆盖已有商品价格。

0.3.0 增加 `fumo` 概率附魔和三次成功的破损打造，以及 `shoukuang` 按种类出售背包矿物的菜单，规则、参数和命令见 [附魔工坊](enchantment-forge.md)。

## 当前配置

- 编辑服：`127.0.0.1:25566`，Paper 1.21.11。
- FancyDialogs：1.4.0，官方 Modrinth 文件已核对 SHA-512。
- FishShop：0.3.0，`mode: test`。
- 服务端视距：32 区块，模拟距离：5 区块。玩家实际可见距离还受自己的客户端设置影响。
- 测试模式真实扣除、发放背包物品，但只加减测试鱼币，没有红包转账功能。

## 命令

只有服务器控制台与 RCON 可以执行交易命令。FancyDialogs 的 `console_command` 动作也使用服务器控制台。OP 在聊天框执行交易命令仍会被拒绝；命令方块和被包装的代理发送者不算控制台。

```text
fishshop sell Aether_254 coal 16
fishshop sell Aether_254 RAW_IRON 8
fishshop shop Aether_254 iron_pickaxe 1
fishshop shop Aether_254 BREAD 8
fishshop repair Aether_254 hand
```

`AMOUNT` 表示单个物品的数量，不是组数或购买次数。商品 ID 不区分大小写，也可以使用唯一对应的 Minecraft 物品名。玩家必须在线，玩家名必须完整，不支持 `@p`、`@a` 等选择器。每次最多 2304 个，可在 `config.yml` 中调低。

交易整笔成功或整笔拒绝：物品不足、余额不足、背包不足、限购超出、价格或数量溢出，都不进行部分扣款或交付。收购物品从储物栏和副手扣除，不扣护甲栏。初始套装中带有 MoyuMine kit 标签的物品不能卖。

游戏内价格管理需要 `moyu.fishshop.modify`，默认 OP：

```text
/fishshop modify sell COAL 0.02
/fishshop modify sell iron 0.05
/fishshop modify shop IRON_PICKAXE 0.80
/fishshop modify shop BREAD 0.03
/fishshop modify repair diamond_pickaxe 0.40
/fishshop list sell
/fishshop list shop
/fishshop list repair
/fishshop reload
/fishshop status
```

`modify` 立即更新运行中的价格并保存到磁盘。已有 ID 保留其材质、限购和 ore-key；新增商品必须使用有效的 Minecraft 物品名。单价必须大于零，最多两位小数。配置无效时，重载拒绝整份候选配置并保留上一份有效配置。

药水商品还会保留 `potion` 属性，烟花商品保留 `flight` 属性。七个分类商店及工匠修理页会随 `modify` 或 `reload` 重新生成，已打开的旧页面会关闭以避免继续展示旧价格。`repair` 单价表示一件对应材质装备修满的价格。

查看与调整测试余额：

```text
/fishshop balance
/fishshop balance Aether_254
/fishshop test set Aether_254 20
/fishshop test add Aether_254 5
/fishshop test reset Aether_254
```

查看自己的余额不需要管理员权限。查看别人余额需要 `moyu.fishshop.modify`；设置、增加和重置测试余额需要 `moyu.fishshop.test`，默认 OP。`reset` 清零测试余额并重置限购计数，保留背包物品。测试限购计数持久保存，可以用 reset 开始新一轮测试。

## 配置和数据

服务端文件：

```text
build-server/plugins/MoyuFishShop/config.yml
build-server/plugins/MoyuFishShop/prices.yml
build-server/plugins/MoyuFishShop/test-balances.db
build-server/plugins/FancyDialogs/data/dialogs/moyu_fishshop.json
```

商品表独立于旧 MoyuMine `/shop`、`/sell` 菜单的配置，`/fishshop modify` 只修改本 NPC 商店。正式活动如同时开放旧菜单，应统一两处价格，或只保留 NPC 入口，避免价格不一致。

```yaml
sell:
  iron:
    material: RAW_IRON
    price: '0.04'
    ore-key: iron
shop:
  iron_pickaxe:
    material: IRON_PICKAXE
    price: '0.50'
  totem:
    material: TOTEM_OF_UNDYING
    price: '2.50'
    limit: 1
```

价格均为每个物品的鱼币价格。`limit: 0` 或省略表示不限购；正式活动中的限购按 Linux DO 账号、本场活动和商品 ID 计算。测试模式按玩家 UUID 和商品 ID 计算。

修改 `prices.yml` 后执行 `/fishshop reload`。删除条目也通过编辑该文件后重载完成。`mode` 与 `max-amount` 是启动配置，修改后需要正常重启服务器。

测试数据库保存独立余额、购买计数、审计日志以及未完成交易的背包快照。交易提交后保存玩家数据再完成交付标记；如果发生中断，下次登录或交易会恢复未完成的交付。若当前背包既不等于交易前也不等于交易后快照，会冻结该玩家的测试交易并记录错误，避免自动覆盖不明背包状态。不要在服务器运行时直接复制 SQLite 主文件作为完整备份，应停服备份或使用 SQLite 在线备份接口。

## FancyDialogs 与 NPC

示例对话框 ID：`moyu_fishshop`。安装后可直接打开：

```text
/dialog open moyu_fishshop
```

给已有 NPC 增加右键打开动作：

```text
/npc action 你的NPC名称 RIGHT_CLICK add open_dialog moyu_fishshop
```

动作类型与命令格式来自 [FancyDialogs 官方 NPC 教程](https://fancyinnovations.com/docs/minecraft-plugins/fancydialogs/tutorials/open-dialog-npc-action)。这里不自动创建或移动 NPC，以便按地图设计放置。

交易按钮示例：

```json
{
  "label": "出售 16 个煤",
  "actions": [
    {"name": "console_command", "data": "fishshop sell {player} coal 16"}
  ]
}
```

`{player}` 由 FancyDialogs 根据实际点击玩家替换。不要让玩家输入玩家名或完整控制台命令。示例按钮使用固定数量，所有成交价格由 FishShop 服务端读取；按钮文案没有写死价格，查看单价使用 `/fishshop list`。自定义文本按钮和输入框格式参考 [官方 JSON 文档](https://fancyinnovations.com/docs/minecraft-plugins/fancydialogs/tutorials/json-schema)。

## 正式活动切换

1. 备份编辑存档、插件配置和数据库，准备正式活动副本。
2. 正式服安装本次构建的 MoyuMine 和 MoyuFishShop，把 FishShop 的 `mode` 改成 `live`，正常重启。
3. 配好 MoyuMine 的活动、OAuth、奖池、矿物标签与红包 API，并完成活动验收。不要仅为测试商店在编辑服启用完整活动插件，它还会接管游戏流程和矿区刷新。
4. 修改示例对话框的测试提示；按活动商品表调整价格。

正式模式仅接受已认证且本局有效的玩家；卖矿要求物品带有对应 `moyumine:ore` 标签，普通创造物品不算活动矿。指定数量的出售若奖池支付不起则整笔拒绝；购买使用本局余额、按数量累计限购，余额、购买计数和背包快照在同一账本事务中提交。NPC 命令由控制台触发，因此交易点由 NPC 的放置位置决定，不额外强制旧菜单的出售区坐标。

测试余额不会迁移到正式账本，正式模式也不打开测试数据库。未加载有效活动账本时，正式交易直接拒绝，不会退回测试模式。若编辑服误启用了 MoyuMine，测试交易也会停用，避免测试物品与活动经济混用。

## 更新与验证

`Update-Moyu-Editor.cmd` 统一更新 FancyDialogs、FishShop、Moyu Zones 0.3.0 和视距。执行前完全退出本机 Minecraft，并让编辑服玩家离开。脚本校验发布哈希，保存停服，备份旧 jar、server.properties 和当前区域元数据，再安装并启动 25566。它不会重新标注地图或生成地形。

自动化证据保存在 `fishshop/verification/` 与 `zones-mod/verification/0.3.0/`。测试插件 `MoyuFishShopSmoke` 只用于独立 QA 服务器，发布包与正常编辑服都不包含它。

2026-11-08 已安装并重启编辑服，运行时确认三个维度视距 32、模拟距离 5、FishShop 为 test 模式、FancyDialogs 1.4.0 与 MoyuZonesBridge 0.3.0 已启用。客户端 0.3.0 与构建产物哈希一致，当前区域文件与本次停服备份哈希一致。83 项单元测试与 22 项 Paper 交易检查通过；正式 OAuth、真实红包付款及人工界面点击不在本次验证范围。

# 七个 NPC 商店

FishShop 0.2.0 为七个 NPC 提供分类商店和工匠修理页。正式活动前仍可调整价格；编辑服继续使用测试鱼币。所有新装备无附魔，不出售水桶或附魔金苹果。

FishShop 0.3.0 另增加 `fumo` 附魔工坊和 `shoukuang` 矿物收购；两者的规则与绑定方法见 [附魔工坊与收矿](enchantment-forge.md)。

| NPC / 对话框 ID | 商品 | 默认单价（鱼） |
| --- | --- | --- |
| `tadiao` 神秘商人 | 图腾、金苹果、抗火药水、治疗药水 I、夜视药水 | 2.50、0.30、0.35、0.20、0.20 |
| `restaurant` 餐馆 | 面包、牛排、金胡萝卜 | 0.02、0.03、0.08 |
| `kuanggong` 矿工 | 石镐、铁镐、钻石镐、下界合金镐 | 0.10、0.50、2.00、5.00 |
| `tiejiang` 铁匠 | 铁剑、钻石剑、铁斧、钻石斧 | 0.40、1.20、0.60、1.50 |
| `tiejiang` 铁匠 | 铁头盔、胸甲、护腿、靴子 | 0.30、0.50、0.40、0.30 |
| `tiejiang` 铁匠 | 钻石头盔、胸甲、护腿、靴子 | 0.90、1.50、1.20、0.90 |
| `maoxianjia` 冒险家 | 火把、末影珍珠、梯子、圆石 | 0.01、0.10、0.01、0.01 |
| `gongjiang` 工匠 | 弓、弩、箭、盾牌，以及装备修理 | 0.30、0.60、0.01、0.30；修理见价目页 |
| `feixing` 飞行商人 | 鞘翅、烟花火箭、缓降药水 | 1.50、0.02、0.20 |

表格为单件价格。对话框中面包、牛排、金胡萝卜每次购买 8 个；火把、梯子、圆石、箭、烟花每次购买 16 个；其他每次 1 个。按钮显示的是整份总价。已有商品价格在安装时保留，表格中的默认值不覆盖管理员已有调价。

抗火、夜视为 3 分钟普通饮用药水，治疗为普通治疗 I 饮用药水，缓降为 1 分 30 秒。图腾保留每局 1 个的限购。烟花飞行时长为 1，不含爆炸效果。放置梯子或圆石仍遵守活动的安全区和区域保护规则。

## 放置和绑定 NPC

地图作者自行创建、摆放 NPC；本更新不创建或移动 NPC。安装会核对服务器最新保存的 NPC 列表，只为已有且尚未绑定对话框的同名 NPC 增加一次右键动作。已有正确绑定保留。遇到不同对话框绑定时安装准备会停止，避免覆盖其他功能。

新 NPC 放好后，对尚未绑定的 NPC 各执行一次：

```text
/npc action maoxianjia RIGHT_CLICK add open_dialog maoxianjia
/npc action gongjiang RIGHT_CLICK add open_dialog gongjiang
/npc action feixing RIGHT_CLICK add open_dialog feixing
```

如果 `gongjiang` 等 NPC 在本次安装前已经创建并被安装程序绑定，就不必重复执行。所有 NPC 都遵循同一命名规则，例如 `tadiao` 的动作值为 `tadiao`。

上面的名称命令供创建该 NPC 的玩家在游戏中使用。控制台 / RCON 绑定使用 `npcs.yml` 中对应的 NPC UUID，避免玩家拥有的 NPC 按名称查找失败。绑定后执行 `/fancynpcs save`，立即保存动作。

管理员可以先直接预览：

```text
/dialog open tadiao
/dialog open restaurant
/dialog open kuanggong
/dialog open tiejiang
/dialog open maoxianjia
/dialog open gongjiang
/dialog open feixing
/dialog open gongjiang_repair
```

## 商品、价格和按钮

商品与修理价格在 `build-server/plugins/MoyuFishShop/prices.yml`，分类、中文标签、按钮数量和介绍在同目录的 `merchants.yml`。

```text
/fishshop modify shop gcarrot 0.08
/fishshop modify shop fire_resistance 0.35
/fishshop modify shop netherite_pickaxe 5.00
/fishshop modify repair diamond_pickaxe 0.40
/fishshop list shop
/fishshop list repair
/fishshop reload
```

药水共用 `POTION` 材质，必须用 `fire_resistance`、`healing`、`night_vision`、`slow_falling` 区分，不能用 `POTION` 代替商品 ID。金苹果 ID 为 `golden_apple`，金胡萝卜 ID 为 `gcarrot`。

`modify` 会保存价格并刷新商店对话框，保留商品的药水类型、烟花属性和限购。编辑 YAML 后执行 `reload`。这八个 JSON 对话框由 FishShop 根据配置生成，直接改 JSON 会在下一次刷新时被覆盖；需要修改页面内容时编辑 `merchants.yml`。旧的通用 `moyu_fishshop` 示例页继续保留。

## 修理服务

从工匠进入“装备修理与价目”。将要修理的装备拿在主手，护甲要先脱下。点击后按该材质固定价格一次修满，只降低损耗值，保留名称和其他物品属性，不增加附魔。

支持出售的 20 种耐久装备：四种镐、两种剑、两种斧、铁和钻石各四件护甲、弓、弩、盾、鞘翅。未损坏物品、空手、初始套装、未配置物品和余额不足均不扣款。满背包仍可修理，因为不生成额外物品。

控制台、RCON 或对话框动作使用：

```text
fishshop repair Aether_254 hand
```

普通玩家及 OP 玩家均不能在聊天中直接执行修理交易命令。修理沿用购买交易的余额和背包快照提交机制；测试余额和限购不会转入正式活动。

## 更新范围和验证

本次只升级服务端 FishShop，并添加商店配置及对话框；客户端不需要更换 mod。安装脚本为 `local/install-fishshop-0.2.0.ps1`，先保存并停止编辑服，再备份旧 jar、FishShop 数据库与配置、对话框、NPC 配置及区域元数据，最后合并新增商品并重启。

隔离 Paper 测试覆盖真实商品交付、药水、烟花、无附魔、交易权限、限购、背包容量、修理与扣款、无效配置拒绝和对话框价格更新。正式 OAuth 和真实红包付款需要在正式活动环境单独验收。

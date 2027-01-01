# 镀铬破片手雷（Chrome Frag Grenade）

2026-12-27 随 T34 最小增量集成接入《X世代》武器家族。它不是枪械，而是右键投掷的独立投掷物实体，带抛物线、反弹、引信和范围爆炸。

## 资源与模型

- 几何：`src/main/resources/assets/xgeneration/geo/item/chrome_grenade.geo.json`（`geometry.chrome_grenade`，骨骼 `root` / `lever` / `ring`）。
- 贴图：`src/main/resources/assets/xgeneration/textures/item/chrome_grenade.png`。
- 物品模型：`src/main/resources/assets/xgeneration/models/item/frag_grenade.json`（`builtin/entity` 显示变换）。
- 注册 ID：物品 `xgeneration:frag_grenade`，实体类型 `xgeneration:frag_grenade`（不同 registry，不冲突）。
- 第一人称视图缩放 `0.52`、物品缩放 `0.58`、投掷物实体缩放 `0.62`；`lever` 保险柄弹开约 `-0.95 rad`，`ring` 保险环后拉 `3.6` 模型像素。

## 操作与玩法

- **右键**：投掷一枚破片手雷；投掷冷却 `18` 刻（0.9 秒），创造模式不消耗物品。
- **堆叠上限**：`16`，稀有度 `UNCOMMON`。
- **引信**：`60` 刻（3 秒）；客户端显示烟雾、火花与局部燃烧声，服务端负责引信倒计时与最终爆炸。
- **投掷参数**：初速 `1.18` 格/刻，沿视线方向并附加 `+0.14` 上抛补偿。
- **飞行物理**：重力 `0.035`、空气阻力 `0.995`、反弹系数 `0.42`；低速落地后切换滚动/静止摩擦（`0.86` / `0.72`），速度低于 `0.035` 停止。
- **爆炸半径**：`4.5` 格；不破坏地形。
- **伤害**：
  - 中心最高 `16.0`，边缘衰减到最低 `2.5`（`falloff^1.15` 后插值），半径外为 0。
  - 自伤倍率 `0.35`；与爆心之间有方块遮挡时伤害再乘 `0.40`（中心 0.6 格内不做遮挡折减，遮挡需比目标距离近至少 0.65 格）。
  - 伤害来源为 `explosion(this, owner)`，会短暂清零目标无敌时间以结算爆炸伤害。
- **击退**：基础 `1.15` 格/刻，随距离按 `falloff^0.9` 衰减；遮挡时减半，并附加竖直上抬 `0.42` 与速度衰减。
- **物品/实体 NBT**：实体保存 `Fuse`、`Exploded`、`Owner`；物品使用冷却而非弹药 NBT。

## 第一人称与表现

- 第一人称投掷动画总长 `16` 刻：0–4 拔环、4–7 后摆蓄力、7–11 投出并旋转、11–16 收手；结束后回到持握位。
- 支持移动摇摆与视角摇摆；`GrenadeViewmodel` 集中输出手部位姿、`leverPop`、`ringPull` 与可见性通道。
- 投掷物客户端渲染使用独立 `GrenadeEntityRenderer`，渲染引信火花、烟雾与空气阻力下的翻滚轨迹。
- 爆炸由服务端播放 `GENERIC_EXPLODE`、`FIREWORK_ROCKET_LARGE_BLAST`、`GRAVEL_BREAK` 三层音效，并广播多组爆炸/烟尘/火焰/碎片粒子。

## 代码结构

- `weapon/Grenade.java`：物品与实体类型注册、右键投掷、冷却、创造模式判定。
- `weapon/GrenadeEntity.java`：服务端引信、抛物线/反弹/摩擦、遮挡检测、范围伤害/击退、粒子与音效；客户端仅做视觉粒子。
- `weapon/GrenadeFeel.java`：纯数值与公式（引信、物理、爆炸衰减、自伤/遮挡、击退、堆叠与投掷冷却），离线可测。
- `weapon/client/GrenadeClient.java`：第一人称手持动画、物品/第三人称模型、投掷物实体渲染与投掷触发。
- `weapon/client/GrenadeViewmodel.java`：第一人称位姿采样，**动画师接入点**。

## 实际验证与未测

2026-12-27 T34 本地验证（未调用 Gradle、未启动客户端）：

- 使用 Prism 自带 JDK 17 `javac 17.0.15` 直接编译本轮集成源码及 `GatlingGrenadeCheck` 到 `artifacts/OTtysr/weapons-integration-20261227/verification-classes` → `EXIT_CODE: 0`（有 1 条既有 Forge API 弃用警告）。
- `java dev.xgeneration.weapon.GatlingGrenadeCheck` → `GatlingGrenadeCheck PASS`，`EXIT_CODE: 0`。
- 已覆盖：资源/骨骼/中英文语言键、3 秒引信、投掷冷却与堆叠、距离衰减单调性、半径外零伤害、自伤/遮挡倍率、击退衰减、落地反弹能量损失、地面摩擦、投掷初速范围、第一人称拔环/后摆/投出/收手位姿。
- **未测**：Gradle 构建、客户端实机投掷与爆炸伤害、方块碰撞/遮挡边界、实体渲染与音粒子、多人同步和服务器高延迟下的同步表现；需下一轮单客户端实机录像确认。
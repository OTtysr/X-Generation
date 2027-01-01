# 镀铬加特林（Chrome Gatling）

2026-12-27 随 T34 最小增量集成接入《X世代》武器家族，与镀铬沙漠之鹰、镀铬乌兹冲锋枪、镀铬泵动霰弹枪、镀铬破片手雷共用主创造标签页与既有散布入口。

## 资源与模型

- 几何：`src/main/resources/assets/xgeneration/geo/item/chrome_gatling.geo.json`（`geometry.chrome_gatling`，骨骼 `root` / `rotor`）。
- 贴图：`src/main/resources/assets/xgeneration/textures/item/chrome_gatling.png`。
- 物品模型：`src/main/resources/assets/xgeneration/models/item/gatling.json`（`builtin/entity` 显示变换）。
- 物品 ID：`xgeneration:gatling`；实体无独立实体类型。
- 第一人称模型缩放 `0.44`、物品缩放 `0.40`，六管旋转由 `rotor` 骨骼按转速驱动。

## 操作与数值

- **按住左键**：预热升速并持续射击；转速低于 `0.35` 时不打子弹，只播放电机预热声。
  - 转速上限 `1.0`，每刻上升 `1/14`（约 14 刻 / 0.7 秒满转），松开后每刻下降 `1/20`（约 20 刻 / 1 秒归零）。
  - 转速过阈值后射速从 `4` 发/秒平滑升至 `20` 发/秒（满转约 1 发/刻）。
- **按住右键**：瞄准；散布倍率 `0.38`、视角后坐倍率 `0.55`、FOV 缩放 `0.78`，服务端施加 `-35%` 移速修正。
- **R**：换弹，共 `45` 刻（2.25 秒）：0–12 收枪降速、12–28 换弹箱、28–38 压弹链、38–45 回位；满弹时不会启动换弹。
- **弹链容量**：`120` 发；NBT 使用 `Ammo` 与 `ReloadEnd`。
- **单发伤害**：基础 `3.5`，爆头 ×`1.35`（`4.725`）；射程 `80` 格，无距离衰减。
- **散布**：腰射半角随转速从 `1.45°` 升到 `3.6°`，移动额外 `+0.9°`，瞄准后按 `0.38` 缩放。
- **视角后坐**：俯仰 `0.16°–0.42°`，水平偏移 `0.12°–0.36°`，固定 8 发偏航折线循环；瞄准时乘 `0.55`。
- **过热**：每发 `+1.25` 热，达到 `100` 过热（连续 80 发）；停火超过 `10` 刻后每刻散热 `1.6`；过热后强制散热 `60` 刻（3 秒）回到余热 `24`，期间不能升速或开火。

## 画面与反馈

- 第一人称：六管 `rotor` 旋转、后坐回弹、瞄准居中、换弹收枪/弹箱/压链分段脉冲、过热抬枪抖动、移动摇摆；位姿采样集中在 `GatlingViewmodel`。
- 镜头：逐发上跳与 8 发水平折线，转速越高越明显，瞄准缩小；开火带方向性微震。
- HUD：使用 `HudEnergyAnchor.rightX` 动态右侧锚点，弹链与热量条不遮挡 Palladium 技能栏；过热提示使用 `item.xgeneration.gatling.overheated`。
- 音频/粒子：分层枪声（高频爆响、低频体、金属机件）、转速电机声、过热泄压声；服务端广播弹道终点与命中/击杀/爆头标记，客户端绘制曳光与命中粒子。

## 代码结构

- `weapon/Gatling.java`：物品注册、服务端转速/射速/过热/瞄准减速/射线判定/换弹状态机、NBT 与交互拦截。
- `weapon/GatlingFeel.java`：纯数值与曲线（转速、射速、散布、后坐、过热、换弹、镜头衰减），离线可测。
- `weapon/GatlingNet.java`：`xgeneration:gatling` 通道 v1（FireState/Reload C2S，State/Fx S2C）。
- `weapon/client/GatlingClient.java`：第一人称与物品渲染、输入、镜头、HUD、网络状态。
- `weapon/client/GatlingViewmodel.java`：第一人称位姿采样，**动画师接入点**。
- `weapon/WeaponQASmoke.java`：需 `-PweaponSmokeQA` 才启用的客户端自动验收辅助类（加特林 + 破片手雷；与 `-PweaponQA` 的乌兹/霰弹枪验收分开，避免同一次运行启动两个世界），已从发布 JAR 排除。

## 实际验证与未测

2026-12-27 T34 本地验证（未调用 Gradle、未启动客户端）：

- 使用 Prism 自带 JDK 17 `javac 17.0.15` 直接编译本轮集成源码及 `GatlingGrenadeCheck` 到 `artifacts/OTtysr/weapons-integration-20261227/verification-classes` → `EXIT_CODE: 0`（有 1 条 `FMLJavaModLoadingContext.get()` 弃用警告）。
- `java dev.xgeneration.weapon.GatlingGrenadeCheck` → `GatlingGrenadeCheck PASS`，`EXIT_CODE: 0`。
- 已覆盖：资源/骨骼/中英文语言键、弹链与换弹时长、转速阈值/升速/降速、射速单调性、瞄准/移动散布、视角后坐、过热与散热曲线、换弹分段脉冲、第一人称位姿通道。
- **未测**：Gradle 构建、客户端实机模型/贴图/音效、网络状态同步、实际开火结算、联机旁观与 HUD 显示；需下一轮单客户端实机录像确认。
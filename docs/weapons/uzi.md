# 镀铬乌兹冲锋枪（历史记录）

2027-01-01 已移除该物品、按键、网络通道及资源。以下内容仅记录旧版本，当前双枪玩法见[沙漠之鹰](desert-eagle.md)。

2026-12-27 接入《X世代》的第二把第一人称枪械（与镀铬沙漠之鹰、镀铬泵动霰弹枪同一武器家族）。
模型由建模助手制作于 `C:/Users/L/Desktop/Block/乌兹冲锋枪（446）/`（`chrome_uzi.geo.json` + 128×128 贴图，
骨骼 `root` / `magazine` / `stock`），已逐字节复制到
`src/main/resources/assets/xgeneration/geo/item/chrome_uzi.geo.json` 与 `textures/item/chrome_uzi.png`。

## 调研依据与定位

| 来源 / 资料 | 提炼的要点 | 本实现取值 |
|---|---|---|
| Uzi 公开规格（9×19mm、开膛待击自由枪机、32 发弹匣、理论射速约 600 RPM） | 中等射速、低单发伤害、高射速压制，弹匣消耗快 | 32 发、600 RPM、单发 4.0 伤害 |
| Minecraft 20 TPS 节拍约束 | 600 RPM = 100 ms/发 = 恰好 2 刻，无需毫秒时钟即可精确还原 | `FIRE_COOLDOWN_TICKS = 2` |
| docs/weapons/desert-eagle-fps-feel.md（Destiny GDC 2013、Duffin、暗区突围四层后坐、arXiv:2208.06155、TaCZ 状态机） | 输入同帧响应；枪体/机件/镜头分层；连射后坐叠加不归零、固定偏航折线可学习；停火后只回收一部分 | 0.85°/发上跳（开镜 0.48°），16 发固定偏航折线，停火 5 刻后回收 30% |
| CS 系冲锋枪（MP9/MAC-10/Uzi）连射范式 | 前几发可控、持续扫射呈可记忆的上爬折线，鼓励短点射与压枪 | 偏航折线由 ±0.2° 逐步扩大到 ±0.9°，第 2 发起枪体俯仰视觉增益不变但逐发累加 |
| 冲锋枪真实交战距离 | 中近距离最有效，远距离伤害与稳定性下降 | 射程 72 格，18 格内满伤，42 格降到 55% |

## 操作与玩法

- **按住左键**：全自动连射，600 发/分（2 刻一发），服务端逐发射线判定、射速校验与伤害衰减。
- **按住右键**：机瞄（FOV 收窄 12%，枪模居中收敛，散布 2.3° → 1.0°，移动额外 +1.1° / +0.45°，上跳 0.85° → 0.48°，偏航 ×0.6）。
- **R**：换弹，共 42 刻（2.1 秒）：0–11 刻退弹匣、11–29 刻推入新弹匣、29–38 刻拉机柄上膛、38–42 刻回位；空仓开火自动进入换弹。
- **弹匣 32 发**；单发 4.0 伤害（2 颗心），爆头 ×1.5；18 格内满伤，18–42 格线性衰减至 55%。
- 物品 ID `xgeneration:uzi`，主创造标签页末尾（沙漠之鹰之后）；中英文名称、弹药提示、说明与按键项齐全。

## 手感反馈（每发同一帧起势）

- **视角**：逐发上跳 + 16 发固定折线水平偏移（开镜缩小），连射时只累加不回正；停火 5 刻后分 6 刻回收最近一发的 30%，保留压枪空间。
- **枪模**：0.35 刻到峰值、约 8 刻衰减的后坐曲线（衰减放慢到 0.55/刻，2 刻连射间隔内仍保持 40% 以上抖动，连射不「一顿一顿」）；弹匣骨骼 `magazine` 在换弹时下拉最多 4.6 像素后退再推回；拉机柄阶段整枪后拽上抬。
- **镜头**：有方向的正弦震动（俯仰/偏航/滚转），连射时持续低幅抖动。
- **画面**：动态准星（随散布/后坐扩张、开镜收紧）、命中 X 标记（白=命中、金=爆头、红=击杀）、换弹进度条、32 格两排余弹刻度。
- **世界**：枪口火焰/烟雾/火星粒子（客户端本地即时 + 服务端权威广播）、曳光线段、方块/实体命中粒子；三层枪声（高频破空 `FIREWORK_ROCKET_BLAST` + 干金属爆响 `IRON_TRAPDOOR_CLOSE` + 机件循环 `LEVER_CLICK`，逐发 ±4% 变调避免连射疲劳）；换弹开场与完成各有分层机械音，客户端在 8/26/33 刻补退匣、推匣、拉机柄三声节拍；命中确认音连射时限速每 2 刻一次。

## 代码结构与动画接入点

- `weapon/Uzi.java`：物品注册、服务端全自动开火（射线/爆头/距离衰减/粒子/分层音效）、换弹计时（NBT `Ammo` / `ReloadEnd`）、拦截手持时的原版左键与右键交互。
- `weapon/UziNet.java`：`xgeneration:uzi` 通道 v1（Fire/Reload C2S，State/Fx S2C）。
- `weapon/UziFeel.java`：纯数值与曲线（射速、换弹节拍、散布、后坐折线、衰减、前后摇曲线），离线可测。
- `weapon/client/UziViewmodel.java`：第一人称位姿采样，**动画师接入点**。输出通道 `tx,ty,tz`（格）、`rx,ry,rz`（度）、`magDownPx`（弹匣骨骼向下退出井的模型像素位移）；渲染在 `UziClient.onRenderHand` 中读取并写入 `magazine.y`。
- `weapon/client/UziClient.java`：模型加载（Palladium `BedrockModelUtil`）、`RenderHandEvent` 第一人称视图模型、`BlockEntityWithoutLevelRenderer` 物品/第三人称渲染、输入（按住左键全自动/右键开镜/R 换弹）、后坐/震动/FOV、曳光与 HUD。
- 资源：`geo/item/chrome_uzi.geo.json`、`textures/item/chrome_uzi.png`、`models/item/uzi.json`（`builtin/entity` 显示变换）。
- 模型包围盒中心（Palladium 翻转 Y）：x 2.0、y −6.0、z 0；第一人称模型缩放 `0.0625 × 0.52`，物品缩放 `0.0625 × 0.62`。
- 第一人称基准：腰射 (0.28, −0.36, −0.66)、开镜 (0, −0.29, −0.50)；开镜高度按机匣顶面（geo y≈15）对准视线计算。

## 离线验证

- `.\gradlew.bat --no-daemon --offline "-Dnet.minecraftforge.gradle.check.certs=false" compileJava compileTestJava processResources` → BUILD SUCCESSFUL（JDK 17）。
- `UziFeelCheck` → PASS（资源/骨骼/中英文语言项、600 RPM 与弹匣、伤害衰减单调性、散布/后坐折线、换弹退匣/推匣/拉机柄节拍、第一人称腰射/开镜/连射/换弹/摇摆位姿通道）。
- 实机验证见 `docs/developers/OTtysr.md` 对应交接条目与 `run/weapon-qa/` 截图。

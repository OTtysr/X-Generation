# 镀铬泵动霰弹枪（Chrome Pump Shotgun）

2026-12-27 接入《X世代》的第三把第一人称枪械（与镀铬沙漠之鹰、镀铬乌兹冲锋枪同一武器家族）。
模型由建模助手制作于 `C:/Users/L/Desktop/Block/霰弹枪（446）/`（`chrome_shotgun.geo.json` + 128×128 贴图，
骨骼 `root` / `pump` / `stock`），已逐字节复制到
`src/main/resources/assets/xgeneration/geo/item/chrome_shotgun.geo.json` 与 `textures/item/chrome_shotgun.png`。

## 调研依据与定位

| 来源 / 资料 | 提炼的要点 | 本实现取值 |
|---|---|---|
| 泵动霰弹枪公开规格（Remington 870 / Mossberg 500 一类 12 号泵动、管式弹仓 6 发左右、00 鹿弹 9 颗弹丸） | 单发高总伤、弹丸扩散、射速受泵动动作限制、逐发装填可随时打断 | 6 发弹仓、9 颗弹丸 ×2.8 伤害、1.2 秒/发、逐发 0.6 秒装填 |
| 霰弹有效射程与弹丸衰减 | 近距离毁灭性、随距离迅速衰减且扩散导致命中数下降 | 射程 48 格，10 格内满伤，28 格降到 45% |
| docs/weapons/desert-eagle-fps-feel.md（GDC 2013 / 暗区突围四层后坐 / arXiv:2208.06155 / TaCZ 状态机） | 重武器要有预备—峰值—回收；泵动机械动作与音效卡点；命中/击杀反馈分级 | 0.5 刻后坐峰值、4–12 刻泵动行程与两声金属音；命中标记/击杀音/多弹丸曳光 |
| 泵动上膛动作分解（后拉—停顿—前推—过冲收敛） | 护木后拉与推回是机械层主角，整枪受反作用力轻带 | `pump` 骨骼 4–6.4 刻后拉 3.4 像素、6.4–7.2 刻停顿、7.2–10.4 刻推回、10.4–12 刻 −8% 过冲 |

## 操作与玩法

- **左键**：单发齐射 9 颗弹丸（同时结算），每颗独立射线判定、距离衰减与爆头（×1.15）；两发间隔 24 刻（1.2 秒，含泵动上膛）。空仓开火自动进入逐发装填。
- **按住右键**：抵肩瞄准（FOV 收窄 14%，枪模居中收敛，弹丸散布 6.5° → 4.0°，移动额外 +1.5° / +0.8°，上跳 6.2° → 4.4°，偏航 ×0.6）。
- **R**：逐发装填，每 12 刻（0.6 秒）塞入一发并「咔」一声；装满 6 发自动停止；**装填中左键开火会立即打断装填并射出已装入的弹药**，已装入的弹壳不会丢失；空仓装填期间点击不会打断。
- **弹仓 6 发**；单发满命中 9 × 2.8 = 25.2 伤害（约 12.6 颗心），10 格内满伤，10–28 格线性衰减至 45%。
- 物品 ID `xgeneration:shotgun`，主创造标签页末尾（乌兹之后）；中英文名称、弹药提示、说明与按键项齐全。

## 手感反馈（每发同一帧起势）

- **视角**：单发大幅上跳 6.2°（抵肩 4.4°）+ 4 发固定折线水平偏移，8 刻后回收 35%，5 刻内完成；每发之间有明显「再上膛」的节奏。
- **枪模**：
  - 后坐：0.5 刻到峰值、约 8 刻衰减（0.42/刻），整枪后退 0.095 格、上跳 12.5° 并侧倾；
  - 泵动：护木骨骼 `pump` 沿 +X 后拉 3.4 像素再推回，伴随轻微前向过冲；整枪被护木带动轻震；
  - 装填：每个 12 刻周期抬枪内倾 16°、枪口上抬，5.5 刻塞壳脉冲上推，周期结束回到持枪位。
- **镜头**：有方向的正弦震动（俯仰/偏航/滚转），重武器单发幅度约为乌兹的 2 倍，约 12 刻衰减。
- **画面**：动态准星（基础间隙随 6.5°/4.0° 散布明显放大，开火瞬间扩张封顶）、命中 X 标记（同一发多颗弹丸按位或合并，避免击杀被后续命中覆盖）、逐发装填进度条、6 格橙色余弹刻度。
- **世界**：9 条弹丸曳光（击杀弹丸暖色变暗）、枪口 6 片火焰/12 团烟雾/5 颗火星、逐颗弹丸命中粒子；重型三层枪声（低频 `GENERIC_EXPLODE` + 宽频 `FIREWORK_ROCKET_BLAST` + 枪机 `IRON_TRAPDOOR_CLOSE`，±3% 变调）；客户端在泵动 4 刻与 9.4 刻播放「嚓—咔」两声上膛音；装填开手/每发入仓/装满/空击均有对应音效；命中音限速每 4 刻一次，击杀音每发最多一次。

## 代码结构与动画接入点

- `weapon/Shotgun.java`：物品注册、服务端 9 弹丸齐射（逐颗射线/爆头/衰减/粒子）、逐发装填计时（NBT `Ammo` / `ReloadEnd`，每发 +12 刻）、开火打断装填、拦截手持时原版交互。
- `weapon/ShotgunNet.java`：`xgeneration:shotgun` 通道 v1（Fire/Reload C2S，State/Fx S2C；每颗弹丸各自一条 Fx 以便绘制 9 条曳光）。
- `weapon/ShotgunFeel.java`：纯数值与曲线（弹丸数、伤害衰减、散布、后坐折线、泵动/装填曲线），离线可测。
- `weapon/client/ShotgunViewmodel.java`：第一人称位姿采样，**动画师接入点**。输出通道 `tx,ty,tz`、`rx,ry,rz`、`pumpPx`（护木沿 +X 后拉模型像素）；渲染在 `ShotgunClient.onRenderHand` 中写入 `pump.x`。
- `weapon/client/ShotgunClient.java`：模型加载（Palladium `BedrockModelUtil`）、`RenderHandEvent` 第一人称视图模型、`BlockEntityWithoutLevelRenderer` 物品/第三人称渲染、输入（左键单发/右键抵肩/R 逐发装填）、泵动音效卡点、后坐/震动/FOV、9 条曳光与 HUD。
- 资源：`geo/item/chrome_shotgun.geo.json`、`textures/item/chrome_shotgun.png`、`models/item/shotgun.json`（`builtin/entity` 显示变换）。
- 模型包围盒中心（Palladium 翻转 Y）：x 0、y −6.35、z 0；第一人称模型缩放 `0.0625 × 0.40`，物品缩放 `0.0625 × 0.45`；抵肩高度按枪管顶面/准星（geo y≈10.7）对准视线计算。

## 离线验证

- `.\gradlew.bat --no-daemon --offline "-Dnet.minecraftforge.gradle.check.certs=false" compileJava compileTestJava processResources` → BUILD SUCCESSFUL（JDK 17）。
- `ShotgunFeelCheck` → PASS（资源/骨骼/中英文语言项、9 弹丸与面板总伤、距离衰减单调性、散布/后坐折线、泵动停顿与过冲、装填脉冲与周期、第一人称腰射/抵肩/后坐/泵动/装填位姿通道）。
- 实机验证见 `docs/developers/OTtysr.md` 对应交接条目与 `run/weapon-qa/` 截图。

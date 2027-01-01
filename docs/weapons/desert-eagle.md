# 镀铬沙漠之鹰（Chrome Desert Eagle）

2026-12-27 接入《X世代》的首把第一人称枪械。模型由建模助手制作于
C:/Users/L/Desktop/Block/镀铬沙漠之鹰（446）/（chrome_desert_eagle.geo.json + 128×128 贴图，骨骼 root / grip / slide）。

## 双枪模式

两手各装备一把沙漠之鹰就会自动进入双枪模式，换掉副手后恢复单枪操作。左键控制左枪，右键控制右枪，左利手设置同样按屏幕左右操作。双持时两枪独立点射，分别计算 7 发弹匣、9 刻射击间隔和后坐。右侧蓝色弹药条代表左枪，金色代表右枪。按 R 同时给未满的枪换弹，空仓点射只给对应的枪换弹。死侍穿齐战衣后，短按二技能收纳，沙鹰优先放入两侧的大腿枪套。肩后两格和右小腿一格也可收纳物品。长按二技能打开五槽挂架，左键取出或交换。腰带小包只作装饰。

## 单枪操作与玩法

- 左键：半自动射击（每发间隔 9 刻 ≈ 0.45 秒），服务端射线判定，射程 96 格。
- 右键按住：机瞄（FOV 收窄 22%，枪模居中收敛，散布 2.0° → 0.35°，后坐上跳 3.3° → 2.1°）。
- R：换弹（34 刻 ≈ 1.7 秒，三段节拍：卸弹匣 0–9 刻、装弹匣 9–21 刻、拉套筒 21–30 刻、回位 30–34 刻）。空仓开火自动进入换弹。
- 弹匣 7 发；伤害 13（6.5 颗心），命中点高于目标眼部下方 0.12 格判定爆头，伤害 ×1.5。
- 物品栏 / 创造标签：主标签页末尾；中英文名称与说明已加入 lang/zh_cn.json、lang/en_us.json。

## 手感反馈（每发同一帧起势）

- 视角：上跳 + 固定折线水平偏移（7 发循环，开镜 ×0.5），4 刻后仅回正 22% 保留压枪空间。
- 枪模：后坐回弹曲线 + 套筒后移复进（slide 骨骼 +X），换弹抬枪内倾与两次拉套筒。
- 镜头：有方向的正弦震动（俯仰/偏航/滚转），不随机乱晃。
- 画面：动态准星（散布/开火扩张、开镜收紧）、命中 X 标记（白=命中、金=爆头、红=击杀）、换弹进度条、7 格余弹刻度。
- 世界：枪口火焰/烟雾/火星粒子（客户端本地即时 + 服务端权威广播）、曳光线段、方块/实体命中粒子、三层枪声（高频破空 + 爆响 + 金属机件）、命中/击杀提示音。

## 代码结构与动画接入点

- weapon/DesertEagle.java：物品注册、服务端开火射线/伤害/粒子/音效、换弹计时（NBT Ammo / ReloadEnd）、拦截手持时的左键挖矿/右键交互。
- weapon/DesertEagleNet.java：xgeneration:desert_eagle 通道 v1（Fire/Reload C2S，State/Fx S2C）。
- weapon/DesertEagleFeel.java：纯数值与曲线（射速、换弹节拍、散布、后坐折线、前后摇曲线），离线可测。
- weapon/client/DesertEagleViewmodel.java：第一人称位姿采样，**动画师接入点**。输出通道 tx,ty,tz（格）、rx,ry,rz（度）、slidePx（模型像素，沿 +X 后退）；渲染在 DesertEagleClient 的 onRenderHand 中读取。
- weapon/client/DesertEagleClient.java：Blockbench 模型加载（Palladium BedrockModelUtil）、RenderHandEvent 第一人称视图模型、BlockEntityWithoutLevelRenderer 物品/第三人称渲染、输入、后坐/震动/FOV、曳光与 HUD。
- 资源：assets/xgeneration/geo/item/chrome_desert_eagle.geo.json、textures/item/chrome_desert_eagle.png、models/item/desert_eagle.json（builtin/entity 显示变换参照原版十字弓）。

第一人称枪模在 RenderHandEvent（priority = HIGHEST）取消原版手臂渲染后单独绘制，视角空间基准：
腰射 (0.32, -0.34, -0.58)、开镜 (0, -0.22, -0.50)，模型缩放 0.0625 × 0.62，模型包围盒中心 (0.3, -6.0, 0)（Palladium 已翻转 Y）。
后续若替换为 Blockbench 关键帧动画，只需替换 DesertEagleViewmodel.sample 的返回值并保持 DesertEagleFeel 公开节拍（9 / 34 / 21 / 30 刻）。

更完整的分层动作方案（待机/后坐/换弹/瞄准逐毫秒关键帧与缓动）见主目录并行调研文档 docs/第一人称FPS手感与沙漠之鹰动作设计.md；本实现已预留 slide 骨骼、后坐/换弹/开镜混合权重和全部时间常量。

## 离线验证

- gradlew.bat --no-daemon --offline "-Dnet.minecraftforge.gradle.check.certs=false" compileJava compileTestJava processResources -> BUILD SUCCESSFUL（JDK 17）。
- DesertEagleFeelCheck -> PASS（资源/骨骼/中英文语言项、射速/伤害/散布/后坐折线、后坐/套筒/震动/换弹三段曲线、第一人称腰射/开镜/开火/换弹/摇摆位姿通道）。
- **未测（需实机）**：第一人称视图模型在屏幕上的具体比例与位置（腰射/开镜）、物品栏与第三人称渲染朝向、实际枪声层次、命中/击杀标记与曳光观感、多人同步表现；均待 runClient 试玩确认。

# @OTtysr

## 2026-12-14 · 哨兵工厂与重型哨兵全面完善

- @OTtysr / Gemini / `codex/OTtysr/sentinel-factory-polish` / 基线 `24d82a6`。
- 涉及文件：`HeavySentinel.java`、`SentinelFx.java`（新增）、`SentinelRenderer.java`、`FactoryControls.java`、`FactoryStructure.java`、`SentinelSmoke.java`、`tools/sentinel_factory.py`、`structures/sentinel_factory.nbt`、`worldgen/structure/sentinel_factory.json`、`loot_tables/{entities/heavy_sentinel,chests/factory_core,chests/factory_parts}.json`、8 张工业方块贴图与 6 份三态模型、`lang/{zh_cn,en_us}.json`、`docs/哨兵工厂.md`。
- 核心完善：
  1. 装配台默认预置休眠态重型哨兵（朝向主入口、熄灯低头），走近触发警报苏醒、按检修终端永久锁定停机；装配台与终端升级为防爆高硬度三态方块（`standby/active/disabled`）配专属像素贴图与音效粒子。
  2. 重型哨兵新增 X 基因变种人扫描（12 格提前警报 + 绯红反应堆脉冲）、圈外受击反击与 22 刻可躲避的**胸口反应堆等离子光束**（解决 12 格外白嫖放风筝）、修复重进存档重播苏醒动画 Bug、补齐金属音效与击杀掉落（基因存储器 + 随机 X 基因样本 + 泰瑞根水晶/材料）。
  3. 工厂双烟囱改为干草块+信号营火冒烟、检修通道补导引灯带、`FactoryStructure` 改为按真实旋转包围盒采样并开启 `beard_thin` 护坡与室内禁刷原版敌对怪，核心箱与补给箱战利品分层重构，`tools/sentinel_factory.py` 内置纯 Python 标准库 NBT 回退写入器。
- 验证：JDK 17 执行 `.\gradlew.bat --offline build runClient -PfactoryQA`（**15/15 PASS**）与 `.\gradlew.bat --offline runClient -PsentinelQA`（**10/10 PASS**），并逐张查看实机截图确认休眠预置、唤醒亮灯、胸口蓄能光束、双烟囱冒烟与自然生成贴地效果。未测多人与光影；未推送，待审阅合并。

## 2026-12-14 · 哨兵工厂文档同步

- @OTtysr / ChatGPT / codex/OTtysr/sentinel-factory / 基线 ac9ac88。
- 更新 README、使用说明、项目架构和[工厂验证记录](../哨兵工厂.md)，区分主线 alpha.19 与开发版 alpha.20-dev。
- Python 检查新增相对链接，执行 `git diff --cached --check`。仅改文档，未重跑游戏。其他种子和多人待测，暂缓合并，无 PR。

## 2026-12-14 · 哨兵工厂

- @OTtysr / ChatGPT / codex/OTtysr/sentinel-factory / 基线 b5c4b2f。
- 加入[哨兵工厂](../哨兵工厂.md)，涉及 FactoryControls、FactoryStructure、注册、结构模板和生成器、战利品、方块资源及 SentinelSmoke 测试。
- JDK 17 执行 `.\gradlew.bat --offline build runClient -PfactoryQA` 成功。修复山崖挡门后，Forge 单人种子 1541 实测 14 项通过，覆盖自然生成、入口通行、检修停机、单次部署和战利品。
- 开发包 SHA-256 为 `57cf8d1353a8eeba69a123360e6f6c28bf68278bdce0bd104704a6f90efe12d0`。
- 多人和其他种子待测，暂缓合并，无 PR。

## 2026-12-14 · 重型哨兵 v4

- @OTtysr / ChatGPT / codex/OTtysr/heavy-sentinel / 基线 0eada3b。
- 加高头盔、分段额甲、绿眼和铜色面板，中心反应堆及六格高度保留。更新骨骼、贴图、预览和生成器。
- bb-atelier、UV、构建与包校验通过。首次单人近战未命中，未改 AI，独立复测八项通过，仍需关注偶发寻路停滞。未测多人和光影。测试包在 artifacts/OTtysr/heavy-sentinel/ 下，未合入主线。

## 2026-12-14 · 重型哨兵 v3

- @OTtysr / ChatGPT / codex/OTtysr/heavy-sentinel / 基线 b353d2f。
- 按两张新参考调整包覆装甲、腰围、紫色四肢和机械脸，反应堆移至正中。更新生成器、Forge 资源、Blockbench 工程与预览。
- 173 个立方体、41 个组。检查所有反应堆发光层 X=0，UV、骨骼与 bb-atelier 结构校验通过。JDK 17 离线 build runClient -PsentinelQA 八项通过，核对实机图及 JAR 内容。未测多人、光影或逐帧穿模。
- 本机 artifacts/OTtysr/heavy-sentinel/X-Generation-1.0.0-alpha.20-dev-v3.jar，内部版本仍为 alpha.20-dev。未合并，待审阅。

## 2026-12-14 · 重型哨兵机械外观修订

- @OTtysr / ChatGPT / codex/OTtysr/heavy-sentinel / 基线 5a2d449。
- 改动 heavy_sentinel.py、骨骼、底色与发光图层、工程和预览。换用整块胸壳、外露轴座、收窄的机械四肢与传动柱。保留六套动作、原碰撞和战斗逻辑。
- bb-atelier 结构检查 0 错误 0 警告，UV 与动作引用检查通过。JDK 17 离线 build runClient -PsentinelQA 单人八项通过，已查看实机图。未逐帧排除穿模，未测多人和光影。
- 本地 artifacts/OTtysr/heavy-sentinel 下的 alpha.20-dev-mechanical.jar 为独立测试副本，内部版本仍为 alpha.20-dev。未推送、未发 PR，待审阅。

## 2026-12-14 · 哨兵计划第一阶段 · alpha.20-dev

- @OTtysr / ChatGPT / codex/OTtysr/heavy-sentinel / 基线 ae97231。
- 新增 sentinel 实体与渲染器、创造栏刷怪蛋、中英文文本、发光贴图和六段动作。模型、生成器及测试方式见[工程说明](../../art/characters/heavy-sentinel/README.md)。普通世界不自然生成。工厂、奖励和世界生成后续单独设计。
- 运行 bb-atelier validate 零错误零警告。140 个立方体、51 个组，UV 与关键帧引用检查通过。离线抽样最低点相对地面偏差行走约 -0.23 至 +0.18 模型像素，倒地约 -0.16 至 +1.04 像素，未逐帧排除所有装甲互穿。
- JDK 17 离线 runClient -PsentinelQA 在独立平坦世界测试。首次近战未命中，补齐寻路末段并延长观察窗口。最终刷怪蛋类型、碰撞、休眠、寻路、近战、离区脱战、受击和死亡八项通过。实机截图保留在本地 artifacts/OTtysr/heavy-sentinel。未测多人、光影、Blockbench 桌面端、复杂地形或手动执行召唤命令。
- 离线 Gradle build 成功。开发包 X-Generation-1.0.0-alpha.20-dev.jar 已检查 CRC、版本、资源一致性和测试类排除，SHA-256 为 3fc028e46e629455428a2294a385e6881dcb91a5ea95b6a664ab9fdc6ce92e94。仅供本地审阅，未推送、未发 PR、未合入主线。

## 2026-12-14 · 多人协作与开发文档

- 工具为 ChatGPT，分支为 `codex/OTtysr/docs-onboarding`，基线为 `658405e`。
- 更新项目首页、协作约定、个人记录模板、主线交接、玩家说明、环境与架构指南。未改游戏代码。
- 从 GitHub 新克隆基线，在 Windows 使用本机 JDK 17 和 Gradle 缓存执行 `.\gradlew.bat build --offline` 成功。test 为 NO-SOURCE。未测空缓存下载、游戏客户端和另一账号登录。
- 文档可整合。另一位开发者首次加入时自行按登录名建档。

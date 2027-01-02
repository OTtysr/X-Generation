# 《X世代》主线交接

## 2027-01-02（北京时间） / @twelverusuo-liang / ChatGPT dot · 合并最新引擎主线

- 将本地快照 `82f49f3` 与提交期间到达的 `292b795` 合并；保留远程 XG ModEngine 0.26.0 外置引擎方案、死侍引擎重做和撤下美队的决定，保留本地死侍病症/血液、实验舱、裂牙、冰人、英雄 XP、披风。注入舱两个 Mixin 随远程迁往 forge.mixin，合并双方语言键（每种语言本地新增 59、远程新增 2，无遗漏或恢复被删除键），移除创造栏预热遗留盾牌引用。
- 已对合并结果完成 Java 17 离线 compileJava、compileTestJava、processResources、verifyProductionRefmap（BUILD SUCCESSFUL）。下方快照的 JAR 校验值仅对应合并前旧引擎，不是新主线的发布包；新主线未打包或进入游戏。

## 2027-01-02（北京时间） / @twelverusuo-liang / ChatGPT dot · 本地进展整合

- 基线 `d2745d6`；整合当前血液样本、死侍病症、裂牙成长、注入舱水体及镜头、基因和配方、冰人交互、XP 指令及可选披风兼容。保留先前双刀三枪布局和主线历史。
- 离线 Java 17 编译、生产 refmap 校验和 Forge Renamer 重混淆验证通过。补齐注入舱镜头正式映射；Windows 命令行长度限制用参数文件绕过。未启动游戏、未发布新版本。详见[个人记录](docs/developers/twelverusuo-liang.md)。
## 2027-01-02（北京时间） / @OTtysr / 工具 Gemini（整合 ChatGPT 0.26.0 基线） · SDK 0.26.0 + 移除美国队长 + 死侍全面接入引擎与手感重做

- 本地分支 `codex/OTtysr/captain-engine-026`（基线 `d2745d6`，同步核对 `origin/main` 为 `d2745d6` 无远端新提交）快进合入 `main` 并推送 `origin/main`。版本号维持 `1.0.0-alpha.30`，未发布新 Release 包。
- **引擎升级与美队撤下（ChatGPT 基线）**：接入 XG ModEngine SDK 0.26.0（`engineRuntime=external-engine`、`libs/xgengine-forge-support-dev.jar`、`libs/xg-engine-core.jar`、`engine-project.json`、`dev/xgeneration/combat/{ActionLibrary,SkeletalContact}.java`），Mixin 迁至 `dev.xgeneration.forge.mixin.*`；完整撤下美国队长角色、振金盾牌、能力、动作、渲染、网络与工具脚本，其他角色不变。
- **死侍全面接入 XG ModEngine 0.26.0 与手感重做**：
  - 完整接入 `dev/xgeneration/deadpool/engine/{DeadpoolKit,DeadpoolEnginePure,DeadpoolCombat,DeadpoolEngine,DeadpoolEngineNet,DeadpoolSpring}.java` 与客户端 `DeadpoolMotion`、`DeadpoolPhoton`、`DeadpoolMorpheHud`、`DeadpoolEngineClient`，以及 136 份 `data ↔ assets` 一致引擎数据（`tools/deadpool26/` 生成与校验）。
  - 基于 UE4.27 `TwinSword Animset Expansion` 经无奇点 SO(3) 转换（`ue4_to_r6.py`，60 Hz 关键帧）并做 3D 多视角预览审核（`preview_r6.py`），实装双武士刀 4 段无缝循环连招（零冷却、`finisher` / `recover` 服务端缓冲零间隙续连，移除杂乱连段粒子）、双刀格挡/反击、背部抽收刀、以及 Palladium 三技能 8 向贴地战斗翻滚（含 `combat_roll.png` 与中英文词条）。
  - 全程接入 `R6RenderBridge.bindLayeredAction` 叠加二阶 `so(3)` 弹性弹簧解算器（`DeadpoolSpring`），在挺拔对称原版移动基底上提供丝滑 Q 弹曲线过渡、起跳/落地回弹与翻滚起身衔接，消除切回原版 1 帧跳变与 20 Hz 抖动。
  - 武器/挂架/手雷细节同步收口：修正背部下界合金剑朝向、双持沙鹰按住左右键快速交替连射与防音效卡吞、调整第三人称手枪与背部霰弹枪比例、收刀后再按可取出并支持单手换双持自动入副手、加强加特林伤害与电影镜头表现、平滑手雷投掷手感。
- **验证与未测**：`tools/deadpool26/generate.py --check`（136 份逐字节一致）、JDK 17 离线 `compileJava compileTestJava processResources verifyProductionRefmap`、8 组离线回归检查（含 `DeadpoolEngineChecks` 241 项、`DeadpoolRackChecks` 1,323 项、`DeadpoolKatanaChecks` 162 项、自愈/肢体/沙鹰/加特林手雷/霰弹枪）、SDK 0.26.0 `doctor`/`r6 --warnings-as-errors`/`check`/`catalog scan`/`resource-release`（0 错 0 警）与多轮 `runClient` 单人实机均通过。**未测项**：多人联机远端同步、Oculus 光影兼容、旧存档美队盾牌/能力自动迁移、发布 JAR 尚未另行打包上传。详见[个人记录](docs/developers/OTtysr.md)。

## 2027-01-02（北京时间） / @OTtysr / 工具 ChatGPT · 移除美国队长

- 本地分支 `codex/OTtysr/captain-engine-026`，基线 `d2745d6`。已撤下角色、振金盾牌、能力、动作、渲染、网络和专用制作及测试入口，移除创造栏、金属标签、语言及持物渲染钩子中的关联。保留 SDK 0.26 和通用战斗组件，其他角色的振金、冰盾和武士刀不变。以下历史合并记录不代表当前可用内容。
- 离线编译、资源处理、测试源编译、生产映射校验与打包通过。新 JAR 的 3384 个条目中未检出旧角色类、注册 ID 或资产。普通客户端启动后，日志显示载入存档时仅缺少已移除的振金盾牌物品，随后成功进入世界并正常退出。继续加载会移除旧盾牌，未验证旧能力迁移、自动备份或多人联机。未提交、推送或发布。

## 2027-01-02（北京时间） / @OTtysr / 工具 ChatGPT · 主线合并

- 合并远程 `3d4e028` 和本地 `8b976de`，共同基线 `71c4e56`。保留 @twelverusuo-liang 的部位战损、战衣适配、武士刀锻造与格挡、Curios 独立腰带，接入本地美队持盾、死侍五槽与双持沙鹰、琴的普通人模式。移除 Uzi。版本保持 alpha.30，未发布新包。
- 死侍挂架固定为两个背部刀架、两个腰侧枪袋和一个右小腿枪袋。腰带与胸甲独立保存，佩戴腰带时优先访问腰带。旧玩家数据首次登录退还物品，背包空间不足时按游戏规则掉落。旧装备的六槽数据转换为五槽，满载时剩余一组会在取出后补位。联机两端需同步更新。
- 构建使用仓库中的 XG ModEngine 0.10.0 内嵌核心。Curios 依赖锁定为 `IPQlZkz1`，可用 Gradle 属性 `xgCuriosMirror` 指定离线 Maven 缓存。JDK 17 离线编译、生产映射、重混淆打包和 11 组回归检查通过。单人集成服已测五槽和腰带切换。多人和第三方装备组合未测。

## 2027-01-01（北京时间） / @OTtysr / 工具 Dot · 当前本地主线进展整合

- 基线：本地 `39de187` 已包含远端剑齿虎提交 `431427e`；同步确认本地领先 4 个提交、远端没有额外提交。将当前根工作区的已暂存和未暂存项目源码、模型贴图与文档一并保全；保留其他独立工作区和历史分支，不提交日志、mods、缓存、存档、临时补丁或构建产物。
- 当前源码包括死侍框架、肢体与战衣/装备槽，琴·葛蕾念动力与飞行，红坦克深红宝石与两套战衣、快银动作和特效、浩克相关调整，以及游戏内物品与第一/第三人称动作层。上述是当前代码进展而非全量实机验收；保留已有版本号 alpha.30，不发布替换旧归档包。
- 本次整合补齐 `WeaponThirdPersonMixin` 的既有 `PlayerModel.setupAnim` 双区 production refmap 映射。JDK 17：`gradlew.bat --offline --no-daemon compileJava compileTestJava verifyProductionRefmap jar` 成功（含 reobfJar）。本地构建目录的新 JAR：7,730,311 字节，SHA-256 `3EBD94D6B76B7E40E7CC3B25B83CAAD57674E7FB79E2C8CAFF067CBD6330EDD7`；未作为 Release 上传，旧 alpha.30 不变。
- 离线行为检查通过 7 项：QuicksilverBehaviorCheck、DeadpoolFastHealChecks、DeadpoolLimbServerChecks、DeadpoolRackChecks（986 断言）、JeanGreyTelekinesisChecks（4850 断言）、CrimsonRubyCheck、JuggernautArmorGeometryChecks（1020+10 检查）。FlightProfileReuseRegression 单独进程缺少游戏注册表初始化，未完成；客户端实机、光影、联机及新改动完整联动仍未验证。未启动用户游戏。


**2026-12-25 · main · `1.0.0-alpha.30` 预发布 · 快银重做 + 冰人交互/凝聚特效 + 远端太阳黑子重做/万磁王战衣 + 天使正式打包**
仓库为 [OTtysr/X-Generation](https://github.com/OTtysr/X-Generation)，默认分支为 `main`。本文件记录已整合结果。旧版手册、历史测试、分工和合并记录保存在[历史交接](docs/历史交接.md)，旧分工不自动延续。

## 接手前

1. 读 [AGENTS.md](AGENTS.md)，按 [协作流程](CONTRIBUTING.md) 核对实际登录账号、目录、分支和未提交修改。仓库拥有者并不一定是当前委托人。
2. 查看[自己的开发记录](docs/developers/README.md)、相关 PR 和近期 Git 日志。确认范围后再动手，避免同时改同一份资源。
3. 任务交付随提交更新个人记录。整合人将已合入结果写到下方，保留来源、测试结论和遗留事项。新版本同时更新[版本记录](CHANGELOG.md)。

## 当前基线

- **2026-12-26（北京时间） · `main` `4f489dc` 快银修复与 PvP 调整（`@OTtysr` / 豆包，未发版）**：
  - **快银水面与走墙**（`911eee9`）：水面仅疾跑/移动时贴水（`waterSkimY` 水面 `y+0.96`，碰岸抬到 `y+1.0` 或返回 NaN），静止不再站水面并消除上岸卡脚；新增 `quicksilver_wall_run` 循环片段与 `QuicksilverAnim.State.WALL_RUN` 重做走墙动作；`QuicksilverNet` 协议升至 `2`，新增 `WallSync`（C2S）与 `StateSync`（S2C，右键臂旋风/走墙），右键双龙卷与走墙风带按实体 id 分池对全部玩家渲染。
  - **快银 PvP 调整**（`4f489dc`）：左键打玩家不再获得命中前后 ±0.5 秒预测/延迟无敌（`guard.onImpact` 与 `canPredictStrikeImpact` 仅对非玩家目标生效）；对玩家无辅助吸附、无 `lastTargetId` 粘性，客户端玩家锁定圈缩为 `RING_RADIUS × 0.78` 且不沿用出圈锁定，近身不再瞬移侧击必中，冲刺按按下左键瞬间的目标坐标直线飞行（不追踪、不按 loose reach 补拳），只有真正在拳程内才命中，可被侧移躲开；右键吹风机制与视觉不变，但对其他玩家只保留 `0.09 × falloff` 的水平轻推且不再上挑（`ARM_VORTEX_PLAYER_PUSH`），被吹玩家可逆风缓慢靠近。
  - **验证与未测**：JDK 17 离线 `compileJava compileTestJava processResources` 成功，`QuicksilverBehaviorCheck` PASS（含 11 段解锁头部动作与走墙片段）；双人 PvP 实机（无敌取消、躲闪手感、风中靠近速度）与联机走墙/吹风同步待委托人实测。已推送 `origin/main`；未升版、未发新包。详见[个人记录](docs/developers/OTtysr.md)。

- **2026-12-25（北京时间） · `1.0.0-alpha.30` 主线整合与发版准备（`@OTtysr` / Gemini）**：
  - **来源**：整合 `origin/main` 最新提交 `0c44b79`（`@twelverusuo-liang` 冰人技能交互与凝聚特效、钢力士/万磁王/暴风女/太阳黑子/基因与设备更新）与 `codex/OTtysr/merge-quicksilver-remote`（`f04b73a`，快银完整重做）。
  - **快银（Quicksilver）**：1 技能开关神速力与 6 档调速、2 档以上水上跑/贴墙跑、蹲下+空格起跑蓄力爆发、左键 6 段实体连击（无原版命中粒子 + 命中前后 ±0.5 秒预测无敌）、右键闪电侠式双手双长龙卷风（镜头对齐、击退击飞灭火）、2 技能绕圈生成随挡位放大体积云团龙卷风（持续伤害、不卷方块）、3 技能 28 格动态子弹时间（平滑淡入淡出、不耗能）、竖排神速力能量条 + 6 格闪电挡位灯（已移除多余蓄力/连击条）、Blockbench 全套 Actions & Stuff 风格动作、5 组定制 OGG 音效与 3 枚技能图标。
  - **构建与校验**：JDK 17 离线构建（`compileJava compileTestJava verifyProductionRefmap jar`）与 `QuicksilverBehaviorCheck` 全通过；版本升至 `1.0.0-alpha.30`，归档至 `D:\Chatgpt_Gemini\releases\X-Generation-1.0.0-alpha.30.jar`（`6538612` 字节，SHA-256 `c6f90229d2af4308a490a85d7eab1a1fe0273146fb3059a0fcbaded72ed5b3d6`，已登记于 `releases/SHA256SUMS.txt` 与 `CHANGELOG.md`）。
  - **未测项**：合并 `0c44b79` 后的最终 `alpha.30` 包尚未同包启动实机联调（含快银左键 ±0.5 秒无敌与精简 HUD 实机复测、冰人新凝聚特效与快银/天使/太阳黑子/万磁王同包兼容、Oculus 光影、多人同步与旧档迁移）。详见[个人记录](docs/developers/OTtysr.md)。

- **2026-12-23（北京时间） · 天使（Angel）合入 `main`（`75def0d`，合并远端万磁王/成长界面 `7192888`，未发版）**：
  - **来源**：`codex/OTtysr/aero-flight-engine` 快照 `d41d88a` → WorkBuddy 保全并修复通道注册的 `codex/OTtysr/angel-handoff-takeover`（`ab6be5d`、`ebaf566`，[PR #10](https://github.com/OTtysr/X-Generation/pull/10)）→ Gemini `78eac40`（翼击/重击/蓄力冲撞/高速撞击/合翼防御/振翅掀风/抓人携飞、1 秒待飞）→ 与 `7192888` 合并为 `75def0d` 并推送 `origin/main`。原工作区 `D:\Chatgpt_Gemini`（`codex/OTtysr/aero-flight-engine`）保持未动。
  - **飞行引擎**：新增 `dev/xgeneration/flight/`（`AeroFlightEngine`、`AeroPhysicsSolver`、`FlightProfile` 天使/大天使双预设、`FlightRegistry` 权能归属、`ServerFlightRelay`，`xgeneration:aero_flight` v2 通道）与 Mixin `AeroFlightTravelMixin` 等；默认 `H` 突进冲刺、`J` 切换飞行镜头（稳态/特技）。
  - **正式天使**：能力 `xgeneration:angel`（`data/xgeneration/palladium/powers/angel.json`、`x_gene` 标签、`AngelFlightGene`、中英文界面键）；白羽挂件 `angel_wings.geo.json` / `angel_wings.animation.json` / `angel_wings.png`（35 骨、178 立方、128×128 图集、15 段动作）；大天使保留金属翼，`/xgenflight archangel` 仅为管理员试飞（权限 2）。
  - **白翼战斗**（`dev/xgeneration/angel/`，`xgeneration:angel_combat` v2 通道）：空手左键左右翼交替轻击（12 刻间隔、3.5 格 / 55° / 最多 4 目标、2 点伤害）、空手地面右键双翼重击（36 刻冷却、5.2 格 / 75° / 最多 8 目标、5.5 点伤害 + 缓慢 II）、空手空中右键蓄力释放准星冲撞（11.0–22.5 格，蓄满 16 刻，不追踪，遇墙或首个目标即停）；高速撞击 `>= 0.72` 格/刻（14.4 格/秒，3–14 点伤害，碰撞前后 ±0.5 秒单体预测无敌）、失速缓落免摔伤、落地 1 秒待飞窗口；3 项 Palladium 技能：合翼防御（正面 110° 减伤 72% + 格挡/弹开投射物）、振翅掀风（第 10 刻 7.0 格 / 85° 吹飞并灭火）、抓人携飞（3.5 格内非 Boss 生物，失重禁攻，松手缓落/高速甩出）。
  - **获取现状（务必留意）**：`main` 上 `GeneSurvey.Lineage` 未新增 `ANGEL`、`Genetics.PROFILES` 也未含 `angel`，化石/样本提取池尚无天使来源；原工作区未提交改动里的这两处没有进入 `75def0d`。测试可在开启作弊的世界用 `/superpower add xgeneration:angel @s` 授予，生存获取路径待补。
  - **验证与未测**：`78eac40` 离线编译（`compileJava compileTestJava jar`）与 `AngelHeavyInputCheck` / `AngelHeldOverlayRegression` 断言通过，委托人已多轮 `runClient` 实机确认翼击、挖掘交互恢复、蓄力风带、高速撞击、待飞与 3 项技能；**未测**：`wing_guard` 合翼防御新动画实机截图、Oculus 光影、多人联机同步、大天使/非天使隔离、旧档迁移。
  - **版本**：`build.gradle` 仍为 `1.0.0-alpha.29`，无新发布包；详见[个人记录](docs/developers/OTtysr.md)。

- **2026-12-21（北京时间） · `1.0.0-alpha.29` 预发布（`@OTtysr` / Gemini · [PR #8](https://github.com/OTtysr/X-Generation/pull/8)）**：
  - 新增 `HandRenderScopeMixin`（`priority=2000`）并精简 `WolverineHandMixin` / 增补 `WolverineHandRenderScope.reset()`，修复 ETF（`entity_texture_features-7.2.8`）取消 `renderHand` 造成第三人称动作全失的问题；`SunspotFlightPose.Limbs` 避让 `SolarCombatClient.actionActive(player)`。
  - 版本升至 `1.0.0-alpha.29`（`build.gradle`），发布包 `X-Generation-1.0.0-alpha.29.jar`（`5788241` 字节）SHA-256：`39fa1d6187bc4e32d145004edebe46e172928e158aaae10d0285856d0e3b77f5`（详见 `releases/SHA256SUMS.txt` 与 `CHANGELOG.md`）。旧撤下标签 `v1.0.0-alpha.29`（`9b082e1`）保留未强推。
  - **未测项**：`alpha.29` 新包尚未启动游戏实机联调（含 ETF 皮肤下的地面/飞行第三人称 `X/C/V/G` 与喷火、冰人/金刚狼/野兽动作恢复、红坦克模型与技能、暴风女改版、熔炉岩浆、多人同步、`Oculus` 光影与 `Starlight`）；ETF 取消 `renderHand` 跳过第一人称袖套/掌心采样/狼爪挂钩仍待另行兼容。

- **2026-12-21（北京时间） · `@OTtysr` / Gemini 整合 `codex/OTtysr/merge-sunspot-juggernaut` 至 `main`（基于 `c9aaac9`）**：
  - **PR #7（`@twelverusuo-liang` · `e408ada`）**：暴风女采用对方改版（扩展气象战斗、飞行、云电成长与天穹雾效，`StormFlightLayer` 以对方为准），同步合入合金熔炉岩浆加注（`AlloyLava`）、冰人冰拳冲刺同步与 README 图鉴。
  - **太阳黑子与西装（`D:\Chatgpt_Gemini`）**：合入 `dev/xgeneration/sunspot/`（吸光暗域线性变暗 + 通用模组光源 + 无闪熄灭交接、怪力重拳/擒抱压拳、陨星砸地、甩手拉弧、掌中黑日/元气弹、纯方块直臂动作）、`SunspotBlocks`、`SunspotLightDimMixin`（含 `m_284436_` SRG refmap）、`client/PlayerHalo`、`clothing/BusinessSuit*`、`sunspot.json` 与 `x_gene.json`（`xgeneration:sunspot`）。
  - **红坦克（`D:\Chatgpt_Gemini`）**：合入 `dev/xgeneration/hulk/`、`gamma.json`、`hulk.geo.json`、`hulk.animation.json`、`hulk_body.png` 与 `juggernaut_*.png`（`XGeneration.java` 已注册 `Hulk.init(bus)`）。
  - **构建校验**：JDK 17 离线构建通过（合并提交 `35e4f7f`），`tools/check-sunspot-flight-package.ps1` -> `PASS`，产物 `x-generation-forge-1.20.1-1.0.0-alpha.28.jar` SHA-256：`8E4C2C34CBBD52E746034D45B7BF74F2398CB206DB269FB6CA481D08CF062E7A`。详见[开发记录](docs/developers/OTtysr.md)。
  - **未测项**：四方合并包尚未部署或进游戏实机联调（暴风女改版、冰人/幻影猫/太阳黑子/红坦克同包兼容、熔炉岩浆加注、红坦克模型与技能、多人同步、Oculus 光影与 Starlight 兼容均待测）。

- 暴风女后续补丁：化身风暴改中性灰；雷电气象统一普通/注入特效，右键画面放大 50%，原命中半径不变（满蓄 8 格）。在 Embeddium 0.3.31 中，启动时自动使用原版云渲染，不改玩家配置；体积云路径未验证。

- GitHub 预发布标签 `v1.0.0-alpha.26` 指向 `d35e1de`，含野兽进化，未含秘客。主线合并 `25f934f` 已包含双方内容，旧本地合并包也标为 alpha.26。后续本地整合测试使用 alpha.27，保留旧标签和原校验值。
- 当前可玩角色以 [README 角色表](README.md#当前角色与新玩法) 为准（2026-12-23 新增天使；万磁王已由 `7192888` 恢复玩法）。仍退役的是天启、琴·葛蕾、X 教授、快银和绯红女巫。
- 秘客、凤凰火翼与激光修订均已整合。试验裁缝台和衣柜已移除，原套装配方已恢复。详见[版本记录](CHANGELOG.md)及[个人记录](docs/developers/OTtysr.md)。
- 待验证野兽和秘客同包实机联动、多人同步、光影及旧档迁移。测试前备份存档，同一实例仅安装一份 X 世代。
- 本机已有的 dev/chatgpt 和 dev/gemini 工作区及未批准的审阅稿由原维护者保留。不要整条合入旧分支。旧目录与本地存档不会随克隆同步。
- 保留原本机交付约定。@OTtysr 的本地归档根目录为 `D:\Chatgpt_Gemini`。开发产物放 artifacts 下按人员与任务分开，发布 JAR 放 releases，Git 仅保留校验清单。其他成员使用自己的克隆路径。

## 近期整合

- 2026-12-17 · alpha.27 候选版已通过离线构建和 JAR 逐项比对。相对本地 alpha.26 合并包仅版本清单和模组简介发生变化。候选包校验见[开发记录](docs/developers/OTtysr.md)。

- 2026-12-17（北京时间） · `alpha.26` 主线整合。@OTtysr 使用 Gemini 将 `@twelverusuo-liang` 的 `origin/codex/twelverusuo-liang/beast-feral-combat`（`0ab01d0` / `v1.0.0-alpha.26`：野兽进化与人形/灰形态、野性战斗反馈、战衣适配、实验室分析与 README 预览图）以及本端 `codex/OTtysr/magik-vfx-anim-fix`（`1929a3d`，含 `codex/OTtysr/magik-playable` 秘客实装、凤凰火翼与裁缝台移除、和平模式恶魔防消失、传送门前移 `1.55` 格防回传、Oculus 安全单层 3D 剑气/竖劈新月/传送门/符文特效，以及**仅秘客两把灵魂武器专属接入 Better Combat**）合并入 `main` 并推送至 `origin/main`。
  - JDK 17 离线全量构建（`.\gradlew.bat --offline build -x test`）通过，产物 `x-generation-forge-1.20.1-1.0.0-alpha.26.jar` SHA-256 为 `9341E02E2711E36DFC6921A45C676F12BD21F153294C97506CEBE1E37032E870`。合并后野兽+秘客同包实机联调、多人联机与旧存档迁移待测。详见[个人记录](docs/developers/OTtysr.md)。

- 2026-12-15 · alpha.25 整合开发。@OTtysr 使用 Gemini 整合 `@twelverusuo-liang` 的 [PR #4](https://github.com/OTtysr/X-Generation/pull/4)（`origin/codex/twelverusuo-liang/mutants-suits`，`65c5352`）至 `main`。合入野兽、钢力士、夜行者、镭射眼三套战衣（经典蓝黄 / 惊世 / 金 X）与右侧竖排功率/发热 UI、新机器界面与正式版 Mixin 映射；同时保留本端凤凰镭射眼 v2、3D 粉色光子激光、Y-Harness 与凤凰动态换装装饰套装（迁移至 `PhoenixCyclopsSuits` / `PhoenixCyclopsSuitClient` 与对方战衣零冲突共存）及 `FeralItemPickupMixin` + `FeralInventoryAddMixin` 的 Chrono API 兼容修复。
  - JDK 17 离线全量构建（`.\gradlew.bat --offline build -x test`）通过，全部 5 份合并 JSON 校验有效。多人联机、新角色实机联动与光影画面待实测。详见[个人记录](docs/developers/OTtysr.md)。

- 2026-12-15 · alpha.23 后续开发，尚未发版。@OTtysr 使用 Gemini 合入 `codex/OTtysr/phoenix-cyclops-v2`（基于 `0ffb771`）。新增 **凤凰五使徒：凤凰之力实体与凤凰镭射眼（v2 重做）**（高密度能量源诱导融合、18 套 Blockbench 完整骨骼动画、愤怒/黑凤凰双态、双眼双道链式折射连续激光、蓄力激光炮、横扫压制、宇宙之火 1.8.9 风格 10 连击、凤凰温柔/包容/愤怒三变体、弧形双层火焰凤凰翼）、**3D 粉色光子（Photon）流动等离子特效**（同步覆盖普通镭射眼，光影安全无过曝）、**经典/凤凰镭射眼装饰套装**（透明面部开口、屏蔽第二层皮肤、黑凤凰形态动态换装）以及 **`FeralItemPickupMixin` 无 `@Redirect` 重构**（解决与 Chrono API 启动冲突）。
  - JDK 17 离线构建通过（导出测试包 SHA-256 `7A81BFFCEFEAEAFC8FC345A579E1DFD4071279928033C7212F18481CF02CB195`，无 Smoke 类）；前期 `-PphoenixFiveQA` 13/13 PASS 且经 PrismLauncher 80 模组整合包实机联调。多人联机与最终版 Oculus 光影画面待实测。详见[个人记录](docs/developers/OTtysr.md)。

- 2026-12-15 · alpha.23 后续开发，尚未发版。@OTtysr 使用 ChatGPT 整合 @twelverusuo-liang 的 [PR #3](https://github.com/OTtysr/X-Generation/pull/3)（`f5526c9`）。更新金刚狼战斗动画和战衣、基因样本与分析界面、注入舱及合金炉供能。
  - JDK 17 离线构建和两组能量检查通过。Forge 单人哨兵工厂 15 项通过，含核心战利品中的新样本。
  - 旧 `gene_sample` 映射到 `raw_mutant_sample`，旧 `sample_extractor` 注册被忽略。加载旧存档前建议备份。旧档迁移、金刚狼视角切换和多人同步未实测。

- 2026-12-15 · alpha.23（@OTtysr · Gemini 整合 `@twelverusuo-liang` PR #2 `codex/twelverusuo-liang/feral-abilities`、`@OTtysr` `codex/OTtysr/black-bolt-chat-wave` 与 `codex/OTtysr/scarlet-witch-ability`）。合入：
  - **金刚狼（@twelverusuo-liang）**：野性再生能力、5 套可裁缝战衣、末地外星金属矿/合成熔炉/合金注入舱与 `XGene` 服务端 X 基因筛选标签（详见[开发记录](docs/developers/twelverusuo-liang.md)与[X 基因说明](docs/developers/x-gene.md)）；
  - **旗舰角色绯红女巫（@OTtysr · Gemini）**：常态/混沌双形态模型、玩家 3D 猩红王冠与掌心悬浮魔球叠层、六大零破坏混沌魔法技能（混沌箭矢与双螺旋束、现实碎握/捏爆、猩红悬浮与脚下 3D 六芒星符文阵、符文反制魔盾、现实撕裂裂隙、22 格 3D 猩红魔域 The Hex 终极技）、全套 MCU 织法动作与 Photon 泛光，并同步接入变种人池、`x_gene` 标签、双形态 NPC 与基因编辑器预览；
  - **黑蝠王聊天音波升级（@OTtysr · Gemini）**：聊天框打字发言按有效字数递增释放 9~28 格、6~24 伤准声波攻击（40 字封顶、零破坏、被动词条不占快捷键栏）。
  - 合并后 JDK 17 离线构建通过，`-PscarletWitchQA`（8/8 PASS）与 `-PblackBoltQA`（9/9 PASS）实机回归通过；发布包 `X-Generation-1.0.0-alpha.23.jar` SHA-256 为 `134265df8482265f3bb43618af36f445c96ba68350524cedfd3dba1c3e58acae`。金刚狼实机、多人与光影待测。

- 2026-12-14 · alpha.22（@OTtysr · 整合 ChatGPT `codex/OTtysr/kree-lab` `309cfc2`/`a9e7eaf` 与 Gemini `codex/OTtysr/black-bolt-ability`，采用 `@OTtysr` 在 `codex/OTtysr/black-bolt` 制作的黑蝠王双形态模型与贴图）。合入[克里实验室与泰瑞根蜕变舱](docs/克里实验室.md)并将泰瑞根觉醒池收口为**仅异人族**（`Genetics.INHUMAN_PROFILES`，首发黑蝠王，地表变种人化石保持仅变种人）；新增可玩异人族角色 **黑蝠王（Black Bolt）**（无 0~100 条、无多余专属头盔、自动 3D 额前音叉与飞行展翼膜、低语准声波/王之拳/反重力展翼飞行/音叉电子射线/毁灭咆哮与聊天沉默誓言彩蛋、黑蝠王 NPC 与 7 角色双形态编辑器预览），并同步移除快银 0~100 动量条、收敛为单行 4 挡 HUD。JDK 17 离线构建与 Forge 单人三套自动化测试全通过（`-PblackBoltQA` 6/6、`-PkreeQA` 14/14、`-PquicksilverQA` 9/9）且经真机试玩核对；发布包 `X-Generation-1.0.0-alpha.22.jar` SHA-256 为 `97d463a7ea5eece071550868651aa94927a2f5216287c3b179d964de91d1f888`。未测多人与光影。详见[个人记录](docs/developers/OTtysr.md)与[版本记录](CHANGELOG.md)。

- 2026-12-14 · @OTtysr · ChatGPT 将 `codex/OTtysr/kree-lab` 的 `309cfc2` 和 `a9e7eaf` 快进合入本地 main，原基线 `c4f8b5a`。新增[克里实验室、共鸣定位与蜕变舱](docs/克里实验室.md)（后于 alpha.22 正式版收口为仅觉醒异人族）。独立模型草稿未合入。

- 2026-12-14 · alpha.21 · `6a02139`（@OTtysr · Gemini `codex/OTtysr/quicksilver`，采用 `@OTtysr` 在 `codex/OTtysr/mystique-quicksilver` 制作的电影版快银模型与双层皮肤）。新增可玩角色 **快银（Quicksilver）**、可选 3D 自动上下护目镜与耳机、4 档音速调速与 0~100 动量、平贴水面疾跑与贴墙跑酷、3 倍速进食、子弹时间（95% 慢放、空中弹幕悬停手拨反弹、延迟伤害同步炸开结算、高速抱人救场）、残影百裂拳/贯穿闪击、音速龙卷、相位穿墙、马赫冲击、1:1 等身 3D 残影与 Photon 银蓝光效，以及快银 NPC 与人工基因编辑器 6 角色双形态预览。JDK 17 离线构建与 Forge 单人实机自动化测试通过（`-PquicksilverQA` 9/9 PASS）并经多轮真机试玩确认；多人与光影未测。详见[个人记录](docs/developers/OTtysr.md)与[版本记录](CHANGELOG.md)。
- 2026-12-14 · alpha.20 · `c016117`（@OTtysr · 整合 ChatGPT `codex/OTtysr/heavy-sentinel` + `codex/OTtysr/sentinel-factory` 与 Gemini `codex/OTtysr/sentinel-factory-polish` + `codex/OTtysr/mutant-exposure-alert`）。合入重型哨兵、可探索哨兵工厂、预置休眠守卫与胸口等离子光束反风筝、三态工业方块贴图、冒烟双烟囱、分层战利品，以及变种人暴露警报、磁屏信号干扰器、哨兵核心与重型哨兵轨道空投系统。JDK 17 离线构建与 Forge 单人实机测试通过（`-PalertQA` 7/7、`-PfactoryQA` 15/15、`-PsentinelQA` 10/10）；多人与光影未测。详见[个人记录](docs/developers/OTtysr.md)与[版本记录](CHANGELOG.md)。
- 2026-12-14 · @OTtysr · ChatGPT · 文档基线 `658405e`。补全协作流程，拆分账号记录，旧手册归档。基线新克隆离线构建成功，无自动测试源码。未改游戏逻辑。详见[个人记录](docs/developers/OTtysr.md)。
- 2026-12-14 · alpha.19 · `c7ed413`。万磁王模型与预览统一，打包与资源核对通过。相关验证范围见[版本记录](CHANGELOG.md)。

<details>
<summary>历史分支记录（已整合，以下状态与名单仅反映当时情况）</summary>

- 秘客 `codex/OTtysr/magik-playable` 基于 `104a079`：新增可玩基因、双灵魂剑、地狱传送门、召唤恶魔/抓取和恶魔形态。艺术源与技能玩法见 [秘客交接](art/characters/magik/HANDOFF.md)。这是独立测试包，不是正式发布或主线合并。其后补齐双视角战斗动作和独立地狱恶魔，仍在同一测试分支。

- 参考描线版火翼在 `codex/OTtysr/phoenix-reference-trace`（上一版 `788c617`）。直接从用户参考的左翼提取连续上缘、内勾圆弧和火纹，透明去除人物及红色背景，再投到有景深和振翅的模型；逐帧激光与裁缝桌不变。

- 按 00:45 的参考图纠正，倒勾上方改为短水平边，并保持振翅中平直。勾下镂空、外层火尾和激光保持不变。

- 金白烈焰翼在 `codex/OTtysr/phoenix-golden-fire-wings`，基线 `bf02fcf`。按补充参考图，只重做火翼的连续金白翼面、靠头侧向内回勾的尖端与实体镂空、分叉火尾、余烬和局部自发光。保留上一版逐帧激光、光影兼容与裁缝桌。

- 新火翼与持续激光跟随在 `codex/OTtysr/phoenix-wings-live-aim`，基于光影修复 `83f5d46`（保留裁缝桌）。以用户火翼参考改为分层火羽；本机普通/愤怒持续激光改用当前画面瞄准并截断实心遮挡。蓄力炮发射后仍保持原方向；服务器伤害、射程、弹射和冷却不变。

- 见[退役六名角色的开发记录](docs/developers/OTtysr.md)。本任务分支移除天启、万磁王、琴·葛蕾（含黑凤凰）、X 教授、快银、绯红女巫的玩法，建模、贴图和动画保留。当前可玩名单为镭射眼、金刚狼、黑蝠王、凤凰镭射眼。下方是既有主线/发布记录，不代表本分支待整合改动已发布。

- 2026-12-16：按要求从 `codex/OTtysr/remove-tailoring-table` 移除试验裁缝台、衣柜界面及专用布料/颜料；恢复 37 个裁缝台之前已有的配方，不影响套装和 Palladium 战衣台。保留 `art/tailoring/` 下的 Blockbench 原稿和贴图。基于凤凰参考图分支 `a6f8db7`，不更改凤凰特效。
  - 独立单人回归 25/25 通过。测试包：`artifacts/chatgpt/remove-tailoring-table/X-Generation-alpha.25-no-tailoring-table.jar`。未使用正式存档测试，未合并。

- 凤凰镭射眼光影修复在 `codex/OTtysr/phoenix-shader-fix`，基于已交付的衣柜测试版 `c82a8f7`，保留裁缝桌。用独立缓冲绘制光束/火圈/火翼，限制近镜头和光影开启时的亮度叠加，不改伤害、判定或冷却。见[开发记录](docs/developers/OTtysr.md)。

</details>

> 2026-12-18 暴风女聚气已改为 Y180–184：先聚乌云再密集双掌引雷，独立测试 77/77；新截图和候选在 artifacts/chatgpt/storm-cloud-lightning-storm，未替换正式实例。

> 2026-12-18 本地后续版已用三片原版云聚拢取代自绘乌云。单人精美云 78/78 通过，实机双视角录像和测试包见 artifacts/chatgpt/storm-native-gather。未替换正式实例，未测联机及第三方光影。

> 2026-12-18 雷霆聚气已加入云底游走电弧，单人峰值 25 道雷柱、79 条分支。精美云测试 79/79，录像和候选包见 artifacts/chatgpt/storm-dense-lightning。未替换正式实例，未测联机及第三方光影。

> 2026-12-18 雷霆聚气改用浅冰蓝，原版云聚拢前摇 1.5 秒，第 30 刻才落雷回能。Forge 单人 82/82 通过，联机和光影未测。录像与候选包在 artifacts/chatgpt/storm-iceblue，未安装或推送。

> 2026-12-18 自动升空候选已实测 93/93：按住 C 时云先聚拢，飞到 Y182 且前摇结束后才引雷。候选与日志在 artifacts/chatgpt/storm-auto-ascent，未替换正式整合包。

> 2026-12-18 暴风女已优先复用头顶原版云，只有空位时移云，松键后继续漂移。Forge 单人 96/96；Complementary 原版云模式已实测云底落雷及移云保留。候选与截图见 artifacts/chatgpt/storm-native-cloud-reuse，未替换正式整合包。

> 2026-12-18 暴风女雷霆注入期间普通飞行和地面移速各提升 20%，退出恢复原值，不改雷霆冲刺或聚气自动升空。仅离线打包，未跑测试，未替换正式整合包。候选：artifacts/chatgpt/storm-infusion-speed。SHA-256：D49672883F7871A8AA1D69520EEE01734B76A6E46DFD4C26C16C022F626321D1。

> 2026-12-18 新增暴风女大招「化身风暴」，Palladium 第 4 技能位（当前 V 键）：9 秒、40 能量、35 秒冷却。风暴随身移动，外圈 12 格、内圈 4 格，期间扣血减半。外圈牵引并持续伤害，内圈困住敌人使其旋转，碎块和投掷物可碰撞伤害；不挖坏/掉落地形。协议 13。仅离线编译，未启动游戏或测试，未替换正式整合包。归档 artifacts/chatgpt/storm-avatar。SHA-256：057692F671AC0229BD7F39535F03FFD0EBE19DC0E2C1F446E2402580ABAF90A4。

> 2026-12-18 化身风暴改为按住 V 维持，每秒消耗 8 能量；松开、失去施放条件或能量见底解除。取消原 9 秒、40 启动能量及 35 秒固定冷却。移除荧光圈，以灰黑立体漏斗、粗细云带和贴地尘土重做外观，保留伤害、双圈与碎块规则。协议 14。仅本地编译打包，没有结束现有游戏、跑测试或替换整合包。候选 artifacts/chatgpt/storm-avatar-held。SHA-256：5BDB058899B441D0B0F5F0CF0F99E40BA336D1627977F2EDA876B7FE44F1EA58。

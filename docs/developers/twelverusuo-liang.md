# @twelverusuo-liang

## 2027-01-02 · 金刚狼第一人称爪击和攀墙（Codex）

- 第一人称四种攻击共用第三人称动作时钟，独立采样手腕轨迹。攀墙按移动距离换手，翻越按实际位移压腕。调整第三人称换手与抬脚。五条动作通过 Motion Lab 60 项检查，单人客户端验证动作、攀墙和翻越。未测多人。

## 2027-01-02 · 金刚狼第三人称爪击（Codex）

- 普通、跑动、旋转和飞扑使用独立的 Adaptive 动作时间线和连续弹簧。保留第一人称、剑齿虎和现有服务端命中判定。Motion Lab 在 Steve 和 Alex 上检查了四条动作。单人测试入口触发动作并检查退出，未测联机。

## 2027-01-02 · XG ModEngine 0.28.0（Codex）

- 外置运行库升级到 0.28.0，开发仅加载 dev，玩家使用正式版。保留现有动作。Doctor、check、离线构建和 241 项死侍引擎断言通过，源码及 JAR 内 51 对镜像逐字节一致。未进行游戏内或联机验收。

## 2027-01-02 · 合并 ModEngine 0.26.0 主线（北京时间）

- 上传时发现远程新提交 `292b795`，先保全本地快照 `82f49f3`，合并双方死侍、设备、角色和语言资源。与远程统一 Forge Mixin 包路径和外置引擎，保留美队移除；未覆盖双方历史。最终 compileJava、compileTestJava、processResources、verifyProductionRefmap 成功。下一条记录的 JAR 校验值仅为合并前快照。未实机测试、未发布包。

## 2027-01-02 · 当前本地进展补交（北京时间）

- @twelverusuo-liang 委托 ChatGPT dot 上传当前本地源码，基线 `d2745d6`，按委托人要求直接快进 main。包含死侍病症与血液样本、裂牙成长和平 A、注入舱水体与镜头、基因分析和设备、冰人交互、配方浏览器、英雄 XP 及可选披风兼容。排除日志和已否决的战衣草稿。
- 补齐 ChamberCameraMixin.setup 的 Mojmap/SRG 映射，将受保护的镜头位置/转向方法改为有双区映射的 Invoker，保留镜头行为。JDK 17 离线 compileJava、compileTestJava、verifyProductionRefmap、jar 通过。Windows 重混淆原命令超过长度限制，使用现有 ForgeGradle Renamer 2.0.4 参数文件完成重混淆；核验最终 JAR 3880 项、三处镜头映射以及生产 getLookVector 调用。SHA-256 `8A2957701D63924EF42A4228BE2DCDCD10476D8B5394B5AC1559EBC05030EAE8`。未启动游戏或发布 Release；玩法、旧档、联机、光影待实测。

## 2027-01-01 · 英雄经验管理员命令（北京时间）

- @twelverusuo-liang 使用 ChatGPT dot，基线 `0fc3c88` 加本地披风兼容。新增 `/xhero xp add|query|set`；以每 100 XP 为一级，接入万磁王、暴风女、太阳黑子、冰人、幻影猫、夜行者真实成长储存、解锁及原生同步。英雄所有权、管理员权限、目标选择、经验边界、零散 XP 保存、降级清理；不改原版经验。说明见 [英雄 XP 指令](../hero-xp.md)。
- 原项目 JDK17 离线 build、verifyProductionRefmap、reobfJar 通过；HeroXpCommandChecks 1,832 项数值、真实指令树、权限与参数检查通过。独立 JVM 无 Forge 转换，不能完全解析玩家选择器或执行游戏中的命令；未进游戏或测试真实多人/存档。

## 2027-01-01 · Palladium Capes 可选兼容（北京时间）

- @twelverusuo-liang 使用 ChatGPT dot 开发，基线 `0fc3c88`。万磁王四套胸甲通过 Palladium cape-only 渲染层交给可选物理插件；暴风女两套胸甲保留原披风几何、正反面纹理与经典97肩腕锚点，接入插件布料运动。未安装、禁用或无法获取物理数据时保持原有渲染；服务器不需要插件。
- 兼容目标：[Palladium Capes 1.2.0 Fix](https://modrinth.com/mod/palladium-capes/version/EOhFUIC5)（Forge 1.20.1，Palladium 4.5.9+）。不包含第三方插件 JAR、代码或素材；原版及 MOD 盔甲仍按原路径渲染。
- 原项目 JDK17 离线 build、verifyProductionRefmap、reobfJar 通过；StormCapeCompatChecks 10,407 项、MagnetoCapeMotionChecks 51,744 个网格点和 5,005 个姿态样本通过。PalladiumCapeApiContractChecks 在无插件及官方 Fix JAR 类路径分别通过回退与真实公开接口解析。未启动游戏，实际披风、飞行、光影和多人外观仍待实机确认。

## 2027-01-01 · 部位战损与战衣显示补交（北京时间）

- @twelverusuo-liang 使用 ChatGPT dot 上传本地已有改动，分支 `codex/twelverusuo-liang/feral-fang-injuries`，基线 `bb3d680`。涉及共享部位战损渲染、64×64 金刚狼战衣体素外层、第一人称袖筒避让和盔甲部位可见性状态恢复。
- Git 差异检查通过；本次未重新编译或启动游戏，战衣与第三方盔甲实际显示、断肢和视角切换待验证。日志与废弃战衣草稿保留本地。

## 2027-01-01 · 本地开发进度补交（北京时间）

- @twelverusuo-liang 使用 ChatGPT dot 协助上传，分支 `codex/twelverusuo-liang/feral-fang-injuries`，基线 `a088347`，补交当前死侍能力与挂架、客户端表现、游戏道具联动、快银残影、语言和 README 变更。
- 本批仅上传已有本地开发成果；提交前通过 Git 差异检查，未重新编译、启动游戏或进行实机验收。保留此前 PR #12 的测试记录，未跟踪日志与废弃战衣草稿不纳入提交。

## 2026-12-26 · 剑齿虎与野性爪击联动（北京时间）

- @twelverusuo-liang 使用 ChatGPT dot 协助开发，工作区 `main`，基线 `4f489dc`。新增裂牙（剑齿虎）的基因、兽爪四连段、第五击冷却提示、飞扑、攀墙、独立能量、嗜血狂暴、两次倒地自愈、体型与两套战衣；毛领保留原静态模型。金刚狼与剑齿虎普通爪击扩展扇形命中；剑齿虎拾取保护、普通左右挥爪与疾跑攻击对齐金刚狼，更新模型、语言、README 与生产 Mixin 映射。
- 最终 `1.0.0-alpha.30` 生产构建通过；本次交付验收包 `x-generation-forge-1.20.1-1.0.0-alpha.30-fang-combat-motion.jar` SHA-256 `E7C3DFAA5A6326C2C3CA6E94F219BE5D3590B44094A400F9CBC8B2522D3D1642`。原项目实机最终动作检查 11/13：普通左右手与疾跑左手通过；疾跑右手未满足移动采样条件，无实机画面，镜像静态核对通过；普通右手正视截图受目标遮挡。
- 此前各独立测试轮次：扇形横扫 48/48、拾取 30/30、体型几何验证 4,722 项；早期壮版体型 29/29，收窄版通过编译与几何检查；原静态战衣 66/66，动态毛领已回退；狂暴 20/20（满血条件下未独立验证额外回血）。以上不等同最终 JAR 全量复测；疾跑右手实际画面、狂暴额外回血、真实双客户端及光影同包兼容仍待验证。使用用户原项目 `runClient`，未另建测试实例。

## 2026-12-23 · 万磁王与角色成长界面（北京时间）

- @twelverusuo-liang 使用 Codex 协助上传，分支 `codex/twelverusuo-liang/magneto-mastery-hud`，基线 `f437294`。
- 恢复万磁王玩法并更新战衣和资源，统一 Powers 角色等级显示和动态右侧 HUD，更新 README 与协作约定。
- 按开发者要求直接上传，本次后续改动未再次构建或实测。

- 2026-12-20 · @twelverusuo-liang 使用 Codex 从 `1b5037a` 补交 PR #7。更新 README 的实机演示、角色图鉴、探索和安装说明，并加入封面 SVG。

- 2026-12-19 · @twelverusuo-liang 使用 Codex 从 `d9e8440` 补交 PR #7。冰人使用冰拳冲刺攻击前同步冲刺状态。按开发者要求直接上传。

- 2026-12-19 · @twelverusuo-liang 使用 Codex 从 `b4e5b17` 补交 PR #7。更新合金熔炉岩浆加注、基因编辑器相关逻辑及冰人和暴风女的技能表现，按开发者要求直接上传。

## 2026-12-19 · 暴风女气象战斗、飞行和云电（北京时间）

- @twelverusuo-liang 使用 Codex 协助上传，分支 `codex/twelverusuo-liang/storm-combat-level-one`，基线 `c9aaac9`。
- 扩展气象技能、飞行、云电吸收和三级过载，更新特效、资源和玩法说明。
- 开发者确认可以进入游戏，本次按要求直接上传。

- 2026-12-18 · @twelverusuo-liang 使用 Codex 在 PR #6 补交幻影猫的虚化、携手穿墙、战衣和技能栏体力条，基于 `07c61ea`。Java 17 离线构建与 Forge 47.4.29 正式 JAR 启动和纹理加载通过，穿墙和多人联动待实测。

- 2026-12-18 · @twelverusuo-liang 使用 Codex 在 PR #6（基线 `d0be3a0`）补交冰人更新。调整圆盾朝向、裂纹和喷冰修复，更新冰体耐久、喷冰强化和御冰滑行。Java 17 离线构建通过，本批玩法待实测。

## 2026-12-18 · 冰人、化石线索与战衣（北京时间）

- @twelverusuo-liang 使用 Codex 验证并上传，分支 `codex/twelverusuo-liang/iceman-fossils-suits`，基线 `bfcb804`。
- 新增冰人和战衣，调整化石生成与地表线索，更新钢力士、镭射眼等角色的战衣和文档。
- 补齐五个冰人 Mixin 的正式版映射。Java 17 离线构建通过，Forge 47.4.29 正式 JAR 启动与纹理加载通过，进世界和技能待实测。

- 2026-12-17 · @twelverusuo-liang 使用 Codex 更新 PR #5 的 README 角色预览，基于 `d35e1de`。核对了钢力士和镭射眼的缩略图及原图路径，两张新 PNG 均为 336 × 400 像素。

- 2026-12-17 · @twelverusuo-liang 委托 Codex 从 PR #5 的 `7af2039` 构建 alpha.26 预发布包。Java 17 离线构建通过，正式 JAR 在 Forge 47.4.29 下通过客户端启动和资源加载。自动入世界检查停在测试存档的 LDLib 注册项提示，委托人确认可进入世界。

## 2026-12-17 · 野兽进化、野性战斗与战衣（北京时间）

- @twelverusuo-liang 使用 Codex 整理上传，分支 `codex/twelverusuo-liang/beast-feral-combat`，基线 `c0d19d1`。
- 更新野兽的进化、样本分析、攀墙和战斗动作，调整钢力士与镭射眼等角色的战衣和渲染，同步模型、贴图及文档。
- Gradle 离线构建通过，检查了重混淆 JAR 内新补齐的两处 Mixin 映射。客户端玩法待实测。

- 2026-12-15 · @twelverusuo-liang 使用 Codex 在 `codex/twelverusuo-liang/mutants-suits` 分支修复正式包的 Mixin 映射，基线 `0964607`。alpha.25 离线构建通过，开发者确认 Forge 47.4.29 客户端可启动。

- 2026-12-15 · @twelverusuo-liang 委托 Codex 从 `codex/twelverusuo-liang/mutants-suits` 的 `df8ad0f` 构建 alpha.24 预发布包。Forge 测试服启动并正常退出，发现 0 项测试，未验证客户端。

## 2026-12-15 · 变种人与战衣（北京时间）

- @twelverusuo-liang 使用 Codex 整理上传，分支 `codex/twelverusuo-liang/mutants-suits`，基线 `0ffb771`。
- 新增野兽、钢力士和夜行者，更新镭射眼战衣及机器界面，同步物品贴图和中英文翻译。
- Gradle 离线 build 通过，尚未进游戏实测。

## 2026-12-15 · 战斗动画、基因分析与机器能量（北京时间）

- @twelverusuo-liang 使用 Codex 整理上传，分支 `codex/twelverusuo-liang/feral-gene-machines`，基线 `c95ced6`。
- 涉及挥爪动画、战衣模型、基因样本与分析界面、注入舱和合金炉能量、资源及配套工具。
- JDK 17 执行 `gradlew.bat --offline build`、单独运行 `dev.xgeneration.feral.ChamberEnergyChecks` 和 `git diff --cached --check` 均通过。待评审，尚未在游戏中复测视角切换、旧存档及多人兼容性。

## 2026-12-15 · X 基因标签与战衣图标（北京时间）

- @twelverusuo-liang 使用 Codex 整理并上传本地改动。分支 `codex/twelverusuo-liang/feral-abilities`，基线 `edc7487`，关联 [PR #2](https://github.com/OTtysr/X-Generation/pull/2)。
- 新增 XGene 服务端筛选接口、能力与实体类型标签及 [开发说明](x-gene.md)，更新 19 张装备图标和面罩贴图。
- JDK 17 执行 `gradlew.bat --offline build` 成功，已核对 JAR 中的 XGene.class 和 22 份资源。test 为 NO-SOURCE，游戏内标签重载、筛选与图标显示尚待验证。

## 2026-12-15 · 金刚狼能力与战衣整合（北京时间）

- 分支 `codex/twelverusuo-liang/feral-abilities`，工具 ChatGPT、Codex 和 dot。
- 本地功能提交 `f7b7158` 基于 `94e36ed`，已合并主线 alpha.22 的 `413cd69`。
- 涉及 feral 能力、合金炉和注入舱、编辑器、战衣及模型原稿、配方、语言资源、Mixin 配置与使用说明。
- JDK 17 执行 `gradlew.bat --offline build` 成功。核对 JAR 内能力、战衣、快银、黑蝠王与 Mixin 配置，检查两侧中英文语言键均已保留。Gradle test 显示 NO-SOURCE。
- 等待评审。合并后尚未实测单人、多人及光影，需复核编辑器回收、战衣显示和泰瑞根觉醒。

## 2026-12-23 · Embeddium 全角色特效兼容（北京时间）

- 工作区 main / 75def0d，本地未提交；委托人明确保留其万磁王选区描边，修改前后 SHA-256 相同。
- 修复各角色程序化特效的独立渲染批次、纹理顶点与深度状态、阴影阶段、冰路裁剪和幻影猫地形刷新；Photon 1.1.17 在 Oculus 光影启用时的共享辉光纹理重建增加版本限定的所有权保护，保留原粒子与辉光。
- JDK 17 离线 `build` 成功。Embeddium 0.3.31 单独及 Oculus 1.8.0 + ComplementaryUnbound r5.10 两个实机组合各验证 8 种代表性特效（声波、凤凰束、秘客门、冰盾、冻结覆盖、磁球、局部天气、手掌雷弧）。修复后两组声波/雷弧同步 GPU 短测无 GL 错误；未穷举全部招式、全部光影包或双客户端联机。用户原配置哈希保持不变，未打开旧存档。
- 本地测试 JAR SHA256 `CE22F3609DD46B2DE12DB3B7E49871C3CC7845F4CC189F23020500C581041876`。未推送或合并。
## PCL 生产包验收：钯版本与 Mixin

- 看 JAR 内 `META-INF/mods.toml`，不要只看文件名：本机 PCL 文件名为 4.5.10，实际是 **Palladium 4.5.11**；开发缓存是 4.5.10。两版的眼位类，以及本项目直接注入的 `AbilityKeyPressedMessage`、`FlightAnimation`、`DualWieldingPlayerHandler` 字节一致。4.5.11 仍提供现有飞行与技能查询接口，但飞行 tick 和能力实例查询的实现有变化。静态核对不等于游戏内验证。
- 发布前用最终重混淆 JAR 检查 `xgeneration.refmap.json`：逐一核对原版 Minecraft 注入点的类、SRG 方法名、描述符，特别是 `MagnetoHeldArrowTickMixin` 的 `AbstractArrow.tick()V`；不能用开发环境启动成功代替生产环境验证。PCL 日志报告的是该箭矢注入未找到目标，不是钯版本校验失败。
- 用干净测试实例和新存档验收：启动并进世界、施放和松开能力、扣住和释放箭矢、起飞/疾飞/退出飞行、眼位效果。分别记录实际测试的 Forge、钯版本、JAR 校验值及结果。这里仅做了静态对比，未据此认定 4.5.11 实机通过。

## 金刚狼和裂牙的部位损伤（基线 71c4e56）

- twelverusuo-liang 使用 Codex 修改 feral、deadpool、能量条布局、音效、能力资源与使用说明。
- 金刚狼按住自愈键恢复全身，骨架按材料着色，更新爪子、手套和音效。裂牙共用六部位损伤与恢复，保留独立能量、吸血和两次复起。两者均无断肢或纸娃娃。
- 生产包构建、DeadpoolLimbServerChecks、DeadpoolFastHealChecks、FangClawRecoveryChecks、FeralClawSweepChecks 通过。仍需实机检查受伤伸爪、切基因、裂牙复起及多人视角。


## 2027-01-02 · 剑齿虎 ModEngine 动作与四足战斗（北京时间）

- 分支 codex/twelverusuo-liang/feral-fang-injuries，基线 3839a6e，AI 助手 dot；新版动作依赖 XG ModEngine 0.28。
- 剑齿虎动画整合、体型渲染时序、真实伸收爪、四足疾奔、向前扑跃、四足攻击及原飞扑适配；完整验证见 [动画开发记录](../animation-fang-modengine.md)。保留同一工作区中的引擎升级及死侍/金刚狼等现有修改。
- 原项目 runClient 实测前扑 5.49 格、四足爪击 5 伤害、飞扑 9 伤害且消耗 25 能量；末轮实际可见连续帧 790 对无异常跳变，裸拳前后均由原版手部渲染处理。编译及生产 refmap 核查通过。未编译/发布最新生产 JAR，未做独立多人客户端实测。
- 按委托人要求正常直接合并 main；不纳入测试存档、日志及已弃用 v2 战衣原稿。

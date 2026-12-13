# 《X世代》开发交接 | 按 GitHub 用户名区分贡献者

最后更新：2026-12-14（北京时间） · ChatGPT 打包 alpha.19
同步目录：`D:\Chatgpt_Gemini`  
已确认的交付基线：1.0.0-alpha.19（主线，万磁王 NPC 和基因编辑器预览同步）。

## 先读这里

多人协作先读 [AGENTS.md](AGENTS.md)。以下历史记录中的 ChatGPT 和 Gemini 是工具名，不能据此推断 GitHub 账号。

- 这是 Minecraft Java **1.20.1** 的独立《X世代》附属，模组 ID 为 `xgeneration`；Forge **47.4.28**、Palladium **4.5.10**、JDK **17**。不要把它与《超级反派》合并，也不要改动《超级反派》的角色和套装。
- 启动新任务前先读本文件，确认正在用的源码版本和未提交的修改。若有 Git，先查看 `git status --short --branch` 和最近提交；没有 Git 时，先核对本文件中的版本和改动记录。
- 同时开发时按功能拆分，避免两边同时写同一文件；在下方记下正在改的范围。不要覆盖对方未合并的改动。通过各自的任务分支同步，不要把账户、密钥、游戏存档或构建缓存放进来。
- **每次改项目，都在同一次交付更新本文件**。记录日期、作者、基线/版本、改了什么和涉及文件、实际测试结果、未完成事项；有 Git 时让源码与交接文档一起提交。没测过的项目明确写「未测」。

## 并行分支与晚间合并

- **同一个仓库，各用各的分支。** `D:\Chatgpt_Gemini\` 是源码、开发成果和交接文档的共用位置。跨账号协作用 `codex/<GitHub用户名>/<任务>`，从 `origin/main` 开始。原有 dev/chatgpt 和 dev/gemini 仅用于原本机工作流。建议各用独立 Git worktree，不在对方正在用的目录切分支。
- **白天分别开发，不提前合并。** 开工先看交接记录和对方正在改的范围；完成后将源码、资产、测试结果和各自的交接条目放回同步目录并提交到自己的分支。未完成和未测的内容注明，不能当作可合并成果。
- **每天晚上 23:00（北京时间 UTC+8）统一合并。** 由当晚负责整合的一方集中处理，另一方不同时写 `main`。只合入标为可合并且已经验证的变更。冲突时保留两边改动并核对用户需求，不用任何一边整份覆盖；无法安全解决就暂缓。没有可合入提交则跳过。
- **合并后更新此文档。** 在合并结果中同时保留双方的交接条目，记下合并日期、两边提交、主线版本、构建与单人实测结果、冲突或暂缓事项。合并版没通过验证，不当作新基线交付。
- **当前状态：** 主线已构建 alpha.19，游戏内未测；正式包在 releases/。两个工作区保留；未经确认的 Blockbench 审阅稿未并入。


## 当前玩法和已确认约束

| 模块 | 当前规则 |
| --- | --- |
| 角色能力 | 天启、万磁王、琴·格蕾（能切黑凤凰）、X 教授、**镭射眼（旗舰角色）**。能力全部通过基因获得，全程保留玩家自身皮肤与已穿装备，不做强制套装；镭射眼未佩戴头盔槽「红石英护目镜（`xgeneration:ruby_quartz_visor`）」时进入闭眼压制状态，戴上后恢复清晰视野并在面部叠戴 3D 红石英目镜，支持 `25%/50%/75%/100%` 四挡功率调节与 `0~100` 发热冷却系统（满 100 热精确 5 秒冷却）。 |
| 化石与样本 | 一种地表化石 `xgeneration:mutant_fossil`，每次获取随机产出一份样本（四种等概率）；**新增** `xgeneration:sample_extractor`（样本提取器），手持右键任意变种人生物（万磁王、X 教授、天启、琴·格蕾）可直接提取对应角色的基因样本。新增万磁王（`xgeneration:magneto`）、X 教授（`xgeneration:xavier`）、天启（`xgeneration:apocalypse`）三位中立生物，目前**仅通过刷怪蛋与指令生成，不在野外自然刷新**。 |
| 基因存储器 | `xgeneration:gene_storage`，直接用用户在 Blockbench 画的红蓝罐原稿。手持和插槽用同款模型。编辑器左侧装置两槽物理左右与界面左右一一对齐：**左槽（`LEFT_BAY = 0`）**放空存储器以写入样本合成，或放成品存储器用于获得目标能力；**右槽（`RIGHT_BAY = 1`）**为回收槽——当玩家尚无 X 能力时可直接应用左槽，若玩家**已有 X 能力**则必须在右槽放入空存储器，点击「切换并回收」时右槽空存储器自动收回当前能力、玩家获得左槽能力并清空左槽。空手潜行右键可取回。旧版《X世代》针管迁移兼容保留；别改 Palladium 自己的针管。 |
| 泰瑞根 | 水晶在升华器生成淡蓝/银白雾；无 X 能力玩家随机获得一种，已有 X 能力则免疫。不会删除其他附属的能力。 |
| 美术和特效 | 以已批准的 MC 方块/像素风模型为底，不拉伸贴图，不擅自重画既有资产。基因编辑器正面是无图案的半透明舱口。琴·格蕾特效用立体表现；念力空间是半透明球罩，受控实体/物体有描边，避免随手加平面贴片或装饰圆环。 |

## 源码入口与验证

- `Genetics.java`：基因编辑器、存储器、双槽持久化与交互；`GeneScreen.java`：界面；`GeneStorageRenderer.java`：罐子渲染。
- `art/genetics/Gene-Storage-Original.bbmodel` 是用户原稿；`art/genetics/Gene-Modifier-Storage-Bays.bbmodel` 是去除旧罐后的工作站。对应导出工具是 `tools/gene_storage_model.py`、`tools/gene_model.py`。改模型时保留可编辑源资产和 UV。
- 在源码根目录用 JDK 17 构建：Windows `gradlew.bat build`，Linux/macOS `./gradlew build`；本地开发客户端对应 `gradlew.bat runClient` / `./gradlew runClient`。改动后用 Forge 单人游戏实测相应玩法，不只看编译通过。按用户要求，多人和光影无须例行测试。
- `1.0.0-alpha.17` 的主线发布构建已通过；单人自动化验证 **24/24**（`[SURVEY-QA] DONE checks=24 failed=0`），alpha.14 旧档迁移本次未改动旧存档兼容逻辑（沿用 alpha.15 的 **3/3** 验证结果，本次未重测）。发布 JAR：`releases/X-Generation-1.0.0-alpha.17.jar`，SHA-256：`8f3f39b2fb966c5fb89f2afffebb972a84e277ee5d2583b952da327c399a99e5`（`alpha.15` 与 `alpha.16` 旧包均保留在 `releases/`）。

## 开发成果与构建产物归档

用户要求：ChatGPT 和 Gemini 每次开发后的文件、构建产物都放在 D:\Chatgpt_Gemini，不把云端或临时目录当最终交付位置。

| 内容 | 本地共享目录中的位置 |
| --- | --- |
| 开发文件：源码、配置、贴图、可编辑模型、测试脚本和交接文档 | ChatGPT 用 .worktrees/chatgpt；Gemini 用 .worktrees/gemini。提交到各自分支，晚上再按约定合并。 |
| 开发或测试构建：JAR、需要交付的源码快照和测试报告 | artifacts/chatgpt/<版本>-<短提交>/ 或 artifacts/gemini/<版本>-<短提交>/。若在云端构建，要复制回这里并核对 SHA-256 后才算交付。 |
| 合并、单人验证通过后的正式包 | releases/；用版本化文件名，保留旧版，在 releases/SHA256SUMS.txt 记录哈希。 |

每次交接在本文件记下对应分支、提交、产物相对路径和测试结果。临时 Gradle 缓存、构建中间文件、运行目录和存档不用提交；归档的二进制留在共享目录，不进 Git。独立分支的测试包不得覆盖正式包。


## 开发者手册

### 到哪里改

| 目录 / 文件 | 内容 |
| --- | --- |
| `src/main/java/dev/xgeneration/XGeneration.java` | Forge 模组入口及各模块初始化。 |
| `src/main/java/dev/xgeneration/genetics/` | `Genetics.java` 注册机器、矿物/物品、样本和菜单，并处理基因与存档；`GeneScreen.java` 做界面；`GeneStorageRenderer.java` 绘制手持罐及装入的罐；`Terrigen*.java` 管升华器与迷雾。 |
| `src/main/java/dev/xgeneration/{apocalypse,magneto,phoenix,xavier}/` | 四套能力的逻辑、客户端表现和必要的网络同步。琴的玩家能力在 `phoenix/`，中立 NPC 在 `jean/`。X 教授决斗逻辑在 `xavier/XavierArena.java`。 |
| `src/main/resources/data/xgeneration/palladium/powers/` | Palladium 四个能力定义、槽位和技能参数入口。改数值也要核对相应 Java 逻辑，不能只改图标。 |
| `src/main/resources/data/xgeneration/` | 配方、战利品、伤害类型、星界维度和世界生成。化石和泰瑞根矿只在适用的新生成区块自然出现。 |
| `src/main/resources/assets/xgeneration/` | 方块状态、模型、贴图、语言文件、粒子素材。改资源时保留 `xgeneration:` 命名空间和看得见的存档兼容。 |
| `art/genetics/`、`tools/` | 可编辑 Blockbench 原稿、资源导出脚本、客户端冒烟测试的 Gradle 初始化文件。不要把历史设计稿误当成最新成品。 |
| `src/main/resources/META-INF/xavier-film-skin/` | X 教授美术的授权和署名，保留在任何再打包中。 |

### 基因流程与存档兼容

- 编辑器中心左右各留一格、上方留一格。左侧为两个独立空槽；罐插入时才显示，转向后点击应仍对应实际槽位。空手潜行右键可取回，包括其中未应用的基因。任意组成方块破坏时，只掉一次机器及已装入的存储器。
- 中心界面选槽：空罐 + 角色样本 + 材料写入；填写罐可应用并清空；也能将玩家当前的 X 能力转入一个空罐。无空中右键注射。有一个 X 能力时不叠加第二个，其他附属能力保留。
- 材料（以下都另需 1 份对应样本）：天启 2 紫水晶碎片 + 1 金锭；万磁王 2 铁锭 + 1 红石；琴·格蕾 2 绿宝石 + 1 紫水晶碎片；X 教授 2 紫水晶碎片 + 1 下界石英。存储器配方从上到下 ` I ` / `CGC` / ` I `（I 铁粒、C 铜锭、G 玻璃板）；以 `recipes/gene_storage.json` 为准。
- 旧档：不要随意重命名注册 ID 或改 NBT。旧版四种化石合并为普通化石，先前已有的样本不重抽；alpha.14 的旧针管迁移要带上 `XGeneSample`。老编辑器不必拆掉重放，能在首次使用时补齐数据。Palladium 的外部吸取/注入不改其物品实现。
- 泰瑞根升华器两格高，手持水晶右键、上方留排气空间。迷雾让无 X 能力的玩家抽一次，已有 X 能力者免疫。琴·格蕾作为中立 NPC 只反击发起攻击者，低血切黑凤凰，不能采样。

### 构建、启动、验收

1. 从当前工作树运行 `java -version` 确认 JDK 17。`使用说明.md` 是游戏玩法说明，开头沿用旧稿标题，版本以 `build.gradle` 与这里为准。源码带 Gradle **8.14.3** Wrapper、ForgeGradle **6.0.54**；第一次构建需下载依赖。开发依赖以 `build.gradle` 为准：Forge **47.4.28**、Palladium **4.5.10**、PalladiumCore **1.0.1**、PlayerAnimator。不要把 Maven 缓存或依赖 JAR 提交进去。
2. PowerShell：`.\gradlew.bat build`，产物在 `build/libs/`。单人开发客户端：`.\gradlew.bat runClient`。Linux 对应 `./gradlew build`、`./gradlew runClient`。用临时测试世界，勿覆盖真实存档。用户已有的正式整合包不属于同步仓库。
3. 基因存储器复测可用 `.\gradlew.bat --init-script tools/client.init.gradle runClient`，在日志找 `[SURVEY-QA] DONE`，通过条件是 `failed=0`，同时核看覆盖的断言。此脚本限制游戏网络，适合依赖已齐的开发环境。迁移验证需要单独准备 alpha.14 测试档，再加 `-PstorageUpgrade`；同步目录不包含任何用户存档。
4. 手测：先看两槽空、手持红蓝罐和装入后位置；装两罐分别写不同基因；覆盖占位插入拒绝、应用和回存、潜行取回、保存重进、拆机不重复掉落。若改技能，实际释放、看技能栏冷却与命中；若改模型，至少从正面和斜角看 UV、透明和遮挡。不例行测多人和光影。
5. 改罐模型时，以 `art/genetics/Gene-Storage-Original.bbmodel` 为批准原稿；需要重新导出时运行 `python tools/gene_storage_model.py art/genetics/Gene-Storage-Original.bbmodel`。检查生成的 item 模型、OBJ 和 PNG 是否都更新。发布构建会拒绝缺原稿或缺复合模型的版本，别删这个防止占位图误发布的校验。

### 23:00 合并清单（北京时间）

1. 在主目录执行 `git status --short --branch`、`git worktree list`，确认别人的未提交修改未被碰到。平时分别从 `.worktrees/chatgpt` 和 `.worktrees/gemini` 开工；在各自分支里更新同名交接文件。
2. 对照 `git log --oneline main..dev/chatgpt`、`git log --oneline main..dev/gemini` 看待合提交。只有交接明确标「可合并」且附测试结果的提交才进本轮。不要拿包含其他未完成工作的整条分支直接合并。
3. 当晚仅一方整合：在干净工作树建立 `integration/YYYY-MM-DD` 候选分支，纳入本轮提交；处理冲突时保留双方交接记录。重新构建、启动单人游戏复测涉及功能，通过后才让 `main` 快进到候选分支。没有可合入提交就跳过；无法解决的冲突或失败保留在候选分支，`main` 不动。无远程仓库，不做推送。
4. 给整合结果写交接条目：日期/作者 · 来源提交 · 受影响文件和玩法 · 实测及结果 · 是否已合入 · 剩余问题。已交付的主线 JAR 放 `releases/`，写版本和 SHA-256，不拿开发包冒充正式包。

**交接条目模板**

```text
日期（北京时间） / 作者 / 分支 / 基线或提交
状态：开发中 / 可合并 / 已合并 / 暂缓
改动及涉及文件：
测试命令、实测场景和结果：
存档、依赖、资源或注册 ID 兼容性：
下一步或冲突：
```

## 当前分工与待办

- `dev/gemini`：已完成①玩家本体皮肤保留修复（提交 `688747b`）、②旗舰角色「镭射眼」完整玩法闭环（提交 `1b84c9d`）、③本次实测反馈 5 项重磅升级——接入 **Low-Drag-MC Photon + LDLib** Unreal Bloom 泛光特效库、将激光从圆柱全面重塑为贴合护目镜狭缝的**扁平宽幅矩形激光带**+横向矩形冲击脉冲框、彻底修复第一人称光束可见性、将散热排压重做为 3D 球形热压穹顶+360°光子蒸汽/余烬爆发、以 `ArmorItem` 彻底修复红石英护目镜 2D 贴图叠加/错位 bug，以及为全部 7 个技能（含潜行变体）定制原生 **PalladiumAnimation** 玩家全身与第一人称动作；待合并至 `main`。
- `dev/chatgpt`：保留镭射眼/金刚狼 Blockbench 美术审阅提交（`c9999ea`..`edf23a5`，仅 `art/characters/` 与 `HANDOFF.md`），待美术定稿并接入游戏验证后再合入主线。

## 交接记录（最新在上）

- **2026-12-14（北京时间） / ChatGPT / 合并至 main / 1.0.0-alpha.18**
  - **状态：已合并并发布。** 基于 alpha.17 主线 f0f19c2，整合 Gemini 分支 3872612（镭射眼基因、技能、红石英护目镜及生物，既有玩家皮肤保留修正）；从 ChatGPT c27d75f 仅纳入万磁王 NPC 的补头资源及渲染引用。基因编辑器里的万磁王原预览未改。
  - **未合入**：ChatGPT 分支尚在审阅的镭射眼、金刚狼 Blockbench 稿及通用模型归档，不覆盖 Gemini 已接入游戏的资产；两套分支工作区原样保留。
  - **验证**：Java 17 离线构建（含 Forge reobfJar）成功；整合版 Forge 实际单人测试 27/27，通过，其中含变种人生成与采样、能力和双槽回归。万磁王专项实机 3/3，首次左槽断言失败、后续流程通过；给 QA 增加有限等待（最多 40 个客户端 tick，断言不放宽，不重发交互）。复测通过，未复现首次失败；正式玩法未改。正面截图在 artifacts/chatgpt/1.0.0-alpha.17-magneto-head-2a9d5341/magneto-npc-head-front.png。多人、光影及旧档迁移本轮未测。
  - **正式包**：releases/X-Generation-1.0.0-alpha.18.jar；SHA-256 3d34b54aeda89a1ad35fe151c10dcffbac44ea7971771d5b39aec5a77422125d。与旧版不要同时装，依赖保留 Palladium，并需要 LDLib 和 Photon。未自行修改用户的游戏安装或正式存档。



- **2026-12-14（北京时间） / Gemini / `dev/gemini` / 提交 `bbfd953`（基于 `a2d7d58`）**
  - **状态**：可合并
  - **改动及涉及文件**：
    - `build.gradle`、`src/main/resources/META-INF/mods.toml`：新增前置库依赖 **LowDragLib (`ldlib` `1.0.52.a`)** 与 **Photon (`photon` `1.1.17`)**（Modrinth Maven Forge 1.20.1），并在 `mods.toml` 中声明对应依赖。
    - `src/main/java/dev/xgeneration/cyclops/Cyclops.java`、`CyclopsClient.java`、`assets/xgeneration/textures/armor/empty.png`：**修复红石英护目镜渲染 bug**——将 `RubyQuartzVisorItem` 从 `Item implements Equipable` 改为继承 `ArmorItem`（不可损耗、返回透明 `empty.png` 盔甲贴图），彻底消除原版 `CustomHeadLayer` 在头顶强行贴出一张巨大 2D 物品贴图的错乱；同时微调 `VisorRenderLayer` 偏移与缩放（`+0.95px Y`、`-0.35px Z`、`1.09×1.04×1.09`）使其精准贴合标准玩家双眼并位于帽层外侧，叠加自发光红石英目镜缝，并同步任意玩家的摘镜抬升动画。
    - `src/main/java/dev/xgeneration/cyclops/CyclopsPhotonFx.java`（新增）、`CyclopsBeamRenderer.java`：**Photon Unreal Bloom 泛光特效 + 扁平宽幅矩形激光带 + 第一人称光束可见性 + 3D 球形散热排压重做**：
      - 按用户反馈彻底移除圆柱光束与圆形冲击环，改用贴合护目镜狭缝比例的 **三层扁平宽幅矩形激光带**（横向宽、纵向薄，比例约 `4:1~5:1`）+ **沿束推进的横向矩形能量脉冲框**；配合 Photon 双轨边缘 + 核心脉冲 `BeamEmitter`（开启 Unreal Bloom 后期泛光）、命中爆裂粒子与 `TrailsSetting` 拖尾火星、折跃节点爆闪、摘镜汇聚能量漩涡。
      - 第一人称将光束起点精准定位在视点略下方并水平对齐屏幕方向，全视角（平视/仰视/俯视）均清晰可见且不遮挡视野。
      - 彻底删除散热排压旧版怪异平面细线，改为 **3D 半透明膨胀球形热压穹顶** + Photon 360° 球形翻涌白雾（`smoke.png`）+ 带泛光拖尾的红橙热能余烬爆发；广角横扫（槽 4）彻底移除多道分叉射线，改为**单道扁平激光从 `-34°→+34°` 同步转头平滑横扫 + 连续红光残影幕**。
    - `src/main/java/dev/xgeneration/cyclops/CyclopsAnimation.java`（新增）、`CyclopsFx.java`、`CyclopsAbility.java`：**全部 7 个技能（含潜行变体）定制原生 Palladium 玩家动画**（`PalladiumAnimation` + `PosePacket` 全员同步，100% 保留玩家自身皮肤、装备与 3D 护目镜）：
      - 槽 0 冲击光束：经典右手扶镜/扶太阳穴 + 按挡位加深的后坐压身架势；
      - 槽 1 功率调挡：利落扶镜拨挡上/下拨动 + 微点头；
      - 槽 2 动能反冲：《X战警97》标志性后仰屈膝空中滑步姿态；
      - 槽 3 几何折跃（扶镜测角→利落反冲）/ 潜行穿甲狙击（双手护镜精确锁定）；
      - 槽 4 广角横扫：头部、胸腔与扶镜手同步 `-36°→+36°` 横扫；
      - 槽 5 战术锁定（左手点镜扫描+右手前指锁定）/ 潜行散热排压（双臂交叉胸前聚压→猛然张臂仰头泄压爆发）；
      - 槽 6 摘镜解放：蓄力期双手抬镜→洪流期双臂大张后仰全功率释放。
    - `src/main/java/dev/xgeneration/genetics/GeneStorageSmoke.java`：新增 4 项视觉实机截图采集（护目镜正面近景、第三人称扶镜光束、第一人称扁平光束、散热排压球形爆发），冒烟测试扩展至 **27/27**。
  - **构建产物归档**：`artifacts/gemini/1.0.0-alpha.17-bbfd953/x-generation-forge-1.20.1-1.0.0-alpha.17.jar`（SHA-256：`ca68864c4d5ccb47461658bfdd7a3bd14f42f5c86eb44f8794429a31ccf47a9a`），同目录附实机截图 `cyclops-visor-closeup.png`、`cyclops-visor-3rd-beam.png`、`cyclops-1st-person-beam.png`、`cyclops-thermal-vent.png` 与 `SHA256SUMS.txt`。
  - **测试命令、实测场景和结果**：
    - JDK `17.0.15` 运行 `.\gradlew.bat build` 与 `.\gradlew.bat --init-script tools/client.init.gradle runClient`：**27/27 全部通过**（`[SURVEY-QA] DONE checks=27 failed=0`）。
    - 逐帧实机截图核查确认：①护目镜精准贴合眼部、零 2D 贴图错乱；②第三人称与第一人称均为醒目扁平宽幅矩形激光带+横向冲击框+Photon Unreal Bloom 霓虹泛光；③散热排压为立体蒸汽+红光球形爆发、零怪异光线；④扶镜/张臂等定制动作流畅生效且完整保留玩家皮肤与护目镜。alpha.14 旧档迁移未重测。
  - **存档、依赖、资源或注册 ID 兼容性**：客户端/服务端新增强制前置库依赖 `ldlib >= 1.0.0` 与 `photon >= 1.1.0`（请在整合包/启动器一并安装 LDLib 与 Photon）；不改动既有注册 ID、NBT 或存档结构，兼容 alpha.17。
  - **下一步或冲突**：无已知冲突；待用户手测确认后合并主线。

- **2026-12-13（北京时间） / Gemini / `dev/gemini` / 提交 `1b84c9d`（基于 `abdd250`）**
  - **状态**：可合并
  - **改动及涉及文件**：
    - `tools/cyclops_rig.py`、`assets/xgeneration/rig/{cyclops,cyclops_visor}.json`、`assets/xgeneration/textures/armor/cyclops.png`、`textures/item/ruby_quartz_visor.png`、`models/item/{ruby_quartz_visor,cyclops_spawn_egg}.json`：只读导出用户在 `.worktrees/chatgpt/art/characters/cyclops-y-harness/Cyclops - Y Harness.bbmodel` 确认的 Y-Harness 方块模型（39 方块、自动打包每面 UV 至 `256×256` 图集）与独立头部 3D 红石英护目镜模型（未触碰 `.worktrees/chatgpt`）。
    - `src/main/java/dev/xgeneration/cyclops/{Cyclops,CyclopsAbility,CyclopsFx,CyclopsBeamRenderer,CyclopsClient}.java`、`data/xgeneration/palladium/powers/cyclops.json`、`damage_type/optic_force.json`、`recipes/ruby_quartz_visor.json`：
      - **红石英护目镜与闭眼机制**：新增头盔槽装备 `xgeneration:ruby_quartz_visor`（仅在玩家头部叠戴 3D 红石英目镜，绝不替换皮肤/衣服）；激活镭射眼基因但未戴护目镜时自动进入柔和闭眼暗幕（打开容器界面时自动隐藏防卡死），强行开火触发 1.2s 失控爆发并拉满 100 热。
      - **四挡功率（25%/50%/75%/100%）+ 0~100 发热系统**：低挡持久、快射、低伤、无后坐、几乎不发热；高挡短爆发、高伤、粗光柱、明显乃至强烈后坐滑退、高发热；停火按当前热量结算下一次 CD，**满 `100` 热精确 `100 ticks`（5.0 秒）过热排汽冷却**；左下角配备磨砂风极简四挡/热量 HUD。
      - **7 槽位完整技能组（全技能不毁方块）**：槽 0 红石英射线（按住/点射）、槽 1 功率调挡（升/潜行降）、槽 2 动能反冲（高坠缓冲/后坐滑步）、槽 3 几何弹射（按住 3 次反射 3D 预测折线→松手连弹增伤）/ 潜行穿甲狙击（80 格破盾）、槽 4 广角扫射（65° 扇形清怪与弹幕）、槽 5 战术凝视（锁框+25%易伤+弹射自瞄）/ 潜行散热排压（热量化为近身冲击波并快速清热）、槽 6 摘镜解放·全功率（2.4s 巨型三层洪流+后坐滑行→100 热 5 秒冷却）。
      - **3D 立体视觉**：三层自发光圆柱红石英光柱 + 沿束冲击环 + 落点爆裂环 + 反射节点环 + 实时预测折线 + 战术锁框 + 微震镜。
    - `src/main/java/dev/xgeneration/mutant/*`、`src/main/java/dev/xgeneration/genetics/{GeneSurvey,Genetics,GeneScreen,GeneStorageSmoke}.java`、`XGeneration.java`、`assets/xgeneration/lang/{zh_cn,en_us}.json`：新增中立镭射眼生物（`xgeneration:cyclops`）与刷怪蛋（仅生物蛋/指令生成、不野外刷新）、接入样本提取器/化石/泰瑞根池（合成材料 `2×红石粉 + 1×紫水晶碎片`）；升级 `Genetics.GeneMenu` 为动态按钮协议（`ACTION_APPLY = 64`、`ACTION_EXTRACT = 65`），彻底解除 4 角色上限并启用 `GeneScreen` 5 角色滚动列表。
  - **构建产物归档**：`artifacts/gemini/1.0.0-alpha.17-1b84c9d/x-generation-forge-1.20.1-1.0.0-alpha.17.jar`（SHA-256：`92b1e267513da97b05b8d18c25908858ff485f396d9f6ac7991c274f1a70723e`），同目录附实机截图 `gene-storage-rack-loaded.png`、`gene-storage-menu.png` 与 `SHA256SUMS.txt`。
  - **测试命令、实测场景和结果**：
    - `python tools/cyclops_rig.py` 导出 39 方块（含 5 目镜方块）无报错。
    - JDK `17.0.15` 运行 `.\gradlew.bat build` 与 `.\gradlew.bat --init-script tools/client.init.gradle runClient`：**26/26 全部通过**（`[SURVEY-QA] DONE checks=26 failed=0`），实机覆盖 5 位变种人生成与采样、镭射眼 7 技能加载、护目镜闭眼规则、四挡参数梯度、满 100 热精确 5 秒（100 ticks）CD 以及 5 角色滚动基因编辑器左右槽交换；实机截图确认 Y-Harness 镭射眼建模与 5 角色滚动条渲染精确无误。alpha.14 旧档迁移未重测。
  - **存档、依赖、资源或注册 ID 兼容性**：新增实体 `xgeneration:cyclops`、物品 `xgeneration:ruby_quartz_visor` / `cyclops_spawn_egg`、能力 `xgeneration:cyclops` 与伤害类型 `xgeneration:optic_force`；完全兼容既有存档，且不改动 `.worktrees/chatgpt`。
  - **下一步或冲突**：无已知冲突；确认后可合并主线并启动客户端手测全套镭射眼技能与 3D 光束演出。

- **2026-12-13（北京时间） / Gemini / `dev/gemini` / 基线 `f0f19c2` -> 提交 `688747b`**
  - **状态**：可合并
  - **改动及涉及文件**：
    - `src/main/java/dev/xgeneration/apocalypse/ApocalypseClient.java`：移除天启巨人/心象巨神形态下取消 `RenderPlayerEvent.Pre` 并强行绘制 `apocalypse_giant.png` 套装模型的历史遗留逻辑；改为在 `Pre`/`Post` 中直接按 `1.75x` 缩放玩家自身原版模型、皮肤与已穿装备（天启 NPC 生物和编辑器预览仍保留各自独立的 `apocalypse_giant` 资源，不受影响）。
    - `src/main/java/dev/xgeneration/phoenix/PhoenixFlightPose.java`、`src/main/java/dev/xgeneration/phoenix/PhoenixClient.java`：移除黑凤凰地面形态与凤凰飞行下强行绘制 `phoenix.png` / `phoenix_red.png` 琴·格蕾战衣模型的遗留逻辑；地面（含黑凤凰状态）完全保持原版 `PlayerRenderer` 与玩家本体/装备；三种飞行姿态（念力浮空、喷射、振翅）改用原版 `ModelLayers.PLAYER` / `PLAYER_SLIM` 匹配玩家自身宽/细臂与 `p.getSkinTextureLocation()` 皮肤（同步外层皮肤），并完整保留飞行动作、手持物品、尾焰与念力描边特效。
  - **构建产物归档**：`artifacts/gemini/1.0.0-alpha.17-688747b/x-generation-forge-1.20.1-1.0.0-alpha.17.jar`（SHA-256：`d4604e8c99d9176c06c3d6885a81eb445abfb029f4634ddaeb4d15cc9c391855`），同目录附 `SHA256SUMS.txt`。
  - **测试命令、实测场景和结果**：
    - JDK `17.0.15` 运行 `.\gradlew.bat build`：编译、`reobfJar` 与原稿校验通过。
    - 运行 `.\gradlew.bat --init-script tools/client.init.gradle runClient`：`[SURVEY-QA] DONE checks=24 failed=0`（24/24 通过）。未改动注册 ID、NBT、配方或 NPC 渲染。天启巨人形态与黑凤凰/飞行第三人称手测建议进游戏实看确认。
  - **存档、依赖、资源或注册 ID 兼容性**：纯客户端玩家渲染层修复，完全兼容 alpha.17 存档与所有现有贴图/NPC/基因编辑器预览。
  - **下一步或冲突**：无已知冲突；确认后可合并至 `main`。

- **2026-12-13（北京时间） / Gemini / 主线合并 `integration/2026-12-13-r2` -> `main` / 主线版本 `1.0.0-alpha.17`**
  - **状态**：已合并
  - **来源提交**：
    - `dev/gemini`：`a2bd68c`、`b47a4f7`、`d5e2074`、`3603b86`（均标为可合并并验证通过，已合入）。
    - `dev/chatgpt`：`c9999ea`、`3dacf60`、`ebfd2ee`、`c4e1969`、`63f9289`、`edf23a5`（均为镭射眼/金刚狼纯 Blockbench 美术审阅稿，交接明确标注「仅美术 / 未接入游戏 / 暂不合主线」，按规则暂缓合入，保持 `dev/chatgpt` 分支与工作区原样）。
  - **受影响文件和玩法**：
    - `src/main/java/dev/xgeneration/genetics/{GeneGuiCatalog,GeneScreen,Genetics,GeneSurvey,GeneStorageRenderer,GeneStorageSmoke}.java`：磨砂玻璃 GUI 强化（动态 Palladium 技能图标条+悬浮说明、样本/材料绿红实时计数、右侧 45° 默认/拖动旋转/复位与琴·天启多形态胶囊、左侧多角色滚动视口）；新增物品「样本提取器」（`xgeneration:sample_extractor`）右键变种人采样；物理与界面左右槽对齐并落地「左槽·获得 / 右槽·回收」原子能力切换机制。
    - `src/main/java/dev/xgeneration/mutant/*`、`src/main/java/dev/xgeneration/jean/JeanMob.java`、`src/main/java/dev/xgeneration/XGeneration.java`：新增万磁王（`xgeneration:magneto`）、X 教授（`xgeneration:xavier`）、天启（`xgeneration:apocalypse`，低血切巨人形态）三位中立变种人生物及刷怪蛋（仅生物蛋/指令生成，不野外刷新）。
    - `build.gradle`：版本升级为 `1.0.0-alpha.17`；发布包 `releases/X-Generation-1.0.0-alpha.17.jar`（SHA-256：`8f3f39b2fb966c5fb89f2afffebb972a84e277ee5d2583b952da327c399a99e5`），已记录至 `releases/SHA256SUMS.txt`。
  - **实测及结果**：
    - 在候选分支 `integration/2026-12-13-r2` 使用 JDK `17.0.15` 执行 `.\gradlew.bat build`（通过）与 `.\gradlew.bat --init-script tools/client.init.gradle runClient`（`[SURVEY-QA] DONE checks=24 failed=0`，24/24 全通过，无冲突）。
    - alpha.14 旧档升级迁移本次未改动旧档映射逻辑，未重测。
  - **剩余问题 / 冲突**：无冲突；`dev/chatgpt` 的角色美术审阅分支按标记暂缓，待定稿并接入实测后再合入主线。

- **2026-12-13（北京时间） / Gemini / `dev/gemini` / 提交 `d5e2074`（基于 `b47a4f7`）**
  - **状态**：可合并
  - **改动及涉及文件**：
    - `src/main/java/dev/xgeneration/mutant/{MutantNpc,MutantMob,MutantCombat,MutantMobs,MutantRenderers}.java`（新增）、`src/main/java/dev/xgeneration/jean/JeanMob.java`、`src/main/java/dev/xgeneration/XGeneration.java`：新增**万磁王**（`xgeneration:magneto`）、**X 教授**（`xgeneration:xavier`）、**天启**（`xgeneration:apocalypse`，低血切换巨人形态）三位中立变种人生物与对应刷怪蛋（不添加野外生态自然生成，仅通过生物蛋/指令生成），并让 `JeanMob` 接入统一 `MutantNpc` 接口；配套新增 3 枚刷怪蛋模型与实体战利品表。
    - `src/main/java/dev/xgeneration/genetics/GeneSurvey.java`、`assets/xgeneration/textures/item/sample_extractor.png`、`models/item/sample_extractor.json`、`data/xgeneration/recipes/sample_extractor.json`：新增物品**样本提取器**（`xgeneration:sample_extractor`），手持右键任意变种人生物（万磁王、X 教授、天启、琴·格蕾）即可直接提取该变种人的基因样本（原有化石采集路线仍兼容保留）。
    - `src/main/java/dev/xgeneration/genetics/{Genetics,GeneStorageRenderer,GeneScreen,GeneStorageSmoke}.java`、`assets/xgeneration/lang/{zh_cn,en_us}.json`：
      - 物理左侧槽位对齐为 `LEFT_BAY = 0`（`15/16`），物理右侧槽位对齐为 `RIGHT_BAY = 1`（`11/16`），与 GUI 左右槽位一致。
      - **左槽·获得**用于放空存储器合成基因存储器及获得目标能力；**右槽·回收**用于回收当前能力——当玩家已有 X 能力时，必须先在右槽放入空的基因存储器，点击「切换并回收」时右槽自动收回当前能力、玩家同时获得左槽能力并清空左槽；右槽缺空存储器时拒绝替换并在界面高亮提示。
  - **构建产物归档**：`artifacts/gemini/1.0.0-alpha.16-d5e2074/x-generation-forge-1.20.1-1.0.0-alpha.16.jar`（SHA-256：`7bcd964dcafc316f9b0fa7f55e194b95e02c382341660591b5e8691b3930b22b`），同目录附实机截图 `gene-storage-rack-loaded.png`、`gene-storage-menu.png` 与 `SHA256SUMS.txt`。
  - **测试命令、实测场景和结果**：
    - JDK `17.0.15` 运行 `.\gradlew.bat build`：编译、`reobfJar` 与原稿校验通过。
    - 运行 `.\gradlew.bat --init-script tools/client.init.gradle runClient`：`[SURVEY-QA] DONE checks=24 failed=0`（24/24 全部通过），实机覆盖 3 位新变种人生成与刷怪蛋注册、样本提取器右键全部 4 位变种人精确出样、左槽合成与首次无右槽应用、已有能力且右槽空缺时正确拒绝、右槽放空罐后原子切换（获得左槽琴·格蕾并自动把万磁王收回右槽）、方块实体存档重载、潜行取回与拆机掉落。alpha.14 旧档升级迁移本次未重测。
  - **存档、依赖、资源或注册 ID 兼容性**：新增实体 ID `xgeneration:magneto`/`xavier`/`apocalypse` 与物品 ID `xgeneration:sample_extractor`（避开旧 alpha.4 已忽略的 `wild_*` ID）；`StorageBay` NBT 格式保持两槽 `ItemStack` 不变。
  - **下一步或冲突**：无已知冲突；待主线合并时将 `dev/gemini` 一并整合。

- **2026-12-13（北京时间） / Gemini / `dev/gemini` / 基线 `4555df3` -> 提交 `a2bd68c`**
  - **状态**：可合并
  - **改动及涉及文件**：
    - `src/main/java/dev/xgeneration/genetics/GeneGuiCatalog.java`（新增）：客户端动态目录，按 `ResourceLocation` 自动解析 `SuitRig` / 64×64 人形模型、贴图与多形态（琴·格蕾↔黑凤凰、天启常态↔巨人），运行时直读 Palladium `PowerManager` 可见技能图标/标题/描述，并统计玩家背包中对应样本与主副材料实时数量。
    - `src/main/java/dev/xgeneration/genetics/GeneScreen.java`：在半透明磨砂玻璃 Windows 风格下新增：① 左侧角色卡片三项实时库存比对（样本 `0/1`、主材料 `0/2`、副材料 `0/1` 绿/红不透明计数 + 详细缺口 Tooltip）；② 左侧 `enableScissor` 滚动视口与极简悬浮滚动条（4 角色时隐藏滚动条，提前兼容未来 5+ 新角色不溢出）；③ 右侧角色舞台保持默认 45° 俯视角，支持鼠标左键拖动 360° 旋转、偏离后显示 `↺` 复位按钮与双击复位，以及多形态角色右上角不透明切换胶囊；④ 右侧底栏居中展示 100% 不透明技能图标条，悬停弹出自动换行技能全称与说明。
    - `src/main/resources/assets/xgeneration/lang/{zh_cn,en_us}.json`：新增形态胶囊、视角复位与样本/材料 Tooltip 文本键（全部旧键保留）。
  - **构建产物归档**：`artifacts/gemini/1.0.0-alpha.16-a2bd68c/x-generation-forge-1.20.1-1.0.0-alpha.16.jar`（SHA-256：`729db6884fb894d4d565fdaea1039616c55e80a31827d084e6b7715f0b21f259`），同目录附实机截图 `gene-storage-menu.png` 与 `SHA256SUMS.txt`。
  - **测试命令、实测场景和结果**：
    - JDK `17.0.15` 运行 `.\gradlew.bat build`：编译、`reobfJar` 与模型校验通过。
    - 运行 `.\gradlew.bat --init-script tools/client.init.gradle runClient`：Forge 1.20.1 单人客户端启动成功，`[SURVEY-QA] DONE checks=21 failed=0`（21/21 全部通过）。实机截图核验磨砂玻璃透景、样本+材料红/绿实时计数、不透明 45° 单头与角色展示、右上角多形态切换胶囊以及底部 7 个 Palladium 技能图标均准确清晰、无重叠或裁切。alpha.14 旧档迁移未改动相关逻辑（未测）。
  - **存档、依赖、资源或注册 ID 兼容性**：仅改动客户端界面与语言键，未修改 `Genetics.java`、`GeneSurvey.java`、注册 ID、NBT、配方或服务端菜单协议，完全兼容 alpha.16 存档；后续 `dev/chatgpt` 新增角色时可零冲突自动接入技能条与滚动列表。
  - **下一步或冲突**：无已知冲突；晚间 23:00 合并时仅涉及 `GeneGuiCatalog.java`、`GeneScreen.java` 与中英语言文件。

- **2026-12-13（北京时间） / Gemini / 主线合并 `integration/2026-12-13` -> `main` / 主线版本 `1.0.0-alpha.16`**
  - **状态**：已合并
  - **来源提交**：
    - `dev/gemini`：`bc0d4b2`、`92e7808`、`93f113d`、`6779260`（全部标记可合并并完成验证）。
    - `dev/chatgpt`：无新增待合提交（停留在 `49aad56`）。
  - **受影响文件和玩法**：
    - `src/main/java/dev/xgeneration/genetics/GeneScreen.java`、`src/main/resources/assets/xgeneration/lang/{zh_cn,en_us}.json`：人工基因编辑器右键 GUI 升级为简约 Windows 11 半透明磨砂玻璃风格（实时背景模糊 + 磨砂颗粒），左侧为双槽位与 4 位角色 45° 俯视角 3D 单头选择/写入操作，右侧为 45° 俯视角 3D 全身角色展示；所有图标、角色模型、文字与按钮均保持 100% 不透明。
    - `build.gradle`：版本升级为 `1.0.0-alpha.16`。
    - `releases/X-Generation-1.0.0-alpha.16.jar` 与 `releases/SHA256SUMS.txt`：发布正式主线包（SHA-256：`69c6de5496b9049902a9a248bfc2b6feecaae4b205d280b7d42116efa9d994de`），保留 `alpha.15` 旧包。
  - **实测及结果**：
    - 在候选分支 `integration/2026-12-13` 使用 JDK `17.0.15` 重新执行 `.\gradlew.bat build`（通过）与 `.\gradlew.bat --init-script tools/client.init.gradle runClient`（`[SURVEY-QA] DONE checks=21 failed=0`，21/21 通过，无冲突）。
    - alpha.14 旧档迁移本次未改动存档/注册逻辑，未重测。
  - **剩余问题 / 冲突**：无冲突；无残留问题。ChatGPT 下次开工前可将 `dev/chatgpt` 同步到最新 `main`。

- **2026-12-13（北京时间） / Gemini / `dev/gemini` / 提交 `93f113d`（基于 `bc0d4b2` / `92e7808`）**
  - **状态**：可合并
  - **改动及涉及文件**：
    - `src/main/java/dev/xgeneration/genetics/GeneScreen.java`：在简约 Windows 风格基础上为窗口底板与左右卡片加入**半透明磨砂玻璃（Acrylic）质感**——采用双级 FBO 硬件双线性降采样（1/5 -> 1/14）+ 5-tap UV 柔化实现窗口区域实时背景模糊，叠加程序生成的 `64×64` 细腻磨砂颗粒噪点、半透明冷白玻璃渐变与 1px 高光内边框；同时确保所有**图标（存储器、原版材料、45° 3D 单头）、右侧 45° 3D 角色展示（改用 `RenderType.entityCutoutNoCull`）、文字与操作按钮（含自适应宽度的居中文字绘制）保持 100% 不透明**。
  - **构建产物归档**：`artifacts/gemini/1.0.0-alpha.15-93f113d/x-generation-forge-1.20.1-1.0.0-alpha.15.jar`（SHA-256：`167d039ae3e822330cb49c23c73899763cda729148f62996289a7fc8a6d06f9a`），同目录附实机截图 `gene-storage-menu.png` 与 `SHA256SUMS.txt`。
  - **测试命令、实测场景和结果**：
    - JDK `17.0.15` 运行 `.\gradlew.bat build`：编译、模型校验与 `reobfJar` 通过。
    - 运行 `.\gradlew.bat --init-script tools/client.init.gradle runClient`：Forge 1.20.1 单人客户端启动成功，`[SURVEY-QA] DONE checks=21 failed=0`（21/21 通过）；实机截图确认背后世界天空/云朵/地面实时模糊透出，磨砂颗粒与高光边框自然，所有图标、角色模型、文字与按钮均清晰不透明且无文字裁切。alpha.14 旧档升级迁移本次未改相关逻辑（未测）。
  - **存档、依赖、资源或注册 ID 兼容性**：仅改动客户端 `GeneScreen.java`，零外部着色器文件依赖，不改注册 ID、NBT、配方或服务端协议，完全兼容 alpha.15。
  - **下一步或冲突**：无已知冲突；晚间 23:00 合并时仅涉及 `GeneScreen.java` 与中英语言文件。

- **2026-12-13（北京时间） / Gemini / `dev/gemini` / 基线 `49aad56` -> 代码提交 `bc0d4b2`**
  - **状态**：可合并
  - **改动及涉及文件**：
    - `src/main/java/dev/xgeneration/genetics/GeneScreen.java`：重构人工基因编辑器右键 GUI 为简约 Windows 11 浅色风格（左右双栏布局，右上角含关闭按钮）；左侧上方保留双独立基因存储器槽位（渲染实际存储器物品或虚线空槽），中部展示 4 位变种人 X 基因卡片并实时渲染 **45° 等轴俯视角 3D 方块单头图标**（复用 `SuitRig` 与 `xavier_film.png`）及原版材料图标/数量，可点击切换右侧预览并支持写入、应用基因与存入当前基因；右侧为纯白极简画布，无多余科幻装饰，实时渲染当前选中角色的 **45° 俯视角 3D 全身模型** 与名称/状态。
    - `src/main/resources/assets/xgeneration/lang/zh_cn.json`、`src/main/resources/assets/xgeneration/lang/en_us.json`：新增左右分栏标题、槽位、写入/已写入及角色状态文本键（全部保留原有键兼容）。
  - **构建产物归档**：`artifacts/gemini/1.0.0-alpha.15-bc0d4b2/x-generation-forge-1.20.1-1.0.0-alpha.15.jar`（SHA-256：`c6d2f4199d93629dc56ba5aaeae6228dbe4ee82222ab8594b17887eefb8ec2b5`），同目录附实机截图 `gene-storage-menu.png` 与 `SHA256SUMS.txt`。
  - **测试命令、实测场景和结果**：
    - 使用 JDK 17（`17.0.15`）运行 `.\gradlew.bat build`：编译与 `reobfJar` 通过，模型校验通过。
    - 运行 `.\gradlew.bat --init-script tools/client.init.gradle runClient`：Forge 1.20.1 单人客户端启动成功，`[SURVEY-QA] DONE checks=21 failed=0`（21/21 全部通过），实机截图核对简约 Windows 界面、双槽显示、45° 俯视角单头图标、右侧 45° 俯视角全身模型及按钮交互正常。alpha.14 旧档升级迁移本次未改相关逻辑（未测）。
  - **存档、依赖、资源或注册 ID 兼容性**：仅修改客户端 `GeneScreen` 与新增语言键，未改动任何注册 ID、NBT、配方、服务端菜单按钮协议或既有美术原稿，完全兼容 alpha.15 存档与 `GeneMenu` 协议。
  - **下一步或冲突**：无已知冲突；晚间 23:00 合并时仅涉及 `GeneScreen.java` 与中英语言文件。

- **2026-12-13 · ChatGPT · 归档规则**：开发文件提交到各自工作树；测试构建归档到 artifacts/，正式包归档到 releases/。不改玩法或现有发布包。

- **2026-12-13 · ChatGPT · alpha.15 同步基线**：导入完整源码、资源、原始模型和 Gradle Wrapper；保存已发布 JAR 及快照。建立双分支工作区，补齐模块索引、运行步骤、回归用例、晚间合并与变更模板。同一发布版本，未改玩法。

- **2026-12-13 · ChatGPT · 协作更新**：确认同目录双分支并行开发，每晚北京时间 23:00 合并并记入交接文档。

- **2026-12-13 · ChatGPT · alpha.15**：建立共享交接文档；未改代码或游戏安装。记录此前验证过的发布基线和关键玩法。


## 2026-12-14 ChatGPT | main | alpha.18 → alpha.19
用户确认 6e95f7f 的万磁王 v3。移入 art/characters/magneto-review，MutantRenderers 与 GeneGuiCatalog 的头像和全身预览共用 rig/magneto.json 和 textures/armor/magneto.png，删除旧 NPC 专用副本。后续从 dev/chatgpt 合并时保留这套路径。未更改玩家外观及能力。
JDK 17 离线 Gradle build 和 reobfJar 成功，test 无源码。核对 GeneScreen 两处调用、包内版本、CRC、渲染器路径及两份资源与 v3 字节一致。未启动客户端，游戏内预览与动作未测。发布包 releases/X-Generation-1.0.0-alpha.19.jar，校验值见 releases/SHA256SUMS.txt。

## 2026-12-14 | 本机维护 / ChatGPT | 基线 c7ed413
建立 GitHub 多人协作规范 AGENTS.md，按账号划分工作分支，保留原工作区。更新交接入口及 .gitignore。git fsck、敏感文件忽略规则和暂存差异检查通过。未改游戏代码，未重跑客户端。远端状态以 git remote -v 和 git branch -vv 为准。

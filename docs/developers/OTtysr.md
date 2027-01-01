# @OTtysr

## 2027-01-02（北京时间） / @OTtysr / 工具 ChatGPT · 主线整合与五槽验收

- `codex/OTtysr/captain-shield` 本地快照 `8b976de` 合并 `origin/main` 的 `3d4e028`，共同基线 `71c4e56`。按委托直接推送主线，无 PR。以下旧记录中的本地状态和挂架设计为阶段记录，以本条为准。
- 处理挂架读写、渲染、选取、语言、武器标签、测试和 Uzi 删除冲突。复用远程腰带权限及武器判定、客户端指定挂点存入和独立装备库存，保持五个挂点、腰侧枪套及贴背双刀。旧玩家数据退还，旧装备数据按五槽转换。保留双枪与武士刀挡弹，金属标签同时包含盾牌和武士刀组件。
- JDK 17 执行 `gradlew.bat --offline compileJava compileTestJava verifyProductionRefmap jar` 通过。已核对重混淆 JAR 中的资源、内嵌核心和角色类，未包含临时测试入口或 Uzi。离线构建使用 `D:\CodexProjects\xgeneration-curios-maven`，通过 `ORG_GRADLE_PROJECT_xgCuriosMirror` 指定，Curios 来自 Modrinth，已核对 SHA-512。
- 11 组检查通过，含挂架 1,314 项、武士刀 162 项、美队 R6 15,773 项及 R15 10,649 项，另有死侍自愈和肢体、爪刃、双枪相关手感、霰弹枪及念力检查。`gradlew.bat --offline runClient` 专用场景 J17 有 20 项通过，含三枪两刀满载、拒绝第六位、独立腰带、非武器拒绝、指定位置存取和换回胸甲库存。临时入口和本次场景已移除。未实测多人、旧存档登录迁移和第三方装备。

## 2027-01-02（北京时间） / @OTtysr / 工具 ChatGPT · 死侍五个挂点与背部刀架

- 本地 `codex/OTtysr/captain-shield`，基线 `71c4e56`。以下五槽布局取代上一条的六槽布局。仅本地，未提交、推送或发布。
- 参考手办标记，肩后刀位各一、两侧大腿枪套各一、右小腿窄袋一个。腰带小包保留装饰用途。移除战衣 `mcu.geo.json` 上重复的旧腿袋，背部固定块深度由 3.18 收至 1.3 个模型像素。双刀向背部收回 1.76 个模型像素，取消后倾，允许刀柄与后脑轻微相交。双刀交于固定块中心，侧面深度只差 0.03 个模型像素。腿侧收纳的沙鹰和枪套等比缩小约 31%，连同绑带在 J14 基础上上移 3.5 个模型像素，套口对齐腰带中线，允许与手臂重叠。手持枪尺寸不变。
- `DeadpoolRackLayout`、渲染、动效、界面选取和中英文提示同步调整。复用死侍能力、整套战衣、物品标签和服务端取放判定。挂架网络通道版本 2，联机需两端更新。旧存档两肩和大腿保持对应，后腰物品移入右小腿和空位。旧六格全满时，额外一组保留在玩家 NBT，首次腾出空位即补入。
- `gradlew.bat --offline runClient` 单人集成服 J13 已检查正、侧、斜后和背面，验证双刀双枪、右小腿铁剑存取及旧六格全满取出后补位。J14 用相同斜后视角对比空架和挂刀，另查正侧面、背面。J15 检查站立时的腰带枪套，J16 检查抬臂时两侧空套与双枪入套。垂臂时手臂会挡住大部分枪柄。仅使用临时场景，未打开用户旧存档。已清理 J14 至 J16 临时存档及测试入口，重新执行 `gradlew.bat --offline compileJava compileTestJava verifyProductionRefmap` 通过。ForgeGradle 的远程证书预检连续失败，后续仅在离线进程中设置 `-Dnet.minecraftforge.gradle.check.certs=false`，未修改项目或全局配置。
- `DeadpoolRackChecks` 1,303 项通过，含枪套上沿与腰带对齐、固定块实际模型尺寸、双刀交点、刀鞘包覆和旧六槽的 64 种占用组合。沙鹰、武士刀、霰弹枪、念力检查均通过。多人旁观、全部运动姿势和第三方物品尺寸尚未实测。无 PR。

## 2027-01-02（北京时间） / @OTtysr / 工具 ChatGPT · 死侍挂架、双持沙鹰和琴的普通人模式

- 在 `D:\Chatgpt_Gemini` 的 `codex/OTtysr/captain-shield` 分支继续开发，基线 `71c4e56`。仅修改本地，未推送或发布。
- 死侍沿用六槽库存、整套战衣判定及服务端收纳流程。参考 BackSlot 的分槽展示方式，独立实现交叉刀鞘和腿侧枪套。沙鹰优先收在两腿，其次后腰和背部。`DeadpoolRackLayer` 让枪身和包覆式枪套共用腿部挂点，斜口露出握把，底托封住枪口。第三方物品可通过 `data/xgeneration/tags/items/rack/` 选择挂载类型，未归类物品仍能收纳。
- 移除 Uzi 的注册、输入、模型和资源，旧物品没有替代映射。任意角色主副手各持沙鹰时，左右键分别控制左、右枪，弹匣和射击间隔独立，R 给未满的枪换弹。单持保留右键瞄准。`DesertEagleNet` 通道版本 2，联机双方需同步更新。复用死侍断臂和倒地判定，其他角色不套用该限制。
- 琴的一技能通过 Palladium 同步储弹与拼接、纯体素流、普通人三态。普通人保留基因，停用琴的飞行、念力、二三技能和弹药显示，清理自己发出的念力与持续控制，保留原有冷却、他人施加的效果及创造飞行。已更新中英文提示。
- `gradlew.bat --offline runClient` 单人集成服 J5 已核对左右腿及背面截图、双刀双枪收纳、Uzi 未注册。七发双枪依次左击、右击、换弹、同时按下左右键开火，主副手余弹依次为 7/6、6/6、7/7、6/6。卸副手后副手请求未扣主手弹药，单持再射击剩 5 发。琴客户端与服务端同步 0→1→2→0，普通人无法念动或飞行，二三技能未进入冷却，切回后念动与飞行恢复。临时测试入口已移除。
- `gradlew.bat --offline compileJava compileTestJava verifyProductionRefmap` 通过。独立检查挂架 991 项、念力 4852 项、武士刀 79 项以及沙鹰和霰弹枪检查均通过。待手测多人旁观、左利手设置、不同装备和其他模组枪型。暂无 PR。

## 2027-01-01（北京时间） / @OTtysr / 工具 ChatGPT · 移除举盾冲撞

- 本地分支 `codex/OTtysr/captain-shield`，基线 `71c4e56`。美队主手持盾时，右键只负责防御和受击反馈。移动与疾跑沿用原版输入，移除冲撞推进、撞墙锁定、接触伤害、击退及冷却。保留左键三连击的第三击盾击、握边投盾及回手。其他角色未改。
- 修改 `Captain`、`CaptainClient`、`CaptainAction`、`CaptainPose`、`ShieldControl`，删除 `ShieldDrive` 及两套骨架的 10 份冲撞资源，同步动作生成器和中英文说明。客户端和服务端需使用相同版本和骨架，通道为 `6-rigid` 或 `6-r15`。
- SDK 0.10.0 doctor、check、r6 和动作索引通过。每套 11 个动作，两个生成器各 55 份资源与源码一致，构建目录核对 110 份，无冲撞资源残留。`CaptainMotionChecks` 通过 R6 15,773 项及 R15 10,649 项，覆盖持续举盾、忽略旧疾跑及撞墙输入、格挡受击、松键退出、攻击与投盾。已运行 `gradlew.bat --offline runClient` 供手测，本轮未进存档验证操作或多人联机。未推送、未发布。

## 2027-01-01（北京时间） / @OTtysr / 工具 ChatGPT · 第一人称投盾握点

- `codex/OTtysr/captain-shield`，基线 `71c4e56`。仅本地。调整 `CaptainPose.firstPersonHand`，依据盾牌在第一人称画面中的左右边界，取正中射线与近侧盾缘的交点。与 `ShieldRenderer` 共用第一人称缩放。待机背带、第三人称、服务端投掷位置和飞行规则保持原样。
- `CaptainMotionChecks` 增加抬手末段、瞄准、出手和离手首帧的近侧与投影居中检查，覆盖左右手。R6 16,419 项、R15 11,064 项通过。
- 原项目 `gradlew.bat --offline runClient` 启动单人集成服，R6 右手实机采集 6 帧，核对蓄力、挥出及离手前的握点和星标可见性。已移除临时采样入口。左手、R15 与其他视野设置未实机复测，待本人手感验收。未推送或发布。

## 2027-01-01（北京时间） / @OTtysr / 工具 ChatGPT · 美队前臂背带、握边投盾与限时冲撞

- 任务分支 `codex/OTtysr/captain-shield`，基线 `71c4e56`。仅本地，未提交、推送或发布。美队获取仍限指令，未改其他角色及基因随机池。
- 使用 XG ModEngine SDK 0.10.0 Agent Lite。默认 R6，R15 供对照。两端协议须同为 `5-rigid` 或 `5-r15`。先运行 `python -B tools/captain_actions.py`，再运行 `python -B tools/captain_r6.py --sdk D:\CodexProjects\XG-ModEngine-SDK-0.10.0`。每套 12 个动作，移除两套滑行的 10 份资源和跳跃接管。待机、举盾及瞄准躯干直立，挥击主要靠转肩，冲撞保留轻微前倾。
- `captain_shield.geo.json` 的盾背改为两道前臂皮带。第一人称手位下移 1.35 个模型像素，盾绕自身法线转 90°。`ShieldRenderer` 保持手部尺寸并把袖子延伸到画面外。长按左键时手臂从背带退出，手移到盾缘，蓄力到离手都保持星面朝上。`CaptainPose` 分别计算第一人称握点和第三人称挂点，服务端沿用第三人称离手位置。未改三连击及逆序标记规则。
- `ShieldControl` 将举盾冲撞限制为 24 tick，退出后恢复 40 tick。按住不连冲，恢复后松开再按前进或举盾可重新触发。恢复期内的输入不排队，换盾不能清除恢复时间。右键加跳跃恢复正常跳跃。
- SDK doctor、check、r6、action library index 通过。R6 生成器 `--check` 检查 60 份资源无差异，两种骨架共 120 份资源与构建目录一致。JDK 17 的 `CaptainMotionChecks` 通过 R6 16,099 项、R15 10,744 项检查，含手位、盾缘距离、镜像、躯干角度、投掷衔接和冲撞限制。
- 单人集成服 H4 采集 60 张固定时刻实机图，检查第一人称、正面、侧面及背面。普通持盾未触发，美队激活后生效。输入包测试中第一次冲撞从第 361 tick 到第 385 tick，持续按键不再冲撞，松开重按生效。近距离投盾将铁傀儡生命从 100 降至 91，随后接盾回到待机。多人旁观、左手实机、R15 实机和第三方盔甲未复测，待本地手感验收。
- 临时实机测试入口已移除。`gradlew.bat --offline compileJava compileTestJava verifyProductionRefmap` 通过，确认编译目录没有测试入口残留。从原项目运行 `gradlew.bat --offline runClient` 供手测。

## 2027-01-01（北京时间） / @OTtysr / 工具 ChatGPT · 美队持盾 R6

- 当前分支 `codex/OTtysr/captain-shield`，基线 `71c4e56`。本地开发，未提交、推送或发布。以下为当前实现，后面的 0.8.0 记录保留作历史参考。美队仍限指令 `/superpower add xgeneration:captain_america @s`，主手盾牌用 `/give @s xgeneration:vibranium_shield`。
- 使用用户提供的 XG ModEngine 0.10.0 Agent Lite。沿用 embedded-core，核心库 SHA-256 为 `A79ABB4E46E2FD5C9E177C69AB67F480CE4837ABC7AEE4AD3F86A252DAB9B60C`。无需另装 Forge 支持模组。`engine-project.json` 和 `CaptainAction` 默认选 rigid。保留原 `captain` 下的 R15，可在客户端和服务端 JVM 同时传 `-Dxgeneration.captain.pose=r15` 进行对照。美队通道按所选骨架区分 `4-rigid` 和 `4-r15`，两端需一致。
- `tools/captain_r6.py` 定义独立的六块式身体姿势，复用 `tools/captain_actions.py` 的镜头节奏和已有服务端事件。运行 `python -B tools/captain_r6.py --sdk D:\CodexProjects\XG-ModEngine-SDK-0.10.0`，追加 `--check` 可只检查。修改共用时序时先执行 `python -B tools/captain_actions.py`。生成器在 build 暂存区调用 Action Studio 的 motion-publish、new、edit、visual-publish，写入 `data/xgeneration/{engine_action,engine_motion}/captain_r6` 与 `assets/xgeneration/{engine_action,r6}/captain_r6`，第一人称轨道在 `r6/captain_r6/view`。
- `CaptainClient` 通过 SDK 的 `R6Rig.projectRigid` 直接驱动原版头、身、双臂、双腿及第二层。第一人称 `ShieldRenderer` 使用完整手臂和袖子。待机和蓄力保持盾在持盾臂外侧，右肩后撤、空手引导，出手沿体侧挥出。冲撞采用交替跨步，滑行双脚沿盾面握把两侧分开，星面朝地。复用 `CaptainPose` 的挂点和镜像，`ShieldControl`、`ShieldDrive` 和原来的战斗数值保持不变。三段命中在第 2、2、3 tick，衔接在第 5、5、7 tick。长按 6 tick 瞄准，松开 3 tick 离手。`ShieldFlight` 补充起飞第一步的重叠检测，处理整臂伸出时释放点已在目标碰撞箱内的情况。
- SDK doctor、check、r6 和 action library index 通过。共 26 个动作、52 个动画片段，R6 的 65 份资源重复生成无差异。`CaptainMotionChecks` 在 JDK 17 上通过 R6 17,977 项和 R15 12,364 项检查，包含动作衔接、宽细臂、左右手、滑行四角和控制状态。`gradlew.bat --offline compileJava compileTestJava verifyProductionRefmap` 通过。移除临时测试代码后从原项目 `gradlew.bat --offline runClient` 启动供手测。
- 单人集成服用临时测试图检查普通持盾不生效、美队生效，固定动作采样核对第一和第三人称画面。G2 的真实输入包测试中，三连击对铁傀儡造成 5、7、9 点，贴身投盾另造成 9 点，举盾、冲撞、滑行依次进入并退出。三目标实际标记 ID 为 32、3、33，按 33、3、32 命中并回手。该段回手之后另有非预设点按进入连击，未将后续输入计作脚本结果。尚未实测多人旁观、第三方盔甲、R6 实际斜坡操控及全部换装组合。待手感验收。
- 之前清理本轮临时图时误删了已进入手测的 F1 文件。退出后保留下来的 17 个文件逐一核对哈希，同种子重建跑道覆盖的 8 个区块，验证 2,250 个方格，仅新增 4 个缺失区域文件。无法还原当时完整的实体状态与其他手动地形变化。后续不自动清理这些测试存档。

## 2027-01-01（北京时间） / @OTtysr / 工具 ChatGPT · 美队动作重构

- 本地 `codex/OTtysr/captain-shield`，基线 `71c4e56`。XG ModEngine 0.8.0 使用 embedded-core。项目 `libs/xg-engine-core.jar` 和本机 SDK 核心库是同一文件的硬链接，升级时请替换链接，切勿原地覆盖。无需另装 Forge support。美队仍仅通过 `/superpower add xgeneration:captain_america @s` 获取，振金盾牌仍在创造栏。
- 动作源在 `tools/captain_actions.py`。修改后用 Python 生成 `data/xgeneration/engine_action/captain`、`engine_motion/captain` 和 `assets/xgeneration/r6/captain`。13 个动作包含独立的第一人称取景。以 SDK 的 `r6 --project . --warnings-as-errors` 和 `action library index --project .` 验证。客户端与服务端都需使用新版美队通道 2。
- `ShieldControl` 管理点按缓冲、长按、格挡打断与滑行优先级。斜切、反扫、盾击分别在第 3、3、4 tick 判定。服务端按 SDK 事件执行，优先准星射线，再检查贴身盾缘。投盾第 3 tick 离手，`ShieldFlight` 复用 R6 手腕挂点。第三人称复用原版模型、WeaponThirdPersonMixin 和已有持物钩子，断臂隐藏优先。普通持盾玩家不进入美队动作。
- 验证通过 SDK doctor、R6、动作索引、Java 17 的 `CaptainMotionChecks`（3846 项）、离线 compileJava 和 verifyProductionRefmap。测试覆盖动作资源、可见手腕距离、左右镜像、离手连续性、三连与中断。未实测战斗手感、盔甲／光影、多人旁观和接盾遮挡。未提交、推送或发布。

## 2027-01-01（北京时间） / @OTtysr / 工具 ChatGPT · 美国队长持盾玩法

- 本地分支 `codex/OTtysr/captain-shield`，基线 `71c4e56`。新增 `captain_america` 和 `vibranium_shield`，使用委托人提供的振金盾牌 Geo、8K 贴图和玩家原皮肤。服务端见 `captain/Captain.java`，输入、模型、动画和标记见 `captain/CaptainClient.java`。
- 主手持盾点按左键触发三段连击。按住 6 tick 进入瞄准，32 格内按准星扫过顺序记录最多三个不同目标，松开逆序投盾。未标记时实体或墙面最多弹射三次。标记路线受墙体阻挡，失效目标跳过。飞行期间不生成可拾取物品。举盾防正面可格挡伤害，向前疾跑加速冲撞，按住跳跃优先滑行。
- 美国队长仅通过 Palladium 指令获得。移除创造栏预装样本和编辑器资格，不加入 X 基因或异人族池。振金盾牌仍在创造栏。万磁王沿用 magneto/metal 装备标签，仅将盾牌列为金属。复用 WeaponThirdPersonMixin 和 AngelWingMesh，天使保留 body_mount 根节点。其他角色持盾不触发美队逻辑。
- 离线 runClient 编译通过并启动窗口。验证两份 Geo 可读取、双语键、美队样本入口移除、两类随机池排除和金属标签。待实测指令激活、旧样本无法装载、普通角色与美队切换、飞盾换槽、墙角弹射、三目标顺序、前后格挡、坡面滑行和联机旁观。未提交或推送，待体验验收。

## 2027-01-01（北京时间） / @OTtysr / 工具 Dot · 当前本地主线进展整合

- 基线：本地 `39de187` 已包含远端剑齿虎提交 `431427e`；同步确认本地领先 4 个提交、远端没有额外提交。将当前根工作区的已暂存和未暂存项目源码、模型贴图与文档一并保全；保留其他独立工作区和历史分支，不提交日志、mods、缓存、存档、临时补丁或构建产物。
- 当前源码包括死侍框架、肢体与战衣/装备槽，琴·葛蕾念动力与飞行，红坦克深红宝石与两套战衣、快银动作和特效、浩克相关调整，以及游戏内物品与第一/第三人称动作层。上述是当前代码进展而非全量实机验收；保留已有版本号 alpha.30，不发布替换旧归档包。
- 本次整合补齐 `WeaponThirdPersonMixin` 的既有 `PlayerModel.setupAnim` 双区 production refmap 映射。JDK 17：`gradlew.bat --offline --no-daemon compileJava compileTestJava verifyProductionRefmap jar` 成功（含 reobfJar）。本地构建目录的新 JAR：7,730,311 字节，SHA-256 `3EBD94D6B76B7E40E7CC3B25B83CAAD57674E7FB79E2C8CAFF067CBD6330EDD7`；未作为 Release 上传，旧 alpha.30 不变。
- 离线行为检查通过 7 项：QuicksilverBehaviorCheck、DeadpoolFastHealChecks、DeadpoolLimbServerChecks、DeadpoolRackChecks（986 断言）、JeanGreyTelekinesisChecks（4850 断言）、CrimsonRubyCheck、JuggernautArmorGeometryChecks（1020+10 检查）。FlightProfileReuseRegression 单独进程缺少游戏注册表初始化，未完成；客户端实机、光影、联机及新改动完整联动仍未验证。未启动用户游戏。


## 2026-12-27（北京时间） / @OTtysr / 工具 CodeBuddy · 接入镀铬沙漠之鹰武器（T-25，第一人称起步手感 + 动画接入点）

- **分支及基线提交**：独立工作区 `D:\Chatgpt_Gemini\.worktrees\desert-eagle`，分支 `codex/OTtysr/desert-eagle`，基线 `431427e`（`origin/main`，含剑齿虎与金刚狼/剑齿虎爪击更新）。
- **本次目标与涉及文件**：
  - **物品与注册**：`src/main/java/dev/xgeneration/weapon/DesertEagle.java`、`DesertEagleFeel.java`、`DesertEagleNet.java`、`client/DesertEagleClient.java`、`client/DesertEagleViewmodel.java`；`src/main/java/dev/xgeneration/XGeneration.java` 注册物品、创造标签与网络。7 发弹匣、左键半自动射击（服务端射线判定、腰射/开镜/移动散布、爆头 1.5 倍）、右键瞄准（FOV 收束）、R 换弹（0–9 卸弹匣、9–21 装弹匣、21–30 两次拉套筒、30–34 回位，共 34 刻），弹药/换弹/命中/击杀/爆头状态双向同步。
  - **模型与渲染**：复制建模助手原模型 `geo/item/chrome_desert_eagle.geo.json` 与 `textures/item/chrome_desert_eagle.png`（与桌面 `镀铬沙漠之鹰（446）` 逐字节一致）；`models/item/desert_eagle.json`（`builtin/entity`）；第一人称 `root`/`grip`/`slide` 骨骼渲染（套筒后坐 `slide.x`），物品栏/地面/第三人称走 `BlockEntityWithoutLevelRenderer`。
  - **第一人称起步动作与动画接入点**：`DesertEagleViewmodel.sample(...)` 输出 `Pose(tx,ty,tz,rx,ry,rz,slidePx)`，当前为程序化占位（待机呼吸、行走摆动、转向滞后、开火后坐/套筒复进、换弹三段式）；动画师交付关键帧后仅替换该采样实现即可，渲染/网络/特效不动。
  - **表现层**：动态准星（随散布/后坐张开）、命中/爆头/击杀标记、弹匣刻度与换弹填充条、镜头震动/FOV、弹道曳光线、分层枪声与枪口/命中粒子。
  - **调研文档**：`docs/weapons/desert-eagle-fps-feel.md`（第一人称 FPS 手感调研：Destiny GDC 2013、Duffin 第一人称动画、暗区突围四层后坐、arXiv:2208.06155 打击感研究、Game Feel、TaCZ 状态机、VALORANT 一致性等；含分动作时间轴、缓动、cue 清单与验收清单，第 11 节为程序接入点对照）。
  - **语言与测试**：`assets/xgeneration/lang/{zh_cn,en_us}.json` 新增物品名、弹药提示、操作说明与按键分类；`src/test/java/dev/xgeneration/weapon/DesertEagleFeelCheck.java` 离线校验资源/语言/曲线/换弹节拍/视图模型通道。
  - 未改动 T-19/T-21 或任何已合入角色内容；只提交工作区自身文件。
- **验证命令、实际结果、未测项目**：
  - JDK 17（PrismLauncher `java-runtime-gamma`），`.\gradlew.bat --offline build --console=plain` -> `BUILD SUCCESSFUL in 59s`（含 `verifyProductionRefmap`、`jar`、`reobfJar`）；产物 `build/libs/x-generation-forge-1.20.1-1.0.0-alpha.30.jar`（`6774823` 字节），已确认包含武器类与 geo/贴图/物品模型资源。
  - `java -cp "build/classes/java/main;build/classes/java/test" dev.xgeneration.weapon.DesertEagleFeelCheck` -> `DesertEagleFeelCheck PASS`。
  - **未测项目**：尚未 `runClient` 实机验收——第一人称持枪位置/朝向与套筒后坐方向、开镜准星与弹着一致性、换弹动画与音效对拍、物品栏/第三人称模型姿态、联机双人同步、爆头判定与平衡数值均待实机确认；未做性能与光影兼容测试。动画师关键帧动画尚未制作，当前为程序化占位动作。
- **待处理事项、是否可合并、关联 PR**：待实机验收与动画师动作替换后再合入 `main`；本轮仅本地提交于 `codex/OTtysr/desert-eagle`，未推送、未开 PR。

## 2026-12-26（北京时间） / @OTtysr / 工具 豆包 · 快银 PvP 调整：对玩家左键不再无敌且更难连击/可被躲开，右键风对玩家减弱允许缓慢靠近

- **分支及基线提交**：`D:\Chatgpt_Gemini`，分支 `main`，基线 `911eee9` → `4f489dc`，已推送 `origin/main`，随后本地 `git reset --hard origin/main` 保持与远端一致。
- **本次目标与涉及文件**：`src/main/java/dev/xgeneration/quicksilver/QuicksilverStrike.java`、`QuicksilverVortex.java`、`quicksilver/client/QuicksilverStrikeClient.java`。
  - **对玩家左键不再有无敌**：`punch` 仅对非玩家目标调用 `guard.onImpact`（保留 PvE 的命中前后 ±0.5 秒预测延迟/无敌）；`canPredictStrikeImpact` 在 `dash.playerTarget` 时返回 false，且附近的候选扫描排除 `Player`。
  - **对玩家左键难度提高、可被躲开**：服务端 `resolveAssistTarget` 对玩家请求不兜底吸附，`lastTargetId` 粘性与自动扫描均跳过 `Player`；客户端 `findLockTarget` 对玩家用 `RING_RADIUS × 0.78` 小圈，去掉 1.25 倍圈、0.92 偏置和出圈沿用回退；`startTargetStrike` 对玩家不再 `zipFlankAndPunch` 瞬移侧击，仅在本来就在拳程内时直接命中，否则按按下左键瞬间采样的目标坐标生成 `frozenVel` 直线冲刺（`Dash.playerTarget`），`onPlayerTick` 不再逐刻重瞄准、结束时不按 loose reach 补拳，只认 `inStrikeRange && canSee`；`PUNCH_COOLDOWN` 4 刻冷却同样约束玩家目标。
  - **右键风对玩家减弱**：`QuicksilverVortex.ARM_VORTEX_PLAYER_PUSH = 0.09`，对 `Player` 只施加 `look × 0.09 × falloff` 的水平推力、`vy = 0` 不再上挑，使被吹玩家能逆风缓慢靠近；生物、投射物、掉落物与右键视觉不变。
- **验证命令、实际结果、未测项目**：
  - `.\gradlew.bat --no-daemon --offline "-Dnet.minecraftforge.gradle.check.certs=false" compileJava compileTestJava processResources` -> `BUILD SUCCESSFUL in 43s`。
  - `QuicksilverBehaviorCheck` -> `PASS QuicksilverBehaviorCheck (6 gears, custom OGGs, 3 icons, realistic mist tornadoes, smooth Bullet Time, 11 unlocked-head clips incl. wall-run)`。
  - **未测项目**：双人 PvP 实机（对玩家无敌取消、直线冲刺被侧移躲开、右键风中缓慢靠近的手感）待委托人联机验证。
- **待处理事项、是否可合并、关联 PR**：已按委托人指令推送 `origin/main`（`cd36434..4f489dc`，含上一条 `911eee9`）；未关联 PR。

## 2026-12-25（北京时间） / @OTtysr / 工具 豆包 · 快银修复：水面仅奔跑可踏水并消除上岸卡脚；重做走墙动作与多人同步走墙/右键吹风

- **分支及基线提交**：`D:\Chatgpt_Gemini`，分支 `main`，基线 `cd36434` → `911eee9`（当时未推送，随下一条一并推送）。
- **本次目标与涉及文件**：`quicksilver/Quicksilver.java`、`QuicksilverNet.java`、`QuicksilverVortex.java`、`quicksilver/client/{QuicksilverClient,QuicksilverAnim,QuicksilverPhotonVfx,QuicksilverPowersClient}.java`、`assets/xgeneration/player_animation/quicksilver.json`、`QuicksilverBehaviorCheck.java`。
  - **水面**：`Quicksilver.waterSkimY` 返回水面 `y + 0.96`，AABB 碰岸时抬到 `y + 1.0`，仍碰撞则返回 NaN；客户端 `QuicksilverClient.onPlayerTick` 仅 END 阶段且 `isSprinting() || moved > 0.10` 才贴水并视为着地；服务端 `EnergyState` 新增 `lastX/lastZ/moved/hasLast` 同样门控，静止站水面不再生效，并消除上岸卡脚。
  - **走墙动作**：新增动画片段 `quicksilver_wall_run`（0.36s 循环、不覆盖头部），`QuicksilverAnim.State.WALL_RUN`，走墙时 `transition(WALL_RUN, 4, 1.75f)`；`adjustPart` 仅对 head/torso 做小幅倾斜补偿。
  - **多人同步**：`QuicksilverNet.VERSION = "2"`，新增 C2S msg8 `WallSync(running, face)` 与 S2C msg9 `StateSync(uuid, flags, face)`（bit0 右键臂旋风、bit1 走墙）；`QuicksilverVortex` 新增 `WALL_RUNS` 与 `setWallRun/onStartTracking` 每 10 刻广播；`QuicksilverPowersClient` 新增 `REMOTE_ARM_VORTEX` / `REMOTE_WALL_RUN` 支持远端状态；`QuicksilverPhotonVfx` 的 `CONE_BEAMS` / `WALL_BEAMS` 改为按实体 id 分池，走墙风带与右键双龙卷对他人可见。
- **验证命令、实际结果、未测项目**：
  - `.\gradlew.bat --no-daemon --offline "-Dnet.minecraftforge.gradle.check.certs=false" compileJava processResources`（及 `compileTestJava`）-> `BUILD SUCCESSFUL`。
  - `QuicksilverBehaviorCheck` -> `PASS`（含 11 段解锁头部动作与走墙片段检查）。
  - **未测项目**：水面踏水/上岸、走墙姿态与多人视角同步、他人视角右键吹风均为委托人进游戏自行验证，未记录实机结论。
- **待处理事项、是否可合并、关联 PR**：无。

## 2026-12-25（北京时间） / @OTtysr / 工具 Gemini · 合并远端主线（0c44b79）与快银完整重做，推送 `main` 并打包 `1.0.0-alpha.30`

- **分支及基线提交**：独立工作区 `D:\Chatgpt_Gemini\.worktrees\merge-quicksilver-remote`，分支 `codex/OTtysr/merge-quicksilver-remote`，无冲突合入 `origin/main`（`0c44b79`，`@twelverusuo-liang` 冰人技能交互/凝聚特效与角色设备逻辑更新），基线涵盖快银完整迭代提交至 `f04b73a`。
- **本次目标与涉及文件**：
  - **快银模块完整重做**：`src/main/java/dev/xgeneration/quicksilver/{Quicksilver,QuicksilverNet,QuicksilverStrike,QuicksilverVortex,QuicksilverBulletTime}.java`、`quicksilver/client/{QuicksilverClient,QuicksilverAnim,QuicksilverAfterimageFx,QuicksilverStrikeClient,QuicksilverPowersClient,QuicksilverPhotonVfx}.java`、`src/test/java/dev/xgeneration/quicksilver/QuicksilverBehaviorCheck.java`、Blockbench 工程与动画 `art/characters/quicksilver/Quicksilver-Animations.bbmodel` / `player_animation/quicksilver.json`、5 组定制 OGG 音效 `sounds/quicksilver/*.ogg` 与 `sounds.json`、体积云/气流贴图 `textures/vfx/quicksilver_*.png`、3 枚 16×16 技能图标 `textures/gui/quicksilver/*.png`、`data/xgeneration/palladium/powers/quicksilver.json` 及中英文语言条目。
  - **功能覆盖**：1 技能开关神速力 + 6 档调速、2 档+水上跑与贴墙跑、蹲下+空格起跑蓄力爆发、左键 6 段实体连击（无原版横扫/暴击/白烟粒子 + 命中前后 ±0.5 秒预测无敌）、右键闪电侠式双手双长龙卷风（14.5 格，镜头对齐）、2 技能绕圈随挡位放大龙卷风（持续风切伤害，不卷方块）、3 技能 28 格动态子弹时间（平滑淡入淡出，不耗能）、竖排能量条紧贴技能栏 + 6 格闪电挡位灯外置（移除多余蓄力/连击条）。
  - **升版与发版记录**：`build.gradle` 升至 `1.0.0-alpha.30`，同步更新 `releases/SHA256SUMS.txt`、`CHANGELOG.md`、`HANDOFF.md` 与本记录；正式包归档至 `D:\Chatgpt_Gemini\releases\X-Generation-1.0.0-alpha.30.jar`。
- **验证命令、实际结果、未测项目**：
  - `.\gradlew.bat --no-daemon --offline "-Dnet.minecraftforge.gradle.check.certs=false" compileJava compileTestJava verifyProductionRefmap jar` -> `BUILD SUCCESSFUL in 59s`（含 `:reobfJar`）。
  - `QuicksilverBehaviorCheck` -> `PASS`（6 档速、左键 6 段连击、±0.5 秒命中预测无敌/过期补结算、龙卷风挡位缩放与持续伤害、子弹时间动态减速、10 段解锁头部动作、5 组 OGG 与 3 枚技能图标全校验通过）。
  - 产物 `X-Generation-1.0.0-alpha.30.jar`：`6538612` 字节，SHA-256 `c6f90229d2af4308a490a85d7eab1a1fe0273146fb3059a0fcbaded72ed5b3d6`。
  - **未测项目**：合并 `0c44b79` 后的最终 `alpha.30` 包尚未同包进游戏联调；快银左键 ±0.5 秒无敌与精简 HUD 尚待实机复测；Oculus 光影、多人同步与旧档迁移待测。
- **待处理事项、是否可合并、关联 PR**：经委托人明确指令推送 `origin/codex/OTtysr/merge-quicksilver-remote`、`origin/main` 与标签 `v1.0.0-alpha.30`，并发布 GitHub Release `v1.0.0-alpha.30`。

## 2026-12-25（北京时间） / @OTtysr / 工具 Gemini · 合并远端太阳黑子重做与角色更新（54a5aaf）及本地最新快银并推送主线

- **分支及基线提交**：独立工作区 `D:\Chatgpt_Gemini\.worktrees\merge-quicksilver-remote`，分支 `codex/OTtysr/merge-quicksilver-remote`，以远端 `@twelverusuo-liang` 最新分支 `origin/codex/twelverusuo-liang/local-project-update`（`54a5aaf`）为基底，合入 `origin/main`（`3f29837`），并迁入本机 `D:\Chatgpt_Gemini` 最新快银与精简改动（原 `D:\Chatgpt_Gemini` 及 `deadpool-frame` 工作区保持未动）。
- **本次目标与涉及文件**：
  - **太阳黑子以对方远端版本为准**：完整保留 `54a5aaf`（含 `a13ef5d` 太阳黑子重做、万磁王战衣/披风/能力、金刚狼 5 套战衣、镭射眼光束、冰人战斗与战衣头部覆盖 `skin_covering_helmets`）。
  - **合入本地最新快银（Quicksilver）**：`src/main/java/dev/xgeneration/quicksilver/{Quicksilver,QuicksilverNet,QuicksilverStrike}.java`、`quicksilver/client/{QuicksilverClient,QuicksilverAfterimageFx,QuicksilverStrikeClient}.java`，对应贴图（`quicksilver_ghost.png`、`quicksilver_gears.png`、`quicksilver_white_beam.png`、`textures/armor/quicksilver.png`）、模型（`rig/quicksilver.json`、`tools/quicksilver_rig.py`）、能力与掉落（`powers/quicksilver.json`、`loot_tables/entities/quicksilver.json`）、语言条目及基因/创造栏/生物渲染接入（同步将 `angel` 与 `quicksilver` 纳入 `Genetics.PROFILES` / `CREATIVE_SAMPLE_POWERS` / `x_gene.json`、`GeneSurvey.Lineage.ANGEL`）。
  - **同步移除秘客与凤凰五使徒**：清理 `magik/`、`phoenixfive/` 与对应资源/工具/Mixin，新增 `AbilityKeyGuardMixin` 与 `CyclopsClassicSuitClient`（保留镭射眼经典战衣），在 `RetiredCharacters` 中保留万磁王与快银可用并忽略旧存档移除 ID；天使蓄力风带贴图独立保留为 `textures/vfx/angel_wind_ribbon.png`。
- **验证命令、实际结果、未测项目**：
  - `.\gradlew.bat --no-daemon "-Dnet.minecraftforge.gradle.check.certs=false" compileJava compileTestJava jar`（JDK 17） -> `BUILD SUCCESSFUL in 1m 48s`（含 `:verifyProductionRefmap` 与 `:reobfJar`）。
  - **未测项目**：合并后同包实机联调（快银 + 对方新版太阳黑子 + 万磁王/天使/暴风女同包运行）、Oculus 光影、多人同步与旧存档迁移均待实测。
- **待处理事项、是否可合并、关联 PR**：按委托人指令直接推送至 `origin/codex/OTtysr/merge-quicksilver-remote` 及 `origin/main`。

## 2026-12-23（北京时间） / @OTtysr / 工具 豆包 · 同步天使与万磁王恢复的主线文档（仅文档）

- **分支及基线提交**：独立工作区 `D:\Chatgpt_Gemini\.worktrees\angel-docs`，分支 `codex/OTtysr/angel-docs`，基线 `75def0d`（`origin/main`）。
- **本次目标与涉及文件**：上一次天使整合（`75def0d`）只更新了个人记录与 `docs/angel-*.md`，`HANDOFF.md`、`README.md`、`CHANGELOG.md`、`docs/项目架构.md`、`使用说明.md` 仍停在 alpha.29 之前、没有天使。补写天使（飞行引擎、白羽挂件、白翼战斗、3 项技能、获取现状）与万磁王恢复（`7192888`）的主线记录，更新 `README.md` 版本号为 `1.0.0-alpha.29` 并加入天使与万磁王角色条目；只改 Markdown，不改代码、版号与发布包。
- **验证**：仅文档改动，未构建、未启动游戏；已对照 `origin/main` 的提交历史（`d41d88a`、`0faaad9`、`ab6be5d`、`ebaf566`、`78eac40`、`7192888`、`75def0d`）与源码（`angel.json`、`FlightProfile`、`AngelCombat`、`Genetics` / `GeneSurvey`）。
- **待处理事项 / 是否可合并**：天使生存获取路径未接入——`main` 的 `GeneSurvey.Lineage` 没有 `ANGEL`、`Genetics.PROFILES` 没有 `angel`（原工作区 `codex/OTtysr/aero-flight-engine` 的未提交改动里有这两处，但未随 `75def0d` 合入）；本轮未推送、未合入 `main`。

## 2026-12-23（北京时间） / @OTtysr / 工具 Gemini · 接手天使战斗更新并完成多轮实机调优（水平翼击、高速撞击、1 秒待飞与 3 项技能键）

- **分支及基线提交**：独立工作区 `D:\Chatgpt_Gemini\.worktrees\angel-handoff-takeover`，分支 `codex/OTtysr/angel-handoff-takeover`，基线 `ebaf566`（关联 [草稿 PR #10](https://github.com/OTtysr/X-Generation/pull/10)）。原工作区 `D:\Chatgpt_Gemini`（`codex/OTtysr/aero-flight-engine`）与 `main`（`f437294`）保持未动。
- **本次目标与涉及文件**：接手前一 AI 耗尽 token 前留下的未提交天使战斗改动，修复全部 6 处遗留缺陷并结合多轮 `runClient` 实机试玩反馈完成玩法、动作、特效与技能键扩展：
  - `src/main/java/dev/xgeneration/angel/AngelCombat.java`、`AngelCombatNetwork.java`、`AngelDashMotion.java`、`AngelCarry.java`（新增）：
    - 修复地面重击服务端校验与原版挖掘/方块交互兼容（仅空手且非方块挖掘/地面方块交互时接管战斗键）；
    - 放宽空中右键冲刺触发条件至任意浮空状态（轻点 `11.0` 格、蓄满 `16` 刻 `22.5` 格，擦地防误取消）；
    - 新增高速飞行撞击伤害（`>= 0.72` 格/刻，`3.0..14.0` 随速度递进伤害，14 刻单目标冷却，排除被抓携目标）及**碰撞前后 ±0.5 秒（10 刻）单体预测无敌**：高速飞向目标或空中冲刺预测 0.5 秒内会撞到该生物时，先暂存仅来自该生物的伤害，撞上则清空暂存并再给 0.5 秒对该生物免疫，未撞上则在 0.5 秒后补结算给玩家；
    - 新增 3 项 Palladium 能力栏技能服务端逻辑：**合翼防御**（`wing_guard`，正面 110° 减伤 72% + 正面投射物格挡/弹开）、**振翅掀风**（`wing_gust`，延至第 10 刻振翅前扇帧触发，吹飞前方 7.0 格 / 85° 扇区内全部可移动实体并灭火）、**抓人携飞**（`aerial_carry`，抓取 3.5 格内非 Boss 生物至双手前，失重、禁止攻击天使、高速松手前甩；同步 `CarryLink` 报文）；按反馈移除 `raptor_flare`。
  - `src/main/java/dev/xgeneration/angel/client/AngelCombatClient.java`、`AngelCarryClient.java`（新增）、`AngelHeldInput.java`、`AngelCombatVfx.java`（新增）、`AngelCombatPhotonFx.java`：
    - 修复 `AngelHeldInput` 重击冷却、按住不连发、冲刺后防着地误触与开界面取消；
    - 新增 `AngelCarryClient` 客户端逐帧贴手位置同步消除高速飞行拖尾延迟；
    - 按实机反馈移除左键与地面右键多余特效，改由 `AngelCombatVfx` 仅在空中蓄力（`DASH_CHARGE`）期间绘制 3 条流线型 3D 螺旋风带（避开第一人称准星、Oculus 安全），并重建全部 6 个 `.fx` 压缩 NBT 修复损坏键名。
  - `src/main/java/dev/xgeneration/flight/client/FlightClientState.java`、`FlightHudOverlay.java`、`AngelCombatBodyPose.java`、`AngelWingCombatOverlay.java` & `src/main/resources/assets/xgeneration/animations/angel/angel_attacks.animation.json`：
    - 新增被动缓落（免摔伤）与落地 1 秒（20 刻）**待飞**状态（`待飞 · 按 空格 瞬时起飞`，跳过起飞前摇直接带初速起飞）；
    - 修复 `HEAVY_SLASH` 身体姿势反向拦截、右翼镜像错误及第 6 刻权重硬切；将 4 段左键轻击与 `wing_heavy` 重制为水平前后横挥；合入外部精修的 `wing_guard` 合翼防御动画（34 骨、`0.4s`、左右镜像误差 `0.0`），并补齐防御/抓人双臂姿势。
  - `src/main/resources/data/xgeneration/palladium/powers/angel.json`、`lang/{zh_cn,en_us}.json`、`src/test/java/dev/xgeneration/angel/AngelHeavyInputCheck.java`、`src/test/java/dev/xgeneration/flight/client/AngelHeldOverlayRegression.java`、`docs/angel-wing-combat.md`、本记录（未改 `HANDOFF.md`、`build.gradle` 或主线）。
- **验证命令、实际结果、未测项目**：
  - Python 校验 `angel_attacks.animation.json` 的 `wing_guard`：`animation_length=0.4`、34 骨、左右 `[x, -y, -z]` 镜像最大误差 `0.0`（`left_shoulder=[5.0, 15.0, 35.0]`、`left_inner=[-9.414, 62.11, -10.6129]`、`left_outer=[14.5193, -27.0255, -89.9292]`）。
  - `.\gradlew.bat --no-daemon --offline "-Dnet.minecraftforge.gradle.check.certs=false" compileJava compileTestJava jar`（JDK 17） -> `BUILD SUCCESSFUL in 16s`。
  - `java -cp "build\classes\java\main;build\classes\java\test" dev.xgeneration.angel.AngelHeavyInputCheck` -> `PASS ground heavy edge, held no-repeat, cooldown, menu cancel, airborne charge preserved, light repeated`。
  - `java -cp "build\classes\java\main;build\classes\java\test;<gson>;<joml>" dev.xgeneration.flight.client.AngelHeldOverlayRegression` -> `PASS 7 ground+7 air alternating buffets, heavy slash, 6 dive entries (3 hits/3 misses), release, bit-identical base locomotion and offscreen same-age re-entry`。
  - 已多轮启动本地开发 `runClient` 由委托人实机验收水平翼击、挖掘交互恢复、蓄力风带、高速撞击、待飞与技能键流程；**未测项目**：新版 `wing_guard` 合翼防御动画尚未实机截图确认，Oculus 光影下实机效果、多人联机同步与大天使/非天使隔离待测。
- **待处理事项、是否可合并、关联 PR**：所有修改保留在 `D:\Chatgpt_Gemini\.worktrees\angel-handoff-takeover` 本地工作树中，**尚未提交、未推送远端、未替换 Prism 整合包**；待委托人实机确认新版 `wing_guard` 后决定是否提交推送至 `codex/OTtysr/angel-handoff-takeover`（更新 [草稿 PR #10](https://github.com/OTtysr/X-Generation/pull/10)）。

## 2026-12-23（北京时间） / @OTtysr / 工具 DeepSeek Harness（WorkBuddy） · 天使：接手未提交原型及修复登录时注册通道

- **身份和交接**：经本次委托人确认由 `@OTtysr` 接续，只推送本人任务分支、开草稿 PR。原 `D:\Chatgpt_Gemini` 的 `codex/OTtysr/aero-flight-engine` 及未提交文件原地保留。独立工作区为本目录；本次的 `codex/OTtysr/angel-handoff-takeover` 从 `main` 基线 `f437294` 建立，先以 `d41d88a` 保全新文件/修改，导入 `0faaad9` 保全当时的启动初始化，再由 `a806b7c` 成为清晰对比基线；**不是已合并、已发布或已验收的天使 WIP**。此前实际开发分支和最新试玩失败记录均在仓库外；`docs/angel-wing-combat.md` 的旧描述未代表当前验收结果。
- **目标与本次修订**：在真实 Forge 客户端中，旧候选副本在玩家登录时从 `FlightTestAccess.onPlayerLoggedIn` 延迟初始化 `FlightNetwork`，`NetworkRegistry.createInstance` 报 `Registration of impl channels is locked`，进入存档失败。在 `XGeneration` 模组构造阶段显式初始化 `AeroFlightEngine`（依次建立 `aero_flight` v2 的三个子通道）和 `angel_combat` v2 的四个子通道，再继续原生注册。补上解释注释与同步入口。**不改**旧 WIP 报文格式、玩家位置、飞行物理或伤害；本次不提供能力修复或适配补丁。补丁后 `native-boot-checkpoint` 客户端已进入隔离世界（世界名 `XG-Angel-Combat-QA-014333603`），没有重现通道锁定崩溃；该轮没有可读取的有效按键/效果截图，**不构成战斗或视觉验收通过**。
- **文件**：`src/main/java/dev/xgeneration/XGeneration.java`（现有原型的四项初始化移入构造期，代码行为集合不变）、`src/main/java/dev/xgeneration/flight/AeroFlightEngine.java`（同步入口与调用时机约束）；本记录。正式游戏源码相对基线共 72 个已有/新增路径，包括原型的 `angel/`、`flight/`、客户端 Mixin、动画、贴图、语言与基因标签。未改主线、版本、`HANDOFF.md` 或其他作者记录，未提交 `.minecraft`、私人存档、缓存或测试探针。
- **验证与边界**：独立工作树的离线 `.\gradlew.bat --no-daemon --offline --build-cache build -x test` -> `BUILD SUCCESSFUL`；项目自带 `test NO-SOURCE` 不等同行为测试。单独编译并运行的离线断言：`DashBudget` 三向输入、0/12/24/60 刻后有效范围（4.5/13.5/22.5/22.5 格）和投影碰撞包络确认通过；`AngelHeldOverlayRegression` 的 7 地面+7 空中翼击、收招、基础位姿不变和同年龄离屏回入通过。`AngelAirborneGaitRegression` 在纯离线 VTable 环境缺 Bootstrap 初始化，未据此声称通过；`FlightProfileReuseRegression` 在独立构造的注册表环境缺 Forge 网络事件环境，未据此声称通过。运行环境 `AngelNative` 类引用不匹配和探针问题均不计作游戏结论。
- **未测/下一步**：真实玩家使用默认或改键鼠标完成第一人称、第三人称翼击，清楚可见的 4 种 Photon 风效，松开右键沿准星前/上/下冲刺以及首次碰撞位置，需在干净的原生验证流程中独立签收。未测多人观察、大天使/非天使隔离、重连与旧档、光影整体兼容。当前结论只关闭“进入存档时注册通道的阻断”；**不可将 WIP 作为整合或正式发布包**，待游戏行为验收再决定整合。原桥接/离线测试文件仅留 `artifacts/OTtysr/angel-handoff-takeover` 与技术交接，不进发布包。未推 main，未发布版本。
- **关联分支**：`codex/OTtysr/angel-handoff-takeover`（[草稿 PR #10](https://github.com/OTtysr/X-Generation/pull/10)，非发布整合）。
- **后续真实客户端启动**：经委托人要求，在本任务 `artifacts/OTtysr/angel-handoff-takeover/run-workspace` 按该项目标准 Forge 开发配置启动 `runClient`。客户端资源重载、Palladium 能力及玩法内容加载后保持运行，窗口标题 `Minecraft* Forge 1.20.1`，无新增崩溃记录。此为本地开发客户端启动结果，不是另一次战斗试玩，也未安装到原 Prism 整合包。该运行目录的 `run` 只用于开发/临时存档，不属于提交。

## 2026-12-21（北京时间） / @OTtysr / 工具 Gemini · 修复 ETF 取消 renderHand 导致第三人称动作泄漏及飞行姿势覆盖
- **分支及基线提交**：独立工作区 `D:\Chatgpt_Gemini\.worktrees\merge-sunspot-juggernaut`，分支 `codex/OTtysr/fix-sunspot-etf-hand-scope`，基线 `0644501`（`origin/main`）。
- **根因**：
  1. Prism 实例启用 Entity Texture Features (`entity_texture_features-7.2.8`, `skinFeaturesEnabled: true`)，日志 `22:26:05.289` 确认 `MinMin_Moyer` 触发 ETF 皮肤特性。`MixinPlayerEntityRenderer.etf$redirectNicely` 在 `PlayerRenderer.renderHand` 的 `PlayerModel.setupAnim` 之后直接 `ci.cancel()`，跳过了原 `WolverineHandMixin` 位于 `ModelPart.render` / `TAIL` 的 `WolverineHandRenderScope.end()`，导致 `WolverineHandRenderScope.active()` 永久卡在 `true`，短路 `SolarCombatClient.applyModelPose`、`SolarFireClient.applySprayPose`（并波及冰人/金刚狼/野兽动作）。
  2. `ColossusProportionsMixin` 在 `PlayerModel.setupAnim` 的 `@At("TAIL")` 早于 `player-animation-lib` 的 `PlayerModelMixin` 执行，而 `SunspotFlightPose.Limbs.get3DTransform` 未避让 `SolarCombatClient.actionActive(player)`，导致飞行/悬停时覆盖 `X/C/V/G` 技能姿势。
- **涉及文件**：
  - 新增 `src/main/java/dev/xgeneration/mixin/HandRenderScopeMixin.java`（`@Mixin(value = PlayerRenderer.class, priority = 2000)`）：仅包裹 `renderHand` 的 `PlayerModel.setupAnim` 前后，并在 `PlayerRenderer.render` `@At("HEAD")` 调用 `reset()` 兜底。
  - `src/main/java/dev/xgeneration/feral/WolverineHandRenderScope.java`：新增 `reset()`。
  - `src/main/java/dev/xgeneration/mixin/WolverineHandMixin.java`：移除原本位于 `HEAD` / `ModelPart.render` / `TAIL` 的 `begin()`/`end()`。
  - `src/main/java/dev/xgeneration/sunspot/SunspotFlightPose.java`：`Limbs.get3DTransform` 避让 `SolarCombatClient.actionActive(player)`。
  - `src/main/resources/xgeneration.mixins.json`、`src/main/resources/xgeneration.refmap.json`：登记 `HandRenderScopeMixin` 及其 `mappings` / `data.searge` SRG 映射（`m_7392_`、`m_117775_`、`m_6973_`）。
- **验证命令与实际结果**：
  - `.\gradlew.bat --offline build -x test`（JDK 17） -> `BUILD SUCCESSFUL in 23s`
  - `tools/check-sunspot-flight-package.ps1` -> `PASS`（保留既有 QA 类提示）
  - 校验包内 `xgeneration.mixins.json`（20 个客户端 Mixin）、`xgeneration.refmap.json`（34 条映射）及 `HandRenderScopeMixin.class` 均正常。
  - 候选 JAR：`build/libs/x-generation-forge-1.20.1-1.0.0-alpha.28.jar`，SHA-256：`CD6D3801A48B5EC452705A20ECD1CAE4F85FA77FB70DA0D275067FD449CF15CC`。
- **未测项目**：尚未启动游戏实机验证新包（含 ETF 皮肤下的地面/飞行第三人称 `X/C/V/G` 与喷火动作、冰人/金刚狼/野兽动作恢复、联机与 `Oculus` 光影开启状态）。
- **附注（未改动）**：ETF 在 `setupAnim` 后取消 `renderHand` 仍会跳过 `WolverineHandMixin` 第一人称后续挂钩（掌心采样、西装/凤凰袖套与狼爪），如需第一人称兼容再单独处理。
- **待处理事项 / 是否可合并**：按委托人指令升版至 `1.0.0-alpha.29` 并发布 GitHub 预发布版 `v1.0.0-alpha.29`（保留旧撤下标签 `9b082e1` 未强推）；`X-Generation-1.0.0-alpha.29.jar`（`5788241` 字节）SHA-256：`39fa1d6187bc4e32d145004edebe46e172928e158aaae10d0285856d0e3b77f5`；通过 [PR #8](https://github.com/OTtysr/X-Generation/pull/8) 合入 `main`。

## 2026-12-21（北京时间） / @OTtysr / 工具 Gemini · 合并远端主线（alpha.28/Embeddium）、PR #7（暴风女改版）、太阳黑子与红坦克
- **分支及基线提交**：独立工作区 `D:\Chatgpt_Gemini\.worktrees\merge-sunspot-juggernaut`，分支 `codex/OTtysr/merge-sunspot-juggernaut`；先基于 `origin/main`（`c9aaac9`）提交本端 `d2e7b09`（太阳黑子、西装、红坦克），再 `git merge --no-ff` 合入 `@twelverusuo-liang` 的草稿 **PR #7**（`origin/codex/twelverusuo-liang/storm-combat-level-one`，`e408ada`）。原工作区 `D:\Chatgpt_Gemini`（`codex/OTtysr/sunspot-form`，`6627a76` + 未提交改动）保持完整未动作为备份。
- **合并范围**：
  1. **远端主线（`origin/main` `c9aaac9`）**：冰人（Iceman）、幻影猫（Shadowcat）、化石线索与战衣，以及 `alpha.28` / Embeddium 原版云轻量暴风女更新。
  2. **PR #7（`e408ada`，暴风女采用对方版本）**：扩展暴风女气象战斗、飞行与云电成长、合金熔炉岩浆加注（`AlloyLava`）、冰人冰拳冲刺同步与 README 图鉴。
  3. **太阳黑子与西装（`D:\Chatgpt_Gemini`）**：`dev/xgeneration/sunspot/`（吸光暗域线性变暗 + 通用模组光源 + 无闪熄灭交接、怪力重拳/擒抱压拳、陨星砸地、甩手拉弧、掌中黑日/元气弹、纯方块直臂动作）、`SunspotBlocks`、`SunspotLightDimMixin`（含 `m_284436_` SRG refmap）、`SunspotFlightPoseMixin`、`SunspotVectorFlightMixin`、`client/PlayerHalo`、`clothing/BusinessSuit*`、`sunspot.json` 与 `x_gene.json`（`xgeneration:sunspot`）。
  4. **红坦克（`D:\Chatgpt_Gemini`）**：`dev/xgeneration/hulk/`、`gamma.json`、`hulk.geo.json`、`hulk.animation.json`、`hulk_body.png` 与 `juggernaut_{icon,charge,grab,roar,slam}.png`（并在 `XGeneration.java` 注册 `Hulk.init(bus)`）。
- **冲突处理**：
  - `origin/main` 阶段：三方合并 `XGeneration.java`、`ColossusSkin.java`、`ColossusSkinMixin.java`、`WolverineHandMixin.java`、`FeralClient.java`、`xgeneration.mixins.json`、`xgeneration.refmap.json`、`x_gene.json`、`lang/{zh_cn,en_us}.json`，保留 `ColossusProportionsMixin.java`；未带入 `MagikControls.java` 及 `.mixin.out/`、`logs/`、`mods/`。
  - PR #7 阶段：`StormFlightLayer.java` 直接采用对方版本；`FeralClient.java` 自动合并；`WolverineHandMixin.java` 保留对方 `firstPersonClaws(..., light, ...)` 新参数与本端 `capturePalm` / `BusinessSuitClient.sleeve`；`xgeneration.refmap.json` 保留对方 `StormNativeCloudFogMixin` 新增 4 项与本端 3 个 `Sunspot*` Mixin；`lang/{zh_cn,en_us}.json` 三方合入（各 936 键，零冲突）。
- **验证命令与实际结果**：
  - `.\gradlew.bat --offline build -x test`（JDK 17） -> `BUILD SUCCESSFUL in 57s`
  - `tools/check-sunspot-flight-package.ps1` -> `PASS`（保留既有 QA 类提示）
  - 最终合并包：`build/libs/x-generation-forge-1.20.1-1.0.0-alpha.28.jar`，SHA-256：`8E4C2C34CBBD52E746034D45B7BF74F2398CB206DB269FB6CA481D08CF062E7A`
  - 7 份关键 JSON 校验通过；JAR 内确认含 `StormConductiveRain`、`StormCycloneDrill`、`StormLevelTwoWeatherFx`、`AlloyLava`、冰人、幻影猫、太阳黑子（含 `SunspotDimming` / `SunspotLightDimMixin` / `SolarMiniSun`）、西装与红坦克全部核心类与资源，无 `SolarLock`/`SolarCushion` 残留。
- **未测项目**：四方合并包尚未部署或启动游戏实机联调（暴风女改版、冰人/幻影猫/太阳黑子/红坦克同包兼容、红坦克模型与技能、熔炉岩浆加注、多人同步、Oculus 光影与 Starlight 兼容均待测）。
- **待处理事项 / 是否可合并**：已在隔离分支本地完成合并提交，**未推送远端、未改动 `main`、未替换任何游戏实例**。待委托人确认是否推送/发起 PR、合入 `main` 或部署到测试实例试玩。

## 2026-12-17 · alpha.27 预发布

- @OTtysr / ChatGPT / `codex/OTtysr/alpha27-audit` / 基线 `aa07c8f`。沿用已核对的整合包，更新说明与 releases/SHA256SUMS.txt。标签 `v1.0.0-alpha.27`，保留 alpha.26。校验版本、归档完整性及野兽和秘客能力资源。联机、光影及旧档迁移待测。

## 2026-12-17 · alpha.27 整合核对

- @OTtysr / ChatGPT / `codex/OTtysr/alpha27-audit` / 基线 `e383fad`。核对 @twelverusuo-liang 的 `0ab01d0` 与 @OTtysr 的 `1929a3d`。以 `c0d19d1` 做三方比较，检查五个共享 JSON 的键值和集合增删，复核注册、分析、凤凰测试及构建配置。保留原合并提交。
- 更新 build.gradle、mods.toml、README、HANDOFF 和 CHANGELOG。JDK 17 执行 `gradlew.bat --offline build` 成功。候选包保留 GitHub alpha.26 的全部文件路径，野兽及野性目录内容一致。与本地合并包逐项比较，仅 MANIFEST.MF 和 mods.toml 不同，包内 JSON 均可解析。
- 本地候选 `artifacts/chatgpt/alpha27-audit/X-Generation-1.0.0-alpha.27.jar`，SHA-256 `2ef5ab8df0fdc82c535ff00dc56084c2c25882e2944d2badc5d79a426f4936f7`。未发布，无 PR。未做同包实机、多人、光影和旧档测试。

## 2026-12-17（北京时间） / @OTtysr / 工具 Gemini · 合并 @twelverusuo-liang 野兽进化与秘客 Better Combat / 3D 特效至 main
- **分支及基线提交**：`codex/OTtysr/magik-vfx-anim-fix`（`1929a3d`，基于 `8cbb55a`）与 `origin/codex/twelverusuo-liang/beast-feral-combat`（`0ab01d0` / `v1.0.0-alpha.26`）合并入 `main`（原基线 `c0d19d1`，合并提交 `25f934f`）。
- **本次目标和涉及文件**：
  1. **合入 `@twelverusuo-liang` 最新更新**：野兽进化（人形/灰形态、战衣与手部/毛发细节）、野性战斗反馈、钢力士/镭射眼战衣适配、实验室分析优化与 `README.md` 预览图。
  2. **合入秘客实装及本次修复与特效重做**：
     - 修复地狱恶魔（技能 3 抓取恶魔、技能 2 传送门范围恶魔）在和平模式下第 1 tick 自动消失（覆写 `shouldDespawnInPeaceful` / `checkDespawn` / `removeWhenFarAway`）及传门后左键点击被吞导致无法召唤范围恶魔的问题；
     - 优化传送门落点：穿门后沿出口朝向前移 `1.55` 格（自动避障回退，超出 `1.15` 格触发半径）并将防回传冷却提至 `18` tick，解决反复被吸回的问题；
     - 重做光影安全的 3D 贴图 + Photon 特效（`MagikVfx.java`、`MagikPhotonFx.java`、`magik_slash.png`、`magik_portal.png`、`magik_rune.png`）：修复 `MultiBufferSource` 批次混用、关闭 Photon 泛光以兼容 Oculus 不白屏、改为单层统一 3D 弧形剑气（巨剑蓄力改为纵向 3D 竖劈新月）；
     - **仅秘客两把灵魂武器专属接入 Better Combat**：新增 `data/xgeneration/weapon_attributes/{magik_greatsword,magik_longsword}.json`（分别继承 `bettercombat:claymore` 与 `bettercombat:sword`），给两把剑补齐 `MagikSwordItem` 攻伤/攻速属性；检测到 `bettercombat` 时放行原生左键攻击与持剑待机、蓄力保持原生姿势，释放/突刺/连斩直接调用 Better Combat 内置动作（`two_handed_slam` / `one_handed_stab` / `one_handed_slash_horizontal_*`），并声明 `playeranimator`（客户端）与 `bettercombat`（软依赖）。
  3. **冲突处理**：`XGeneration.java`、`bypasses_cooldown.json`、`x_gene.json`、`lang/{en_us,zh_cn}.json` 合并保留双方条目；`xgeneration.mixins.json` 保留 `MagikGripAbilityMixin` 且尊重对方移除的 `BeastClimbMixin`。
- **验证命令、实际结果、未测项目**：
  - `.\gradlew.bat --offline build -x test`（JDK 17）在合并后的 `main` 全量编译打包通过；生成 `x-generation-forge-1.20.1-1.0.0-alpha.26.jar`（SHA-256：`9341E02E2711E36DFC6921A45C676F12BD21F153294C97506CEBE1E37032E870`）；
  - 秘客 Better Combat 与 3D 特效已在用户 80 模组 PrismLauncher Oculus 光影整合包中多轮实机调测；**未测项**：合并后野兽进化 + 秘客同包实机联调、多人联机同步与旧存档迁移。
- **待处理事项、是否可合并、关联 PR**：已按委托人授权合并至 `main` 并推送至 `origin/main` 与 `origin/codex/OTtysr/magik-vfx-anim-fix`。

## 2026-12-16 / ChatGPT · 秘客动画与独立恶魔
- 继续 `codex/OTtysr/magik-playable` 的 `71a376b`，未修改主线或正式实例。
- 独立恶魔模型、Glow 图层和三个动作由专用渲染器播放；服务端同步追踪、抓取、范围攻击状态。秘客双视角通过同一批动作事件驱动，普通攻击与抓取/砸地命中延到动作落点。文件与编辑入口见美术交接。
- 独立单人回归 30/30 通过：验证恶魔渲染注册、抓取姿态同步、全部玩家动作事件、双视角实际驱动及原技能回归。未测联机、光影或正式存档。测试包 `artifacts/chatgpt/magik-animations/X-Generation-alpha.25-magik-animations-test.jar`。 SHA-256: `263E1EDE5598821F273DFD7E7BA6595705F87E6D10BF50140FC1AF637229ECEC`。


## 2026-12-16 / ChatGPT · 可玩的秘客
- 分支：`codex/OTtysr/magik-playable`，起点 `104a079`；保留凤凰修订、六个旧角色退役与裁缝台下线。未合入主线、未安装正式实例。
- 秘客进入 X 基因标签及化石抽样，通过原基因编辑器流程获取。双剑循环、持续普通攻击和右键蓄力、仅施法者可用的双向门、两种恶魔、吸收护盾和 12 秒变身都由服务端结算。实现和默认数值见 `art/characters/magik/HANDOFF.md`。
- 长剑使用用户手改的版本，巨剑使用选定的平面黑纹版；未复用被拒绝的凸纹或不对称护手。银护臂、黑甲与角为额外渲染，不占护甲格。原始艺术文件保存于共享目录。
- 验证：JDK 17 离线构建通过，独立 Forge 单人 `-PmagikQA` 24/24 通过，包括持按扫击、吸收值与衰减、满蓄气刃半伤和传送门重置、传送落点及左键范围恶魔、长剑真伤/无目标只冲刺、抓取逃脱、恶魔时长与两端重置、两把 OBJ 烘焙。实机查看长剑及银护臂、黑甲和头角。未测联机、光影、实装整合包或正式存档。测试包：`artifacts/chatgpt/magik-playable/X-Generation-alpha.25-magik-test.jar`。


## 2026-12-16 / ChatGPT · 移除裁缝台
- 分支：`codex/OTtysr/remove-tailoring-table`，起点 `a6f8db7`；保留凤凰翅膀、激光和既有角色调整。
- 取消裁缝台的方块、物品和菜单注册，移除衣柜界面及专用布料/颜料，恢复 37 个该试验分支曾移出的原有配方。原 Blockbench 和贴图留在 `art/tailoring/`，旧实验版本仍可从对应旧分支找回。
- 兼容范围只处理该裁缝台的缺失 ID，不屏蔽其他模组/方块；旧存档请先备份。未修改正式实例，未合入主分支。
- 验证：JDK 17 离线构建，独立单人回归 25/25 通过，含裁缝台注销、配方恢复、凤凰融合和激光跟随。包内 37 个配方逐项与原版核对一致。未测试旧裁缝台存档的加载。测试包：`artifacts/chatgpt/remove-tailoring-table/X-Generation-alpha.25-no-tailoring-table.jar`；SHA-256：`1C23C02E9DF0424E2AED0E78267A8F90241A1D1BF42ECD4C16D69A68C367EA83`。

## 2026-12-16 · 按提供的原图描左翼火纹（任务分支）

- @OTtysr / ChatGPT / `codex/OTtysr/phoenix-reference-trace` / 基线 `788c617`。用户拒绝手工猜测的台阶轮廓，改用参考图实描。
- 实际输入为用户上传的 998×543 参考图。左翼使用 37 个轮廓锚点，保留横向翼顶、尖端回勾、下方自然弧口及连续下垂火丝。将红色背景与人物透明剔除，仅纳入提取后的翼纹 PNG（不纳入原图），将同一翼形镜像到角色两侧；仅外缘越出参考图的截断区域延补淡隐火丝，不改描出的内侧勾。
- 模型贴合进三维曲面、背部固定并保留轻微振翅和近镜头淡出；没有新增全屏泛光。保留上一版激光、技能、裁缝桌；仅离线开发与隔离实测，不改正式存档或配置。

- 验证：同款 Oculus / Complementary Unbound r5.10 的隔离单人回归 23/23；核对日夜画面并复测去除外缘裁切亮线。JDK 17 离线构建通过。

## 2026-12-16 · 金白烈焰版凤凰翼（任务分支）

- 00:45 用户指出倒勾上缘应平直。本次以 `a2eb048` 为基线将上沿改为固定等高的几何线段，冻结该段局部起伏；外翼仍有火流动态。用轮廓三角化检查验证平边连续、底部仍镂空。

- @OTtysr / ChatGPT / `codex/OTtysr/phoenix-golden-fire-wings` / 基线 `bf02fcf`。
- 按委托改为从肩根铺开的金白亮焰翼面：原创 256×256 不规则金白熔焰贴图、内缘反向探出的尖钩与下方真实凹口、弯曲立体翼面，橙红背层、外甩的长短火尾和小余烬，不再用一根根暗色火羽作为主轮廓。翼面局部自发光独立于激光与周边场景；保留不使用加法眼层、近镜头淡出及第一人称不渲染自家火翼。
- 继承上一版逐帧激光、裁缝桌和防半屏泛白；不改伤害、数值、能力状态或正式游戏。

- 验证：离线构建；Oculus 1.8.0 + Complementary Unbound r5.10 隔离单人回归 23/23。白天、夜晚实机截图可见内勾和中央实际缺口；未重测多人联机或进入正式存档。

## 2026-12-16 · 凤凰镭射眼火羽与持续光束逐帧跟随（任务分支）

- @OTtysr / ChatGPT / `codex/OTtysr/phoenix-wings-live-aim` / 基线 `83f5d46`（裁缝桌及最新光影修复）。
- 按用户第一张参考将旧两条薄弧替换为肩根外展的火羽扇：每侧 11 根长飞羽和 5 根短覆羽，各自曲段、叠层和起伏；常态橙金、黑凤凰深红粉金。保留近相机淡出与第一人称不画自身火翼。按用户补充，增加独立的自发光羽芯与激光芯，用有亮度上限的普通透明叠层，不使用曾经导致泛白的全屏加法效果。
- 普通与愤怒持续激光本机逐帧读取原始视角与实时遮挡，普通光束预览会在前方可命中目标终止，愤怒光束继续穿透实体。远端仅短插值，不接管判伤；移除本机旧 Photon 持续叠层，保留服务端开关、一次性攻击、弹射与原数值。裁缝桌、玩家存档和正式整合包未改。

- 验证：离线构建通过；Oculus 1.8.0 + Complementary Unbound r5.10 的新建单人世界 23/23。断言同一服务器刻内转向、活体目标预览、向地面截止、光影实际启用及常态金色展翼；核对火翼和第一人称转向截图。第一人称愤怒光束以发亮双芯起步，粗柱在前方展开，不再围着镜头画近处光圈。未测联机。

## 2026-12-16 · 凤凰镭射眼开光影半屏过曝（任务分支）

- @OTtysr / ChatGPT / `codex/OTtysr/phoenix-shader-fix` / 基线 `c82a8f7`（alpha.25 裁缝衣柜测试版，保留衣柜）。
- 修复缓存了共用备用 BufferBuilder 的多种顶点消费者的问题：光束、环和翼各用独立的固定缓冲；移除叠加的加法核心、重复双面与固定假法线。启用 Oculus/Iris 光影时停用第二重 Photon 泛光，保留模型自身的有色透明效果。第一人称火茧保留低环、火翼不穿过自身镜头，贴脸粒子移低。未改伤害、目标、距离、冷却或能力数据。
- 隔离开发世界使用同款 Oculus 1.8.0、Embeddium 0.3.31、Complementary Unbound r5.10；对比开关光影，测试通过着色器 API 确认实际状态，并截图核对第一人称爆发/升空、第三人称的火翼与蓄力炮。通过 `-PphoenixFiveQA -PphoenixFiveQADir=<隔离目录>` 可重跑；测试实例需要同款渲染依赖与光影资源。本次没有替换正式整合包、写入正式配置或进入原存档。

## 2026-12-15 · 裁缝桌与沉浸式衣柜（任务分支，未发布）

- @OTtysr / ChatGPT / `codex/OTtysr/tailoring-wardrobe` / 基线 `c0d19d1`（alpha.25）。
- 按委托加入独立裁缝桌及用户提供的 18 部件模型。右键打开深木衣柜：中间显示真实 3D 战衣，前后两套在左右裁切为半幅。滚轮、方向键或点两侧可切换，衣架沿横杆移动并以弹簧阻尼回摆。默认收起背包，可点按钮展开。
- 现有 18 套（合计 63 部件）从新桌制作；每件消耗 8 布料与 1 颜料，点击一次制作整套。羊毛和原版染料各加工为 2 个对应材料。背包满不扣料，关闭退回未使用的材料；独立配件配方不变。37 个旧战衣配方原样归档至 `docs/archive/legacy-suit-recipes`，不进入运行时。
- 模型与 UV 在 `art/tailoring` 和资源目录；保留原几何、PNG 与可编辑工程，不误带外部参考图。桌体外观较宽，右键中央为注册锚点。
- 验证：通过 JDK 17 离线构建。Forge 1.20.1 新建生存世界实测 17/17：右键打开、滚轮从一套滑到下一套并回切、缺料拒绝、背包满不扣材料、通过客户端按钮封包制作整套、精准扣料与关闭退回剩料。对两份实机截图分别检查中央和两侧的真实装备显示。未测多人、光影或正式存档。离线开发客户端命令：`gradlew.bat --offline runClient -PtailoringQA -x downloadAssets`（本机已有资源缓存）。

## 2026-12-15 · 整合 PR #4 与退役六名角色至 main

- @OTtysr / Gemini / `main` / 基于 `a1e9fac` 合入本地分支 `codex/OTtysr/retire-six-characters`（`fe8627d`），使 `main` 同时包含 `@twelverusuo-liang` 的 [PR #4](https://github.com/OTtysr/X-Generation/pull/4)（野兽 / 钢力士 / 夜行者、镭射眼三套战衣与右侧竖排 UI、机器界面）、凤凰镭射眼 v2（3D 粉色光子激光 + 装饰套装）以及六名旧角色退役清理。
- 冲突解决：`XGeneration.java` 移除快银创造栏入口并保留 `Cyclops.fillTab` + `PhoenixCyclopsSuits.fillTab`；`x_gene.json` 保留当前活跃 X 基因（`cyclops`、`feral`、`phoenix_cyclops`、`colossus`、`nightcrawler`、`beast`），移除 6 个退役能力 ID；保留双方文档条目。

## 2026-12-15 · 整合 PR #4（@twelverusuo-liang 野兽/钢力士/夜行者、镭射眼新 UI 与战衣）

- @OTtysr / Gemini / `main` / 基线 `2decd5d`，合并 `origin/codex/twelverusuo-liang/mutants-suits`（[PR #4](https://github.com/OTtysr/X-Generation/pull/4)，`65c5352`），保留原提交与作者。
- 冲突解决：`XGeneration.java`、`xgeneration.mixins.json`、`xgeneration.refmap.json`、`lang/{en_us,zh_cn}.json` 合并双方条目；保留 `@twelverusuo-liang` 的 `CyclopsSuits` / `CyclopsSuitClient`（经典蓝黄 / 惊世 / 金 X 战衣与一体护目镜），将本端 Y-Harness 经典与凤凰动态换装套装独立至 `dev.xgeneration.phoenixfive.{PhoenixCyclopsSuits,PhoenixCyclopsSuitClient}`，零物品 ID 冲突；保留 `FeralInventoryAddMixin` 的 Chrono API 兼容映射。
- 验证：5 份合并 JSON 语法校验通过；JDK 17 离线 `.\gradlew.bat --offline build -x test` 全量编译打包通过；推送至 `origin/main` 并同步本地。未测合并后全角色单人/多人及 Oculus 光影实机。

## 2026-12-15 · 退役六名角色（任务分支，未发布）

- @OTtysr / ChatGPT / `codex/OTtysr/retire-six-characters` / 基线 `2decd5d`。
- 按委托将天启、万磁王、琴·葛蕾（含黑凤凰）、X 教授、快银、绯红女巫退出可玩阵容。保留镭射眼、金刚狼、黑蝠王、凤凰镭射眼及凤凰之力。
- 移除六个 Palladium 能力定义、角色样本候选、刷怪蛋展示、琴·葛蕾的自然生成和快银眼镜配方。旧实体和物品 ID 仅为兼容读档保留；被移除的 NPC 无法加入世界。登录时仅清除这六个旧能力 ID；已装旧样本的存储器保留原始 NBT，不可激活、不当作空罐覆盖。
- 所有现有 Blockbench 源工程、模型、贴图、动画均保留；不改《超级反派》、主线、线上仓库或已发布 JAR。
- 验证：JDK 17 离线构建通过；新建 Forge 1.20.1 单人测试世界，退役检查 3/3、凤凰镭射眼回归 14/14。验证六种能力不加载、六个 NPC 无法加入世界、旧能力 ID 清理与旧罐不变、保留角色的能力定义与镭射眼融合。未加载用户旧存档，未测联机和光影。

## 2026-12-15 · 凤凰五使徒：凤凰镭射眼（v2 重做）、3D 粉色光子激光、装饰套装与 Chrono API 兼容

- @OTtysr / Gemini / `codex/OTtysr/phoenix-cyclops-v2` / 基线 `0ffb771`。
- 涉及文件：
  - 新增 `dev.xgeneration.phoenixfive.{PhoenixFive,PhoenixForceEntity,PhoenixFiveFx,PhoenixCyclopsAbility,PhoenixFiveAnimation,PhoenixFiveVfx,PhoenixFivePhotonFx,PhoenixFiveClient,PhoenixFiveSmoke}`、`dev.xgeneration.cyclops.{CyclopsSuits,CyclopsSuitClient}`、`dev.xgeneration.mixin.FeralInventoryAddMixin`；
  - 修改 `XGeneration.java`、`Cyclops.java`、`CyclopsAbility.java`、`CyclopsBeamRenderer.java`、`CyclopsPhotonFx.java`、`FeralPickup.java`、`FeralItemPickupMixin.java`、`build.gradle`、`xgeneration.mixins.json`、`xgeneration.refmap.json`、`lang/{zh_cn,en_us}.json`、`data/xgeneration/{palladium/powers/phoenix_cyclops,damage_type/phoenix_five_fire,recipes/cosmic_energy_core*,tags/palladium/powers/x_gene}.json`；
  - 新增资源与导出工具：`art/characters/{cyclops-y-harness,phoenix-cyclops,dark-phoenix-cyclops}/*`、`art/effects/phoenix-force/*`、`tools/{phoenix_cyclops_v2_assets.py,phoenix_vfx_textures.py}`、`animations/phoenix_cyclops.json`（18 套 Blockbench 完整骨骼动画）、`rig/{phoenix_force,phoenix_cyclops_full,dark_phoenix_cyclops,phoenix_visor_mesh,dark_phoenix_visor_mesh,cyclops_suit}.json`、`textures/armor/{cyclops_suit,phoenix_cyclops_full,phoenix_cyclops_skin,dark_phoenix_cyclops,dark_phoenix_skin}.png`、`textures/entity/phoenix_force.png`、`textures/vfx/{energy_beam,shock_ring,phoenix_wing}.png` 与 4 件套物品贴图/模型。
- 核心功能：
  1. **凤凰之力实体与不可合成的专属融合**：新增 340 方块盘旋生物 `PhoenixForceEntity` 与高密度能量源 `xgeneration:cosmic_energy_core`，仅持有原版镭射眼 X 基因的玩家可吸引并诱导结合为 `xgeneration:phoenix_cyclops`（不可在人工基因编辑器合成）。
  2. **愤怒 / 黑凤凰被动与 3 大技能（7 形态）**：
     - 攻击/受击/技能命中（空放不涨）积累 0~100% 愤怒，提升前后摇速度、伤害、技能伤害与范围（同时提高承伤）；满 100% 自动进入**黑凤凰形态**（全属性 +50%、承伤 +50%、飞行、持续扣血至半血）。
     - **1 技能激光（0 CD）**：常态双眼各射出一道 3D 粉色连续激光（命中生物/方块顺序链式折射 `目标 -> 实体1 -> 实体2 -> 实体3`，折射伤 15%）；下蹲蓄力激光炮（最长 5 秒，2.5s = 18.0、5.0s = 27.0，两段式扩束至 4.7 格超粗 3D 流动粉红光柱）；跳跃单道 90° 横扫激光压制（附加 2 秒「压制」减速 95% 且禁攻）。
     - **2 技能宇宙之火**：无前后摇瞬间强化，普攻带火、加攻击距离、1.8.9 风格无间隔 10 连击，第 10 击附加 5% 最大生命值真伤终结。
     - **3 技能凤凰**：常态「凤凰的温柔」（原地火焰茧房减伤、耗怒回血清负并在结束震退）；下蹲「凤凰的包容」（5 秒不可挣脱强制双人升空、0 伤、刷新全部技能冷却）；跳跃「凤凰的愤怒」（+50% 怒气展翼升空，期间 1 技能固定为 2 倍范围 + 满蓄威力的超粗 3D 粉红持续光柱）。
  3. **外观与三套装饰套装（不提供超能力）**：常态保留玩家原皮且仅戴平滑 3D V 型护目镜（不背大鸟）；新增经典镭射眼 4 件套（独立 `cyclops_suit` 不影响 NPC，按 `y=5` 拆分护腿与靴子）与凤凰镭射眼 4 件套（黑凤凰形态自动切换为发亮青白黑凤凰战衣），三套服装均应用用户最新透明面部开口贴图，穿戴对应部位自动屏蔽玩家第二层皮肤；凤凰展翼改为 8 段弧形双层火焰羽翼贴图。
  4. **3D 光子（Photon）粉色激光与光影适配**：接入 `PhoenixFivePhotonFx` + 光影安全 `RenderType.entityTranslucentEmissive` / `RenderType.eyes` 流动纹理 3D 等离子光柱、双螺旋能量带与羽化冲击环，修复 Oculus 光影下全屏泛白过曝；普通镭射眼激光亦同步改为粉色。
  5. **第三方模组兼容修复**：将 `FeralItemPickupMixin` 从 `@Redirect` 重构为无冲突 `@Inject` + `FeralInventoryAddMixin` 并补齐 `xgeneration.refmap.json`，解决整合包内与 `Chrono API` 的启动崩端冲突。
- 验证：JDK 17 离线执行 `.\gradlew.bat --offline build -x test` 通过；前期 `-PphoenixFiveQA` 实机自动化 13/13 PASS，经 PrismLauncher 80 模组整合包（含 Chrono API + Oculus 光影）多次真机测试并针对性修复泛白、翅膀造型与折射链路；最新导出包 `x-generation-forge-1.20.1-1.0.0-alpha.23-phoenix-cyclops.jar`（`1,865,683` 字节，无 Smoke 类）SHA-256 为 `7A81BFFCEFEAEAFC8FC345A579E1DFD4071279928033C7212F18481CF02CB195`。未测多人联机与最终版光影实机复查；按委托推送远端并合入 `main` 同步本地。

## 2026-12-15 · 整合战斗动画、基因分析和机器供能

- @OTtysr / ChatGPT / `codex/OTtysr/merge-pr3` / 基线 `c95ced6`。整合 @twelverusuo-liang 的 [PR #3](https://github.com/OTtysr/X-Generation/pull/3)（`f5526c9`），保留原提交及作者，更新主线交接。
- `git diff --cached --check`、JDK 17 下 `gradlew.bat --offline build`、`ChamberEnergyChecks` 通过。另用临时断言验证实际供能类 `LinearMachineEnergy` 的同刻限流、预扣、结算、存储恢复和停用状态。检查 137 个资源及模型文件，新增和修改的运行时资源已入包。
- `gradlew.bat --offline runClient -PfactoryQA` 在独立新世界通过 15 项。未测旧档迁移、战斗视角切换与多人同步。可合并，本次不发布新版本。

## 2026-12-15 · 整合 alpha.23：绯红女巫 + 金刚狼（PR #2）+ 黑蝠王聊天音波

- @OTtysr / Gemini / 整合分支 `integration/2026-12-15-alpha23`（基于 `413cd69`），合入：
  1. `@twelverusuo-liang` 远端分支 `origin/codex/twelverusuo-liang/feral-abilities`（PR #2：`f7b7158`、`edc7487`、`8ed9ae8`）—— 金刚狼野性再生能力、5 套战衣、外星金属矿/合成熔炉/合金注入舱与 X 基因标签（`XGene`）；
  2. `@OTtysr` / Gemini `codex/OTtysr/black-bolt-chat-wave`（`73a8e4a`）—— 黑蝠王「言出法随 · 聊天音波」（有效字数递增射程 9~28 格、伤害 6~24、40 字封顶，被动词条不占快捷键栏）；
  3. `@OTtysr` / Gemini `codex/OTtysr/scarlet-witch-ability`（`23ed1bf`，采用 `codex/OTtysr/scarlet-witch` 双形态模型）—— 旗舰角色 **绯红女巫（Scarlet Witch）**（六大零破坏混沌魔法、全套 MCU 织法与悬空动作、3D 猩红王冠与双手旋转魔球叠层、脚下 3D 六芒星符文阵、3D 现实撕裂裂隙与 22 格 3D 猩红魔域穹顶 The Hex，接入变种人基因池、X 基因标签、双形态 NPC 与基因编辑器双形态预览）。
- 验证：JDK 17 离线执行 `.\gradlew.bat --offline build` 通过；在合并后的 `alpha.23` 包体上实机回归验证 `-PscarletWitchQA`（**8/8 PASS**）与 `-PblackBoltQA`（**9/9 PASS**），确认 Mixin 配置、金刚狼、绯红女巫、黑蝠王聊天音波与泰瑞根异人池共存无冲突；`X-Generation-1.0.0-alpha.23.jar` SHA-256 为 `134265df8482265f3bb43618af36f445c96ba68350524cedfd3dba1c3e58acae`。未测金刚狼单人/多人/光影实机与旧存档迁移；已推送 `origin/main` 并同步本地 `main`。

## 2026-12-14 · 新角色：黑蝠王（异人族）、泰瑞根仅觉醒异人族 & 快银去动量条（alpha.22 发布）

- @OTtysr / Gemini / `codex/OTtysr/black-bolt-ability` / 基线 `86e4bf7`（含克里实验室与泰瑞根蜕变舱），导入 `codex/OTtysr/black-bolt`（`60d5b52`）中 `@OTtysr` 制作的黑蝠王双形态模型与贴图素材 `art/characters/black-bolt/*`。
- 涉及文件：`dev.xgeneration.blackbolt.{BlackBolt,BlackBoltAbility,BlackBoltAnimation,BlackBoltClient,BlackBoltFx,BlackBoltVfx,BlackBoltSmoke}`（新增）、`tools/black_bolt_rig.py`（新增）、`XGeneration.java`、`Genetics.java`、`GeneSurvey.java`、`Terrigen.java`、`GeneGuiCatalog.java`、`MutantMob.java`、`MutantMobs.java`、`MutantRenderers.java`、`MutantCombat.java`、`Quicksilver.java`、`QuicksilverAbility.java`、`QuicksilverClient.java`、`QuicksilverFx.java`、`QuicksilverSmoke.java`、`build.gradle`、`rig/{black_bolt,black_bolt_flight,black_bolt_overlay}.json`、`textures/armor/black_bolt.png`、`textures/item/black_bolt_icon.png`、`models/item/black_bolt_spawn_egg.json`、`data/xgeneration/{palladium/powers/black_bolt,damage_type/quasi_sonic,loot_tables/entities/black_bolt}.json`、`lang/{zh_cn,en_us}.json`、文档与校验清单。
- 核心功能：
  1. **泰瑞根收口为仅异人族**：在 `Genetics` 新增独立的 `INHUMAN_PROFILES`（首发黑蝠王，后续新异人族直接追加），克里实验室蜕变舱与旧升华器均仅觉醒异人族；地表远古变种人化石改用 `Lineage.mutantPool()` 仅抽取 6 位变种人；黑蝠王仍可通过 NPC 取样 + 人工基因编辑器获取（非泰瑞根独占）。
  2. **黑蝠王 5 大技能与双形态视觉（无 0~100 条、无多余专属头盔、零地形破坏）**：玩家保留自身皮肤与装备，自动获得额前 3D 银色音叉（施法发亮）与飞行自动展开的 3D 腋下蝠翼膜；包含 **低语 · 准声波**（蓄力锥形 36 边同心声波环、粉碎弹幕）、**王之拳 · 电子强击**（前冲电子冲击波、硬直重型哨兵）、**反重力展翼飞行**（悬浮滑翔、免疫摔落）、**音叉电子射线**（44 格精准电子光束）、**毁灭咆哮 · 肃静**（0.8 秒吸气 + 32 格同心声波洪流）及「沉默誓言」聊天误伤低语彩蛋；接入黑蝠王中立反击 NPC、刷怪蛋、样本提取器与基因编辑器 7 角色双形态预览（常态/展翼滑翔）。
  3. **移除快银 0~100 动量条**：彻底清理快银的动量数值与 HUD 进度条，马赫冲击直接按当前速度挡位放大，左下角 HUD 收敛为简洁单行 4 挡胶囊条。
- 验证：JDK 17 离线执行 `.\gradlew.bat --offline build` 及三套实机自动化测试全部通过（`-PblackBoltQA` 6/6 PASS、`-PkreeQA` 14/14 PASS、`-PquicksilverQA` 9/9 PASS），并经真机 8 分钟完整试玩核对；`X-Generation-1.0.0-alpha.22.jar` SHA-256 为 `97d463a7ea5eece071550868651aa94927a2f5216287c3b179d964de91d1f888`。未测多人与光影；已快进合并 `main` 并推送远端。

## 2026-12-14 · 本地整合克里实验室

- @OTtysr / ChatGPT / main 从 c4f8b5a 快进到 codex/OTtysr/kree-lab 的 a9e7eaf。更新 README、使用说明、项目架构、版本记录和主线交接。
- JDK 17 执行 `.\gradlew.bat --offline build` 成功。逐项比对 JAR 内容与 SHA-256，和上次 14 项单人检查通过的蜕变舱测试包一致。本轮未重跑客户端。多人、旧档和其他种子待测。
- 仅本地合入，保留 alpha.22-dev，未推送、未发布、无 PR。

## 2026-12-14 · 泰瑞根蜕变舱独立模型

- @OTtysr / ChatGPT / codex/OTtysr/kree-lab / 基线 309cfc2。
- [模型与预览](../../art/structures/terrigen-chamber)、tools/terrigen_chamber.py 和 .mjs、实验室模板及生成器、ChamberShell、Terrigen、KreeSmoke、方块资源和语言文件。背面依照正面风格补全，编辑器站台在游戏中换成原舱芯。
- bb-atelier validate 零错误零警告。96 个状态及 UV 范围通过检查。JDK 17 执行 `.\gradlew.bat --offline build runClient -PkreeQA`，种子 1541 单人 14 项通过，复核实机舱体和粉雾。JAR 内贴图、模型与模板一致。
- 测试包 SHA-256 为 `f9a49a479e0f37ee9442e416e8d36e83da5f67db437bd8a405c09383fc611328`。未测多人、旧档和其余朝向实机显示。待评审，未合并，无 PR。

## 2026-12-14 · 克里实验室和泰瑞根蜕变舱

- @OTtysr / ChatGPT / codex/OTtysr/kree-lab / 基线 c4f8b5a。
- [克里实验室](../克里实验室.md) 涉及 Terrigen、TerrigenVisuals、KreeSmoke、TerrigenSmoke、生成器、世界生成、战利品、贴图、语言、使用说明和开发构建配置。删除升华器配方和创造栏入口，保留旧设备兼容。
- JDK 17 执行 `.\gradlew.bat --offline build runClient -PkreeQA`，Forge 单人种子 1541，12 项通过。检查共鸣、定位、三本档案、矿石、封存奖励、无升华器、舱体、舱外拒绝、中断、觉醒、扣费、免疫。实机检查舱内粉雾。原版 large_dripstone 生成时有远区块写入日志。
- 测试包 SHA-256 为 `090daec36131e81574d2650ad63de20a2fe4f65812223441fbec7abe5213af86`。未测多人、旧档和其他种子。待评审，未合并，无 PR。

## 2026-12-14 · 新角色：电影版快银（Quicksilver）与子弹时间系统

- @OTtysr / Gemini / `codex/OTtysr/quicksilver` / 基线 `94e36ed`（`1.0.0-alpha.20`），导入 `codex/OTtysr/mystique-quicksilver`（`a3ac71f`）中 `@OTtysr` 制作的快银双层模型与贴图素材 `art/characters/quicksilver/*`。
- 涉及文件：`dev.xgeneration.quicksilver.{Quicksilver,QuicksilverAbility,QuicksilverAnimation,QuicksilverClient,QuicksilverFx,QuicksilverVfx,QuicksilverSmoke}`（新增）、`tools/quicksilver_rig.py`（新增）、`XGeneration.java`、`Genetics.java`、`GeneSurvey.java`、`GeneGuiCatalog.java`、`MutantMob.java`、`MutantMobs.java`、`MutantRenderers.java`、`MutantCombat.java`、`build.gradle`、`rig/{quicksilver,quicksilver_goggles,quicksilver_headgear}.json`、`textures/armor/quicksilver.png`、`textures/item/quicksilver_goggles.png`、`models/item/{quicksilver_goggles,quicksilver_spawn_egg}.json`、`data/xgeneration/{palladium/powers/quicksilver,damage_type/sonic_impact,loot_tables/entities/quicksilver,recipes/quicksilver_goggles}.json`、`lang/{zh_cn,en_us}.json`。
- 核心功能：
  1. **4 档音速调速与 0~100 动量系统**：常态 / 疾影 / 音速 / 超音四档切换，2/3 档支持**客户端+服务端同步平贴水面疾跑**、贴墙垂直跑酷、冲刺撞飞小怪与 3 倍速进食被动；左下角磨砂 HUD 清晰标注档位与「动量」条，高速移动自动积累动量并增幅技能威力。
  2. **可选 3D 快银护目镜（`xgeneration:quicksilver_goggles`）**：头盔槽可选佩戴（不强制套皮肤），平时护目镜挂在额头 + 耳机贴合双耳，进入 2/3 档或子弹时间时自动拉下遮眼，并使子弹时间延长 2 秒。
  3. **五大标志性主动技能（全技能零毁方块）**：
     - **子弹时间 · 瓶中时光**：6 秒（戴护目镜 8 秒）24 格极速感知领域，敌人与空中弹幕 95% 慢放近乎静止；子弹时间内打出的所有攻击累计挂标并在恢复瞬间同步炸开结算；右键/潜行靠近静止弹幕可手拨反弹射回原主人；潜行右键生物可高速抱走救场。
     - **残影百裂拳 / 贯穿闪击**：短按瞬移绕目标连打 5 拳留 3D 残影；潜行+按直线贯穿 18 格并 0.4 秒后集体音爆击飞。
     - **音速龙卷 · 真空涡流**：按住卷起 8 格银白气旋，卷怪切割、甩飞弹幕、吹灭周围火焰。
     - **相位振动 · 穿墙闪避**：2.5 秒物理与弹幕穿透免疫，贴近 1~2 格厚实心墙前冲可安全穿墙。
     - **马赫冲击 · 音爆急停**：消耗动量轰出 5.5~11 格银白马赫锥音爆环，粉碎弹幕并可震停重型哨兵。
  4. **1:1 等身 3D 残影、Photon 光效与自定义动作**：修复成人比例与宽/细手臂适配、全身 `-14°` 真正前倾短跑动作（零关节错位）、第一人称残影防贴脸与水上残影高度对齐；接入快银生物（脱战护目镜上抬、战斗自动拉下）、刷怪蛋、基因样本提取与人工基因编辑器 6 角色双形态 3D 预览。
- 验证：JDK 17 离线执行 `.\gradlew.bat --offline build runClient -PquicksilverQA`（**9/9 PASS**）与多轮真机试玩复核，已合入 `1.0.0-alpha.21` 整合分支；未测多人与光影。

## 2026-12-14 · 变种人暴露警报与哨兵轨道空投系统

- @OTtysr / Gemini / `codex/OTtysr/mutant-exposure-alert` / 基线 `19810c1`。
- 涉及文件：`MutantAlert.java`（新增）、`SentinelFx.java`、`HeavySentinel.java`、`FactoryControls.java`、`SentinelSmoke.java`、`XGeneration.java`、`build.gradle`、`loot_tables/{entities/heavy_sentinel,chests/factory_core}.json`、`recipes/{signal_jammer,gene_storage_from_core}.json`、`models/item/{sentinel_core,signal_jammer}.json`、`textures/item/{sentinel_core,signal_jammer}.png`、`lang/{zh_cn,en_us}.json`、`docs/哨兵工厂.md`。
- 核心功能：
  1. **0~100 X 基因暴露值追踪**：仅对主世界生存/冒险态的变种人玩家生效；启用 X 基因技能、触发哨兵工厂警报（+40）或击杀重型哨兵（+25）会积累暴露值；躲入地下/室内衰减提速 3.3 倍，睡觉直降 40；右上角极简磨砂 HUD 平时自动隐藏，仅在警戒/屏蔽/空投时显示。
  2. **双反制与成长道具**：新增 **「磁屏信号干扰器（`xgeneration:signal_jammer`）」**（铁/铜/红石/紫水晶合成，右键立降 60 暴露并屏蔽卫星追踪 5 分钟）与 **「哨兵核心（`xgeneration:sentinel_core`）」**（击杀重型哨兵与工厂核心箱产出，1 核可高效合成 2 个基因存储器）。
  3. **卫星轨道标定 + 重型哨兵高空空投**：满 100 暴露后进入 3 秒红光轨道激光柱与收缩锁定环预警，随后高空拖焰空投重型哨兵（不毁方块震荡波着陆、5 分钟空投冷却防刷屏、脱战自动撤离），击败空投猎手额外奖励哨兵核心；附 `/xgen alert <set|add|clear|jam|drop>` 调试指令。
- 验证：JDK 17 离线执行 `.\gradlew.bat --offline build runClient -PalertQA`（**7/7 PASS**，覆盖非变种人免疫、暴露增长、合成配方、干扰器削减与屏蔽、轨道标定空投着陆、空投猎手掉落哨兵核心，实机截图核对 HUD 与激光柱）与 `.\gradlew.bat --offline runClient -PfactoryQA`（**15/15 PASS** 零回归）。未测多人与光影；未推送，待审阅合并。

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

## 2026-12-18 · 寒冰刺骨余效

- @OTtysr / Dot，Windows 本地分支 codex/OTtysr/storm-no-fog，基线 c4f8fbf。左键寒流与右键暴风雪统一在最后一次命中后保留 40 游戏刻；持续命中刷新，不重置伤害脉冲或成长。停手不再给新目标施加。
- Gradle 离线 build 成功，Forge 独立单人暴风雪/寒流专项 20/20 通过。伤害成长、减速与减攻速/挖掘减益维持原有规则。未替换正式 Prism 整合包或存档。
- 测试包：artifacts/chatgpt/storm-frostbite-2s/X-Generation-alpha.27-storm-frostbite-2s-test.jar，SHA-256：60C0F9A7EB8E60759B3E4725D020043C5892A140ED3AF2B4C641956A0CACF69E。

## 2026-12-18 · 雷霆注入与气象能量

- @OTtysr / Dot（6 个 GPT-6.2 Sol · xhigh）/ Windows 本地 codex/OTtysr/storm-no-fog / 基线 c4f8fbf。不启动 Codex/Work，不推送。
- 气象能量上限 100，停耗约 1 秒后每秒恢复 8 点。第二个 Palladium 技能位切换雷霆注入，开启耗 15 点，退出恢复原气象。注入期间仅雷霆/附雷可选，浅蓝气场复用飞行特效。附雷左键最多额外连锁一个目标；持武器普攻也可加伤。
- 空手右键蓄力松开后持续耗能冲刺，每刻读取当前准星的横向和纵向方向。蹲下、耗尽、撞墙或正面接触实体停止；命中加伤与麻痹 30 刻。麻痹拦截持物攻击、物品使用、丢弃、Palladium 技能键和本模组自定义主动技能入口，保留空手攻击。
- Forge 1.20.1 离线构建；独立单人雷霆专项 35/35（含准星转向爬升、持剑加伤），暴风雪与寒冰刺骨 20/20。未测联机或光影；未替换正式整合包，不动正式存档。
- artifacts/chatgpt/storm-thunder-infusion 下有 JAR、实机截图和两组日志。JAR SHA-256：69F526A0DCA9C409CFE721C84078B058BAD8DAF160A727D536EEFA0293DE9C28。

## 2026-12-18 · 雷霆冲刺姿态与附雷普攻

- @OTtysr / Dot（6 个 GPT-6.2 Sol · xhigh）/ 本地 codex/OTtysr/storm-no-fog / c4f8fbf。第三人称冲刺全身随准星前倾，双臂后收、双腿错开，约 2 刻起势、4 刻恢复；不改第一人称或冲刺物理。姿态联网同步，协议 storm_input 升到 8。
- 附雷改为原版近战，不再远程施法。支持空手与武器，按住左键按原版攻速反复挥击，松手停止。满力主目标额外 3 点、最多一名次目标额外 1.5 点，按蓄力强度缩放；附雷成功扣 3 点，能量不足时只保留普通攻击。
- 离线构建、Forge 单人专项 41/41。实测长按 5 次、总扣 15 能量、松手停止；确认屏幕实际应用前倾和撞停恢复。未实测联机和光影，不替换正式整合包或存档。
- 本地测试 JAR、冲刺/恢复截图、日志在 artifacts/chatgpt/storm-dash-pose-melee；SHA-256 6025D88C31D08F747EDCF3D6D5F1A4EC20D2C8EBA4E03A30E14A1F63E48511AA。

## 2026-12-18 · 雷霆注入三维攻击特效（无圆环）

- @OTtysr / Dot（6 个 GPT-6.2 Sol · xhigh）/ Windows 本地 codex/OTtysr/storm-no-fog / 基线 c4f8fbf。依次制作注入起势、近战电刃、单跳连锁、直线雷矛、冲刺起步/尾迹/撞击、天罚蓄力/分叉落雷。移除闭合光环、地面图案和法阵；冰封碎裂用碎屑代替旧碎冰圆环。未改数值、施法、耗能、冲刺移动判定。
- 独立全亮着色缓冲、正常透明混合、深度遮挡、近镜头淡出、场景计数和每帧图元上限；没有整屏闪白。storm_input 网络协议 9。
- Forge 独立单人最终 48/48，9 种事件和 8 张默认截图全收齐。完整整合包副本实际启用 Oculus + Complementary Unbound r5.10，确认了 6 个画面；冲刺段时序、尾迹/直线雷矛捕获断言未全过，不宣称光影整套回归通过。光影图为同款画面在补旧冰封视觉边界前的记录。
- 测试包及两组截图、日志在 artifacts/chatgpt/storm-infusion-cinematic。未替换正式整合包、不动存档、不推送。SHA-256：13FD8BDD316AC1F910A3F744525D9D0C7CB6732CC2FB14E0003C53F12F012189。

## 2026-12-18 · 暴风女云层聚气

- @OTtysr / Dot（6 个 GPT-6.2 Sol · xhigh）/ Windows 本地 codex/OTtysr/storm-no-fog / c4f8fbf。取消自然回能，能量跨重登及重生保留；Palladium 第三技能位（正式实例现有绑定为 C），只在有主世界云层效果的维度、Y=176–208 内且脚下无方块支撑时有效。
- 按住引雷回能，约 25 点/秒；雷光不伤玩家。聚气时悬停，锁位移、攻击、物品和主动技能，保留原飞行能力和镜头。姿态屈膝、双拳收腰；无圆环或法阵。松手、满能、断心跳或离开条件即结束。Storm 通道协议 10。
- Forge 独立单人专项 68/68；覆盖地面/高处平台/高度带上下方拒绝、云层悬停、真实松键包、旧附雷与碎冰回归。正式实例未替换，未测试多人或光影。
- 测试 JAR、截图和日志在 artifacts/chatgpt/storm-cloud-recharge。SHA-256：3A42D2942FA393DB428DBA3646B3845A4D496F1ABE8FAC9FC7C801C4B2A687B6。

## 2026-12-18 · 云下双掌引雷和右侧能量条

- @OTtysr / Dot（6 个 GPT-6.2 Sol · xhigh）/ Windows 本地 codex/OTtysr/storm-no-fog / c4f8fbf。云下悬空聚气范围收窄至主世界 Y184–188，周围有支撑的高台不允许。雷电从原版云层 Y192.6 起，分成蓝白两股追随双手的实际渲染掌心，聚气期间隐藏描边、气场和额外粒子。保留悬停、攻移锁、无自伤和原能量数值。
- HUD 沿用金刚狼的右侧 5×110 窄竖条，蓝色，由下向上填充。真实掌心高度、两处落点、实际 HUD 像素布局和输入都经过 Forge 单人回归，共 72/72。协议 storm_input 11，未复测多人或第三方光影。
- artifacts/chatgpt/storm-under-clouds-dual-palm 下有测试 JAR、实机截图和日志；正式整合包未替换。SHA-256：FA1AB6545F7166790F1051F930FED9E6017249399A3FD4A770096BD6479D3E51。

## 2026-12-18 · 聚气乌云与密集双掌落雷

- @OTtysr / Dot / Windows 本地 codex/OTtysr/storm-no-fog / c4f8fbf。聚气下移到主世界 Y180–184；先让局部方块乌云从侧边飘入，再从真实的云底起雷，0.6 秒后开始引雷及回能。保留悬停和金刚狼式右侧竖条；不加粒子、法阵、全屏闪光或改变世界天气。
- 七个云底锚点分两波引出蓝白雷柱，左右分流后汇入双掌；实机最密帧为 7 道雷柱和 19 条分支。Forge 1.20.1 独立单人 77/77。 独立测试未开第三方光影，未测联机。未更换正式整合包或修改正式存档，无提交或推送。
- 本地归档 artifacts/chatgpt/storm-cloud-lightning-storm 含实机乌云进场、密集引雷两张截图、日志和测试 JAR。JAR SHA-256：F1C6A9765635BB2DDFAFA2DBA41D885A507A27255FC591A3D1CA407781FF670B。

## 2026-12-18 · 雷霆聚气改用原版云层

- @OTtysr / ChatGPT / 本地 codex/OTtysr/storm-no-fog / c4f8fbf。保留现有工作区和主世界 Y180–184 聚气规则。StormRechargeCloud 从原版 clouds.png 选择三片连通云区，StormNativeCloudFogMixin 在原版云层绘制阶段移动选区，约 0.8 秒聚拢、1.1 秒归位。StormOvercastClient 同步调暗天空，不修改世界天气。
- StormRechargeFx、StormCorona、StormInfusionVisuals 让七个起雷点跟随云底，分流至双掌，聚气时在原版云层绘制后叠加电光。同步更新中英文说明与 StormSmoke 验证。
- JAVA_TOOL_OPTIONS 设置为 -Dxgeneration.stormThunderInfusionQA=true -Dxgeneration.captureRecharge=true 后执行 .\gradlew.bat --offline build runClient -PstormQA。Forge 1.20.1 单人精美云 78/78 通过。未测联机、第三方光影与替换原版云渲染的模组。关闭原版云时看不到云层聚拢。
- 本地候选和实机录像在 artifacts/chatgpt/storm-native-gather。测试包包含当前工作区，未替换正式实例、未提交或推送。SHA-256 D7CD1F78453277D62A88F75D721B77E1B4EB69316DCDB5831D573DDBE20E680E。

## 2026-12-18 · 雷霆聚气增加并行雷柱与云底电弧

- @OTtysr / ChatGPT / 本地 codex/OTtysr/storm-no-fog / c4f8fbf。StormRechargeCloud、StormRechargeFx、StormInfusionVisuals、StormCorona 在三片原版云上分布 25 个起雷点。落雷前沿云底闪出电弧，落雷时多路粗细雷柱错峰增强，远处简化分支。保留原有技能判定与回能时序。
- StormSmoke 增加预热电弧检查，并提高同帧密度门槛。设置 JAVA_TOOL_OPTIONS 为 -Dxgeneration.stormThunderInfusionQA=true -Dxgeneration.captureRecharge=true 后执行 .\gradlew.bat --offline build runClient -PstormQA。Forge 1.20.1 单人精美云 79/79 通过，实测峰值 25 道雷柱、79 条分支。未测联机与第三方光影。
- 双视角录像和含当前工作区改动的候选包在 artifacts/chatgpt/storm-dense-lightning。未替换正式实例，未提交或推送。SHA-256 6F1FBE771AB823B47BA6F61613A8F36708974D00DE35ABCCB622D61796D067BF。

- 2026-12-18 @OTtysr / ChatGPT / codex/OTtysr/storm-no-fog / c4f8fbf。雷霆聚气改用浅冰蓝，原版云聚拢前摇 1.5 秒，第 30 刻才落雷回能。Forge 单人 82/82 通过，联机和光影未测。录像与候选包在 artifacts/chatgpt/storm-iceblue，未安装或推送。 验证沿用上条命令，加入提前取消与第 30 刻回能检查。
## 2026-12-18 · 暴风女聚气自动飞往云层

- @OTtysr / Dot / Windows 本地 codex/OTtysr/storm-no-fog / c4f8fbf。按住聚气（默认 C），在主世界高度带外沿竖直路径飞到 Y182；原版三片云从飞行开始聚拢。达到 Y180–184 且前摇满 30 刻后才落雷和回能。已在有效区间时仍原地悬停聚气。
- 按住期间由服务端每步检测障碍；松键、撞到障碍或状态失效即取消。沿用暴风女原有飞行权限和悬停，不授予新的飞行权限。客户端 HUD 区分飞行和聚气，Storm 通道协议 12。
- JDK 17 离线构建、Forge 独立单人 93/93。覆盖真实 C 键、升空先聚云、到达才回能、取消及障碍。联机和 Complementary 光影下的聚云未验证；正式 Prism 仍是浅冰蓝版，没有替换或更改画质。
- 候选 JAR 与测试日志：artifacts/chatgpt/storm-auto-ascent。SHA-256：2BA7C3EC341E6A46C55AD26BC20A63F15F097BD66CFC8EAA9707BB10036F80B3。

## 2026-12-18 · 暴风女复用原版云层

- @OTtysr / Dot / Windows 本地 codex/OTtysr/storm-no-fog / c4f8fbf。头顶已有实际绘制的原版云就直接从云底引雷；只有没云才移动附近云层。松手停雷，移来的云在本次世界会话里继续按原版风速漂移，不消散、不归位，不写入存档。
- 保留自动飞到 Y182、30 刻前摇、浅冰蓝密集落雷、双掌和能量条；未改服务端回能或协议。不再为关闭或被替代的原版云绘制伪造雷源。
- Forge 默认单人 96/96。Complementary Unbound r5.10 隔离实测云底引雷、搬移和松手保留；光影单独测试没有选到原位云位置，该分支仅在默认 Forge 验证通过。隔离实例使用光影 Vanilla 云、开启游戏原版云并关闭 Embeddium 替代云渲染；正式整合包和画质未修改。
- 候选、日志、截图：artifacts/chatgpt/storm-native-cloud-reuse。 SHA-256：A23BDBDF257508017E18EB252B40A2BD93762A80C1D44A6B123009AC3D5FE5B8。

## 2026-12-18 · alpha.28 整合

- @OTtysr / Dot：在独立整合工作区合入暴风女 `6627a76` 和 @twelverusuo-liang 的冰人、幻影猫及化石 PR #6（`5a7c542`），远端主线基线 `bfcb804`。
- 合并两路角色注册、X 基因、双语本地化；保留两边 Mixin 与 Refmap。暴风女通道协议 14。未把另在原工作区编辑的秘客 HUD 或未跟踪的美术文件带入。
- 只执行 JDK 17 离线组装和包内容、哈希检查。未重新启动游戏或跑整套测试；联机、旧档迁移及全量光影兼容待验证。

## 2026-12-18 · 暴风女视觉与 Embeddium 兼容

- 化身风暴改成中性灰，保留原有形状、动画和玩法。
- 雷电气象在普通与注入状态共用特效；右键云团横向跨度与落雷尺寸放大 50%，不改伤害、命中范围或频率。
- 通过 Embeddium 0.3.31 的模组元数据，仅禁用其云渲染替换，保留原版云路径；不改本地配置。体积光影云未验证。
- 仅离线编译和核对 JAR 元数据，未运行游戏测试。

# X 世代 · X Generation

Minecraft Java 1.20.1 的 Forge / Palladium 超能力模组。在生存里挖掘远古化石，用人工基因编辑器分析样本、制作激活剂，或在克里实验室通过泰瑞根觉醒异人族。变身也能继续穿戴装备；会改变体型的角色使用自适应模型。

**当前源码版本：1.0.0-alpha.27（预发布）** · Forge 47.4.28 · Java 17 · Palladium 4.5.10（开发环境）

[历史版本记录](CHANGELOG.md) · [发布包校验值](releases/SHA256SUMS.txt)

## 当前角色与新玩法

GitHub 的 alpha.26 预发布包包含野兽进化，尚未包含秘客。下列内容对应 alpha.27 预发布版。

- **秘客（Magik）**可切换两把灵魂剑、开启双向传送门、召唤地狱恶魔和进入恶魔形态。客户端需要 PlayerAnimator，可选装 Better Combat。

- **野兽（Beast）**：人形 → 灰毛 → 蓝毛。灰毛用剪刀采样，等毛长齐再剪可获得更高完整度；在基因编辑器完成四轮分析后制作稳定解药，有机会进化成蓝毛。实验袍和实验眼镜穿齐才会提高成功率、加快制作。蓝毛可连续飞扑三次；灰毛和蓝毛都能攀墙、空手疾跑时交替挥爪，伤痕会随血量变化。野兽蓝金战衣、实验袍和暗金长裤都有随耐久扩大的破洞。
- **钢力士（Colossus）**：渐变成约 2.26 格高的钢铁形态，能肩撞、震地、格挡和打出跃击。装备会随钢化后的体型贴合。
- **夜行者（Nightcrawler）**：瞬移、攀墙和尾击。累计成功传送 50 次解锁独立的多人传送技能，100 次把能量上限从 100 提到 200。
- **镭射眼（Cyclops）**：红石英护目镜有四档功率与热量管理，调节面板位于快捷栏右侧。还可通过凤凰之力解锁独立的**凤凰镭射眼**路线。
- **金刚狼（Wolverine）**：野性再生、攀墙、骨爪、合金注入和五套战衣。不同爪材拥有各自的属性；振金可蓄能，艾德曼合金有热爪玩法。
- **黑蝠王（Black Bolt）**：展翼滑翔、准声波和聊天音波。泰瑞根蜕变只用于异人族，与化石变种人样本分开。

## 角色图鉴

下图以实机截图为主；黑蝠王使用项目内的模型渲染。点击图片可放大。

| 野兽 · 蓝毛形态 | 钢力士 · 钢化形态 | 夜行者 · 经典战衣 |
| :---: | :---: | :---: |
| [![蓝毛野兽身穿暗金长裤](art/characters/gallery/beast.png)](art/characters/gallery/beast.png) | [![钢力士钢化形态正面，身穿黑红战衣](art/characters/gallery/colossus-card.png)](art/characters/gallery/colossus.png) | [![夜行者身穿红黑经典战衣](art/characters/gallery/nightcrawler.png)](art/characters/gallery/nightcrawler.png) |

| 镭射眼 · 经典蓝金战衣 | 金刚狼 · 经典黄蓝战衣 | 黑蝠王 · 展翼 |
| :---: | :---: | :---: |
| [![镭射眼经典战衣与红石英护目镜](art/characters/gallery/cyclops-card.png)](art/characters/gallery/cyclops.png) | [![金刚狼经典战衣的两种体型](art/characters/gallery/wolverine.png)](art/characters/gallery/wolverine.png) | [![黑蝠王展翼模型](art/characters/gallery/black-bolt.png)](art/characters/black-bolt/flight.png) |

[野兽眼镜与长裤细节](art/characters/beast/preview.png) · [黑蝠王展翼三视图](art/characters/black-bolt/flight.png)

## 实验室与世界探索

- **人工基因编辑器**：分析原始变种人样本，接线、清除杂质并制作激活剂。灰毛分析中损失的完整度不可恢复，重扫也不会补回。
- **武器 X 实验设备**：开采末地外星金属、使用合成熔炉与合金注入舱，为金刚狼的骨爪注入不同材料。
- **[哨兵工厂](docs/哨兵工厂.md)**：可在主世界新区块探索；变种人暴露值过高会触发重型哨兵空投，可用磁屏信号干扰器反制。
- **[克里实验室与泰瑞根蜕变舱](docs/克里实验室.md)**：寻找实验室并觉醒异人族能力。

> 从 alpha.23 等旧版升级前先备份存档。天启、万磁王、琴·葛蕾／黑凤凰、X 教授、快银与绯红女巫不再属于当前可玩阵容；旧玩法和预览参见[历史版本记录](CHANGELOG.md)。凤凰镭射眼不受此调整影响。

| 你想做什么 | 从这里开始 |
| --- | --- |
| 安装、合成、切换基因 | [基础操作说明](使用说明.md)（角色阵容以上方为准） |
| 首次加入开发 | [开发环境](docs/开发环境.md) → [分支与提交](CONTRIBUTING.md) |
| 用 ChatGPT、Codex 或 Gemini 开发 | [AI 约定](AGENTS.md) → [主线交接](HANDOFF.md) → [个人记录](docs/developers/README.md) |
| 定位角色、界面或模型 | [项目架构](docs/项目架构.md) |

## 给两位开发者

每个人用自己的 GitHub 账号和独立克隆。分支格式为 `codex/<GitHub用户名>/<任务>`。仓库拥有者是 @OTtysr，克隆仓库的合作者请使用自己的账号。即使双方都用 ChatGPT，也不要共用个人记录。

## 快速构建

在已安装 JDK 17 的项目根目录运行 `.\gradlew.bat build`，Linux 或 macOS 用 `./gradlew build`。首次构建需要联网。生成的模组在 `build/libs/`。仓库仅收录[发布包校验值](releases/SHA256SUMS.txt)，克隆不会获得本地发布包或存档。

项目采用 [mods.toml](src/main/resources/META-INF/mods.toml) 所列许可。保留 [X 教授皮肤授权与署名](src/main/resources/META-INF/xavier-film-skin/NOTICE.md)。

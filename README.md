# X 世代 · X Generation

Minecraft Java 1.20.1 的 Forge 超能力模组。玩家通过化石、变种人样本或泰瑞根获得能力，在人工基因编辑器里切换角色，并保留自己的皮肤和装备。

**最新主线 1.0.0-alpha.23** · Forge 47.4.28 · JDK 17 · [版本记录](CHANGELOG.md)

**旗舰主推角色：绯红女巫 + 金刚狼（合金注入与 5 套战衣）+ 异人族黑蝠王**

- **绯红女巫（Scarlet Witch）**：六大零破坏混沌魔法技能（追踪混沌箭矢与双螺旋冲击束、现实碎握/捏爆、脚下 3D 六芒星符文阵悬浮、弹幕夺取反杀魔盾、3D 黑红现实裂隙斩杀、22 格 3D 猩红魔域穹顶「The Hex」），全套 MCU 织法动作与 3D 猩红王冠/掌心悬浮魔球叠层。
- **金刚狼（Wolverine）**：野性再生、5 套可裁缝战衣、外星金属矿、合成熔炉、合金注入舱与 `XGene` 服务端变种人筛选标签。
- **黑蝠王 & [克里实验室与泰瑞根蜕变舱](docs/克里实验室.md)**：泰瑞根蜕变舱仅觉醒异人族；黑蝠王支持展翼滑翔、同心准声波低语/咆哮与「言出法随」按聊天字数递增释放准声波（40 字封顶）。

![绯红女巫混沌形态预览](art/characters/scarlet-witch/chaos.png)
![黑蝠王展翼模型预览](art/characters/black-bolt/flight.png)
![泰瑞根蜕变舱四视图](art/structures/terrigen-chamber/preview.png)

**已合入主线 · 新角色快银 + 哨兵计划与变种人暴露警报**

新增电影版 **快银（Quicksilver）**（4 档音速调速、平贴水面疾跑、贴墙跑酷、1:1 3D 残影、可选自动上下护目镜与「子弹时间 · 瓶中时光」延迟伤害/弹幕手拨反弹/高速救人）；[哨兵工厂](docs/哨兵工厂.md)会在主世界新区块生成，主世界变种人释放能力会积累 X 基因暴露值并触发重型哨兵轨道空投，可用磁屏信号干扰器反制。

![电影版快银模型四视图，离线渲染](art/characters/quicksilver/preview.png)

| 你想做什么 | 从这里开始 |
| --- | --- |
| 安装、合成、切换基因 | [玩家使用说明](使用说明.md) |
| 首次加入开发 | [开发环境](docs/开发环境.md) → [分支与提交](CONTRIBUTING.md) |
| 用 ChatGPT、Codex 或 Gemini 开发 | [AI 约定](AGENTS.md) → [主线交接](HANDOFF.md) → [个人记录](docs/developers/README.md) |
| 定位角色、界面或模型 | [项目架构](docs/项目架构.md) |

## 给两位开发者

每个人用自己的 GitHub 账号和独立克隆。分支格式为 `codex/<GitHub用户名>/<任务>`。仓库拥有者是 @OTtysr，克隆仓库的合作者请使用自己的账号。即使双方都用 ChatGPT，也不要共用个人记录。

## 快速构建

在已安装 JDK 17 的项目根目录运行 `.\gradlew.bat build`，Linux 或 macOS 用 `./gradlew build`。首次构建需要联网。生成的模组在 `build/libs/`。仓库仅收录[发布包校验值](releases/SHA256SUMS.txt)，克隆不会获得本地发布包或存档。

项目采用 [mods.toml](src/main/resources/META-INF/mods.toml) 所列许可。保留 [X 教授皮肤授权与署名](src/main/resources/META-INF/xavier-film-skin/NOTICE.md)。

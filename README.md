# X 世代 · X Generation

Minecraft Java 1.20.1 的 Forge 超能力模组。玩家通过化石、变种人样本或泰瑞根获得能力，在人工基因编辑器里切换角色，并保留自己的皮肤和装备。

**当前版本 1.0.0-alpha.19** · Forge 47.4.28 · JDK 17 · [版本记录](CHANGELOG.md)

**开发分支 1.0.0-alpha.20-dev · 哨兵计划**

[哨兵工厂](docs/哨兵工厂.md)会在主世界新区块生成。可以从正门迎战重型哨兵，也可以沿检修通道提前关闭装配台。主线 alpha.19 尚未包含工厂。

![万磁王模型四视图，离线渲染](art/characters/magneto-review/preview.png)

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

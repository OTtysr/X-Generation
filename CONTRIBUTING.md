# 协作流程

## 初次加入

接受私有仓库邀请后，在自己的电脑用自己的账号登录。以下命令用于 PowerShell，需 Git 和 GitHub CLI。已克隆者跳过 clone，进入现有克隆。不要复制别人的 .git、令牌、缓存或游戏目录。

~~~powershell
gh auth login --hostname github.com --git-protocol https --web
gh repo clone OTtysr/X-Generation
Set-Location X-Generation
gh auth status
git remote -v
~~~

确认当前账号就是本人。首次配置仅影响当前克隆及其 worktree。若本人已指定其他有效提交署名，保留其设置并记录对应关系。

~~~powershell
$account = gh api user | ConvertFrom-Json
if (!$account.login -or !$account.id) { throw '无法确认账号' }
git config --local user.name $account.login
git config --local user.email "$($account.id)+$($account.login)@users.noreply.github.com"
git var GIT_AUTHOR_IDENT
~~~

## 开始任务

先读 [AI 约定](AGENTS.md) 与 [主线交接](HANDOFF.md)，确认当前目录、账号、origin 和分工。使用干净的独立克隆。已有改动时保留现场，先辨认归属。将示例任务名换成自己的短名。

~~~powershell
$me = gh api user --jq .login
if ($LASTEXITCODE -ne 0 -or !$me) { throw '未确认账号' }
git status --short --branch
git worktree list
git fetch origin
if ($LASTEXITCODE -ne 0) { throw '同步失败' }
$task = 'magneto-preview'
$branch = "codex/$me/$task"
git switch --no-track -c $branch origin/main
if ($LASTEXITCODE -ne 0) { throw '建分支失败，检查是否已有同名任务' }
git rev-parse --short HEAD
~~~

已有任务先查看 `git branch -avv`，切回本人原分支继续。若只有远端分支，可用 `git switch --track "origin/$branch"`。同一人并行开多个 AI 会话时，每个任务使用独立工作目录。先在任务或草稿 PR 说明负责人、范围、基线和预计修改文件。

## 提交与评审

1. 按[开发环境](docs/开发环境.md)验证。只更新[自己的记录](docs/developers/README.md)，通用文档随功能修改。主线汇总由整合人维护。
2. 用 `git add -- 文件路径` 逐项暂存，检查 `git diff --cached --stat`、`git diff --cached --check` 和 `git diff --cached`。用实际改动概括提交标题，正文写明工具和测试结果。
3. 经委托人授权后，确认当前分支归本人，再运行以下命令。新开终端需重新获取账号和分支。

~~~powershell
$me = gh api user --jq .login
$branch = git branch --show-current
if (!$me -or !$branch.StartsWith("codex/$me/")) { throw '当前分支与登录账号不符' }
git push -u origin $branch
if ($LASTEXITCODE -ne 0) { throw '推送失败，先核对权限和远端变更' }
gh pr create --draft --base main --head $branch --web
~~~

PR 写明负责人、工具、基线、影响范围、验证结果、未测项与关联记录。模型附预览，玩法写复现步骤。没有权限时联系仓库拥有者，不借用他人账号。

## 同步与整合

在干净的本人任务分支先 `git fetch origin`，再 `git merge origin/main`。冲突时查看 `git status`，逐项协调，保留两人记录。二进制模型与贴图由双方确认成套版本。需退出本次未完成的合并时用 `git merge --abort`。禁止强推或覆盖他人工作。

保留北京时间 23:00 的约定整合窗口，由当轮指定整合人处理。无可合并项则跳过。整合人复核差异、构建与相关单人验证，在合并时更新 [HANDOFF.md](HANDOFF.md)，发布时同步版本、玩法说明、变更记录及 SHA-256。未测项须明示。单独的文档变更检查链接与命令即可。

以上是团队约定。此文件不会启用 GitHub 分支保护、自动合并或定时任务。

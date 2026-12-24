---
name: worktree-setup
description: Knows 项目在 Windows PowerShell 5.1 下创建、初始化与清理 git worktree 的标准步骤与共用地雷（Maven 仓库共享、前端独立离线安装、本地敏感配置复制、本机单份 MySQL/Redis 与定时任务冲突防范）。进入或创建并行 worktree 时使用。
---

# Knows Worktree 环境配置与共用地雷

何时需要独立 worktree（大改动、多波次并行或高风险试错）沿根 [AGENTS.md](../../../AGENTS.md#git)；同 worktree 内多卡并行防撞契约见 [派发与交回规范](../development-workflow/references/dispatch.md)。本页只讲开了 worktree 之后在 Windows 环境下怎么配、有哪些共用地雷。

## 一、三项共用地雷（worktree 隔离代码但隔离不了）

1. **前端 `node_modules` 严禁软链主仓**：必须在 worktree 自己的 `vue/RuoYi-Vue3` 目录执行离线冻结安装，让 `node_modules` 成为真实目录，避免 Vite 路径解析串回主仓或损坏依赖。
2. **被 `.gitignore` 忽略的本地敏感配置不会自动带入**：如 `ruoyi-backend/ruoyi-admin/src/main/resources/application-dashscope.yml`、`application-druid.local.yml`、`vue/RuoYi-Vue3/.env.local` 等，需按需从主仓复制（严禁纳入 Git）。环境变量（`DASHSCOPE_API_KEY`、`DB_USERNAME`、`DB_PASSWORD`、`TOKEN_SECRET`、`MAIL_*`）仍由系统/终端进程快照继承，详见 [docs/DEPLOY.md](../../../docs/DEPLOY.md)。
3. **本机 MySQL `knows` 库、Redis 0 号库与 `@Scheduled` 定时任务是单份共享资源**：
   - 两个 worktree 同时启动后端 `RuoYiApplication` 会争抢 8080 端口，且并发执行 `@Scheduled`（投递提醒每分钟扫描、会话归档、周报生成）并共用同一份数据库与 Redis 限流计数；
   - **规矩**：同一时间只启动一个后端实例；若只做编译/纯逻辑 L1 单测（不连库、不启容器），可并行但须在各自 worktree 独立运行，互不干扰 `target/`。
   - **后端 Maven 依赖**：天然共享本机 `~/.m2/repository`，无需复制或软链。

## 二、创建与初始化（Windows PowerShell 5.1）

```powershell
$MAIN = (git rev-parse --show-toplevel)
$W = "E:\Users\DEll\A_projects\Knows-wt-<主题>"

# 1. 从 master 切出新分支并创建 worktree
git worktree add -b feat/<主题> $W master

# 2. 按需复制被忽略的本地敏感配置（不覆盖已有文件）
foreach ($rel in @(
  "ruoyi-backend\ruoyi-admin\src\main\resources\application-dashscope.yml",
  "ruoyi-backend\ruoyi-admin\src\main\resources\application-druid.local.yml",
  "vue\RuoYi-Vue3\.env.local"
)) {
  $src = Join-Path $MAIN $rel
  $dst = Join-Path $W $rel
  if ((Test-Path $src) -and -not (Test-Path $dst)) { Copy-Item $src $dst }
}

# 3. 涉及前端时，在 worktree 内独立离线安装（缺缓存再回退联网安装）
Push-Location (Join-Path $W "vue\RuoYi-Vue3")
pnpm install --frozen-lockfile --offline
if ($LASTEXITCODE -ne 0) { pnpm install --frozen-lockfile }
Pop-Location
```

> 后端构建提示：若系统 PATH 未检出 `mvn`，可沿 [docs/DEPLOY.md](../../../docs/DEPLOY.md) 使用本机已验证的 Maven 路径并显式设置 `JAVA_HOME`（JDK 17）。

## 三、合回与拆除

1. 在 worktree 内完成代码、独立审查、`git diff` 三对账与构建/测试验证并提交。
2. 切回主仓 `master` 合并后，清理 worktree 与临时分支：

```powershell
git worktree remove $W
git worktree list
git branch -d feat/<主题>
git status --short
```

> 确认主仓未受污染、无残留后台 `java.exe` / `node.exe` 占用 worktree 目录；若因文件句柄占用无法删除，先停止该 worktree 启动的进程再执行 `remove`。

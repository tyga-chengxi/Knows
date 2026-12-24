$ErrorActionPreference = "Stop"

$repoRoot = (git rev-parse --show-toplevel).Trim()
if (-not $repoRoot) {
    Write-Error "未检测到 Git 仓库根目录。"
    exit 1
}

Push-Location $repoRoot
try {
    git config core.hooksPath scripts/git-hooks
    $configured = (git config --get core.hooksPath).Trim()
    Write-Host "[OK] 已启用 Knows Git 钩子目录: $configured"
    Write-Host "     推送时将自动执行 scripts/git-hooks/pre-push（仅运行 node scripts/run-guards.mjs）。"
} finally {
    Pop-Location
}

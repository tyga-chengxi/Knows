#!/usr/bin/env sh
set -eu

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT"

chmod +x scripts/git-hooks/pre-push
git config core.hooksPath scripts/git-hooks

CONFIGURED="$(git config --get core.hooksPath)"
echo "[OK] 已启用 Knows Git 钩子目录: $CONFIGURED"
echo "     推送时将自动执行 scripts/git-hooks/pre-push（仅运行 node scripts/run-guards.mjs）。"

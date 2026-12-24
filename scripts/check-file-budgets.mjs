import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_BASELINE_PATH = path.join(__dirname, 'file-budgets-baseline.json');

const SKIP_DIRS = new Set(['.git', 'node_modules', 'target', 'dist', 'logs']);

function toPosix(p) {
  return p.split(path.sep).join('/');
}

export function countPhysicalLines(content) {
  if (!content) return 0;
  return content.replace(/\r?\n$/, '').split(/\r?\n/).length;
}

function listCandidateFiles(rootDir) {
  if (fs.existsSync(path.join(rootDir, '.git'))) {
    try {
      const out = execFileSync('git', ['ls-files', '-z'], { cwd: rootDir, encoding: 'utf8' });
      return out.split('\0').filter(Boolean);
    } catch {
      // Fall back to filesystem walk when git is unavailable
    }
  }
  const results = [];
  function walk(dir, relPrefix) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      if (SKIP_DIRS.has(entry.name)) continue;
      const rel = relPrefix ? `${relPrefix}/${entry.name}` : entry.name;
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full, rel);
      } else if (entry.isFile()) {
        results.push(rel);
      }
    }
  }
  walk(rootDir, '');
  return results;
}

export function getFileBudgetRule(relPath) {
  const p = toPosix(relPath);
  if (/^ruoyi-backend\/ruoyi-admin\/src\/test\/.*\.java$/.test(p)) {
    return { category: '后端测试文件', limit: 600 };
  }
  if (/^vue\/RuoYi-Vue3\/src\/.*\.(?:test|spec)\.[cm]?[jt]sx?$/.test(p)) {
    return { category: '前端测试文件', limit: 600 };
  }
  if (/^scripts\/__tests__\/.*\.[cm]?[jt]s$/.test(p)) {
    return { category: '守卫测试文件', limit: 600 };
  }
  if (/^ruoyi-backend\/ruoyi-admin\/src\/main\/java\/com\/ruoyi\/knows\/controller\/[^/]+\.java$/.test(p)) {
    return { category: 'Java Controller', limit: 300 };
  }
  if (/^ruoyi-backend\/ruoyi-admin\/src\/main\/java\/com\/ruoyi\/knows\/service\/impl\/[^/]+Impl\.java$/.test(p)) {
    return { category: 'Java ServiceImpl', limit: 600 };
  }
  if (/^vue\/RuoYi-Vue3\/src\/views\/knows\/.*\/index\.vue$/.test(p)) {
    return { category: 'Vue 页面 index.vue', limit: 500 };
  }
  if (/^vue\/RuoYi-Vue3\/src\/views\/knows\/.*\.(?:vue|[cm]?[jt]s)$/.test(p)) {
    return { category: 'Vue 子组件/composable/model', limit: 300 };
  }
  if (/^vue\/RuoYi-Vue3\/src\/knows-core\/.*\.[cm]?[jt]s$/.test(p)) {
    return { category: 'Knows 前端底座', limit: 300 };
  }
  if (/^vue\/RuoYi-Vue3\/src\/api\/knows\/.*\.[cm]?[jt]s$/.test(p)) {
    return { category: '前端 API 文件', limit: 250 };
  }
  return null;
}

export function checkFileBudgets({
  rootDir = process.cwd(),
  baselinePath = DEFAULT_BASELINE_PATH,
  baselineData = null,
} = {}) {
  const start = performance.now();
  const issues = [];

  let baseline = baselineData;
  if (!baseline) {
    if (!fs.existsSync(baselinePath)) {
      issues.push(`缺少文件预算基线文件: ${baselinePath}`);
      return { ok: false, checkedFiles: 0, issues, durationMs: Math.round(performance.now() - start) };
    }
    baseline = JSON.parse(fs.readFileSync(baselinePath, 'utf8'));
  }

  const frozenFiles = baseline.frozenFiles || {};
  const files = listCandidateFiles(rootDir);
  let checkedFiles = 0;

  for (const rel of files) {
    const p = toPosix(rel);
    const rule = getFileBudgetRule(p);
    if (!rule) continue;

    const fullPath = path.join(rootDir, p);
    if (!fs.existsSync(fullPath)) continue;

    checkedFiles++;
    const lines = countPhysicalLines(fs.readFileSync(fullPath, 'utf8'));
    const frozen = frozenFiles[p];

    if (frozen) {
      const cap = frozen.baselineLines;
      if (lines > cap) {
        issues.push(
          `${p}: ${lines} 行，超过冻结基线 ${cap} 行（预算 ${rule.limit} 行，存量超限只减不增）`
        );
      }
    } else if (lines > rule.limit) {
      issues.push(`${p}: ${lines} 行，超过 ${rule.category} 预算上限 ${rule.limit} 行`);
    }
  }

  return {
    ok: issues.length === 0,
    checkedFiles,
    issues,
    durationMs: Math.round(performance.now() - start),
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const res = checkFileBudgets();
  if (res.ok) {
    console.log(`[PASS] check-file-budgets: 已检查 ${res.checkedFiles} 个受控代码/测试文件 (${res.durationMs}ms)`);
  } else {
    console.error(`[FAIL] check-file-budgets (${res.durationMs}ms):`);
    for (const issue of res.issues) {
      console.error(`  - ${issue}`);
    }
    process.exitCode = 1;
  }
}

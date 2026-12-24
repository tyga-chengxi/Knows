import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

export const MAX_QUARANTINE_COUNT = 5;

const SKIP_DIRS = new Set(['.git', 'node_modules', 'target', 'dist', 'logs']);
const QUARANTINE_RE = /QUARANTINE:\s*([^|\r\n]+?)\s*\|\s*([^|\r\n]+?)\s*\|\s*到期\s*(\d{4}-\d{2}-\d{2})/;
const ONLY_RE = /\b(?:describe|it|test|context|suite)\.only\s*\(|\b(?:fit|fdescribe)\s*\(/;
const JS_SKIP_RE = /\b(?:describe|it|test|context|suite)\.skip\s*\(|\b(?:xit|xdescribe)\s*\(/;
const JAVA_DISABLED_RE = /@Disabled\b(?:\s*\(([^)]*)\))?/;

function toPosix(p) {
  return p.split(path.sep).join('/');
}

function getTodayStr() {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, '0');
  const d = String(now.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function isValidIsoDate(dateStr) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) return false;
  const [y, m, d] = dateStr.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d));
  return dt.getUTCFullYear() === y && dt.getUTCMonth() === m - 1 && dt.getUTCDate() === d;
}

function listCandidateFiles(rootDir) {
  if (fs.existsSync(path.join(rootDir, '.git'))) {
    try {
      const out = execFileSync('git', ['ls-files', '-z'], { cwd: rootDir, encoding: 'utf8' });
      return out.split('\0').filter(Boolean);
    } catch {
      // Fall back to filesystem walk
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

function isTargetTestFile(relPath) {
  const p = toPosix(relPath);
  if (/^ruoyi-backend\/ruoyi-admin\/src\/test\/.*\.java$/.test(p)) return 'java';
  if (/^vue\/RuoYi-Vue3\/src\/.*\.(?:test|spec)\.[cm]?[jt]sx?$/.test(p)) return 'js';
  if (/^vue\/RuoYi-Vue3\/src\/test\/.*\.[cm]?[jt]sx?$/.test(p)) return 'js';
  if (/^scripts\/__tests__\/.*\.[cm]?[jt]s$/.test(p)) return 'js';
  return null;
}

function isCommentLine(line) {
  return /^\s*(?:\/\/|\/\*|\*|\*\/)/.test(line);
}

export function checkQuarantine({
  rootDir = process.cwd(),
  today = getTodayStr(),
  maxQuarantine = MAX_QUARANTINE_COUNT,
} = {}) {
  const start = performance.now();
  const issues = [];
  const entries = [];
  const files = listCandidateFiles(rootDir);
  let scannedFiles = 0;

  for (const rel of files) {
    const kind = isTargetTestFile(rel);
    if (!kind) continue;

    const fullPath = path.join(rootDir, rel);
    if (!fs.existsSync(fullPath)) continue;

    scannedFiles++;
    const p = toPosix(rel);
    const lines = fs.readFileSync(fullPath, 'utf8').split(/\r?\n/);

    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      if (isCommentLine(line)) continue;

      if (kind === 'js') {
        if (ONLY_RE.test(line)) {
          issues.push(`${p}:${i + 1} 严禁提交 .only / fit / fdescribe 用例`);
        }

        if (JS_SKIP_RE.test(line)) {
          const contextLines = [];
          for (let j = Math.max(0, i - 3); j <= i; j++) {
            contextLines.push(lines[j]);
          }
          const qMatch = contextLines.join('\n').match(QUARANTINE_RE);
          if (!qMatch) {
            issues.push(
              `${p}:${i + 1} 未登记的 skip 用例，须在同行或上方注释写明 QUARANTINE: <根因> | <负责人> | 到期 yyyy-MM-dd`
            );
          } else {
            const [, reason, owner, dueDate] = qMatch;
            if (!isValidIsoDate(dueDate)) {
              issues.push(`${p}:${i + 1} QUARANTINE 到期日格式无效: ${dueDate}`);
            } else {
              entries.push({ file: p, line: i + 1, reason, owner, dueDate });
              if (dueDate < today) {
                issues.push(`${p}:${i + 1} 隔离用例已过期（到期 ${dueDate} < 当前 ${today}，负责人 ${owner}）`);
              }
            }
          }
        }
      } else if (kind === 'java') {
        const disabledMatch = line.match(JAVA_DISABLED_RE);
        if (disabledMatch) {
          const argText = disabledMatch[1] || '';
          const qMatch = argText.match(QUARANTINE_RE);
          if (!qMatch) {
            issues.push(
              `${p}:${i + 1} 未登记的 @Disabled，须写明 @Disabled("QUARANTINE: <根因> | <负责人> | 到期 yyyy-MM-dd")`
            );
          } else {
            const [, reason, owner, dueDate] = qMatch;
            if (!isValidIsoDate(dueDate)) {
              issues.push(`${p}:${i + 1} @Disabled QUARANTINE 到期日格式无效: ${dueDate}`);
            } else {
              entries.push({ file: p, line: i + 1, reason, owner, dueDate });
              if (dueDate < today) {
                issues.push(`${p}:${i + 1} 隔离用例已过期（到期 ${dueDate} < 当前 ${today}，负责人 ${owner}）`);
              }
            }
          }
        }
      }
    }
  }

  if (entries.length > maxQuarantine) {
    issues.push(`全仓隔离用例总数 ${entries.length} 处，超过上限 ${maxQuarantine} 处`);
  }

  return {
    ok: issues.length === 0,
    scannedFiles,
    quarantineCount: entries.length,
    entries,
    issues,
    durationMs: Math.round(performance.now() - start),
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const res = checkQuarantine();
  if (res.ok) {
    console.log(
      `[PASS] check-quarantine: 已扫描 ${res.scannedFiles} 个测试文件，隔离条目 ${res.quarantineCount}/${MAX_QUARANTINE_COUNT} 处 (${res.durationMs}ms)`
    );
  } else {
    console.error(`[FAIL] check-quarantine (${res.durationMs}ms):`);
    for (const issue of res.issues) {
      console.error(`  - ${issue}`);
    }
    process.exitCode = 1;
  }
}

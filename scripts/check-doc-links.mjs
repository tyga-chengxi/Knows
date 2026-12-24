import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

export const REQUIRED_RULE_FILES = [
  '.claude/rules/ai-prompt-rag.md',
  '.claude/rules/backend.md',
  '.claude/rules/frontend.md',
  '.claude/rules/sql-migration.md',
  '.claude/rules/testing.md',
];

export const MAX_PENDING_OBSERVATIONS = 10;

function toPosix(p) {
  return p.split(path.sep).join('/');
}

function walkMarkdownFiles(rootDir, relDir) {
  const fullDir = path.join(rootDir, relDir);
  if (!fs.existsSync(fullDir)) return [];
  const results = [];
  function walk(dir, prefix) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const rel = `${prefix}/${entry.name}`;
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full, rel);
      } else if (entry.isFile() && entry.name.endsWith('.md')) {
        results.push(rel);
      }
    }
  }
  walk(fullDir, relDir);
  return results;
}

export function collectControlledMarkdownFiles(rootDir) {
  const fixedFiles = [
    'AGENTS.md',
    'GEMINI.md',
    'CLAUDE.md',
    'docs/README.md',
    'docs/templates/plan.md',
    'docs/audits/README.md',
  ];
  const dirs = [
    '.claude/rules',
    '.claude/skills',
    '.claude/agents',
    '.agents',
    'docs/status',
  ];

  const found = new Set();
  for (const rel of fixedFiles) {
    if (fs.existsSync(path.join(rootDir, rel))) {
      found.add(rel);
    }
  }
  for (const dir of dirs) {
    for (const rel of walkMarkdownFiles(rootDir, dir)) {
      found.add(rel);
    }
  }
  return [...found].sort();
}

export function slugifyHeading(heading) {
  return heading
    .trim()
    .replace(/<[^>]+>/g, '')
    .replace(/\[([^\]]+)\]\([^)]*\)/g, '$1')
    .replace(/[`*_~]/g, '')
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s-]/gu, '')
    .replace(/\s+/g, '-');
}

export function extractMarkdownAnchors(content) {
  const anchors = new Set();
  const counts = new Map();
  const lines = content.split(/\r?\n/);
  let inFence = false;

  for (const line of lines) {
    if (/^\s*(?:`{3,}|~{3,})/.test(line)) {
      inFence = !inFence;
      continue;
    }
    if (inFence) continue;
    const m = line.match(/^#{1,6}\s+(.+?)\s*#*\s*$/);
    if (!m) continue;
    const base = slugifyHeading(m[1]);
    if (!base) continue;
    const n = counts.get(base) || 0;
    counts.set(base, n + 1);
    anchors.add(n === 0 ? base : `${base}-${n}`);
  }

  return anchors;
}

function checkRuleFrontmatter(rootDir, issues) {
  for (const rel of REQUIRED_RULE_FILES) {
    const full = path.join(rootDir, rel);
    if (!fs.existsSync(full)) {
      issues.push(`${rel}: 缺少必备规则文件`);
      continue;
    }
    const content = fs.readFileSync(full, 'utf8');
    const fm = content.match(/^---\r?\n([\s\S]*?)\r?\n---(?:\r?\n|$)/);
    if (!fm) {
      issues.push(`${rel}: 缺少 YAML frontmatter（必须包含 paths: 头）`);
      continue;
    }
    const body = fm[1];
    const hasPathsKey = /(?:^|\r?\n)paths\s*:/m.test(body);
    const hasPathItem = /(?:^|\r?\n)paths\s*:\s*\r?\n(?:\s*-\s+\S+)/m.test(body);
    if (!hasPathsKey || !hasPathItem) {
      issues.push(`${rel}: frontmatter 缺少非空 paths: 列表`);
    }
  }
}

export function countPendingObservations(yamlContent) {
  const lines = yamlContent.split(/\r?\n/);
  let inObservations = false;
  let foundKey = false;
  let count = 0;

  for (const rawLine of lines) {
    const line = rawLine.replace(/#.*$/, '');
    if (!line.trim()) continue;

    const topMatch = line.match(/^([A-Za-z0-9_-]+)\s*:\s*(.*)$/);
    if (topMatch) {
      const key = topMatch[1];
      const rest = topMatch[2].trim();
      if (key === 'observations') {
        foundKey = true;
        if (rest === '[]') {
          return { foundKey: true, count: 0 };
        }
        inObservations = true;
      } else {
        inObservations = false;
      }
      continue;
    }

    if (inObservations && /^\s*-\s+\S/.test(line)) {
      count++;
    }
  }

  return { foundKey, count };
}

function checkPendingObservations(rootDir, issues, maxObservations) {
  const rel = 'docs/status/pending-observations.yaml';
  const full = path.join(rootDir, rel);
  if (!fs.existsSync(full)) {
    issues.push(`${rel}: 缺少到期观察清单`);
    return 0;
  }
  const content = fs.readFileSync(full, 'utf8');
  const { foundKey, count } = countPendingObservations(content);
  if (!foundKey) {
    issues.push(`${rel}: 缺少 observations 顶层字段`);
    return 0;
  }
  if (count > maxObservations) {
    issues.push(`${rel}: 当前 ${count} 条，超过硬上限 ${maxObservations} 条`);
  }
  return count;
}

export function checkDocLinks({
  rootDir = process.cwd(),
  maxObservations = MAX_PENDING_OBSERVATIONS,
} = {}) {
  const start = performance.now();
  const issues = [];
  const mdFiles = collectControlledMarkdownFiles(rootDir);
  const anchorCache = new Map();

  function getAnchors(relPath) {
    if (!anchorCache.has(relPath)) {
      const full = path.join(rootDir, relPath);
      anchorCache.set(relPath, extractMarkdownAnchors(fs.readFileSync(full, 'utf8')));
    }
    return anchorCache.get(relPath);
  }

  const rootResolved = path.resolve(rootDir);

  for (const md of mdFiles) {
    const content = fs.readFileSync(path.join(rootDir, md), 'utf8');
    const lines = content.split(/\r?\n/);
    let inFence = false;

    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      if (/^\s*(?:`{3,}|~{3,})/.test(line)) {
        inFence = !inFence;
        continue;
      }
      if (inFence) continue;

      const stripped = line.replace(/`[^`]*`/g, '');
      if (/<a\s+(?:id|name)\s*=/i.test(stripped)) {
        issues.push(`${md}:${i + 1} 禁止使用 HTML <a id/name> 锚点标签，请使用原生 Markdown 标题锚点`);
      }

      const re = /!?\[[^\]]*\]\(([^)]+)\)/g;
      let m;
      while ((m = re.exec(stripped)) !== null) {
        let rawTarget = m[1].trim();
        if (!rawTarget || /^(?:https?:|mailto:|tel:|data:|javascript:)/i.test(rawTarget)) continue;
        rawTarget = rawTarget.replace(/\s+["'][^"']*["']\s*$/, '').replace(/^<|>$/g, '');

        const hashIdx = rawTarget.indexOf('#');
        const filePart = hashIdx >= 0 ? rawTarget.slice(0, hashIdx) : rawTarget;
        const anchorPart = hashIdx >= 0 ? decodeURIComponent(rawTarget.slice(hashIdx + 1)) : '';

        const targetRel = filePart
          ? toPosix(path.posix.normalize(path.posix.join(path.posix.dirname(md), decodeURIComponent(filePart))))
          : md;
        const targetAbs = path.resolve(rootResolved, targetRel);

        if (!targetAbs.startsWith(rootResolved + path.sep) && targetAbs !== rootResolved) {
          issues.push(`${md}:${i + 1} 链接越出仓库根目录: ${rawTarget}`);
          continue;
        }
        if (!fs.existsSync(targetAbs)) {
          issues.push(`${md}:${i + 1} 断链: ${rawTarget} -> ${targetRel}`);
          continue;
        }
        if (anchorPart && targetRel.endsWith('.md')) {
          const anchors = getAnchors(targetRel);
          const normalized = anchorPart.toLowerCase();
          if (!anchors.has(anchorPart) && !anchors.has(normalized)) {
            issues.push(`${md}:${i + 1} 锚点不存在: ${rawTarget} (目标 ${targetRel} 无 #${anchorPart})`);
          }
        }
      }
    }
  }

  checkRuleFrontmatter(rootDir, issues);
  const observationCount = checkPendingObservations(rootDir, issues, maxObservations);

  return {
    ok: issues.length === 0,
    checkedDocs: mdFiles.length,
    observationCount,
    issues,
    durationMs: Math.round(performance.now() - start),
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const res = checkDocLinks();
  if (res.ok) {
    console.log(
      `[PASS] check-doc-links: 已检查 ${res.checkedDocs} 份受控文档、5 份 rules paths 头、到期观察 ${res.observationCount}/${MAX_PENDING_OBSERVATIONS} 条 (${res.durationMs}ms)`
    );
  } else {
    console.error(`[FAIL] check-doc-links (${res.durationMs}ms):`);
    for (const issue of res.issues) {
      console.error(`  - ${issue}`);
    }
    process.exitCode = 1;
  }
}

import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

const SKIP_DIRS = new Set(['.git', 'node_modules', 'target', 'dist', 'logs']);
const BINARY_EXT_RE = /\.(?:png|jpe?g|gif|ico|webp|bmp|woff2?|ttf|eot|otf|svg|pdf|docx?|xlsx?|pptx?|zip|tar|gz|jar|class|mp3|wav|mp4|webm|exe|dll|so|dylib)$/i;

const PLACEHOLDER_VALUE_RE = /^(?:sk-x+|sk-(?:your|example|test|demo|fake|mock|placeholder)[a-z0-9_-]*|<[^>]+>|\$\{[^}]+\}|your[_-][a-z0-9_-]+|change[_-]?me|placeholder|example|dummy|null|undefined|true|false|\*+)$/i;

function toPosix(p) {
  return p.split(path.sep).join('/');
}

function listTrackedOrLocalFiles(rootDir) {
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

function isPlaceholder(raw) {
  const cleaned = raw.trim().replace(/^['"]|['"]$/g, '').replace(/[;,`。.]+$/, '');
  if (!cleaned) return true;
  if (PLACEHOLDER_VALUE_RE.test(cleaned)) return true;
  if (/^\$\{[^}]+\}$/.test(cleaned)) return true;
  if (/^<.*>$/.test(cleaned)) return true;
  return false;
}

function lineNumberAt(content, index) {
  let line = 1;
  for (let i = 0; i < index; i++) {
    if (content.charCodeAt(i) === 10) line++;
  }
  return line;
}

function scanContent(relPath, content) {
  const hits = [];
  const p = toPosix(relPath);
  const isConfigFile = /\.(?:ya?ml|properties|env|json|conf|ini)$/i.test(p);

  const rules = [
    {
      name: 'API Key (sk-*)',
      re: /\bsk-[A-Za-z0-9_-]{6,}\b/g,
      check: (m) => !isPlaceholder(m[0]),
    },
    {
      name: 'MySQL 明文口令参数 (-p / --password=)',
      re: /\bmysql(?:dump)?\b[^\r\n]*?\s+(?:--password=|-p)([A-Za-z0-9!@#%^&*_+=.,:/?-]+)/gi,
      check: (m) => !isPlaceholder(m[1]),
    },
    {
      name: '私钥块 (PRIVATE KEY)',
      re: /-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----/g,
      check: () => true,
    },
    {
      name: 'GitHub Token',
      re: /\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\b/g,
      check: () => true,
    },
    {
      name: 'AWS Access Key',
      re: /\bAKIA[0-9A-Z]{16}\b/g,
      check: () => true,
    },
    {
      name: '硬编码 Bearer Token',
      re: /\bBearer\s+([A-Za-z0-9._-]{24,})\b/g,
      check: (m) => !isPlaceholder(m[1]),
    },
    {
      name: '敏感环境变量明文赋值',
      re: /\b(?:DASHSCOPE_API_KEY|DB_PASSWORD|MAIL_PASSWORD|TOKEN_SECRET|DRUID_PASSWORD)\s*[:=]\s*(['"]?)([^'"\r\n#}]+)\1/g,
      check: (m) => {
        const val = m[2].trim();
        if (!val || /^[\s`${<]/.test(val)) return false;
        return !isPlaceholder(val);
      },
    },
  ];

  for (const rule of rules) {
    rule.re.lastIndex = 0;
    let m;
    while ((m = rule.re.exec(content)) !== null) {
      if (!rule.check(m)) continue;
      const line = lineNumberAt(content, m.index);
      hits.push(`${p}:${line} [${rule.name}] 检测到疑似明文密钥/口令`);
    }
  }

  if (isConfigFile) {
    const lines = content.split(/\r?\n/);
    for (let i = 0; i < lines.length; i++) {
      const lineText = lines[i];
      if (/^\s*#/.test(lineText)) continue;
      const m = lineText.match(/^\s*(?:password|secret|api[-_]?key|accessKeySecret)\s*[:=]\s*(.+?)\s*$/i);
      if (!m) continue;
      const rawVal = m[1].replace(/\s+#.*$/, '').trim();
      if (!rawVal || rawVal === '""' || rawVal === "''") continue;
      if (isPlaceholder(rawVal)) continue;
      hits.push(`${p}:${i + 1} [配置文件明文凭据] 禁止在受跟踪配置中写入明文口令/密钥`);
    }
  }

  return hits;
}

export function checkSecrets({ rootDir = process.cwd() } = {}) {
  const start = performance.now();
  const issues = [];
  const files = listTrackedOrLocalFiles(rootDir);
  let scannedFiles = 0;

  for (const rel of files) {
    if (BINARY_EXT_RE.test(rel)) continue;
    const fullPath = path.join(rootDir, rel);
    if (!fs.existsSync(fullPath)) continue;
    let content;
    try {
      content = fs.readFileSync(fullPath, 'utf8');
    } catch {
      continue;
    }
    scannedFiles++;
    issues.push(...scanContent(rel, content));
  }

  return {
    ok: issues.length === 0,
    scannedFiles,
    issues,
    durationMs: Math.round(performance.now() - start),
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const res = checkSecrets();
  if (res.ok) {
    console.log(`[PASS] check-secrets: 已扫描 ${res.scannedFiles} 个受跟踪文件 (${res.durationMs}ms)`);
  } else {
    console.error(`[FAIL] check-secrets (${res.durationMs}ms):`);
    for (const issue of res.issues) {
      console.error(`  - ${issue}`);
    }
    process.exitCode = 1;
  }
}

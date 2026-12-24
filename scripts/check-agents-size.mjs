import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

export const AGENTS_MAX_BYTES = 16384;

export function checkAgentsSize({ rootDir = process.cwd(), maxBytes = AGENTS_MAX_BYTES } = {}) {
  const start = performance.now();
  const issues = [];
  const filePath = path.join(rootDir, 'AGENTS.md');

  if (!fs.existsSync(filePath)) {
    issues.push('缺少根目录 AGENTS.md');
    return { ok: false, bytes: 0, maxBytes, issues, durationMs: Math.round(performance.now() - start) };
  }

  const buf = fs.readFileSync(filePath);
  const bytes = buf.byteLength;

  if (bytes >= 3 && buf[0] === 0xef && buf[1] === 0xbb && buf[2] === 0xbf) {
    issues.push('AGENTS.md 含 UTF-8 BOM（0xEF 0xBB 0xBF），须改为无 BOM UTF-8');
  }

  try {
    new TextDecoder('utf-8', { fatal: true }).decode(buf);
  } catch {
    issues.push('AGENTS.md 不是有效的 UTF-8 编码');
  }

  if (bytes > maxBytes) {
    issues.push(`AGENTS.md 大小 ${bytes} B 超过上限 ${maxBytes} B`);
  }

  return {
    ok: issues.length === 0,
    bytes,
    maxBytes,
    issues,
    durationMs: Math.round(performance.now() - start),
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const res = checkAgentsSize();
  if (res.ok) {
    console.log(`[PASS] check-agents-size: AGENTS.md ${res.bytes}/${res.maxBytes} B (${res.durationMs}ms)`);
  } else {
    console.error(`[FAIL] check-agents-size (${res.durationMs}ms):`);
    for (const issue of res.issues) {
      console.error(`  - ${issue}`);
    }
    process.exitCode = 1;
  }
}

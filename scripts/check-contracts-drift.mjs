import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { generateContracts, parseErrorsYaml } from './generate-contracts.mjs';

function walkJavaFiles(dir, relPrefix, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const rel = `${relPrefix}/${entry.name}`;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walkJavaFiles(full, rel, out);
    } else if (entry.isFile() && entry.name.endsWith('.java')) {
      out.push({ rel, full });
    }
  }
  return out;
}

/** 从 TurnEventType.java 提取枚举定义的事件名列表（如 TURN_STARTED("turn.started", false)） */
function extractJavaTurnEventNames(javaSrc) {
  const names = new Set();
  const re = /\b[A-Z][A-Z0-9_]*\s*\(\s*"([^"]+)"\s*,\s*(?:true|false)\s*\)/g;
  let m;
  while ((m = re.exec(javaSrc)) !== null) {
    names.add(m[1]);
  }
  return names;
}

export function checkContractsDrift({ rootDir = process.cwd() } = {}) {
  const start = performance.now();
  const issues = [];

  const requiredSources = [
    'contracts/errors.yaml',
    'contracts/events/turn-events.schema.json',
    'contracts/generated/openapi.yaml',
  ];
  for (const rel of requiredSources) {
    if (!fs.existsSync(path.join(rootDir, rel))) {
      issues.push(`缺少契约真源文件: ${rel}`);
    }
  }
  if (issues.length > 0) {
    return {
      ok: false,
      errorCodeCount: 0,
      eventCount: 0,
      endpointCount: 0,
      generatedCount: 0,
      issues,
      durationMs: Math.round(performance.now() - start),
    };
  }

  let genRes;
  try {
    genRes = generateContracts({ rootDir, check: true });
    for (const drift of genRes.drifted) {
      issues.push(drift);
    }
  } catch (err) {
    issues.push(`契约解析/校验失败: ${err.message}`);
    return {
      ok: false,
      errorCodeCount: 0,
      eventCount: 0,
      endpointCount: 0,
      generatedCount: 0,
      issues,
      durationMs: Math.round(performance.now() - start),
    };
  }

  // 校验 1：后端 Java 对 KnowsErrorCode.<CODE> 的引用均存在于 contracts/errors.yaml
  const { errors } = parseErrorsYaml(fs.readFileSync(path.join(rootDir, 'contracts/errors.yaml'), 'utf8'));
  const validCodes = new Set(errors.map((e) => e.code));
  const javaRoot = path.join(rootDir, 'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows');
  const javaFiles = walkJavaFiles(javaRoot, 'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows');
  const refRe = /\bKnowsErrorCode\.([A-Z][A-Z0-9_]+)\b/g;
  for (const file of javaFiles) {
    if (file.rel.endsWith('/KnowsErrorCode.java')) continue;
    const src = fs.readFileSync(file.full, 'utf8');
    let m;
    while ((m = refRe.exec(src)) !== null) {
      if (!validCodes.has(m[1])) {
        issues.push(`${file.rel} 引用了未在 contracts/errors.yaml 登记的错误码 KnowsErrorCode.${m[1]}`);
      }
    }
  }

  // 校验 2：TurnEventType.java 与 contracts/events/turn-events.schema.json 双向一致
  const turnEventJavaPath = path.join(
    rootDir,
    'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/turn/TurnEventType.java'
  );
  if (fs.existsSync(turnEventJavaPath)) {
    const schema = JSON.parse(
      fs.readFileSync(path.join(rootDir, 'contracts/events/turn-events.schema.json'), 'utf8')
    );
    const schemaNames = new Set((schema.events || []).map((e) => e.eventName));
    const javaNames = extractJavaTurnEventNames(fs.readFileSync(turnEventJavaPath, 'utf8'));
    for (const name of javaNames) {
      if (!schemaNames.has(name)) {
        issues.push(`TurnEventType.java 包含未在 turn-events.schema.json 声明的事件 '${name}'`);
      }
    }
    for (const name of schemaNames) {
      if (!javaNames.has(name)) {
        issues.push(`turn-events.schema.json 包含 TurnEventType.java 缺失的事件 '${name}'`);
      }
    }
  }

  return {
    ok: issues.length === 0,
    errorCodeCount: genRes.errorCodeCount,
    eventCount: genRes.eventCount,
    endpointCount: genRes.endpointCount,
    generatedCount: genRes.generatedCount,
    issues,
    durationMs: Math.round(performance.now() - start),
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const res = checkContractsDrift();
  if (res.ok) {
    console.log(
      `[PASS] check-contracts-drift: ${res.generatedCount} 份生成物零漂移，错误码 ${res.errorCodeCount} / 事件 ${res.eventCount} / 端点 ${res.endpointCount} (${res.durationMs}ms)`
    );
  } else {
    console.error(`[FAIL] check-contracts-drift (${res.durationMs}ms):`);
    for (const issue of res.issues) {
      console.error(`  - ${issue}`);
    }
    process.exitCode = 1;
  }
}

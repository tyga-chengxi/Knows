import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

/**
 * 显式带理由白名单：仅用于确经安全评审豁免 @PreAuthorize 的 knows Controller 映射方法。
 * 格式：{ 'KnowsXxxController#methodName': '豁免理由（必填，非空字符串）' }
 */
export const CONTROLLER_AUTH_WHITELIST = Object.freeze({});

const MAPPING_ANNO_RE = /@(?:Get|Post|Put|Delete|Patch|Request)Mapping\b/;
const SQL_PERM_RE = /^knows:[a-zA-Z0-9_-]+(?::[a-zA-Z0-9_-]+)+$/;
const SQL_COMPONENT_RE = /^knows\/[a-zA-Z0-9_-]+(?:\/[a-zA-Z0-9_-]+)*$/;

function toPosix(p) {
  return p.split(path.sep).join('/');
}

function lineNumberAt(text, index) {
  let line = 1;
  for (let i = 0; i < index && i < text.length; i++) {
    if (text.charCodeAt(i) === 10) line++;
  }
  return line;
}

function walkFiles(rootDir, relDir, predicate) {
  const fullDir = path.join(rootDir, relDir);
  if (!fs.existsSync(fullDir)) return [];
  const results = [];
  function walk(dir, prefix) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const rel = `${prefix}/${entry.name}`;
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full, rel);
      } else if (entry.isFile() && predicate(entry.name, rel)) {
        results.push(rel);
      }
    }
  }
  walk(fullDir, toPosix(relDir));
  return results.sort();
}

/**
 * 剥离 SQL 注释（--、#、/* ... *\/），保留字符串字面量与换行符（维持行号不变）。
 */
export function stripSqlComments(sql) {
  let out = '';
  let i = 0;
  const n = sql.length;

  while (i < n) {
    const ch = sql[i];
    const next = sql[i + 1];

    // 字符串或标识符字面量原样保留
    if (ch === "'" || ch === '"' || ch === '`') {
      const quote = ch;
      out += ch;
      i++;
      while (i < n) {
        const c = sql[i];
        out += c;
        if (c === '\\' && quote !== '`' && i + 1 < n) {
          out += sql[i + 1];
          i += 2;
          continue;
        }
        if (c === quote) {
          if (sql[i + 1] === quote) {
            out += sql[i + 1];
            i += 2;
            continue;
          }
          i++;
          break;
        }
        i++;
      }
      continue;
    }

    // 块注释 /* ... */
    if (ch === '/' && next === '*') {
      out += '  ';
      i += 2;
      while (i < n) {
        if (sql[i] === '*' && sql[i + 1] === '/') {
          out += '  ';
          i += 2;
          break;
        }
        out += sql[i] === '\n' ? '\n' : ' ';
        i++;
      }
      continue;
    }

    // 单行注释 -- ... 或 # ...
    if ((ch === '-' && next === '-') || ch === '#') {
      while (i < n && sql[i] !== '\n') {
        out += ' ';
        i++;
      }
      continue;
    }

    out += ch;
    i++;
  }

  return out;
}

/**
 * 剥离 Java/JS 注释（//、/* ... *\/），保留字符串字面量与换行符。
 */
function stripCodeComments(src, { allowTemplate = false } = {}) {
  let out = '';
  let i = 0;
  const n = src.length;

  while (i < n) {
    const ch = src[i];
    const next = src[i + 1];

    if (ch === '"' || ch === "'" || (allowTemplate && ch === '`')) {
      const quote = ch;
      out += ch;
      i++;
      while (i < n) {
        const c = src[i];
        out += c;
        if (c === '\\' && i + 1 < n) {
          out += src[i + 1];
          i += 2;
          continue;
        }
        i++;
        if (c === quote) break;
      }
      continue;
    }

    if (ch === '/' && next === '*') {
      out += '  ';
      i += 2;
      while (i < n) {
        if (src[i] === '*' && src[i + 1] === '/') {
          out += '  ';
          i += 2;
          break;
        }
        out += src[i] === '\n' ? '\n' : ' ';
        i++;
      }
      continue;
    }

    if (ch === '/' && next === '/') {
      while (i < n && src[i] !== '\n') {
        out += ' ';
        i++;
      }
      continue;
    }

    out += ch;
    i++;
  }

  return out;
}

function stripHtmlComments(src) {
  return src.replace(/<!--[\s\S]*?-->/g, (m) => m.replace(/[^\n]/g, ' '));
}

/**
 * 从已去注释的 SQL 文本按分号切分语句（忽略字符串内部的分号），并记录每条语句在原文的起始偏移。
 */
function splitSqlStatements(strippedSql) {
  const statements = [];
  let start = 0;
  let i = 0;
  const n = strippedSql.length;

  while (i < n) {
    const ch = strippedSql[i];
    if (ch === "'" || ch === '"' || ch === '`') {
      const quote = ch;
      i++;
      while (i < n) {
        const c = strippedSql[i];
        if (c === '\\' && quote !== '`' && i + 1 < n) {
          i += 2;
          continue;
        }
        if (c === quote) {
          if (strippedSql[i + 1] === quote) {
            i += 2;
            continue;
          }
          i++;
          break;
        }
        i++;
      }
      continue;
    }

    if (ch === ';') {
      statements.push({ text: strippedSql.slice(start, i), offset: start });
      start = i + 1;
    }
    i++;
  }

  if (start < n) {
    statements.push({ text: strippedSql.slice(start), offset: start });
  }
  return statements;
}

/**
 * 提取 SQL 字符串中的单引号字面量及其偏移量。
 */
function extractSqlSingleQuotedStrings(text, baseOffset) {
  const items = [];
  let i = 0;
  const n = text.length;

  while (i < n) {
    if (text[i] === "'") {
      const start = i;
      i++;
      let val = '';
      while (i < n) {
        if (text[i] === '\\' && i + 1 < n) {
          val += text[i + 1];
          i += 2;
          continue;
        }
        if (text[i] === "'") {
          if (text[i + 1] === "'") {
            val += "'";
            i += 2;
            continue;
          }
          i++;
          break;
        }
        val += text[i];
        i++;
      }
      items.push({ value: val, offset: baseOffset + start });
      continue;
    }
    i++;
  }

  return items;
}

/**
 * 解析单个 SQL 文件中由 INSERT [IGNORE] INTO sys_menu 定义的 knows:* 权限与 knows/* 组件路径。
 */
export function parseSqlRbacDefinitions(sqlContent, relPath = '<sql>') {
  const stripped = stripSqlComments(sqlContent);
  const statements = splitSqlStatements(stripped);
  const perms = new Set();
  const components = [];

  for (const stmt of statements) {
    if (!/^\s*insert\s+(?:ignore\s+)?into\s+`?sys_menu`?\b/i.test(stmt.text)) {
      continue;
    }
    const literals = extractSqlSingleQuotedStrings(stmt.text, stmt.offset);
    for (const lit of literals) {
      const val = lit.value.trim();
      if (SQL_PERM_RE.test(val)) {
        perms.add(val);
      } else if (SQL_COMPONENT_RE.test(val)) {
        components.push({
          component: val,
          file: relPath,
          line: lineNumberAt(stripped, lit.offset),
        });
      }
    }
  }

  return { perms, components };
}

/**
 * 查找从 openIdx 开始的成对括号/方括号结束位置（跳过引号字面量）。
 */
function findMatchingDelimiter(text, openIdx, openChar, closeChar) {
  let depth = 0;
  let i = openIdx;
  const n = text.length;

  while (i < n) {
    const ch = text[i];
    if (ch === '"' || ch === "'" || ch === '`') {
      const quote = ch;
      i++;
      while (i < n) {
        if (text[i] === '\\' && i + 1 < n) {
          i += 2;
          continue;
        }
        const c = text[i];
        i++;
        if (c === quote) break;
      }
      continue;
    }
    if (ch === openChar) depth++;
    else if (ch === closeChar) {
      depth--;
      if (depth === 0) return i;
    }
    i++;
  }
  return -1;
}

/**
 * 从已去注释的 Java 源码中提取所有 @PreAuthorize(...) 里的 knows:* 权限串。
 */
function extractJavaPreAuthorizePerms(strippedJava, relPath) {
  const refs = [];
  const re = /@PreAuthorize\s*\(/g;
  let m;

  while ((m = re.exec(strippedJava)) !== null) {
    const openIdx = strippedJava.indexOf('(', m.index);
    const closeIdx = findMatchingDelimiter(strippedJava, openIdx, '(', ')');
    if (closeIdx < 0) continue;

    const line = lineNumberAt(strippedJava, m.index);
    const argExpr = strippedJava.slice(openIdx + 1, closeIdx);

    // 拼接 Java 双引号字符串字面量（兼容多行 "a" + "b"）
    const doubleQuotedParts = [];
    const dqRe = /"((?:\\.|[^"\\])*)"/g;
    let dq;
    while ((dq = dqRe.exec(argExpr)) !== null) {
      doubleQuotedParts.push(dq[1]);
    }
    const spel = doubleQuotedParts.join('');

    // 提取 SpEL 中的单引号权限串，兼容 hasPermi('a') 与 hasAnyPermi('a,b')
    const sqRe = /'([^']*)'/g;
    let sq;
    while ((sq = sqRe.exec(spel)) !== null) {
      for (const rawToken of sq[1].split(',')) {
        const token = rawToken.trim();
        if (token.startsWith('knows:')) {
          refs.push({ perm: token, file: relPath, line });
        }
      }
    }
  }

  return refs;
}

/**
 * 解析 Java Controller 的映射方法与 @PreAuthorize 权限引用。
 */
export function parseJavaController(content, relPath = '<java>') {
  const stripped = stripCodeComments(content);
  const classMatch = stripped.match(/\bclass\s+([A-Za-z_][A-Za-z0-9_]*)\b/);
  const className = classMatch ? classMatch[1] : path.basename(relPath, '.java');
  const permRefs = extractJavaPreAuthorizePerms(stripped, relPath);
  const mappingMethods = [];

  if (!classMatch) {
    return { className, mappingMethods, permRefs };
  }

  const classBraceIdx = stripped.indexOf('{', classMatch.index);
  if (classBraceIdx < 0) {
    return { className, mappingMethods, permRefs };
  }

  let braceDepth = 1;
  let parenDepth = 0;
  let headerStart = classBraceIdx + 1;
  let i = classBraceIdx + 1;
  const n = stripped.length;

  while (i < n && braceDepth > 0) {
    const ch = stripped[i];

    // 跳过字符串/字符字面量
    if (ch === '"' || ch === "'") {
      const quote = ch;
      i++;
      while (i < n) {
        if (stripped[i] === '\\' && i + 1 < n) {
          i += 2;
          continue;
        }
        const c = stripped[i];
        i++;
        if (c === quote) break;
      }
      continue;
    }

    if (braceDepth === 1) {
      if (ch === '(') {
        parenDepth++;
        i++;
        continue;
      }
      if (ch === ')') {
        if (parenDepth > 0) parenDepth--;
        i++;
        continue;
      }
      if (ch === ';' && parenDepth === 0) {
        headerStart = i + 1;
        i++;
        continue;
      }
      if (ch === '{' && parenDepth === 0) {
        const memberHeader = stripped.slice(headerStart, i);
        analyzeMemberHeader(memberHeader, headerStart, stripped, className, relPath, mappingMethods);
        braceDepth++;
        i++;
        continue;
      }
      if (ch === '}' && parenDepth === 0) {
        braceDepth--;
        i++;
        continue;
      }
    } else {
      if (ch === '{') braceDepth++;
      else if (ch === '}') {
        braceDepth--;
        if (braceDepth === 1) {
          headerStart = i + 1;
        }
      }
    }
    i++;
  }

  return { className, mappingMethods, permRefs };
}

function analyzeMemberHeader(memberHeader, headerStart, fullStripped, className, relPath, outMethods) {
  // 排除内部类/接口/枚举声明
  if (/\b(?:class|interface|enum|record)\s+[A-Za-z_]/.test(memberHeader)) {
    return;
  }

  // 查找顶层最后一个 (...) 作为方法参数列表（忽略 throws 之后无括号文本）
  let depth = 0;
  let lastParamOpen = -1;
  let k = 0;
  while (k < memberHeader.length) {
    const ch = memberHeader[k];
    if (ch === '"' || ch === "'") {
      const quote = ch;
      k++;
      while (k < memberHeader.length) {
        if (memberHeader[k] === '\\' && k + 1 < memberHeader.length) {
          k += 2;
          continue;
        }
        const c = memberHeader[k];
        k++;
        if (c === quote) break;
      }
      continue;
    }
    if (ch === '(') {
      if (depth === 0) lastParamOpen = k;
      depth++;
    } else if (ch === ')') {
      if (depth > 0) depth--;
    }
    k++;
  }

  if (lastParamOpen < 0) return;

  const beforeParams = memberHeader.slice(0, lastParamOpen);
  const mappingMatch = beforeParams.match(MAPPING_ANNO_RE);
  if (!mappingMatch) return;

  const nameMatch = beforeParams.trimEnd().match(/([A-Za-z_][A-Za-z0-9_]*)$/);
  const methodName = nameMatch ? nameMatch[1] : '<unknown>';
  const line = lineNumberAt(fullStripped, headerStart + mappingMatch.index);
  const hasPreAuthorize = /@PreAuthorize\b/.test(beforeParams);

  outMethods.push({
    className,
    methodName,
    file: relPath,
    line,
    hasPreAuthorize,
  });
}

/**
 * 解析 Vue 文件模板中的 v-hasPermi="['knows:...']" 权限引用（忽略 HTML 注释）。
 */
export function parseVueHasPermi(content, relPath = '<vue>') {
  const stripped = stripHtmlComments(content);
  const refs = [];
  const attrRe = /\bv-hasPermi\s*=\s*(?:"([^"]*)"|'([^']*)')/g;
  let m;

  while ((m = attrRe.exec(stripped)) !== null) {
    const expr = m[1] !== undefined ? m[1] : m[2];
    const line = lineNumberAt(stripped, m.index);
    const strRe = /'([^']*)'|"([^"]*)"/g;
    let s;
    while ((s = strRe.exec(expr)) !== null) {
      const val = (s[1] !== undefined ? s[1] : s[2]).trim();
      if (val.startsWith('knows:')) {
        refs.push({ perm: val, file: relPath, line, source: 'v-hasPermi' });
      }
    }
  }

  return refs;
}

/**
 * 解析前端路由文件中 dynamicRoutes 的 permissions: ['knows:...'] 权限引用。
 */
export function parseDynamicRoutesPerms(content, relPath = '<router>') {
  const stripped = stripCodeComments(content, { allowTemplate: true });
  const refs = [];
  const declRe = /\bdynamicRoutes\s*=\s*\[/g;
  let m;

  while ((m = declRe.exec(stripped)) !== null) {
    const openIdx = stripped.indexOf('[', m.index);
    const closeIdx = findMatchingDelimiter(stripped, openIdx, '[', ']');
    if (closeIdx < 0) continue;

    const block = stripped.slice(openIdx, closeIdx + 1);
    const permRe = /\bpermissions\s*:\s*\[([^\]]*)\]/g;
    let p;
    while ((p = permRe.exec(block)) !== null) {
      const line = lineNumberAt(stripped, openIdx + p.index);
      const strRe = /'([^']*)'|"([^"]*)"/g;
      let s;
      while ((s = strRe.exec(p[1])) !== null) {
        const val = (s[1] !== undefined ? s[1] : s[2]).trim();
        if (val.startsWith('knows:')) {
          refs.push({ perm: val, file: relPath, line, source: 'dynamicRoutes' });
        }
      }
    }
  }

  return refs;
}

function resolveWhitelistReason(whitelist, className, fileName, methodName) {
  if (!whitelist || typeof whitelist !== 'object') return null;
  const keys = [`${className}#${methodName}`, `${fileName}#${methodName}`];
  for (const key of keys) {
    if (Object.prototype.hasOwnProperty.call(whitelist, key)) {
      const raw = whitelist[key];
      const reason = typeof raw === 'string' ? raw : raw && typeof raw.reason === 'string' ? raw.reason : '';
      return { key, reason: reason.trim() };
    }
  }
  return null;
}

export function checkRbacConsistency({
  rootDir = process.cwd(),
  whitelist = CONTROLLER_AUTH_WHITELIST,
} = {}) {
  const start = performance.now();
  const issues = [];

  // 0) 校验白名单格式（每个条目必须带非空理由）
  if (whitelist && typeof whitelist === 'object') {
    for (const [key, raw] of Object.entries(whitelist)) {
      const reason = typeof raw === 'string' ? raw : raw && typeof raw.reason === 'string' ? raw.reason : '';
      if (!reason.trim()) {
        issues.push(`白名单条目 '${key}' 缺少非空豁免理由`);
      }
    }
  }

  // 1) 扫描 ruoyi-backend/sql/*.sql（剥离 SQL 注释）
  const sqlFiles = walkFiles(rootDir, 'ruoyi-backend/sql', (name) => name.endsWith('.sql'));
  const sqlPerms = new Set();
  const sqlComponents = [];

  for (const rel of sqlFiles) {
    const content = fs.readFileSync(path.join(rootDir, rel), 'utf8');
    const parsed = parseSqlRbacDefinitions(content, rel);
    for (const p of parsed.perms) sqlPerms.add(p);
    for (const c of parsed.components) sqlComponents.push(c);
  }

  // 2) 扫描 knows/controller/*.java
  const controllerFiles = walkFiles(
    rootDir,
    'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/controller',
    (name) => name.endsWith('.java')
  );
  const backendPermRefs = [];
  let mappingMethodCount = 0;

  for (const rel of controllerFiles) {
    const content = fs.readFileSync(path.join(rootDir, rel), 'utf8');
    const fileName = path.basename(rel);
    const { className, mappingMethods, permRefs } = parseJavaController(content, rel);

    for (const method of mappingMethods) {
      mappingMethodCount++;
      if (!method.hasPreAuthorize) {
        const wl = resolveWhitelistReason(whitelist, className, fileName, method.methodName);
        if (!wl) {
          issues.push(
            `${method.file}:${method.line} ${className}::${method.methodName} 缺少 @PreAuthorize 注解（且未在带理由白名单中登记）`
          );
        } else if (!wl.reason) {
          issues.push(
            `${method.file}:${method.line} ${className}::${method.methodName} 的白名单条目 '${wl.key}' 缺少豁免理由`
          );
        }
      }
    }

    for (const ref of permRefs) {
      backendPermRefs.push(ref);
    }
  }

  // 3) 扫描前端 v-hasPermi 与 dynamicRoutes
  const vueFiles = walkFiles(rootDir, 'vue/RuoYi-Vue3/src', (name) => name.endsWith('.vue'));
  const routerFiles = walkFiles(rootDir, 'vue/RuoYi-Vue3/src/router', (name) => /\.[cm]?[jt]s$/.test(name));
  const frontendPermRefs = [];

  for (const rel of vueFiles) {
    const content = fs.readFileSync(path.join(rootDir, rel), 'utf8');
    for (const ref of parseVueHasPermi(content, rel)) {
      frontendPermRefs.push(ref);
    }
  }

  for (const rel of routerFiles) {
    const content = fs.readFileSync(path.join(rootDir, rel), 'utf8');
    for (const ref of parseDynamicRoutesPerms(content, rel)) {
      frontendPermRefs.push(ref);
    }
  }

  // 4) 校验 ②：后端 @PreAuthorize 与前端 v-hasPermi / dynamicRoutes 的 knows:* 权限串均在 SQL 中定义
  for (const ref of backendPermRefs) {
    if (!sqlPerms.has(ref.perm)) {
      issues.push(`${ref.file}:${ref.line} 后端 @PreAuthorize 权限 '${ref.perm}' 未在 ruoyi-backend/sql/*.sql 中定义`);
    }
  }

  for (const ref of frontendPermRefs) {
    if (!sqlPerms.has(ref.perm)) {
      issues.push(
        `${ref.file}:${ref.line} 前端 ${ref.source} 权限 '${ref.perm}' 未在 ruoyi-backend/sql/*.sql 中定义`
      );
    }
  }

  // 5) 校验 ③：SQL 菜单 component 对应的 views/knows/**/*.vue 文件存在
  const checkedComponents = new Set();
  for (const item of sqlComponents) {
    const normalized = item.component.replace(/^\/+/, '').replace(/\.vue$/, '');
    const targetRel = `vue/RuoYi-Vue3/src/views/${normalized}.vue`;
    const dedupKey = `${item.file}:${item.line}:${targetRel}`;
    if (checkedComponents.has(dedupKey)) continue;
    checkedComponents.add(dedupKey);

    const targetFull = path.join(rootDir, targetRel);
    if (!fs.existsSync(targetFull) || !fs.statSync(targetFull).isFile()) {
      issues.push(`${item.file}:${item.line} SQL 菜单 component '${item.component}' 对应视图文件不存在: ${targetRel}`);
    }
  }

  return {
    ok: issues.length === 0,
    controllerCount: controllerFiles.length,
    mappingMethodCount,
    sqlPermCount: sqlPerms.size,
    backendPermRefCount: backendPermRefs.length,
    frontendPermRefCount: frontendPermRefs.length,
    sqlComponentCount: sqlComponents.length,
    issues,
    durationMs: Math.round(performance.now() - start),
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const res = checkRbacConsistency();
  if (res.ok) {
    console.log(
      `[PASS] check-rbac-consistency: 控制器 ${res.controllerCount} 个 / 映射方法 ${res.mappingMethodCount} 个，SQL 权限 ${res.sqlPermCount} 项，组件 ${res.sqlComponentCount} 个 (${res.durationMs}ms)`
    );
  } else {
    console.error(`[FAIL] check-rbac-consistency (${res.durationMs}ms):`);
    for (const issue of res.issues) {
      console.error(`  - ${issue}`);
    }
    process.exitCode = 1;
  }
}

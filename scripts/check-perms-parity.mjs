import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import {
  parseSqlRbacDefinitions,
  parseJavaController,
  parseVueHasPermi,
  parseDynamicRoutesPerms,
} from './check-rbac-consistency.mjs';

function toPosix(p) {
  return p.split(path.sep).join('/');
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
 * 权限标识三层一致性守卫（SQL 定义 ↔ 后端 @PreAuthorize ↔ 前端 v-hasPermi/dynamicRoutes）：
 * 1) 后端引用的 knows:* 权限必须在 SQL 中定义；
 * 2) 前端引用的 knows:* 权限必须在 SQL 中定义，且必须有后端 @PreAuthorize 对应校验；
 * 3) SQL 定义的 knows:* 权限必须被后端 @PreAuthorize 引用，避免菜单/按钮权限与接口校验脱节。
 */
export function checkPermsParity({ rootDir = process.cwd() } = {}) {
  const start = performance.now();
  const issues = [];

  const sqlFiles = walkFiles(rootDir, 'ruoyi-backend/sql', (name) => name.endsWith('.sql'));
  const sqlPerms = new Set();
  for (const rel of sqlFiles) {
    const content = fs.readFileSync(path.join(rootDir, rel), 'utf8');
    const parsed = parseSqlRbacDefinitions(content, rel);
    for (const perm of parsed.perms) sqlPerms.add(perm);
  }

  const controllerFiles = walkFiles(
    rootDir,
    'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/controller',
    (name) => name.endsWith('.java')
  );
  const backendRefs = [];
  const backendPerms = new Set();
  for (const rel of controllerFiles) {
    const content = fs.readFileSync(path.join(rootDir, rel), 'utf8');
    const { permRefs } = parseJavaController(content, rel);
    for (const ref of permRefs) {
      backendRefs.push(ref);
      backendPerms.add(ref.perm);
    }
  }

  const vueFiles = walkFiles(rootDir, 'vue/RuoYi-Vue3/src', (name) => name.endsWith('.vue'));
  const routerFiles = walkFiles(rootDir, 'vue/RuoYi-Vue3/src/router', (name) => /\.[cm]?[jt]s$/.test(name));
  const frontendRefs = [];
  const frontendPerms = new Set();
  for (const rel of vueFiles) {
    const content = fs.readFileSync(path.join(rootDir, rel), 'utf8');
    for (const ref of parseVueHasPermi(content, rel)) {
      frontendRefs.push(ref);
      frontendPerms.add(ref.perm);
    }
  }
  for (const rel of routerFiles) {
    const content = fs.readFileSync(path.join(rootDir, rel), 'utf8');
    for (const ref of parseDynamicRoutesPerms(content, rel)) {
      frontendRefs.push(ref);
      frontendPerms.add(ref.perm);
    }
  }

  for (const ref of backendRefs) {
    if (!sqlPerms.has(ref.perm)) {
      issues.push(`${ref.file}:${ref.line} 后端 @PreAuthorize 权限 '${ref.perm}' 未在 SQL 中定义`);
    }
  }

  for (const ref of frontendRefs) {
    if (!sqlPerms.has(ref.perm)) {
      issues.push(`${ref.file}:${ref.line} 前端 ${ref.source} 权限 '${ref.perm}' 未在 SQL 中定义`);
    } else if (!backendPerms.has(ref.perm)) {
      issues.push(
        `${ref.file}:${ref.line} 前端 ${ref.source} 权限 '${ref.perm}' 缺少后端 @PreAuthorize 对应校验（前后端权限不一致）`
      );
    }
  }

  for (const perm of [...sqlPerms].sort()) {
    if (!backendPerms.has(perm)) {
      issues.push(`SQL 权限 '${perm}' 未在后端 @PreAuthorize 中引用（菜单/按钮权限与后端校验不一致）`);
    }
  }

  return {
    ok: issues.length === 0,
    sqlPermCount: sqlPerms.size,
    backendPermCount: backendPerms.size,
    backendPermRefCount: backendRefs.length,
    frontendPermCount: frontendPerms.size,
    frontendPermRefCount: frontendRefs.length,
    issues,
    durationMs: Math.round(performance.now() - start),
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const res = checkPermsParity();
  if (res.ok) {
    console.log(
      `[PASS] check-perms-parity: SQL 权限 ${res.sqlPermCount} 项 / 后端引用 ${res.backendPermRefCount} 处 / 前端引用 ${res.frontendPermRefCount} 处 (${res.durationMs}ms)`
    );
  } else {
    console.error(`[FAIL] check-perms-parity (${res.durationMs}ms):`);
    for (const issue of res.issues) {
      console.error(`  - ${issue}`);
    }
    process.exitCode = 1;
  }
}

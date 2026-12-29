import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { checkSecrets } from './check-secrets.mjs';
import { checkFileBudgets } from './check-file-budgets.mjs';
import { checkDocLinks, MAX_PENDING_OBSERVATIONS } from './check-doc-links.mjs';
import { checkAgentsSize } from './check-agents-size.mjs';
import { checkQuarantine, MAX_QUARANTINE_COUNT } from './check-quarantine.mjs';
import { checkRbacConsistency } from './check-rbac-consistency.mjs';
import { checkPermsParity } from './check-perms-parity.mjs';
import { checkContractsDrift } from './check-contracts-drift.mjs';

export function runAllGuards({ rootDir = process.cwd() } = {}) {
  const totalStart = performance.now();
  const guards = [
    {
      name: 'check-secrets',
      run: () => checkSecrets({ rootDir }),
      summary: (r) => `已扫描 ${r.scannedFiles} 个受跟踪文件`,
    },
    {
      name: 'check-file-budgets',
      run: () => checkFileBudgets({ rootDir }),
      summary: (r) => `已检查 ${r.checkedFiles} 个受控代码/测试文件`,
    },
    {
      name: 'check-doc-links',
      run: () => checkDocLinks({ rootDir }),
      summary: (r) => `受控文档 ${r.checkedDocs} 份，到期观察 ${r.observationCount}/${MAX_PENDING_OBSERVATIONS} 条`,
    },
    {
      name: 'check-agents-size',
      run: () => checkAgentsSize({ rootDir }),
      summary: (r) => `AGENTS.md ${r.bytes}/${r.maxBytes} B`,
    },
    {
      name: 'check-quarantine',
      run: () => checkQuarantine({ rootDir }),
      summary: (r) => `测试文件 ${r.scannedFiles} 个，隔离条目 ${r.quarantineCount}/${MAX_QUARANTINE_COUNT} 处`,
    },
    {
      name: 'check-rbac-consistency',
      run: () => checkRbacConsistency({ rootDir }),
      summary: (r) =>
        `控制器 ${r.controllerCount} 个 / 映射方法 ${r.mappingMethodCount} 个，SQL 权限 ${r.sqlPermCount} 项，组件 ${r.sqlComponentCount} 个`,
    },
    {
      name: 'check-perms-parity',
      run: () => checkPermsParity({ rootDir }),
      summary: (r) =>
        `SQL 权限 ${r.sqlPermCount} 项 / 后端引用 ${r.backendPermRefCount} 处 / 前端引用 ${r.frontendPermRefCount} 处`,
    },
    {
      name: 'check-contracts-drift',
      run: () => checkContractsDrift({ rootDir }),
      summary: (r) =>
        `生成物 ${r.generatedCount} 份零漂移，错误码 ${r.errorCodeCount} / 事件 ${r.eventCount} / 端点 ${r.endpointCount}`,
    },
  ];

  const results = [];
  for (const g of guards) {
    const res = g.run();
    results.push({ name: g.name, summary: g.summary(res), ...res });
  }

  const totalDurationMs = Math.round(performance.now() - totalStart);
  const ok = results.every((r) => r.ok);
  return { ok, totalDurationMs, results };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const { ok, totalDurationMs, results } = runAllGuards();
  console.log(`=== Knows 轻量静态守卫（${results.length} 项）===`);
  for (const r of results) {
    const tag = r.ok ? 'PASS' : 'FAIL';
    console.log(`[${tag}] ${r.name} (${r.durationMs}ms) - ${r.summary}`);
    if (!r.ok) {
      for (const issue of r.issues) {
        console.error(`       * ${issue}`);
      }
    }
  }
  console.log(`=== 总计: ${ok ? '全部通过' : '存在阻断项'}，耗时 ${totalDurationMs}ms ===`);
  if (!ok) {
    process.exitCode = 1;
  }
}

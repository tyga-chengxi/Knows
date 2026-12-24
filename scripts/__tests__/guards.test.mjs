import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

import { checkSecrets } from '../check-secrets.mjs';
import { checkFileBudgets } from '../check-file-budgets.mjs';
import { checkDocLinks, REQUIRED_RULE_FILES } from '../check-doc-links.mjs';
import { checkAgentsSize, AGENTS_MAX_BYTES } from '../check-agents-size.mjs';
import { checkQuarantine } from '../check-quarantine.mjs';

function withTempDir(fn) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'knows-guards-'));
  try {
    return fn(dir);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
}

function writeRel(rootDir, relPath, content) {
  const full = path.join(rootDir, relPath);
  fs.mkdirSync(path.dirname(full), { recursive: true });
  fs.writeFileSync(full, content);
}

function makeLines(count) {
  return Array.from({ length: count }, (_, i) => `// line ${i + 1}`).join('\n') + '\n';
}

describe('1. check-secrets 守卫正反例', () => {
  it('正例：环境变量占位符与文档 sk-xxxx / sk-xxx 占位通过', () => {
    withTempDir((dir) => {
      writeRel(
        dir,
        'README.md',
        [
          'export DASHSCOPE_API_KEY=sk-xxxx',
          '$env:DASHSCOPE_API_KEY="sk-xxx"',
          'export DB_PASSWORD=<本地口令>',
        ].join('\n')
      );
      writeRel(
        dir,
        'application-druid.yml',
        [
          'spring:',
          '  datasource:',
          '    password: ${DB_PASSWORD}',
          '    login-password: ${DRUID_PASSWORD:}',
          '    mail-password: ${MAIL_PASSWORD:}',
          '    secret: ${TOKEN_SECRET}',
        ].join('\n')
      );
      const res = checkSecrets({ rootDir: dir });
      assert.equal(res.ok, true, `预期通过，实际报错: ${res.issues.join('; ')}`);
    });
  });

  it('反例：拦截真实 sk- 密钥、mysql -p 明文口令、私钥块与配置明文密码', () => {
    withTempDir((dir) => {
      const fakeSk = ['sk', 'prod9a8b7c6d5e4f3g2h'].join('-');
      const fakePrivKey = ['-----BEGIN', 'RSA PRIVATE KEY-----'].join(' ');
      writeRel(dir, 'leak.yml', `api-key: ${fakeSk}\npassword: RealSecret123\n`);
      writeRel(dir, 'cmd.sh', `${['mysql', '-uroot', '-p' + 'MyRealPass123', 'knows'].join(' ')}\n`);
      writeRel(dir, 'key.pem', `${fakePrivKey}\nMIIEowIBAAKCAQEA\n`);
      const res = checkSecrets({ rootDir: dir });
      assert.equal(res.ok, false);
      assert.ok(res.issues.some((i) => i.includes('leak.yml') && i.includes('API Key')));
      assert.ok(res.issues.some((i) => i.includes('leak.yml') && i.includes('配置文件明文凭据')));
      assert.ok(res.issues.some((i) => i.includes('cmd.sh') && i.includes('MySQL')));
      assert.ok(res.issues.some((i) => i.includes('key.pem') && i.includes('私钥块')));
    });
  });
});

describe('2. check-file-budgets 守卫正反例', () => {
  const baseline = {
    frozenFiles: {
      'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/service/impl/AiServiceImpl.java': {
        limit: 600,
        baselineLines: 710,
      },
      'vue/RuoYi-Vue3/src/views/knows/application/index.vue': {
        limit: 500,
        baselineLines: 884,
      },
    },
  };

  it('正例：未超预算文件与不超过冻结基线的存量文件均通过', () => {
    withTempDir((dir) => {
      writeRel(
        dir,
        'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/service/impl/AiServiceImpl.java',
        makeLines(710)
      );
      writeRel(dir, 'vue/RuoYi-Vue3/src/views/knows/application/index.vue', makeLines(880));
      writeRel(
        dir,
        'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/controller/KnowsDemoController.java',
        makeLines(120)
      );
      writeRel(dir, 'vue/RuoYi-Vue3/src/api/knows/demo.js', makeLines(80));
      const res = checkFileBudgets({ rootDir: dir, baselineData: baseline });
      assert.equal(res.ok, true, `预期通过，实际报错: ${res.issues.join('; ')}`);
    });
  });

  it('反例：冻结文件膨胀 1 行或新文件超预算均被拦截', () => {
    withTempDir((dir) => {
      writeRel(
        dir,
        'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/service/impl/AiServiceImpl.java',
        makeLines(711)
      );
      writeRel(dir, 'vue/RuoYi-Vue3/src/api/knows/huge.js', makeLines(251));
      const res = checkFileBudgets({ rootDir: dir, baselineData: baseline });
      assert.equal(res.ok, false);
      assert.ok(res.issues.some((i) => i.includes('AiServiceImpl.java') && i.includes('711')));
      assert.ok(res.issues.some((i) => i.includes('huge.js') && i.includes('251')));
    });
  });
});

describe('3. check-doc-links 守卫正反例', () => {
  function seedValidControlledDocs(dir, obsCount = 2) {
    writeRel(dir, 'AGENTS.md', '# Knows\n\n见 [文档索引](docs/README.md#文档维护sop)。\n');
    writeRel(dir, 'GEMINI.md', '入口 [AGENTS.md](AGENTS.md)\n');
    writeRel(dir, 'CLAUDE.md', '@AGENTS.md\n');
    writeRel(dir, 'docs/README.md', '# 索引\n\n## 文档维护SOP\n\n正文。\n');
    writeRel(dir, 'docs/templates/plan.md', '# 计划模板\n');
    writeRel(dir, 'docs/audits/README.md', '# 活计划目录\n');
    for (const rulePath of REQUIRED_RULE_FILES) {
      writeRel(dir, rulePath, '---\npaths:\n  - "ruoyi-backend/**"\n---\n\n# 规则\n');
    }
    const items =
      obsCount === 0
        ? 'observations: []\n'
        : 'observations:\n' +
          Array.from({ length: obsCount }, (_, i) => `  - id: OBS-${i + 1}\n    title: "item ${i + 1}"`).join('\n') +
          '\n';
    writeRel(dir, 'docs/status/pending-observations.yaml', items);
  }

  it('正例：受控文档链接/锚点有效、5 份 rules 含 paths 头、观察项 <= 10 条通过', () => {
    withTempDir((dir) => {
      seedValidControlledDocs(dir, 10);
      // 非受控文档含断链不应误报
      writeRel(dir, 'docs/rag_pressure_test.md', '[dead](../../not-exists.java)\n');
      const res = checkDocLinks({ rootDir: dir });
      assert.equal(res.ok, true, `预期通过，实际报错: ${res.issues.join('; ')}`);
      assert.equal(res.observationCount, 10);
    });
  });

  it('反例：拦截断链、错误锚点、规则缺 paths 头与观察项超 10 条', () => {
    withTempDir((dir) => {
      seedValidControlledDocs(dir, 11);
      writeRel(dir, 'AGENTS.md', '# Knows\n[断链](docs/missing.md)\n[坏锚点](docs/README.md#不存在章节)\n');
      writeRel(dir, '.claude/rules/testing.md', '# 缺少 frontmatter\n');
      const res = checkDocLinks({ rootDir: dir });
      assert.equal(res.ok, false);
      assert.ok(res.issues.some((i) => i.includes('断链')));
      assert.ok(res.issues.some((i) => i.includes('锚点不存在')));
      assert.ok(res.issues.some((i) => i.includes('testing.md') && i.includes('frontmatter')));
      assert.ok(res.issues.some((i) => i.includes('pending-observations.yaml') && i.includes('11')));
    });
  });
});

describe('4. check-agents-size 守卫正反例', () => {
  it('正例：无 BOM UTF-8 且 <= 16384 B 通过', () => {
    withTempDir((dir) => {
      writeRel(dir, 'AGENTS.md', Buffer.from('# Knows\n' + 'a'.repeat(AGENTS_MAX_BYTES - 8), 'utf8'));
      const res = checkAgentsSize({ rootDir: dir });
      assert.equal(res.ok, true);
      assert.equal(res.bytes, AGENTS_MAX_BYTES);
    });
  });

  it('反例：拦截 UTF-8 BOM 与超出 16384 B', () => {
    withTempDir((dir) => {
      const bom = Buffer.from([0xef, 0xbb, 0xbf]);
      const body = Buffer.from('a'.repeat(AGENTS_MAX_BYTES), 'utf8');
      writeRel(dir, 'AGENTS.md', Buffer.concat([bom, body]));
      const res = checkAgentsSize({ rootDir: dir });
      assert.equal(res.ok, false);
      assert.ok(res.issues.some((i) => i.includes('BOM')));
      assert.ok(res.issues.some((i) => i.includes('超过上限')));
    });
  });
});

describe('5. check-quarantine 守卫正反例', () => {
  const onlyToken = ['it', '.only('].join('');
  const skipToken = ['it', '.skip('].join('');
  const disabledAnno = ['@', 'Disabled'].join('');

  it('正例：正常测试与合法未过期登记的隔离用例（<= 5 处）通过', () => {
    withTempDir((dir) => {
      writeRel(
        dir,
        'ruoyi-backend/ruoyi-admin/src/test/java/com/ruoyi/knows/DemoTest.java',
        `class DemoTest {\n  ${disabledAnno}("QUARANTINE: 等待重构 | alice | 到期 2027-01-15")\n  void t1() {}\n}\n`
      );
      writeRel(
        dir,
        'vue/RuoYi-Vue3/src/views/knows/demo.test.js',
        `// QUARANTINE: 依赖待迁移 | bob | 到期 2027-02-01\n${skipToken}'pending', () => {});\n`
      );
      const res = checkQuarantine({ rootDir: dir, today: '2026-12-24' });
      assert.equal(res.ok, true, `预期通过，实际报错: ${res.issues.join('; ')}`);
      assert.equal(res.quarantineCount, 2);
    });
  });

  it('反例：拦截 .only、未登记 skip/@Disabled、已过期隔离及总数 > 5', () => {
    withTempDir((dir) => {
      writeRel(
        dir,
        'vue/RuoYi-Vue3/src/views/knows/bad.test.js',
        [`${onlyToken}'focus', () => {});`, `${skipToken}'unregistered', () => {});`].join('\n')
      );
      const sixValidAndExpired = [
        'class BadJavaTest {',
        `  ${disabledAnno}`,
        '  void bareDisabled() {}',
        `  ${disabledAnno}("QUARANTINE: 已过期 | alice | 到期 2026-12-01")`,
        '  void expired() {}',
        `  ${disabledAnno}("QUARANTINE: r1 | a | 到期 2027-01-01")`,
        '  void q1() {}',
        `  ${disabledAnno}("QUARANTINE: r2 | a | 到期 2027-01-01")`,
        '  void q2() {}',
        `  ${disabledAnno}("QUARANTINE: r3 | a | 到期 2027-01-01")`,
        '  void q3() {}',
        `  ${disabledAnno}("QUARANTINE: r4 | a | 到期 2027-01-01")`,
        '  void q4() {}',
        `  ${disabledAnno}("QUARANTINE: r5 | a | 到期 2027-01-01")`,
        '  void q5() {}',
        '}',
      ].join('\n');
      writeRel(dir, 'ruoyi-backend/ruoyi-admin/src/test/java/com/ruoyi/knows/BadJavaTest.java', sixValidAndExpired);

      const res = checkQuarantine({ rootDir: dir, today: '2026-12-24' });
      assert.equal(res.ok, false);
      assert.ok(res.issues.some((i) => i.includes('.only')));
      assert.ok(res.issues.some((i) => i.includes('未登记的 skip')));
      assert.ok(res.issues.some((i) => i.includes('未登记的 @Disabled')));
      assert.ok(res.issues.some((i) => i.includes('已过期')));
      assert.ok(res.issues.some((i) => i.includes('超过上限 5 处')));
    });
  });
});

import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..', '..');

function readText(rel) {
  const full = path.join(ROOT, rel);
  assert.ok(fs.existsSync(full), `缺少运维交付文件: ${rel}`);
  return fs.readFileSync(full, 'utf8');
}

/** 从 KnowsMetrics.java 提取指标名并转为 Prometheus 下划线前缀集合 */
function extractKnowsMetricPrefixes() {
  const javaSrc = readText('ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/observability/KnowsMetrics.java');
  const prefixes = new Set();
  const re = /String\s+[A-Z0-9_]+\s*=\s*"(knows\.[a-z0-9.]+)"\s*;/g;
  let m;
  while ((m = re.exec(javaSrc)) !== null) {
    prefixes.add(m[1].replace(/\./g, '_'));
  }
  assert.ok(prefixes.size >= 15, `KnowsMetrics 指标常量数量不足: ${prefixes.size}`);
  return prefixes;
}

function isAlignedWithKnowsMetrics(promMetricName, prefixes) {
  for (const prefix of prefixes) {
    if (
      promMetricName === prefix ||
      promMetricName === `${prefix}_total` ||
      promMetricName === `${prefix}_seconds` ||
      promMetricName === `${prefix}_seconds_bucket` ||
      promMetricName === `${prefix}_seconds_count` ||
      promMetricName === `${prefix}_seconds_sum`
    ) {
      return true;
    }
  }
  return false;
}

describe('M5 运维观测、压测与备份恢复资产静态校验', () => {
  it('docker-compose.observability.yml 编排完整、仅绑 127.0.0.1 且无明文凭据', () => {
    const compose = readText('docker-compose.observability.yml');
    for (const svc of [
      'prometheus:',
      'alertmanager:',
      'grafana:',
      'loki:',
      'promtail:',
      'mysql-exporter:',
      'redis-cache-exporter:',
      'redis-core-exporter:',
    ]) {
      assert.ok(compose.includes(svc), `缺少观测服务定义: ${svc}`);
    }
    const lines = compose.split(/\r?\n/);
    const portMappings = [];
    let inPorts = false;
    let portsIndent = 0;
    for (const line of lines) {
      const mPorts = line.match(/^(\s*)ports\s*:\s*$/);
      if (mPorts) {
        inPorts = true;
        portsIndent = mPorts[1].length;
        continue;
      }
      if (inPorts) {
        if (!line.trim() || line.trim().startsWith('#')) continue;
        const indent = line.match(/^(\s*)/)[1].length;
        if (indent <= portsIndent) {
          inPorts = false;
          continue;
        }
        if (/^\s*-\s+/.test(line)) {
          portMappings.push(line.trim());
        }
      }
    }
    assert.ok(portMappings.length >= 4, '观测编排应显式声明监控端口映射');
    for (const line of portMappings) {
      assert.ok(line.includes('127.0.0.1:'), `监控端口禁止绑定公网: ${line}`);
    }
    assert.doesNotMatch(compose, /PASSWORD\s*:\s*['"]?[A-Za-z0-9]{8,}/, 'Compose 中不得包含明文密码');
  });

  it('5 块 Grafana 看板 JSON 合法且全部 knows_* 指标与 KnowsMetrics 对齐', () => {
    const prefixes = extractKnowsMetricPrefixes();
    const dashboards = [
      'monitoring/grafana/dashboards/api-sse.json',
      'monitoring/grafana/dashboards/queue-dlq.json',
      'monitoring/grafana/dashboards/ai-cost-cb.json',
      'monitoring/grafana/dashboards/rag-quality.json',
      'monitoring/grafana/dashboards/infra.json',
    ];
    let totalKnowsRefs = 0;
    for (const rel of dashboards) {
      const raw = readText(rel);
      const parsed = JSON.parse(raw);
      assert.ok(parsed.title && Array.isArray(parsed.panels) && parsed.panels.length > 0, `${rel} 缺少有效 panels`);
      const metricMatches = raw.match(/\bknows_[a-z0-9_]+\b/g) || [];
      for (const metric of new Set(metricMatches)) {
        if (metric === 'knows_api' || metric === 'knows_worker' || metric === 'knows_task_outbox') continue;
        totalKnowsRefs++;
        assert.ok(
          isAlignedWithKnowsMetrics(metric, prefixes),
          `${rel} 引用了未在 KnowsMetrics 注册的指标: ${metric}`
        );
      }
    }
    assert.ok(totalKnowsRefs >= 10, `Grafana 看板引用的 knows_* 指标过少: ${totalKnowsRefs}`);
  });

  it('Prometheus / Alertmanager / Loki / Promtail 与 Nginx 配置合规', () => {
    const prefixes = extractKnowsMetricPrefixes();
    const prom = readText('monitoring/prometheus/prometheus.yml');
    assert.ok(prom.includes('api:9090') && prom.includes('worker:9090'), 'Prometheus 须抓取 api:9090 与 worker:9090');
    assert.ok(prom.includes('/actuator/prometheus'), 'Prometheus 须配置 /actuator/prometheus');

    const alerts = readText('monitoring/prometheus/alerts/knows-alerts.yml');
    for (const expectedAlert of ['KnowsApiDown', 'KnowsWorkerDown', 'KnowsRedisCoreEviction']) {
      assert.ok(alerts.includes(expectedAlert), `告警规则缺少核心项: ${expectedAlert}`);
    }
    const alertMetrics = alerts.match(/\bknows_[a-z0-9_]+\b/g) || [];
    for (const metric of new Set(alertMetrics)) {
      if (metric === 'knows_api' || metric === 'knows_worker' || metric === 'knows_task_outbox') continue;
      assert.ok(
        isAlignedWithKnowsMetrics(metric, prefixes),
        `knows-alerts.yml 引用了未在 KnowsMetrics 注册的指标: ${metric}`
      );
    }

    readText('monitoring/alertmanager/alertmanager.yml');
    readText('monitoring/loki/loki-config.yml');
    readText('monitoring/promtail/promtail-config.yml');
    readText('monitoring/grafana/provisioning/datasources/datasources.yml');
    readText('monitoring/grafana/provisioning/dashboards/dashboards.yml');

    const nginx = readText('docker/nginx/nginx.conf');
    assert.ok(nginx.includes('limit_req_status 429'), 'Nginx 须返回 429 限流状态码');
    assert.ok(nginx.includes('limit_conn_status 429'), 'Nginx 须配置并发连接 429');
    assert.ok(nginx.includes('/prod-api/actuator') && nginx.includes('return 404'), 'Nginx 须阻断公网访问 Actuator');
  });

  it('k6 压测套件、备份恢复脚本与生产 Runbook 齐备且无明文密钥/口令参数', () => {
    const files = [
      'loadtest/k6/README.md',
      'loadtest/k6/common.js',
      'loadtest/k6/scenario-online-1000.js',
      'loadtest/k6/scenario-sse-300.js',
      'loadtest/k6/scenario-ai-turns-100.js',
      'scripts/ops/backup-all.sh',
      'scripts/ops/backup-all.ps1',
      'scripts/ops/restore-drill.sh',
      'docs/ops/PRODUCTION_RUNBOOK.md',
    ];
    for (const rel of files) {
      const text = readText(rel);
      assert.ok(text.trim().length > 100, `运维资产内容过空: ${rel}`);
      assert.doesNotMatch(text, /\bsk-[A-Za-z0-9_-]{12,}\b/, `${rel} 不得含真实 API Key`);
      assert.doesNotMatch(
        text,
        /\bmysql(?:dump)?\b[^\r\n]*?\s+(?:--password=|-p)[A-Za-z0-9!@#%^&*_+=.,:/?-]+/i,
        `${rel} 禁止使用 mysql/mysqldump 命令行明文口令参数，须改用 MYSQL_PWD`
      );
    }
  });
});

<template>
  <div class="knows-home knows-admin-surface">
    <!-- 顶部 Hero 主视觉区 -->
    <section class="hero">
      <span class="hero-badge">Knows</span>
      <h1 class="hero-title">Knows｜秋招AI面试助手</h1>
      <p class="hero-subtitle">AI模拟面试 · 语音实时作答 · 面试复盘 · 专项题库训练</p>
      <p class="hero-desc">一站式求职面试备考工具，复刻真实面试流程，帮助求职者查漏补缺、锻炼口头表达能力。</p>
      <div class="hero-actions">
        <el-button v-hasPermi="['knows:session:create']" class="hero-btn primary" @click="go('/knows/start')">开始模拟面试</el-button>
        <el-button v-hasPermi="['knows:knowledge:list']" class="hero-btn secondary" @click="go('/knows/knowledge')">题库练习</el-button>
      </div>
    </section>

    <!-- 功能亮点卡片区 -->
    <section class="feature-grid">
      <KnowsCard class="feature-card" padding="lg">
        <span class="feature-icon"><KnowsIcon name="ai" :size="24" aria-hidden="true" /></span>
        <h3>AI模拟面试</h3>
        <p>自定义面试官风格，多轮对话还原真实秋招面试场景</p>
      </KnowsCard>
      <KnowsCard class="feature-card" padding="lg">
        <span class="feature-icon"><KnowsIcon name="mic" :size="24" aria-hidden="true" /></span>
        <h3>语音实时作答</h3>
        <p>支持麦克风语音回答，贴近线下真实面试体验</p>
      </KnowsCard>
      <KnowsCard class="feature-card" padding="lg">
        <span class="feature-icon"><KnowsIcon name="chart-bar" :size="24" aria-hidden="true" /></span>
        <h3>智能面试复盘</h3>
        <p>自动打分、定位知识漏洞，输出回答优化建议</p>
      </KnowsCard>
      <KnowsCard class="feature-card" padding="lg">
        <span class="feature-icon"><KnowsIcon name="file-text" :size="24" aria-hidden="true" /></span>
        <h3>专项题库练习</h3>
        <p>覆盖各岗位高频面试题，助力查漏补缺、专项提升</p>
      </KnowsCard>
    </section>

    <!-- 底部版权 -->
    <footer class="knows-footer">Knows 秋招AI面试助手 © 2026</footer>
  </div>
</template>

<script setup name="Index">
import { useRouter } from 'vue-router'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'

const router = useRouter()

function go(path) {
  router.push(path)
}
</script>

<style scoped lang="scss">
.knows-home {
  min-height: 100%;
  padding: 48px 24px 24px;
  background: var(--knows-surface-page);
  font-family: var(--knows-font-family-base);
}

/* 顶部 Hero */
.hero {
  max-width: 760px;
  margin: 0 auto;
  padding: 24px 0 48px;
  text-align: center;

  .hero-badge {
    display: inline-block;
    margin-bottom: 20px;
    padding: 6px 18px;
    font-size: 14px;
    font-weight: 600;
    letter-spacing: 2px;
    color: var(--knows-color-primary);
    background: var(--knows-color-primary-soft);
    border: 1px solid var(--knows-color-primary-border);
    border-radius: var(--knows-radius-pill);
  }

  .hero-title {
    margin: 0 0 14px;
    font-size: 40px;
    font-weight: 700;
    letter-spacing: 1px;
    color: var(--knows-text-primary);
  }

  .hero-subtitle {
    margin: 0 0 18px;
    font-size: 16px;
    font-weight: 500;
    color: var(--knows-color-primary);
  }

  .hero-desc {
    max-width: 600px;
    margin: 0 auto 32px;
    font-size: 15px;
    line-height: 1.8;
    color: var(--knows-text-secondary);
  }

  .hero-actions {
    display: flex;
    justify-content: center;
    flex-wrap: wrap;
    gap: 16px;
  }

  .hero-btn {
    height: var(--knows-control-h-lg);
    padding: 0 var(--knows-space-8);
    border-radius: var(--knows-control-radius);
    font-size: var(--knows-font-md);
    font-weight: var(--knows-font-weight-medium);
    box-shadow: none;
    transition: background-color var(--knows-duration-base) var(--knows-ease-standard),
      border-color var(--knows-duration-base) var(--knows-ease-standard),
      color var(--knows-duration-base) var(--knows-ease-standard);
  }

  /* 主色实底按钮：白字对 #145E63 对比度 7.47:1，暗色下由 --el-color-primary 联动 */
  .hero-btn.primary {
    border: 1px solid var(--el-color-primary);
    color: #fff;
    background: var(--el-color-primary);
    &:hover, &:focus {
      background: var(--el-color-primary-light-3);
      border-color: var(--el-color-primary-light-3);
      color: #fff;
    }
  }

  .hero-btn.secondary {
    color: var(--knows-color-primary);
    background: var(--knows-surface);
    border: 1px solid var(--knows-color-primary-border);
    &:hover, &:focus {
      color: var(--knows-color-primary);
      background: var(--knows-color-primary-soft);
      border-color: var(--knows-color-primary);
    }
  }
}

/* 功能亮点卡片 */
.feature-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 20px;
  max-width: 1080px;
  margin: 0 auto 48px;

  .feature-card {
    background: var(--knows-surface);
    border: 1px solid var(--knows-border-subtle);
    border-radius: var(--knows-radius-lg);
    box-shadow: none;
    transition: border-color var(--knows-duration-base) var(--knows-ease-standard);

    &:hover {
      border-color: var(--knows-color-primary-border);
    }

    .feature-icon {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 48px;
      height: 48px;
      margin-bottom: 16px;
      color: var(--knows-color-primary);
      background: var(--knows-color-primary-soft);
      border-radius: var(--knows-radius-md);
    }

    h3 {
      margin: 0 0 10px;
      font-size: 17px;
      font-weight: 600;
      color: var(--knows-text-primary);
    }

    p {
      margin: 0;
      font-size: 14px;
      line-height: 1.7;
      color: var(--knows-text-secondary);
    }
  }
}

.knows-footer {
  padding: 8px 0 16px;
  text-align: center;
  font-size: 13px;
  color: var(--knows-text-tertiary);
}

@media (max-width: 768px) {
  .knows-home {
    padding: 32px 16px 16px;
  }
  .hero {
    padding-bottom: 32px;

    .hero-title {
      font-size: 30px;
    }
    .hero-desc {
      font-size: 14px;
    }
    .hero-actions {
      gap: 12px;
    }
    .hero-btn {
      padding: 0 22px;
    }
  }
  .feature-grid {
    grid-template-columns: repeat(2, 1fr);
    gap: 12px;

    .feature-card {
      padding: 20px 16px;
    }
  }
}
</style>

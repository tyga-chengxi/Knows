<template>
  <div class="knows-home">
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
      <div class="feature-card">
        <span class="feature-icon"><el-icon :size="24"><ChatDotRound /></el-icon></span>
        <h3>AI模拟面试</h3>
        <p>自定义面试官风格，多轮对话还原真实秋招面试场景</p>
      </div>
      <div class="feature-card">
        <span class="feature-icon"><el-icon :size="24"><Microphone /></el-icon></span>
        <h3>语音实时作答</h3>
        <p>支持麦克风语音回答，贴近线下真实面试体验</p>
      </div>
      <div class="feature-card">
        <span class="feature-icon"><el-icon :size="24"><DataAnalysis /></el-icon></span>
        <h3>智能面试复盘</h3>
        <p>自动打分、定位知识漏洞，输出回答优化建议</p>
      </div>
      <div class="feature-card">
        <span class="feature-icon"><el-icon :size="24"><Notebook /></el-icon></span>
        <h3>专项题库练习</h3>
        <p>覆盖各岗位高频面试题，助力查漏补缺、专项提升</p>
      </div>
    </section>

    <!-- 底部版权 -->
    <footer class="knows-footer">Knows 秋招AI面试助手 © 2026</footer>
  </div>
</template>

<script setup name="Index">
import { useRouter } from 'vue-router'
import { ChatDotRound, Microphone, DataAnalysis, Notebook } from '@element-plus/icons-vue'

const router = useRouter()

function go(path) {
  router.push(path)
}
</script>

<style scoped lang="scss">
.knows-home {
  min-height: 100%;
  padding: 48px 24px 24px;
  background: #f7f8fa;
  animation: home-in .2s ease-out;
  font-family: "Helvetica Neue", Helvetica, "PingFang SC", "Microsoft YaHei", Arial, sans-serif;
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
    color: #165dff;
    background: #e8f3ff;
    border-radius: 999px;
  }

  .hero-title {
    margin: 0 0 14px;
    font-size: 40px;
    font-weight: 700;
    letter-spacing: 1px;
    color: #1d2129;
  }

  .hero-subtitle {
    margin: 0 0 18px;
    font-size: 16px;
    font-weight: 500;
    color: #165dff;
  }

  .hero-desc {
    max-width: 600px;
    margin: 0 auto 32px;
    font-size: 15px;
    line-height: 1.8;
    color: #4e5969;
  }

  .hero-actions {
    display: flex;
    justify-content: center;
    flex-wrap: wrap;
    gap: 16px;
  }

  .hero-btn {
    height: 46px;
    padding: 0 32px;
    border-radius: 10px;
    font-size: 15px;
    font-weight: 500;
  }

  /* 主按钮保留渐变（全局规范特例） */
  .hero-btn.primary {
    border: none;
    color: #fff;
    background: linear-gradient(90deg, #165dff, #367bff);
    box-shadow: 0 8px 20px rgba(22, 93, 255, 0.3);
    transition: transform .15s ease, box-shadow .2s ease, filter .2s ease;
    &:hover {
      transform: translateY(-1px);
      filter: brightness(1.05);
      box-shadow: 0 10px 24px rgba(22, 93, 255, 0.4);
    }
  }

  .hero-btn.secondary {
    color: #165dff;
    background: #fff;
    border: 1px solid #165dff;
    transition: background .2s ease, color .2s ease, box-shadow .2s ease;
    &:hover {
      color: #fff;
      background: #165dff;
      box-shadow: 0 8px 20px rgba(22, 93, 255, 0.3);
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
    padding: 28px 24px;
    background: #fff;
    border: 1px solid #e5e6eb;
    border-radius: 16px;
    transition: transform .2s ease, box-shadow .2s ease, border-color .2s ease;

    &:hover {
      transform: translateY(-4px);
      border-color: #c9cdd4;
      box-shadow: 0 8px 24px rgba(29, 33, 41, 0.08);
    }

    .feature-icon {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 48px;
      height: 48px;
      margin-bottom: 16px;
      color: #165dff;
      background: #e8f3ff;
      border-radius: 12px;
    }

    h3 {
      margin: 0 0 10px;
      font-size: 17px;
      font-weight: 600;
      color: #1d2129;
    }

    p {
      margin: 0;
      font-size: 14px;
      line-height: 1.7;
      color: #4e5969;
    }
  }
}

.knows-footer {
  padding: 8px 0 16px;
  text-align: center;
  font-size: 13px;
  color: #86909c;
}

@keyframes home-in {
  from {
    opacity: 0;
    transform: translateY(12px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

/* 移动端：卡片 2 列 */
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

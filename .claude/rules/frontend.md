---
paths:
  - "vue/RuoYi-Vue3/src/views/knows/**"
  - "vue/RuoYi-Vue3/src/api/knows/**"
  - "vue/RuoYi-Vue3/src/utils/stream.js"
  - "vue/RuoYi-Vue3/src/knows-core/**"
---

# 前端开发规则

涉及 `vue/RuoYi-Vue3/src/views/knows/**`、`src/api/knows/**`、`src/utils/stream.js`、Knows 相关样式时读取。授权、界面锁定与验证沿根 [AGENTS.md](../../AGENTS.md)。

## 工作区与运行

- 工作区：`vue/RuoYi-Vue3/`（若依 RuoYi-Vue3 3.9.x，Vue 3.5 + Vite 6 + **Element Plus 2.x** + Pinia）。组件库只用 Element Plus 与 `@element-plus/icons-vue`，不引入 Ant Design Vue 等第二套组件库。
- 命令：`pnpm dev`（开发，代理 `/dev-api` → 8080）、`pnpm build:prod`（构建门禁）。
- 若依通用目录（`layout/`、`components/`、`views/system|monitor|tool/`、`store/modules/`、`utils/request.js`）属于原生底座，为 Knows 改动须先报批。

## 分层与放置

目标分层（渐进迁移，动到哪页收口哪页，不做一次性大重构）：

| 层 | 位置 | 职责 | 禁区 |
|---|---|---|---|
| 接口声明 | `src/api/knows/<模块>.js` | 只声明请求（路径、方法、参数），每个后端接口一处定义 | 禁在页面里直接写 URL；禁在 API 文件里做数据加工 |
| Knows 底座 | `src/knows-core/`（待建） | SSE 客户端与解析器、错误码 → 中文提示、跨页修订计数（Rev）、配额只读状态 | 禁依赖任何页面；禁写业务分支 |
| 页面逻辑 | `views/knows/<页>/use<页>.js` | 页面状态与动作（composable） | 禁直接操作 DOM |
| 展示映射 | `views/knows/<页>/model.js` | 纯函数：接口数据 → 展示对象（评分分档、时间格式、状态文案） | 禁调接口、禁读 store |
| 视图 | `views/knows/<页>/index.vue`、`components/*.vue` | 只装配模板、绑定事件 | 禁拼后端字段兜底逻辑；禁内联长业务判断 |

- 新页面在 `src/router/index.js` 或若依菜单表注册，权限标识与后端 `@PreAuthorize` 一致。
- 文件预算：`index.vue` < 500 行；子组件 / composable / model < 300 行；`api/knows/*.js` < 250 行。存量超限冻结清单见 [技术债登记](../../docs/status/风险与技术债登记.md)。

## 流式对话（SSE）约定

- 事件类型以后端为准：`intent`（先于正文）、`delta`、`done`（含 `questionScore`、`suggestion`、`ended`、`message`）、`error`、`ping`（心跳，无业务含义）。新增事件须前后端同批改并同步 [02-流式输出与连接治理](../../docs/interview/02-流式输出与连接治理.md)。
- 评分块（`【评分与建议】`）由后端在流式阶段过滤，前端不得展示也不得自行解析正文里的评分。
- 目标要求（随 `knows-core/streamClient.js` 落地生效）：离页必须中断在途请求；401 走统一登录过期处理；失败时保留用户已发送内容并允许单条重试；重复点击发送需冷却。

## 权限与配额展示

- 按钮显隐用若依 `v-hasPermi` / `v-hasRole`，与后端 perms 同名；前端显隐只是体验，**服务端拒绝为最终裁决**。
- 配额、剩余次数只读服务端返回值，前端不得本地推算或缓存后自行扣减。

## 界面与样式

- **主题色不变**：沿用 Element Plus 主题变量（`--el-color-primary` 等）与 `assets/styles/variables.module.scss` 现有取值；新样式只引用变量，不新造颜色。
- 正式页面不得出现 mock / 演示 / 示例数据痕迹；加载中用占位，不用写死的“看起来真实”的默认值（例：聊天页面试官名、难度、压力模式初值）。
- 非界面任务不得改 `<template>` 结构与 `<style>`；界面改动按根规则先报批。

## 验证

- 当前每次改动必跑 `cd vue/RuoYi-Vue3; pnpm build:prod`，以构建输出为准。
- 前端测试单位、防脆化「三不断」（不断 `className`、不断非语义 DOM 层级、不断长句修饰文案）与隔离清单细则统一见 [统一测试规范](testing.md)（阶段 3 引入 Vitest 后生效）。

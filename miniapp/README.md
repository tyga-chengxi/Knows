# Knows Miniapp（M4 Step 0 骨架）

Knows 微信小程序（uni-app + Vue 3 + TypeScript + Vite）首版闭环骨架。当前仅完成 Step 0：工程骨架、Token/Icon 单向同步、契约 re-export、HTTP 骨架、页面占位与纯逻辑单测底座。

## 范围与硬约束

- **只读复用**：`vue/RuoYi-Vue3/src/assets/styles/knows/tokens.css` 与 `vue/RuoYi-Vue3/src/components/KnowsIcon/icons/*.svg` 仅作为规范源读取，不回写。
- **零侵入**：不修改 `vue/RuoYi-Vue3/**`、`ruoyi-backend/**`、既有测试与既有守卫脚本。
- **契约唯一来源**：`miniapp/src/contracts/` 只 re-export `packages/frontend-contracts/`，禁止手写第二套错误码/事件类型。
- **品牌与体验**：Knows 墨青 `#145E63` + Apple HIG 极简克制；浅灰画布 `#F5F6F7`、纯白大圆角卡片、细分隔线、`tabular-nums`、44pt 触控；纯静态 Token，无暗色输出。
- **不入库项**：真实 AppID/密钥/测试账号、真机录音样本、真实简历与个人信息、任何凭证明文。`manifest.json` 中 `mp-weixin.appid` 为占位值，真机调试时本地替换，不提交。

## 目录

```text
miniapp/
  src/
    pages/                 # login/start/chat/review/resume
    pages-sub/             # 分包预留（M4.1）
    components/KnowsIcon/  # 同步生成 icons.ts + KnowsIcon.vue
    contracts/             # re-export packages/frontend-contracts
    services/http.ts       # 请求封装骨架（X-Client-Type / X-Trace-Id / 信封解包）
    utils/                 # error-map / guards
    styles/                # tokens.css(同步生成) + apple-minimal.css
  scripts/                 # sync-knows-tokens.mjs / sync-knows-icons.mjs
  tests/                   # Vitest 纯逻辑单测
  docs/m4-spike.md         # Spike 硬门槛清单
```

## 本地命令（在 `miniapp/` 目录执行）

```bash
pnpm install
pnpm sync:assets          # 只读解析 Web Token/SVG，重新生成 miniapp 资产
pnpm test                 # Vitest 纯逻辑单测
pnpm typecheck            # vue-tsc --noEmit
pnpm build:mp-weixin      # uni-app 微信小程序构建
pnpm dev:mp-weixin        # 微信开发者工具联调（开发模式）
```

## 资产同步规则

- `pnpm sync:tokens`：读取 `vue/RuoYi-Vue3/src/assets/styles/knows/tokens.css`，按 `1px = 2rpx` 生成 `src/styles/tokens.css`；保留 `--knows-*` 语义名与墨青主色；补 `--knows-bg-canvas: #F5F6F7` 画布别名。
- `pnpm sync:icons`：读取 `vue/RuoYi-Vue3/src/components/KnowsIcon/icons/*.svg`（55 个），校验 24x24 / `stroke=currentColor` / 无 style/foreignObject/script/外链 href/id，生成 `src/components/KnowsIcon/icons.ts`。

## 真机调试

1. 将 `src/manifest.json` 的 `mp-weixin.appid` 本地替换为测试号 AppID（**不要提交**）。
2. `pnpm dev:mp-weixin` 后用微信开发者工具导入 `dist/dev/mp-weixin`。
3. 真机预览前确认不包含真实密钥、真实简历、真实录音样本。
4. Spike 验收按 `docs/m4-spike.md` 逐项记录。

## 已知边界（Step 0）

- 登录/向导/对话轮询/复盘/简历上传/ASR 均为占位或骨架，业务接入在 S1-S4。
- `http.ts` 仅提供请求封装与信封解包骨架；refresh 单飞与 401 重放在 S1 实现。
- `KnowsIcon.vue` 以数据 URI SVG 方式渲染（本地数据，不走远程字体/图标字体），并将颜色替换为显式值以适配小程序。

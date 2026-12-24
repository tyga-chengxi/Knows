# Knows Antigravity / Gemini 协作入口

本项目所有 AI 工具共用同一份规范：开工前完整读取根目录 [AGENTS.md](AGENTS.md)，并按其中「按任务读取」补读 `.claude/rules/` 下的专项规则。本文件不另设业务或工程规则。

## Antigravity 角色与派发约定

- 默认在当前会话读取 [.agents/roles/](.agents/roles/common.md) 并执行，不把项目角色当作自定义 Agent 启动。
- 确需分工时，沿 [AGENTS.md](AGENTS.md) 与 [派发规范](.claude/skills/development-workflow/references/dispatch.md) 使用内置 `self`（获准的实现或只读审查，派发消息中显式要求读取 `AGENTS.md`、`.agents/roles/common.md` 与对应角色正文）或 `research`（只读研究）；未经用户明确授权，不使用 `--agent`、不派发自定义子 Agent，也不使用 `define_subagent` 临时创建子 Agent。
- 技能发现经 `.agents/skills/` 薄壳指向 `.claude/skills/` 唯一正文。

## 大文件编辑

修改已有大文件时，先定位并读取相关函数或小节，优先用局部补丁保留其余内容；确需大范围改写时按完整逻辑单元分批写入（单次写入/替换以 ≤ 80 行为宜），写入中断先核对磁盘现状再继续。

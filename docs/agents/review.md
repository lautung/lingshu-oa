# 代码与安全评审路由

按场景路由对应 skill，避免同类 skill 重复触发；涉及需要工程判断的编码规范同时查阅 [CODING_STANDARDS.md](../../CODING_STANDARDS.md)。

- **交互式分支 / PR 常规评审**（代码规范 + 需求一致性）：使用 `code-review`。
- **CI 机器可读 PR 评审**（输入 `pr_diff.txt`、输出 `review.json`）：使用 `review-pr`。
- **处理 GitHub PR 评论**：使用 `gh-address-comments`。
- **PR / Diff 安全评审**：以 `differential-review` 为主流程；改动涉及 `server/` 鉴权、接口或安全配置时，叠加 `springboot-security` 作为检查清单。
- **单文件 / 指定模块全量安全审计**：使用 `security-review`；涉及 `server/` 时叠加 `springboot-security`。
- **架构 / ADR 威胁建模**：明确要求威胁建模或攻击面分析时使用 `security-threat-model`。
- **同时要求 PR 常规评审 + 安全评审**：并行执行 `code-review` 与 `differential-review`（后端叠加 `springboot-security`），汇总为单份结论报告。

# 功能测试：真实栈套件用例（P0 / P1）

来源：[确定功能测试的范围与用例设计口径 #121](https://github.com/lautung/lingshu-oa/issues/121) 的 resolution。
套件：`web/tests/e2e-stack/`，命令 `npm run test:e2e:stack`（1 worker 串行、重试 0、
不装 `page.route`，真实浏览器 + 真实 `lingshu-oa-server` + 真实 MySQL/Redis/MinIO，环境地址 `DEMO_ORIGIN`）。
数据策略：每轮运行生成 runId 写进请假原因与文件名，全部经真实 API/UI 造数，自清理可清理项。

定位是**回归基线**（承接 #108）：只覆盖「只有真实栈能证明」的缺口；单测、mock e2e、MockMvc
已确定性覆盖的状态机与契约不在此重复。

## 规模（2026-12-11，57 条 / 31 个 spec）

2026-12-10 干净复跑实测 `expected: 57`（`docs/testing/evidence/2026-12-10-clean-rerun/functional/summary.json`）。
56 个 `test()` 定义跑出 57 条，是因为 `p0-7-mobile-approval.spec.ts` 同时在 `stack-chromium`
与 `stack-webkit-mobile` 两个 project 里执行（`playwright.config.ts` 的 WebKit 手机 smoke），
它按次计一次——所以 `expected` 与 `grep` 会差 1，不是漏统计。
下表 P0-1…P0-8 与 P1-1…P1-5 是 #121 立票时的基线判定范围；之后 W1 与五域补了 18 个 spec
（P0-9…P0-15、P1-6…P1-14 与 `guard-work-list-initial-load`），清单见 §「波次补齐」。

取数命令：

```bash
cd web && npm run test:e2e:stack    # 跑完看 summary/stats.expected（跨 project 计数）
ls tests/e2e-stack/*.spec.ts | wc -l                                       # spec 数
grep -cE '^\s*test\(' tests/e2e-stack/*.spec.ts | awk -F: '{s+=$2} END {print s}'   # test() 定义数（比 expected 少 1）
```

> **真栈套件不在 PR CI**（#398 教训）：PR 门禁不跑 `test:e2e:stack`，新 spec 合并前必须本地起
> 真栈实跑（`./scripts/test-round.sh fast` 或 `./scripts/test-round.sh ci-stack`）。

## P0（#121 立票基线，8 条）——功能回归基线的判定范围

| 用例 | 场景 | 覆盖的领域语义 | 主要断言 |
|---|---|---|---|
| P0-1 | 登录成功 / 失败（不区分用户不存在与密码错）/ 停用不能登录 / 退出 / 直达 URL 被拦 | GLOSSARY「登录」「停用」「退出」 | 落到工作台；失败 toast「认证失败」且不区分原因；停用「账号已停用」；退出与直达 URL 回登录页 |
| P0-2 | admin 与 user 的侧栏分组差异；user 直达配置 URL 落到工作台；admin 可进配置页 | GLOSSARY「配置权限」「菜单」「页面授予」 | 侧栏分组数；直达 `/system/sysUser` 的落点 |
| P0-3 | alice 按已发布模板发起含附件的请假审批，已发起列表可见 | GLOSSARY「发起审批」「附件」，ADR 0002 | 发起页可打开；附件经真实 MinIO 上传；oracle 在已发起列表与附件登记里核对 |
| P0-4 | bob 待处理 → 通过 → 已处理可见、alice 已发起状态更新 | GLOSSARY「待处理」「处理审批」「已处理」 | bob 已处理 status=2；alice 已发起 status=2；处理的是同一条 |
| P0-5 | bob 拒绝路径 | 同上（拒绝分支） | 双视角 status=-1（审批拒绝） |
| P0-6 | carol 抄送我的：完整表单/流转记录可见、附件可下载、只读 | GLOSSARY「抄送」「审批成员资格」，ADR 0011 | 详情无通过/拒绝/补传入口；下载内容与上传一致；oracle `isApprove=false`、`canUpload=false` |
| P0-7 | 手机 390 视口完成 登录 → 待处理 → 详情 → 通过 | GLOSSARY「待处理」「处理审批」 | 全链路通过 + 无横向溢出 |
| P0-8 | 发起结果不明 → 核实 → 明确重新发起 → 两条审批都真实存在 | GLOSSARY「发起结果待确认」「重新发起」，ADR 0008 | `docker compose pause lingshu-oa-server` 冻结制造真实网络级「结果不明」（axios 超时），解冻后原提交落库，重新发起后两条都在 |

**通过标准**（#121 §7）：P0 全部通过且无未关闭的 S1/S2 缺陷 = 功能回归基线通过。

## P1（真实栈自动化冒烟，5 组各 1 条 happy path）——失败记缺陷但不阻塞基线

| 用例 | 场景 | 覆盖的领域语义 |
|---|---|---|
| P1-1 | 模板发布 / 编辑：未发布可改可删，发布后冻结（含向导真实上传流程 zip） | GLOSSARY「未发布」「已发布」，ADR 0003/0005；每轮留下一个 runId 已发布模板（唯一不清理的残留） |
| P1-2 | 分配角色后菜单权限生效，撤销后消失 | GLOSSARY「配置权限」「分配角色」，ADR 0006/0015；doAssign 的 201 缓存失效语义用轮询消化 |
| P1-3 | 用户 / 角色 / 菜单 / 审批类型 CRUD 各一条 | GLOSSARY「配置」；菜单只能建在配置根下（服务端只允许维护配置菜单），建停用子节点 |
| P1-4 | 真实多页数据翻页（含末页与越界页） | 现场造 25 条；页数按真实总数动态计算 |
| P1-5 | 附件生命周期：发起前可删、发起后不可删、审批结束保留 | GLOSSARY「附件」，ADR 0002/0011；「发起前可删」走发起页 UI（现无 `test.fixme`，完整执行） |

## 波次补齐（W1 + 五域，on top of 上表基线的 13 个 spec）

2026-12-11 盘点（#417）。下表每行一个 spec（`p1-6`…`p1-14` 共 9 个文件合为一行）。
各 spec 的第一个 `test()` 标题已足够说明场景，此处只列职责；用例数按
`grep -cE '^\s*test\(' tests/e2e-stack/*.spec.ts` 统计。

| spec | 覆盖 |
|---|---|
| `p0-9-dept-leader-approval.spec.ts` | 动态审批人：部门负责人而非 BPMN assignee（ADR 0069） |
| `p0-10-approval-actions.spec.ts` | W1 审批深度：转办/前加签/后加签/撤回/催办 4 条 |
| `p0-11-attendance-main.spec.ts` | W3 考勤桌面主路径：打卡 → 请假审批 → 余额扣减 → 月统计 |
| `p0-12-attendance-mobile.spec.ts` | W3 考勤手机视口完成打卡与请假 |
| `p0-13-hr-main.spec.ts` | W2 人事主路径：建档 → 合同 → 调岗/离职审批 → 异动台账与账号失效 |
| `p0-14-expense-main.spec.ts` | W4 报销主路径：草稿 → 发票附件 → 提交 → 拒绝 → 改单重提 → 通过 → 台账付款 |
| `p0-14-schedule-main.spec.ts` | W5 日程会议主路径：日程+预约 → 撞车 → 工作台接受 → 审批 → 台账强取边界 |
| `p0-15-kb-main.spec.ts` | W5 知识库主路径：建空间 → 目录与图文草稿/附件/隔离 → 发布 → 移动 → 撤回 |
| `p1-6`…`p1-14.spec.ts` | 审计日志、公告、在线用户、服务/缓存/任务监控、工作台、外壳搜索等后台面 |
| `guard-work-list-initial-load.spec.ts` | 慢网络下首轮扫描仍能找到目标行（#169 回归守卫） |

## 明确不做（交给已有层或其他票，#121 §1）

- 5 个「待确认」中间态、迟到结果不覆盖、身份替换/释放细节 → 41 个 mock e2e 场景 + 单测已确定性覆盖；
- JWT 吊销、密码哈希、限流、XSS、上传内容安全 → 安全票（#113/#116）；
- 并发、容量、10k 数据 → 性能票（#112/#124）；
- WebKit / 1440 / 真机 → 兼容性票（#114/#117）；
- 23 个无 HTTP 断言的端点、错误码/分页/幂等矩阵 → 接口票（#120/#123）；
- Flowable 引擎内部、Flyway、H2 合同 → 服务端现有测试。

## 证据与记录约定（#122）

- 每轮产出 Playwright JSON/JUnit 报告（`tests/e2e-stack/test-results/e2e-stack/`），小摘要与报告副本入
  原始证据只留 CI artifact 与本机 `docs/testing/evidence/`（已 gitignore）；失败用例保留 trace（不入仓，超限走本机）。
- 缺陷一 issue，`severity:S1`–`S4` 标签，修复后 `defect:fixed`，closed = verified。

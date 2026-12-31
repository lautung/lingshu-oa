# 性能基准报告（#613 B01–B13）

## 环境

- 提交：`35bc6b4fe6228c83095a59561513d46ceb81af07`（分支 `HEAD`，dirty=false）
- 工具：Node v22.24.0 / npm 10.9.9 / openjdk version "21.0.12" 2026-07-21 LTS / Apache Maven 3.9.16 (2bdd9fddda4b155ebf8000e807eb73fd829a51d5)
- 硬件：Apple M1 Pro × 10，内存 32 GB，darwin 27.3.0 (arm64)
- 时区：Asia/Singapore
- 采样时间：2026-12-31T16:15:21.776Z

## 本地场景

| 场景 | 说明 | 缓存状态 | 样本（成功/失败） | 基线中位 (s) | 基线极值 (s) | 复测中位 (s) | 变化 | 基线阶段中位 (s) | 测试数 | 范围 |
|---|---|---|---|---|---|---|---|---|---|---|
| B01 无依赖缓存全量冷构建 | 全仓构建：服务端 mvn install（跳过测试）+ 前端 npm ci 与 build:prod；不含测试 | cold（隔离 npm cache 与 maven local repo） | 3/0 | 248.1s | 227.7–268.2 | — | — | clean-outputs 0.8s；web-ci-cold 12.7s；server-install-cold 217s；web-build 25.8s | — | node scripts/bench.mjs run B01 --runs 3 --variant baseline --label baseline |
| B02 依赖命中全量构建 | 全仓构建：npm ci（命中缓存）+ 服务端 mvn install（跳过测试）+ 前端 build:prod | warm（默认 npm cache 与 ~/.m2 命中），清空构建产物 | 3/0 | 55.5s | 53.8–61.7 | — | — | clean-outputs 0.4s；web-ci-warm 6.3s；server-install-warm 38.2s；web-build 10.4s | — | node scripts/bench.mjs run B02 --runs 3 --variant baseline --label baseline |
| B03 无变更重复验证与构建（可缓存范围） | 前端 verify（verify:static + test:unit）与 build:prod；基线无任务缓存，每轮全跑 | warm（无源码变更；对应 Nx 白名单缓存范围） | 3/0 | 276.2s | 267.9–307.2 | — | — | web-verify 264.3s；web-build 11.9s | tests≈2077 | node scripts/bench.mjs run B03 --runs 3 --variant baseline --label baseline |
| B04 单前端组件快速验证（范围差异单列） | 基线无范围选择：全仓 verify；目标实现：受影响项目 check（web） | warm（改动单个前端组件） | 3/0（共用） | 715.6s | 660.4–741.6 | — | — | verify 715.6s | mvnTests≈4460 | node scripts/bench.mjs run B04 --runs 3 --variant after --label after |
| B05 单后端模块快速验证（范围差异单列） | 基线无范围选择：全仓 verify；目标实现：受影响项目 check（server 单模块） | warm（改动单个后端域模块） | 3/0（共用） | 715.6s | 660.4–741.6 | — | — | verify 715.6s | mvnTests≈4460 | node scripts/bench.mjs run B05 --runs 3 --variant after --label after |
| B06 后端公共模块快速验证（范围差异单列） | 基线无范围选择：全仓 verify；目标实现：公共模块覆盖下游（受影响模块 + 服务端测试） | warm（改动 lingshu-oa-common） | 3/0（共用） | 715.6s | 660.4–741.6 | — | — | verify 715.6s | mvnTests≈4460 | node scripts/bench.mjs run B06 --runs 3 --variant after --label after |
| B07 跨端契约改动验证（范围差异单列） | 基线无范围选择：全仓 verify；目标实现：跨端不确定时扩大到前后端完整验证 | warm（改动 DTO/接口与前端调用） | 3/0（共用） | 715.6s | 660.4–741.6 | — | — | verify 715.6s | mvnTests≈4460 | node scripts/bench.mjs run B07 --runs 3 --variant after --label after |
| B08 开发冷启动到后端服务就绪 | 后端 dev profile 到 8800 端口可连接；不含数据库/数据卷清理 | cold（清空构建产物后启动） | 3/0 | 47s | 46.7–55.8 | — | — | clean-outputs 0.3s；dev-server-ready 46.6s | — | node scripts/bench.mjs run B08 --runs 3 --variant baseline --label baseline |
| B09 开发热启动到后端服务就绪 | 后端 dev profile 到 8800 端口可连接；复用已有构建与依赖 | warm（构建产物已就绪，无源码变更） | 3/0 | 13.7s | 13.7–15 | — | — | dev-server-ready 13.6s | — | node scripts/bench.mjs run B09 --runs 3 --variant baseline --label baseline |
| B10 本地完整验证 | verify.sh：前端 verify（verify:static + test:unit）串行服务端 mvn test | warm（无变更） | 3/0 | 715.6s | 660.4–741.6 | — | — | verify 715.6s | mvnTests≈4460 | node scripts/bench.mjs run B10 --runs 3 --variant baseline --label baseline |
| B13 发布构建（本地演练，不推送镜像/不创建 Release） | release.yml validate 等价负载：服务端 mvn package + 前端 build:prod | warm（依赖已就绪，清空构建产物） | 3/0 | 53.2s | 52.6–71.3 | — | — | clean-outputs 0.5s；server-package 41.8s；web-build 10.7s | — | node scripts/bench.mjs run B13 --runs 3 --variant baseline --label baseline |

## CI 场景（GitHub Actions 运行记录）

### CI（5 次运行）

| Run | 事件/分支 | 提交 | 结论 | 墙钟 (s) | 排队 (s) | Runner 累计 (s) | Job 耗时 (s) |
|---|---|---|---|---|---|---|---|
| [52966174550](https://github.com/lautung/lingshu-oa/actions/runs/52966174550) | push/dev | 35bc6b4fe6 | success | 643s | 6s | 1042s | Detect code changes 5；Frontend quality, smoke tests, and build 406；Backend tests and package 631 |
| [52966362271](https://github.com/lautung/lingshu-oa/actions/runs/52966362271) | pull_request/dependabot/npm_and_yarn/web/isaacs/nonrecursive-glob-match-1.1.14 | 80f48573e8 | success | 818s | 7s | 1416s | Detect code changes 5；Frontend quality, smoke tests, and build 601；Backend tests and package 810 |
| [52964640007](https://github.com/lautung/lingshu-oa/actions/runs/52964640007) | pull_request/feat/approval-phase2 | 306d9439df | success | 548s | 6s | 1054s | Detect code changes 7；Backend tests and package 536；Frontend quality, smoke tests, and build 511 |
| [52949665017](https://github.com/lautung/lingshu-oa/actions/runs/52949665017) | pull_request/feat/approval-phase2 | fc6d1b5f24 | success | 690s | 6s | 1136s | Detect code changes 8；Backend tests and package 680；Frontend quality, smoke tests, and build 448 |
| [52927012675](https://github.com/lautung/lingshu-oa/actions/runs/52927012675) | pull_request/feat/approval-phase2 | 3ac3376468 | success | 514s | 2s | 967s | Detect code changes 8；Frontend quality, smoke tests, and build 474；Backend tests and package 485 |

中位墙钟 643s，中位 Runner 累计 1054s。

### Regression（5 次运行）

| Run | 事件/分支 | 提交 | 结论 | 墙钟 (s) | 排队 (s) | Runner 累计 (s) | Job 耗时 (s) |
|---|---|---|---|---|---|---|---|
| [52966174540](https://github.com/lautung/lingshu-oa/actions/runs/52966174540) | push/dev | 35bc6b4fe6 | success | 592s | 2s | 1254s | Compatibility matrix (WebKit) 386；Compatibility matrix (Chromium) 281；Stack E2E (API + functional) 587 |
| [52791458933](https://github.com/lautung/lingshu-oa/actions/runs/52791458933) | push/dev | 0fa6bdc32e | success | 532s | 7s | 1083s | Compatibility matrix (WebKit) 281；Stack E2E (API + functional) 532；Compatibility matrix (Chromium) 270 |
| [52506531343](https://github.com/lautung/lingshu-oa/actions/runs/52506531343) | push/main | 8e3e2c64e3 | success | 374s | 7s | 883s | Compatibility matrix (Chromium) 219；Stack E2E (API + functional) 374；Compatibility matrix (WebKit) 290 |
| [52501964745](https://github.com/lautung/lingshu-oa/actions/runs/52501964745) | push/dev | 0ab0e78fec | success | 399s | 6s | 859s | Stack E2E (API + functional) 398；Compatibility matrix (Chromium) 171；Compatibility matrix (WebKit) 290 |
| [52474276037](https://github.com/lautung/lingshu-oa/actions/runs/52474276037) | push/dev | bd205b02a2 | success | 364s | 6s | 774s | Stack E2E (API + functional) 364；Compatibility matrix (Chromium) 187；Compatibility matrix (WebKit) 223 |

中位墙钟 399s，中位 Runner 累计 883s。

### Release（2 次运行）

| Run | 事件/分支 | 提交 | 结论 | 墙钟 (s) | 排队 (s) | Runner 累计 (s) | Job 耗时 (s) |
|---|---|---|---|---|---|---|---|
| [48948027380](https://github.com/lautung/lingshu-oa/actions/runs/48948027380) | push/v1.0.1-rc.1 | efcacce6a5 | success | 191s | 3s | 190s | Validate build and version 78；Publish images and release 112 |
| [48744102732](https://github.com/lautung/lingshu-oa/actions/runs/48744102732) | push/v1.0.0 | ed6bea3abb | success | 120s | 2s | 118s | Validate build and version 75；Publish images and release 43 |

中位墙钟 155.5s，中位 Runner 累计 154s。


> 统计口径：中位数/极值只统计成功样本，失败样本与缺样单列；时间单位为秒（s）。

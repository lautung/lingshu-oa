SHELL := /bin/sh
.DEFAULT_GOAL := help

COMPOSE ?= docker compose
SERVICE ?=
WEB_DIR := web
SERVER_DIR := server
NX ?= ./node_modules/.bin/nx
NX_FLAGS ?=
NX_PARALLEL ?= 3
SCENARIO ?= B10
VARIANT ?= baseline
RUNS ?= 3
BENCH_LABEL ?= local
BENCH_OUT ?= docs/testing/evidence/bench

.PHONY: help bootstrap install dev dev-server dev-client check verify verify-fresh test db-verify db-integration kb-integration kb-reindex coverage smoke build clean clean-cache rebuild regression release-build benchmark benchmark-cold up down logs prod-config prod-up prod-down

help: ## 显示可用任务
	@awk 'BEGIN {FS = ":.*##"; printf "\n用法：make <目标>\n\n可用目标：\n"} /^[a-zA-Z0-9_-]+:.*##/ {printf "  \033[36m%-14s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)
	@printf "\n"

bootstrap: ## 首次初始化：检查并补齐 Node 版本、根/Web 依赖、Maven 与浏览器（未变化时跳过）
	node scripts/bootstrap.mjs

install: bootstrap ## 安装依赖（bootstrap：根/Web npm ci、Maven install、浏览器按需）

dev: ## 同时启动后端与前端开发服务（Ctrl-C 结束）
	@status_dir=$$(mktemp -d "$${TMPDIR:-/tmp}/lingshu-dev.XXXXXX") || exit 1; \
	server_pid=''; client_pid=''; \
	kill_child() { \
	  if [ -n "$$1" ]; then \
	    kill -TERM "$$1" 2>/dev/null || true; \
	  fi; \
	}; \
	cleanup() { \
	  trap - EXIT INT TERM; \
	  kill_child "$$server_pid"; \
	  kill_child "$$client_pid"; \
	  rm -rf "$$status_dir"; \
	}; \
	trap cleanup EXIT; \
	trap 'exit 130' INT; \
	trap 'exit 143' TERM; \
	( \
	  trap 'if [ -n "$$child_pid" ]; then kill -TERM "$$child_pid" 2>/dev/null || true; fi; exit 143' TERM INT; \
	  child_pid=''; code=0; \
	  node scripts/dev-server.mjs & child_pid=$$!; \
	  wait "$$child_pid" || code=$$?; \
	  printf '%s\n' "$$code" > "$$status_dir/server.exit" \
	) & server_pid=$$!; \
	( \
	  trap 'if [ -n "$$child_pid" ]; then kill -TERM "$$child_pid" 2>/dev/null || true; fi; exit 143' TERM INT; \
	  child_pid=''; code=0; \
	  npm --prefix $(WEB_DIR) run dev & child_pid=$$!; \
	  wait "$$child_pid" || code=$$?; \
	  printf '%s\n' "$$code" > "$$status_dir/client.exit" \
	) & client_pid=$$!; \
	result=0; \
	while [ ! -f "$$status_dir/server.exit" ] || [ ! -f "$$status_dir/client.exit" ]; do \
	  if [ -f "$$status_dir/server.exit" ]; then \
	    code=$$(cat "$$status_dir/server.exit"); \
	    if [ "$$code" -ne 0 ]; then result=$$code; break; fi; \
	  fi; \
	  if [ -f "$$status_dir/client.exit" ]; then \
	    code=$$(cat "$$status_dir/client.exit"); \
	    if [ "$$code" -ne 0 ]; then result=$$code; break; fi; \
	  fi; \
	  sleep 1; \
	done; \
	if [ "$$result" -ne 0 ]; then \
	  kill_child "$$server_pid"; \
	  kill_child "$$client_pid"; \
	fi; \
	if [ "$$result" -eq 0 ]; then \
	  for exit_file in server.exit client.exit; do \
	    if [ -f "$$status_dir/$$exit_file" ]; then \
	      code=$$(cat "$$status_dir/$$exit_file"); \
	      if [ "$$code" -ne 0 ]; then result=$$code; fi; \
	    fi; \
	  done; \
	fi; \
	wait "$$server_pid" 2>/dev/null || true; \
	wait "$$client_pid" 2>/dev/null || true; \
	exit "$$result"

dev-server: ## 只启动后端开发服务（8800；按需 bootstrap，增量重建 jar 后启动）
	node scripts/dev-server.mjs

dev-client: ## 只启动前端开发服务（9530）
	npm --prefix $(WEB_DIR) run dev

check: ## 快速验证：按改动路径选择受影响项目/任务；基准缺失、浅历史或无法分类时回退全量 verify
	node scripts/check.mjs

verify: ## 完整提交门禁：前端静态检查与单测 + 服务端测试（可与 CI 同口径复现）
	./scripts/verify.sh

verify-fresh: ## 绕过 Nx 任务缓存强制重跑完整门禁（保留下载缓存）
	NX_SKIP_NX_CACHE=true ./scripts/verify.sh

test: ## 运行前后端测试（不含覆盖率汇总）
	$(NX) run web:test-unit $(NX_FLAGS)
	$(NX) run server:test $(NX_FLAGS)

db-verify: ## 运行真实 PostgreSQL 迁移基线验证（Testcontainers，结果不缓存）
	$(NX) run server:db-verify $(NX_FLAGS)

db-integration: ## 运行真实 PostgreSQL HTTP 合同与并发写入验证（Testcontainers，结果不缓存）
	$(NX) run server:db-integration $(NX_FLAGS)

kb-integration: ## 运行知识库全文检索与权限隔离真实 PG 集成测试（kb:integration，结果不缓存）
	$(NX) run server:kb-integration $(NX_FLAGS)

kb-reindex: ## 手动重建知识库全文检索索引并轮询进度（真实任务不缓存）
	$(NX) run server:kb-reindex $(NX_FLAGS)

coverage: ## 跑两端覆盖率并打印汇总（报告型，不卡阈值）
	./scripts/coverage.sh

smoke: ## 运行前端 mock 冒烟（Chromium 桌面 + 移动，对应 PR CI smoke 步骤）
	$(NX) run web:smoke $(NX_FLAGS)

build: ## 全量构建：前端生产构建 + 服务端打包（可并行）
	$(NX) run-many -t build -p web,server --parallel=$(NX_PARALLEL) $(NX_FLAGS)

clean: ## 清理项目构建产物与报告（保留依赖、Nx 缓存与数据卷）
	node scripts/clean.mjs

clean-cache: ## 仅清理本工作区的 Nx 任务缓存（不动全局依赖与其它 worktree）
	rm -rf .nx/cache
	@printf 'cleaned workspace Nx cache (.nx/cache)\n'

rebuild: ## 清项目产物并强制重建（跳过 Nx 缓存，保留依赖下载缓存）
	node scripts/clean.mjs
	NX_SKIP_NX_CACHE=true $(NX) run-many -t build -p web,server --parallel=$(NX_PARALLEL) $(NX_FLAGS)

regression: ## 完整真栈回归：干净起栈 + 接口 + 功能 + 静态兼容矩阵（对应 CI Regression，不跑性能/安全）
	STACK_PURPOSE=regression $(NX) run integration:ci-stack $(NX_FLAGS)
	STACK_PURPOSE=regression $(NX) run integration:compat-static $(NX_FLAGS)

release-build: ## 发布构建（本地生成 jar 与 dist，不推送镜像、不创建 Release）
	NX_SKIP_NX_CACHE=true $(NX) run-many -t build -p web,server --parallel=$(NX_PARALLEL) $(NX_FLAGS)

benchmark: ## 跑性能基准场景（SCENARIO/VARIANT/RUNS/BENCH_LABEL 可覆盖）
	node scripts/bench.mjs run $(SCENARIO) --runs $(RUNS) --variant $(VARIANT) --label $(BENCH_LABEL) --out $(BENCH_OUT)

benchmark-cold: ## 用隔离缓存跑冷构建基准 B01（不碰开发缓存与数据）
	node scripts/bench.mjs run B01 --variant baseline --runs $(RUNS) --label benchmark-cold --out $(BENCH_OUT)

up: ## 启动演示栈并等待健康（docker compose）
	$(COMPOSE) up -d --build --wait

down: ## 停止演示栈（保留数据卷）
	$(COMPOSE) down --remove-orphans

logs: ## 跟踪演示栈日志（可指定 SERVICE=lingshu-oa-server）
	$(COMPOSE) logs -f --tail=200 $(SERVICE)

prod-config: ## 解析生产编排配置（缺少必填变量时快速失败）
	$(COMPOSE) -f compose.prod.yaml config -q

prod-up: ## 启动生产栈并等待健康（需先导出必填变量）
	$(COMPOSE) -f compose.prod.yaml up -d --wait

prod-down: ## 停止生产栈（保留数据卷）
	$(COMPOSE) -f compose.prod.yaml down --remove-orphans

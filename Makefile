SHELL := /bin/sh
.DEFAULT_GOAL := help

COMPOSE ?= docker compose
SERVICE ?=
WEB_DIR := web
SERVER_DIR := server

.PHONY: help install dev dev-server dev-client verify test coverage up down logs clean prod-config prod-up prod-down

help: ## 显示可用任务
	@awk 'BEGIN {FS = ":.*##"; printf "\n用法：make <目标>\n\n可用目标：\n"} /^[a-zA-Z0-9_-]+:.*##/ {printf "  \033[36m%-14s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)
	@printf "\n"

install: ## 安装前后端依赖（Maven install + npm install）
	cd $(SERVER_DIR) && mvn -B -DskipTests install
	npm --prefix $(WEB_DIR) install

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
	  if cd $(SERVER_DIR); then \
	    mvn -B -q -DskipTests -pl lingshu-oa-server -am install & child_pid=$$!; \
	    wait "$$child_pid" || code=$$?; \
	    if [ "$$code" -eq 0 ]; then \
	      java -jar lingshu-oa-server/target/lingshu-oa-server.jar --spring.profiles.active=dev & \
	        child_pid=$$!; \
	      wait "$$child_pid" || code=$$?; \
	    fi; \
	  else \
	    code=1; \
	  fi; \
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

dev-server: ## 只启动后端开发服务（8800）
	cd $(SERVER_DIR) && mvn -B -q -DskipTests -pl lingshu-oa-server -am install && \
	java -jar lingshu-oa-server/target/lingshu-oa-server.jar --spring.profiles.active=dev

dev-client: ## 只启动前端开发服务（9530）
	npm --prefix $(WEB_DIR) run dev

verify: ## 提交前门禁：前端静态检查与单测 + 服务端测试
	./scripts/verify.sh

test: ## 运行前后端测试（不含覆盖率汇总）
	npm --prefix $(WEB_DIR) run test:unit
	cd $(SERVER_DIR) && mvn -B test

coverage: ## 跑两端覆盖率并打印汇总（报告型，不卡阈值）
	./scripts/coverage.sh

up: ## 启动演示栈并等待健康（docker compose）
	$(COMPOSE) up -d --build --wait

down: ## 停止演示栈（保留数据卷）
	$(COMPOSE) down --remove-orphans

logs: ## 跟踪演示栈日志（可指定 SERVICE=lingshu-oa-server）
	$(COMPOSE) logs -f --tail=200 $(SERVICE)

clean: ## 清理构建产物、覆盖率与测试报告（保留依赖与数据卷）
	rm -rf $(WEB_DIR)/dist $(WEB_DIR)/coverage $(WEB_DIR)/test-results $(WEB_DIR)/playwright-report
	find $(SERVER_DIR) -type d -name target -prune -exec rm -rf {} +
	rm -rf perf/results perf/snapshot

prod-config: ## 解析生产编排配置（缺少必填变量时快速失败）
	$(COMPOSE) -f compose.prod.yaml config -q

prod-up: ## 启动生产栈并等待健康（需先导出必填变量）
	$(COMPOSE) -f compose.prod.yaml up -d --wait

prod-down: ## 停止生产栈（保留数据卷）
	$(COMPOSE) -f compose.prod.yaml down --remove-orphans

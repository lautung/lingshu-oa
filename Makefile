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
	@set -m; \
	( cd $(SERVER_DIR) && mvn -B -q -DskipTests -pl lingshu-oa-server -am install && \
	  exec java -jar lingshu-oa-server/target/lingshu-oa-server.jar --spring.profiles.active=dev ) & server_pid=$$!; \
	npm --prefix $(WEB_DIR) run dev & client_pid=$$!; \
	trap 'kill $$server_pid $$client_pid 2>/dev/null' INT TERM EXIT; \
	wait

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

# Buildx Bake 定义（#613 T16）：回归与发布镜像可并行构建，共享 GHA 层缓存（scope=server/web）。
# 只用官方 buildx/bake 机制，不另造构建系统；Dockerfile 与 compose 的源码构建路径保持不变。
#
# 用法：
#   docker buildx bake --print                                   # 打印解析后的构建计划
#   SERVER_IMAGE=... CLIENT_IMAGE=... docker buildx bake -f docker-bake.hcl
#   RELEASE=1 ... 时由 release.yml 传入 platforms/push 配置（见 docker-bake.release.hcl）

variable "SERVER_IMAGE" {
  default = "lingshu-oa-server:local"
}

variable "CLIENT_IMAGE" {
  default = "lingshu-oa-client:local"
}

group "default" {
  targets = ["server-image", "web-image"]
}

group "regression" {
  targets = ["server-image", "web-image"]
}

target "server-image" {
  context    = "server"
  dockerfile = "lingshu-oa-server/Dockerfile"
  tags       = [SERVER_IMAGE]
  cache-from = ["type=gha,scope=server"]
  cache-to   = ["type=gha,mode=max,scope=server"]
}

target "web-image" {
  context    = "web"
  dockerfile = "Dockerfile"
  tags       = [CLIENT_IMAGE]
  cache-from = ["type=gha,scope=web"]
  cache-to   = ["type=gha,mode=max,scope=web"]
}

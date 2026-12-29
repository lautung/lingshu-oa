# 构建阶段钉在构建机架构上（#430）：npm ci 会装 rolldown / lightningcss / @parcel/watcher
# 这些带原生二进制的可选依赖，放进 QEMU 里会去装目标架构的绑定，把 vite build 拖成分钟级。
# 产物是静态文件、与架构无关，构建一次即可给两个平台复用；运行阶段仍按目标平台各自装配。
FROM --platform=$BUILDPLATFORM node:22.24-alpine@sha256:83d923b3c7447fd998cbada9d918d67f64efc7375a104f4ce681f0e8cd496400 AS build

# 可选镜像：受限网络下把 npm registry 换成可达的镜像源，留空则保持默认。
ARG NPM_REGISTRY=""

WORKDIR /app
# 依赖层（#313）：只拷包清单与锁文件，npm ci 层不被 src/tests 变更污染；
# .dockerignore 已排除宿主 node_modules，COPY . . 不会把依赖目录带进镜像。
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm \
    if [ -n "$NPM_REGISTRY" ]; then npm config set registry "$NPM_REGISTRY"; fi; npm ci
# 应用层：源码变更只影响这一层。
COPY . .
RUN npm run build:prod

# #535：运行阶段使用官方 nginx 组织维护的非 root 变体：镜像默认用户 uid 101（nginx），
# nginx.conf 的 pid 与临时文件路径都在 /tmp，templates → conf.d 的 envsubst 机制与官方镜像一致
# （conf.d 对 uid 101 可写），只监听非特权端口 8080。
FROM nginxinc/nginx-unprivileged:1.31-alpine@sha256:b5047b9b76845eac124358373c6852377c52e4b05834a47647e955dd91cb8f1e

# 镜像启动时把 templates/*.template 经 envsubst 展开到 conf.d；
# 只会替换同名环境变量，nginx 自身的 $host/$uri 等变量保持不变。
# 默认空值让 `connect-src 'self'` 合法；只要有浏览器直连对象存储的上传，就必须设置
# CSP_CONNECT_SRC，否则预签名 PUT 会被 CSP 拦下（SEC-HDR-04 会失败）。
ENV CSP_CONNECT_SRC=""

COPY --from=build /app/dist/ /usr/share/nginx/html/
COPY nginx.conf.template /etc/nginx/templates/default.conf.template

# 显式声明非 root（镜像默认已是 101），避免后续误加 USER root 回退。
USER 101
EXPOSE 8080

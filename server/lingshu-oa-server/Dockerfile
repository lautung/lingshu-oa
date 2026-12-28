# 构建阶段钉在构建机架构上（#430）：多架构发布时每个目标平台各跑一遍构建阶段，
# 会让 Maven 整个落在 QEMU 里；而产物本来就是架构无关的纯字节码 JAR，跑两遍不改变结果，
# 只是白等。$BUILDPLATFORM 由 buildx 注入；运行阶段不钉，按目标平台各自装配。
FROM --platform=$BUILDPLATFORM maven:3.9.9-eclipse-temurin-21@sha256:3a4ab3276a087bf276f79cae96b1af04f53731bec53fb2e651aca79e4b10211e AS build

# 可选镜像：受限网络下把 Maven Central 换成可达的镜像仓库，留空则保持默认。
ARG MAVEN_MIRROR_URL=""

WORKDIR /build
# 依赖层（#313）：先只拷 POM 再解析依赖，业务源码变更只让后面的 COPY 失效，
# 依赖层仍命中缓存。新增模块时同步补一行 COPY。
COPY pom.xml ./
COPY lingshu-oa-common/pom.xml lingshu-oa-common/pom.xml
COPY lingshu-oa-framework/pom.xml lingshu-oa-framework/pom.xml
COPY lingshu-oa-security/pom.xml lingshu-oa-security/pom.xml
COPY lingshu-oa-model/pom.xml lingshu-oa-model/pom.xml
COPY lingshu-oa-storage/pom.xml lingshu-oa-storage/pom.xml
COPY lingshu-oa-audit/pom.xml lingshu-oa-audit/pom.xml
COPY lingshu-oa-auth/pom.xml lingshu-oa-auth/pom.xml
COPY lingshu-oa-notice/pom.xml lingshu-oa-notice/pom.xml
COPY lingshu-oa-process/pom.xml lingshu-oa-process/pom.xml
COPY lingshu-oa-monitor/pom.xml lingshu-oa-monitor/pom.xml
COPY lingshu-oa-dict/pom.xml lingshu-oa-dict/pom.xml
COPY lingshu-oa-config/pom.xml lingshu-oa-config/pom.xml
COPY lingshu-oa-attendance/pom.xml lingshu-oa-attendance/pom.xml
COPY lingshu-oa-hr/pom.xml lingshu-oa-hr/pom.xml
COPY lingshu-oa-expense/pom.xml lingshu-oa-expense/pom.xml
COPY lingshu-oa-schedule/pom.xml lingshu-oa-schedule/pom.xml
COPY lingshu-oa-kb/pom.xml lingshu-oa-kb/pom.xml
COPY lingshu-oa-server/pom.xml lingshu-oa-server/pom.xml
COPY lingshu-oa-coverage-report/pom.xml lingshu-oa-coverage-report/pom.xml
# 刻意不用 `--mount=type=cache,target=/root/.m2/repository`：buildx 的 cache-to: type=gha
# 只导出镜像层，cache mount 的内容不在其中，CI 换新 builder 时 mount 为空，
# dependency:go-offline 的产物等于白做，随后的 mvn package 会全量重下依赖。
# 落进镜像层后，POM 不变就命中层缓存，cache-from/cache-to 也能把它带去 CI。
# 代价：本地不再复用宿主 ~/.m2（容器构建本来也拿不到），并且这一层会计入构建缓存体积。
RUN set -eu; \
    if [ -n "$MAVEN_MIRROR_URL" ]; then \
      mkdir -p /root/.m2; \
      printf '<settings><mirrors><mirror><id>build-mirror</id><mirrorOf>*</mirrorOf><url>%s</url></mirror></mirrors></settings>\n' "$MAVEN_MIRROR_URL" > /root/.m2/settings.xml; \
    fi; \
    mvn -B -ntp -DskipTests -pl lingshu-oa-server -am dependency:go-offline

# 应用层：源码变更只影响这一层。依赖已在上一层的 /root/.m2/repository 中，无需重复下载。
COPY . .
RUN mvn -B -ntp -DskipTests -pl lingshu-oa-server -am package

FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b

WORKDIR /app
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system app \
    && useradd --system --gid app --home-dir /app app \
    && mkdir -p /var/lib/lingshu-oa/process-definitions \
    && chown -R app:app /var/lib/lingshu-oa
COPY --from=build --chown=app:app /build/lingshu-oa-server/target/lingshu-oa-server.jar /app/lingshu-oa-server.jar

USER app
EXPOSE 8800
# 演示栈（dev,demo）启用 readiness 探针；生产关闭 probes，只暴露 /actuator/health，
# compose.prod.yaml 会用 /actuator/health 覆盖这条健康检查。
HEALTHCHECK --interval=10s --timeout=3s --start-period=45s --retries=18 \
    CMD curl --fail --silent http://127.0.0.1:8800/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-jar", "/app/lingshu-oa-server.jar"]

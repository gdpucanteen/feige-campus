# ============================
# 肥哥校园 V2 后端镜像
# 构建上下文 = 仓库根目录（docker-compose.yml 中 context: ..）
#   docker build -f docker-v2/backend/Dockerfile -t feige-campus-v2-backend:local .
# 只 COPY server-v2/**，旧 server/ 不进入镜像层，避免把历史实现带进 V2 产物。
# ============================

# ===== Build Stage =====
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build

# 依赖层缓存：先装父 POM 与各模块 POM
COPY server-v2/pom.xml ./pom.xml
COPY server-v2/feige-kernel/pom.xml         feige-kernel/
COPY server-v2/feige-contracts/pom.xml      feige-contracts/
COPY server-v2/feige-identity/pom.xml       feige-identity/
COPY server-v2/feige-content/pom.xml        feige-content/
COPY server-v2/feige-social/pom.xml         feige-social/
COPY server-v2/feige-commerce/pom.xml       feige-commerce/
COPY server-v2/feige-money/pom.xml          feige-money/
COPY server-v2/feige-platform/pom.xml       feige-platform/
COPY server-v2/feige-infrastructure/pom.xml feige-infrastructure/
COPY server-v2/feige-web/pom.xml            feige-web/
COPY server-v2/feige-bootstrap/pom.xml      feige-bootstrap/

COPY server-v2/ .
# 构建阶段执行架构门禁 + 单元测试（V2ModuleArchitectureTest / FlywayBaselineTest）
RUN mvn -B -pl feige-bootstrap -am clean package

# ===== Runtime Stage =====
FROM eclipse-temurin:21-jre-alpine
LABEL maintainer="feige-campus-v2"
WORKDIR /app

# 固定 uid/gid=10001，与 k8s-v2 的 securityContext（runAsUser/fsGroup）严格一致，
# 否则挂 emptyDir 时会出现属主不匹配导致的写 /tmp 失败
RUN apk add --no-cache curl tzdata \
    && cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime && echo "Asia/Shanghai" > /etc/timezone \
    && addgroup -S -g 10001 appgroup && adduser -S -u 10001 -G appgroup appuser \
    && mkdir -p /tmp && chown -R 10001:10001 /app /tmp

# feige-bootstrap/pom.xml 配置 <finalName>feige-campus-v2</finalName>
COPY --from=builder --chown=appuser:appgroup \
    /build/feige-bootstrap/target/feige-campus-v2.jar app.jar

ENV JAVA_OPTS="-Xms512m -Xmx1g -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/heapdump.hprof -XX:MaxMetaspaceSize=256m" \
    TZ=Asia/Shanghai \
    SERVER_PORT=8082

USER appuser
EXPOSE 8082

# 只读就绪探针：切换窗口内判定该副本能否接流量
HEALTHCHECK --interval=30s --timeout=10s --retries=3 --start-period=90s \
  CMD curl -sf http://localhost:8082/actuator/health/readiness || exit 1

# exec 形式确保 PID1 是 java，SIGTERM 能触发优雅停机（先摘流量再退出）
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]

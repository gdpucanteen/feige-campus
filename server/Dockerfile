# ===== Build Stage =====
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build
COPY pom.xml .
COPY feige-common/pom.xml feige-common/
COPY feige-service/pom.xml feige-service/
COPY feige-web/pom.xml feige-web/
# 修复: 用 install 替代 dependency:resolve，先安装内部模块 jar 到本地仓库
RUN mvn install -B -DskipTests --quiet
COPY . .
# 构建阶段运行单元测试（pom.xml默认排除需DB的集成测试），CI中用 -Pci 运行全部测试
RUN mvn clean package -B

# ===== Runtime Stage =====
FROM eclipse-temurin:21-jre-alpine
LABEL maintainer="feige-campus"
WORKDIR /app
# BUG-2修复: feige-web/pom.xml 配置 <finalName>feige-campus</finalName>，
# spring-boot repackage 产物为 feige-campus.jar（目录中不存在 feige-web-*.jar）
COPY --from=builder /build/feige-web/target/feige-campus.jar app.jar
EXPOSE 8082
# AC1: JVM调优 — 更精细的内存和GC参数
# G-1修复: 与 docker-compose.yml 和 K8s backend-configmap.yaml 一致，统一 -Xms512m -Xmx1g
# BUG-349修复: HeapDumpPath 改为 /tmp，兼容 readOnlyRootFilesystem
ENV JAVA_OPTS="-Xms512m -Xmx1g -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/heapdump.hprof -XX:MaxMetaspaceSize=256m"
ENV TZ=Asia/Shanghai
# E16修复: 添加健康检查
RUN apk add --no-cache curl tzdata
# AC1: 设置时区
RUN cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime && echo "Asia/Shanghai" > /etc/timezone
HEALTHCHECK --interval=30s --timeout=10s --retries=3 --start-period=60s \
  CMD curl -f http://localhost:8082/actuator/health || exit 1
# AC1: 创建非root用户运行
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
RUN chown -R appuser:appgroup /app
USER appuser
# E15修复: 使用 exec 替换 sh -c，确保 PID1 为 Java 进程，正确转发 SIGTERM 信号
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]

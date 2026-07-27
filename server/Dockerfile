# ===== Build Stage =====
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build
COPY pom.xml .
COPY feige-common/pom.xml feige-common/
COPY feige-api/pom.xml feige-api/
COPY feige-service/pom.xml feige-service/
COPY feige-web/pom.xml feige-web/
# 修复: 用 install 替代 dependency:resolve，先安装内部模块 jar 到本地仓库
# 这样 feige-service 可以解析对 feige-common 的依赖
RUN mvn install -B -DskipTests --quiet
COPY . .
# 构建阶段运行单元测试（pom.xml默认排除需DB的集成测试），CI中用 -Pci 运行全部测试
RUN mvn clean package -B

# ===== Runtime Stage =====
FROM eclipse-temurin:21-jre-alpine
LABEL maintainer="feige-campus"
WORKDIR /app
COPY --from=builder /build/feige-web/target/feige-web-*.jar app.jar
EXPOSE 8082
ENV JAVA_OPTS="-Xms256m -Xmx512m -XX:+UseG1GC -XX:MaxGCPauseMillis=200"
ENV TZ=Asia/Shanghai
# E16修复: 添加健康检查
RUN apk add --no-cache curl
HEALTHCHECK --interval=30s --timeout=10s --retries=3 --start-period=60s \
  CMD curl -f http://localhost:8082/actuator/health || exit 1
# E15修复: 使用 exec 替换 sh -c，确保 PID1 为 Java 进程，正确转发 SIGTERM 信号
# Bug修复: exec form (JSON数组) 不会展开 $JAVA_OPTS 环境变量，改用 shell form
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]

# ============================================
# SelfBlog - Dockerfile
# 多阶段构建：Build Stage + Runtime Stage
#
# 构建上下文必须是仓库根目录（backend 与 frontend 是同级目录）：
#   docker build -f backend/Dockerfile -t selfblog .
# 或使用 backend/docker-compose*.yml（已配置 context: ..）。
#
# 应用健康检查只在镜像定义；两个 Compose 方案均沿用，指定 prod 并保留各自的数据卷。
# 单独 docker run 时需要显式选择 prod 和 SQLite 持久化位置，见 DEPLOY.md。
# ============================================

# ============================================
# Stage 1: Build Stage
# Maven 与 JDK 21 都来自同一个官方镜像，构建机不需要本机 Maven/Node。
# frontend-maven-plugin 会在容器内安装锁定的 Node 24 / npm 并执行 npm ci。
# ============================================
FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /build

# 先复制后端声明与源码；前端目录与 backend 同级，插件通过 ../frontend 找到它。
COPY backend/pom.xml backend/pom.xml
COPY backend/src/main backend/src/main
COPY backend/src/build backend/src/build
COPY frontend/ frontend/

# 产出 target/selfblog.jar（finalName=selfblog），前端已内嵌为 static。
RUN mvn -B -ntp -f backend/pom.xml clean package -DskipTests

# ============================================
# Stage 2: Runtime Stage
# 只保留 JRE、JAR 与健康检查工具；非 root 运行。
# ============================================
FROM eclipse-temurin:21-jre AS runtime

# curl 供 HEALTHCHECK 使用，镜像内必须真实存在（不再声明未安装的 wget）。
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -g 1001 appgroup \
    && useradd -u 1001 -g appgroup -m -s /usr/sbin/nologin appuser

WORKDIR /app

# 复制唯一的运行产物。数据库、上传与相册媒体都放到容器外的持久化卷。
COPY --from=build /build/backend/target/selfblog.jar /app/selfblog.jar

RUN mkdir -p /app/data /app/uploads /app/gallery-media \
    && chown -R appuser:appgroup /app

# 默认环境变量（生产请通过 env_file / -e 覆盖敏感值）。
# SQLite 的位置由 DB_URL_SQLITE 决定，指南中指向 /app/data。
ENV SERVER_PORT=8825 \
    TZ=Asia/Shanghai

EXPOSE 8825

# shell 形式在启动探针时读取实际端口。只走容器内回环，避开全局 HTTP 代理；
# 请求超时短于 Docker 的探针超时，仅在失败时输出 curl 诊断。
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS --noproxy '*' --max-time 4 -o /dev/null "http://127.0.0.1:${SERVER_PORT:-8825}/actuator/health" || exit 1

USER appuser

ENTRYPOINT ["java", "-jar", "/app/selfblog.jar"]

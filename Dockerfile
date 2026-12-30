# syntax=docker/dockerfile:1
# W4 P0 单进程镜像：kb-app(8081) + 静态单页 Demo + 手写语料 data/

# ---- Stage 1: build ----
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
# 先 COPY 各模块 POM，再 COPY 源码，充分利用 Docker 层缓存
COPY pom.xml ./
COPY kb-app/pom.xml kb-app/
COPY kb-ingest/pom.xml kb-ingest/
COPY kb-eval/pom.xml kb-eval/
COPY kb-app/src kb-app/src
RUN mvn -B -DskipTests package -pl kb-app -am \
    && mv kb-app/target/kb-app-*-exec.jar kb-app/target/app.jar

# ---- Stage 2: runtime ----
FROM eclipse-temurin:21-jre
RUN groupadd -r app && useradd -r -g app -u 10001 app
ENV TZ=Asia/Shanghai
WORKDIR /app
COPY --from=build --chown=app:app /app/kb-app/target/app.jar /app/app.jar
# FactCatalogConfig / IndexingService 从工作目录 data/ 读取手写语料，不可省略
COPY --chown=app:app data /app/data
USER app
EXPOSE 8081
# JAVA_OPTS 可由 docker-compose 覆盖（2核2G 建议 -Xmx640m）；默认按容器内存限额 70%
ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS:--XX:MaxRAMPercentage=70} -Djava.security.egd=file:/dev/./urandom -jar /app/app.jar"]

# syntax=docker/dockerfile:1
# Knows 应用镜像：API 与 Worker 共用同一镜像，通过 SPRING_PROFILES_ACTIVE 区分运行角色。

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY ruoyi-backend /workspace/ruoyi-backend
RUN cd /workspace/ruoyi-backend \
    && mvn -B -pl ruoyi-admin -am -DskipTests package

FROM eclipse-temurin:17-jdk-jammy AS runtime
ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    LOG_PATH=/app/logs
RUN groupadd --gid 10001 knows \
    && useradd --uid 10001 --gid knows --shell /usr/sbin/nologin --create-home knows \
    && mkdir -p /app /app/logs /home/knows/knows-resume /home/knows/knows-storage /home/ruoyi/uploadPath \
    && chown -R knows:knows /app /home/knows /home/ruoyi
WORKDIR /app
COPY --from=build --chown=knows:knows /workspace/ruoyi-backend/ruoyi-admin/target/ruoyi-admin.jar /app/app.jar
USER knows
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-Dfile.encoding=UTF-8", "-jar", "/app/app.jar"]

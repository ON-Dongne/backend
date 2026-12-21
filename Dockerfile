# 배포용 서버 이미지 (research 4절). jar는 deploy/deploy.sh가 ./gradlew bootJar로 먼저 만든다.
FROM eclipse-temurin:17-jre

ENV TZ=Asia/Seoul \
    SPRING_PROFILES_ACTIVE=prod \
    ONDONGNE_UPLOAD_DIR=/app/uploads

WORKDIR /app
RUN useradd --system --uid 1001 --home-dir /app ondongne \
    && mkdir -p /app/uploads \
    && chown ondongne /app/uploads

COPY build/libs/ondongne.jar /app/app.jar

USER ondongne
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

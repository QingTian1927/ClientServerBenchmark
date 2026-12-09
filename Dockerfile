# Đóng gói bản build sẵn trong out/build (chạy ./scripts/build.sh trước).
# Lớp ứng dụng chỉ chứa class và thư viện, mọi cổng và tham số truyền qua CMD hoặc args của K8s.
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY out/build/classes /app/classes
COPY out/build/lib /app/lib
ENTRYPOINT ["java", "-cp", "/app/classes:/app/lib/*"]
CMD ["com.benchmark.server.http.ServerMain", "8080"]

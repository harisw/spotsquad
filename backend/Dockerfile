# The pipeline's gRPC contract lives outside this folder, so the build needs a second context. From the repo root:
#   docker build --build-context contracts=contracts backend
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
COPY --from=contracts pipeline /contracts/pipeline
# CI runs the tests before it builds the image.
RUN ./gradlew --no-daemon bootJar -x test
RUN java -Djarmode=tools -jar build/libs/*.jar extract --layers --application-filename app.jar --destination /layers

FROM eclipse-temurin:25-jre AS runtime
# Security fixes the base image doesn't have yet. CI never caches this stage, so they stay current.
RUN apt-get update && apt-get upgrade --yes && rm -rf /var/lib/apt/lists/*
# Ubuntu's service manager. Nothing here uses it, and it isn't a package, so the upgrade above can't patch it.
RUN rm -f /usr/bin/pebble
WORKDIR /app
# The libraries rarely change, so in their own layer a deploy usually pulls only our code.
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/application/ ./
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

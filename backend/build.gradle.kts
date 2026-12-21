plugins {
    java
    id("org.springframework.boot") version "4.0.10"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.google.protobuf") version "0.10.1"
}

group = "com.hiddenobject"
version = "0.0.1-SNAPSHOT"
description = "backend"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// Only the AWS SDK uses these. These are the versions it asks for: Spring Boot manages older ones, which have
// known vulnerabilities (CVE-2026-54399, CVE-2026-54428). Remove both once Spring Boot catches up.
extra["httpclient5.version"] = "5.6.4"
extra["httpcore5.version"] = "5.4.3"

repositories {
    mavenCentral()
}

// Spring gRPC 1.0 is the line for Spring Boot 4.0. From 4.1 on, Boot manages it: remove this then.
dependencyManagement {
    imports {
        mavenBom("org.springframework.grpc:spring-grpc-dependencies:1.0.3")
    }
    dependencies {
        // Only gRPC uses it, and asks for one with a known vulnerability (CVE-2026-102554). Remove it once gRPC catches up.
        dependency("com.google.guava:guava:33.7.2-jre")
    }
}

// The pipeline's gRPC contract. The Docker build puts it at the same place next to this folder.
sourceSets {
    main {
        proto {
            srcDir("../contracts")
            include("pipeline/**/*.proto")
        }
    }
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:${dependencyManagement.importedProperties["protobuf-java.version"]}"
    }
    plugins {
        create("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:${dependencyManagement.importedProperties["grpc.version"]}"
        }
    }
    generateProtoTasks {
        all().configureEach {
            plugins {
                create("grpc") {
                    option("@generated=omit")
                }
            }
        }
    }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-actuator")      // metrics endpoint
    implementation("org.springframework.boot:spring-boot-starter-aspectj")       // makes @Observed work
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry") // tracing, exported over OTLP
    implementation("org.springframework.boot:spring-boot-starter-security")      // the admin pages only
    implementation("org.springframework.boot:spring-boot-starter-session-data-redis") // sessions and rooms in Redis (ADR-16)
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.grpc:spring-grpc-client-spring-boot-starter") // the pipeline
    implementation("com.google.protobuf:protobuf-java-util")                  // run.json is protobuf JSON
    implementation("org.springframework.security:spring-security-webauthn")      // passkeys
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.0")
    implementation(platform("software.amazon.awssdk:bom:2.61.0"))
    implementation("software.amazon.awssdk:s3")                                // R2 speaks the S3 API
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")
    runtimeOnly("org.postgresql:postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-websocket-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-minio")              // S3-compatible stand-in for R2
    testImplementation("io.micrometer:micrometer-tracing-bridge-otel")         // to test the sampler the way the app uses it
    testImplementation("com.tngtech.archunit:archunit:1.5.1")
    testImplementation("com.github.victools:jsonschema-generator:5.0.0")
    testImplementation("com.github.victools:jsonschema-module-jackson:5.0.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

tasks.register<Test>("generateOpenApi") {
    group = "contracts"
    description = "Writes the REST API's OpenAPI document into the frontend"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("com.hiddenobject.OpenApiContractTest") }
    systemProperty("contracts.write", "true")
    outputs.upToDateWhen { false } // its output lives outside build/, so always run it
}

tasks.register<JavaExec>("generateProtocolSchema") {
    group = "contracts"
    description = "Writes the WebSocket protocol's JSON Schemas into the frontend"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.hiddenobject.game.ws.protocol.ProtocolSchemaWriter")
    args(file("../frontend/src/contracts").absolutePath)
}

tasks.register("generateContracts") {
    group = "contracts"
    description = "Regenerates every frontend contract: REST (OpenAPI) and WebSocket (JSON Schema)"
    dependsOn("generateOpenApi", "generateProtocolSchema")
}
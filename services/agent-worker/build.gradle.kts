plugins {
    java
    id("org.springframework.boot")
    id("io.spring.dependency-management")
}

val springAiVersion = "2.1.0"

group = "ru.agimate.agentworker"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.ai:spring-ai-bom:$springAiVersion")
    }
}

dependencies {
    // Shared utilities (CryptoUtils, ...).
    implementation(project(":libs:common"))

    // Generated agent-worker gRPC/protobuf stubs (shared with control-api).
    implementation(project(":libs:agentworker-proto"))

    // Spring Boot — DBOS queue consumer; the embedded web server carries the actuator
    // health endpoint only (see server.port in application.yaml).
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // Spring AI OpenAI model module (no starter: the ChatModel is built per-call
    // from dynamic per-agent credentials, so we avoid the autoconfigured bean).
    implementation("org.springframework.ai:spring-ai-openai")

    // Reactor — declared because we use it directly, not only through Spring AI: the model
    // response is consumed as a Flux, and the two waiting budgets are its timeout operator.
    implementation("io.projectreactor:reactor-core")

    // DBOS durable workflows / queues (same lib the control-api producer uses).
    // Both services move together: a 1.4 DBOSClient refuses a system schema below version 130.
    implementation("dev.dbos:transact:1.4.0")

    // Bounded cache for per-credentials chat models (reuses the underlying HTTP clients).
    implementation("com.github.ben-manes.caffeine:caffeine")

    // gRPC client transport (stubs come transitively from :libs:agentworker-proto,
    // version from the root constraints block).
    implementation("io.grpc:grpc-netty-shaded")

    // Postgres driver for the DBOS system database.
    runtimeOnly("org.postgresql:postgresql")

    // Lombok
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // Testing
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-parameters")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

springBoot {
    buildInfo()
}

tasks.named<Jar>("jar") {
    enabled = false
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    enabled = true
}

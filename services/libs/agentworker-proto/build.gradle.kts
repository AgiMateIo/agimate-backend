plugins {
    id("java-library")
    id("com.google.protobuf") version "0.10.1"
}

group = "ru.agimate"

// Codegen tool versions; runtime artifact versions come from the root build's grpc-java.version
// BOM property and constraints — keep the two in sync when bumping.
val grpcVersion = "1.86.0"
val protobufVersion = "4.36.2"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // Exposed via `api` so every consumer (control-api server, agent-worker client)
    // compiles against the generated stubs and the gRPC/protobuf runtime types.
    // Versions come from the root constraints block.
    api("io.grpc:grpc-protobuf")
    api("io.grpc:grpc-stub")
    api("com.google.protobuf:protobuf-java")
    // JsonFormat: the load_tools delta carries ConnectorToolSpec as proto JSON — printed by
    // control-api, parsed by the worker, one shape on both sides.
    api("com.google.protobuf:protobuf-java-util")

    // Needed only to compile the generated gRPC stubs (@javax.annotation.Generated).
    compileOnly("org.apache.tomcat:annotations-api:6.0.53")
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:$protobufVersion"
    }
    plugins {
        create("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:$grpcVersion"
        }
    }
    generateProtoTasks {
        all().forEach { task ->
            task.plugins {
                create("grpc")
            }
        }
    }
}

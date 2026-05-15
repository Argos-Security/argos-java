plugins {
    `java-library`
    `maven-publish`
}

group = "com.argossecops"
version = "1.0.0"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
    withJavadocJar()
}

repositories {
    mavenCentral()
}

dependencies {
    // Zero runtime dependencies for the core SDK
    
    // Compile-only dependencies for middleware (optional for users)
    compileOnly("jakarta.servlet:jakarta.servlet-api:5.0.0")
    compileOnly("org.springframework:spring-webmvc:6.0.0")
    
    // Testing dependencies
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.0")
    testImplementation("org.mockito:mockito-core:5.5.0")
    testImplementation("org.mockito:mockito-junit-jupiter:5.5.0")
    
    // For JSON handling in tests if needed, but we'll try to keep it zero-dep
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.15.2")
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            groupId = "com.argossecops"
            artifactId = "argos-java"
            version = "1.0.0"
        }
    }
    repositories {
        maven {
            name = "GitLab"
            url = uri("${System.getenv("CI_API_V4_URL")}/projects/${System.getenv("CI_PROJECT_ID")}/packages/maven")
            credentials(HttpHeaderCredentials::class) {
                name = "Job-Token"
                value = System.getenv("CI_JOB_TOKEN")
            }
            authentication {
                create<HttpHeaderAuthentication>("header")
            }
        }
    }
}

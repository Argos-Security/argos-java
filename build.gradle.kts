plugins {
    `java-library`
    `maven-publish`
    signing
}

group = "com.argossecops"
version = "1.1.0"

description = "Argos Security Java SDK - real-time threat detection and framework middleware"

repositories {
    mavenCentral()
}

java {
    withSourcesJar()
    withJavadocJar()
}

// The published artifact (including the Spring 6 middleware) targets Java 17.
// The dependency-free core classes are also compilable with --release 11;
// see docs/limits.md.
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(17)
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-Xlint:-processing"))
}

// The main sources are lint-clean; keep them that way. Tests and examples are
// allowed to use Mocks and dynamic maps that generate unchecked warnings.
tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.add("-Werror")
}

dependencies {
    // Zero runtime dependencies for the core SDK.

    // Compile-only dependencies for middleware (optional for users).
    compileOnly("jakarta.servlet:jakarta.servlet-api:6.1.0")
    compileOnly("org.springframework:spring-webmvc:6.1.14")

    // Tests
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testImplementation("org.mockito:mockito-junit-jupiter:5.25.0")
    testImplementation("jakarta.servlet:jakarta.servlet-api:6.1.0")
    testImplementation("org.springframework:spring-webmvc:6.1.14")
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        addBooleanOption("Xdoclint:none", true)
        encoding = "UTF-8"
    }
}

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "argos-java",
            "Implementation-Version" to project.version,
            "Automatic-Module-Name" to "com.argossecops.argos",
        )
    }
}

// ─── Benchmark harness (no external benchmark dependency) ────────────────────
val benchmark: SourceSet by sourceSets.creating {
    java.srcDir("src/benchmark/java")
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

configurations["benchmarkImplementation"].extendsFrom(configurations.implementation.get())
configurations["benchmarkRuntimeOnly"].extendsFrom(configurations.runtimeOnly.get())

tasks.register<JavaExec>("benchmark") {
    group = "verification"
    description = "Runs the micro-benchmark harness and prints measured numbers."
    mainClass.set("com.argossecops.argos.bench.BenchmarkMain")
    classpath = benchmark.runtimeClasspath
    jvmArgs("-Xms256m", "-Xmx1g")
}

// ─── Quick-start example ─────────────────────────────────────────────────────
val examples: SourceSet by sourceSets.creating {
    java.srcDir("examples/java")
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

configurations["examplesImplementation"].extendsFrom(configurations.implementation.get())

tasks.register<JavaExec>("quickstart") {
    group = "application"
    description = "Runs examples/java QuickStart (set ARGOS_BASE_URL / ARGOS_API_KEY)."
    mainClass.set("com.argossecops.argos.examples.QuickStart")
    classpath = examples.runtimeClasspath
}

// ─── Zero-runtime-dependency guarantee ───────────────────────────────────────
val verifyZeroRuntimeDependencies by tasks.registering {
    group = "verification"
    description = "Fails if the published artifact gains a runtime dependency."
    doLast {
        val dependencies = configurations.runtimeClasspath.get().files
        if (dependencies.isNotEmpty()) {
            throw GradleException(
                "The core SDK must have zero runtime dependencies, found: " +
                    dependencies.joinToString { it.name }
            )
        }
    }
}

tasks.check {
    dependsOn(verifyZeroRuntimeDependencies)
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            groupId = "com.argossecops"
            artifactId = "argos-java"
            version = project.version.toString()

            pom {
                name.set("Argos Java SDK")
                description.set(project.description)
                url.set("https://www.argossecops.com/docs")
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }
                developers {
                    developer {
                        id.set("mohamedsalahy")
                        name.set("Mohamed Abdullah Salahi")
                        email.set("salahi@argossecops.com")
                    }
                }
                scm {
                    connection.set("scm:git:https://github.com/Argos-Security/argos-java.git")
                    developerConnection.set("scm:git:ssh://git@github.com/Argos-Security/argos-java.git")
                    url.set("https://www.argossecops.com/docs")
                }
            }
        }
    }
    // Publishing target is configured only when a Maven repository is supplied.
    // The release workflow uses a GitHub Packages repository; credentials are
    // never committed. No publish task runs from a pull request.
    repositories {
        val repoUrl = System.getenv("MAVEN_REPO_URL")
        if (!repoUrl.isNullOrBlank()) {
            maven {
                name = "release"
                url = uri(repoUrl)
                credentials {
                    username = System.getenv("MAVEN_REPO_USERNAME")
                    password = System.getenv("MAVEN_REPO_PASSWORD")
                }
            }
        }
    }
}


// Central requires every artifact to be signed. The key is read from the
// environment so a local build without credentials still works. The release
// workflow supplies GPG_PRIVATE_KEY and GPG_PASSPHRASE from repository secrets.
signing {
    val signingKey = System.getenv("GPG_PRIVATE_KEY")
    val signingPassword = System.getenv("GPG_PASSPHRASE")
    if (!signingKey.isNullOrBlank()) {
        useInMemoryPgpKeys(signingKey, signingPassword ?: "")
        sign(publishing.publications)
    }
}

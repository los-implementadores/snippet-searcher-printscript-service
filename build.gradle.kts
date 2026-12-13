plugins {
    java
    checkstyle
    pmd
    jacoco
    id("org.springframework.boot") version "4.1.3"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.diffplug.spotless") version "7.2.1"
}

group = "org.snippetsearcher"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    mavenCentral()
    // PrintScript is published to GitHub Packages, which asks for credentials even for public
    // packages: GITHUB_ACTOR/GITHUB_TOKEN in CI and Docker, gpr.user/gpr.key locally (see README).
    maven {
        url = uri("https://maven.pkg.github.com/los-implementadores/PrintScript")
        credentials {
            username = System.getenv("GITHUB_ACTOR") ?: findProperty("gpr.user") as String?
            password = System.getenv("GITHUB_TOKEN") ?: findProperty("gpr.key") as String?
        }
        content { includeGroup("org.printscript") }
    }
}

// A release, never a SNAPSHOT: the service has to know exactly which parser it runs (issue #12).
val printScriptVersion = "2.0.0"

// Enforced: parser-released goes out once per version, so a SNAPSHOT that changed under the same
// version would never be announced again.
check(!printScriptVersion.endsWith("-SNAPSHOT")) { "PrintScript has to be a release: $printScriptVersion" }

val newRelicVersion = "9.5.0"

// New Relic agent: resolved by Gradle but kept off the classpath. The Dockerfile attaches it with
// -javaagent (see copyNewRelic).
val newRelic: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // /run: the WebSocket of an interactive run (US 10, feature/execution)
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    // Redis Streams: reads snippets.out and publishes to printscript.out (events/, issue #8)
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    // Distributed tracing across Redis Streams (issue #29). Without the agent every call is a no-op.
    implementation("com.newrelic.agent.java:newrelic-api:$newRelicVersion")

    implementation("org.printscript:runner:$printScriptVersion")
    // Position and PrintScriptException live here; runner only exposes the module at runtime.
    implementation("org.printscript:source:$printScriptVersion")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-restclient-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    // A real Redis for events/RedisStreamsTest
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.awaitility:awaitility")
    testRuntimeOnly("com.h2database:h2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    newRelic("com.newrelic.agent.java:newrelic-agent:$newRelicVersion")
}

checkstyle {
    toolVersion = "10.17.0"
    configFile = rootProject.file("config/checkstyle/checkstyle.xml")
    // A warning fails the build (and the pre-commit hook): if it could be ignored, nobody would look.
    maxWarnings = 0
}

pmd {
    toolVersion = "7.3.0"
    isConsoleOutput = true
    ruleSetFiles = files("${rootProject.projectDir}/config/pmd/pmd-rules.xml")
    ruleSets = listOf()
}

spotless {
    java {
        googleJavaFormat("1.22.0")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

// PrintScript's jars carry neither an Implementation-Version nor a version constant, so the
// version above goes into a resource that core/language/PrintScriptEngine reads (engineVersion).
tasks.processResources {
    inputs.property("printScriptVersion", printScriptVersion)
    filesMatching("**/printscript-version.properties") {
        expand("printScriptVersion" to printScriptVersion)
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    // A secret that exists in the process running the tests, to check snippets cannot read it with
    // readEnv (TestRunIntegrationTest, issue #7).
    environment("DB_PASSWORD", "secret-of-the-server")
    finalizedBy(tasks.jacocoTestReport)
}

// Classes with no logic of their own, left out of the coverage report and the minimum (issue #30):
// the Spring Boot entry point, the @ConfigurationProperties records (*Properties: the values come
// from the YAML) and SchedulingConfig (only annotations). Records with logic, such as
// ExecutionLimits, are measured.
val coverageExclusions =
    listOf(
        "org/snippetsearcher/printscript/Application.class",
        "**/*Properties.class",
        "**/SchedulingConfig.class",
    )

fun coveredClasses() = sourceSets.main.get().output.asFileTree.matching { exclude(coverageExclusions) }

tasks.jacocoTestReport {
    classDirectories.setFrom(coveredClasses())
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// Fails the build if coverage drops below the minimum, and says how much it got and how much was
// required. The minimum goes up, never down: dev had 91.9% of lines and 81.0% of branches when it
// was set (issue #30).
tasks.jacocoTestCoverageVerification {
    classDirectories.setFrom(coveredClasses())
    violationRules {
        rule {
            limit {
                counter = "LINE"
                minimum = "0.85".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                minimum = "0.75".toBigDecimal()
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification)
}

// Fixed name so the Dockerfile doesn't depend on the project name or version.
tasks.bootJar {
    archiveFileName.set("app.jar")
}

// Puts the agent and its config side by side in build/newrelic: the agent reads newrelic.yml from
// the directory of newrelic.jar.
val copyNewRelic by tasks.registering(Sync::class) {
    description = "Copies the New Relic agent and its config to build/newrelic."
    group = "build"
    from(newRelic) {
        rename { "newrelic.jar" }
    }
    from("newrelic") {
        include("newrelic.yml")
    }
    into(layout.buildDirectory.dir("newrelic"))
}

// Points git at the versioned hooks in hooks/ (core.hooksPath). Runs before any compilation, so
// nobody has to remember to install them, and a change to a hook reaches everyone on the next pull.
val installGitHooks by tasks.registering(Exec::class) {
    description = "Configures git to use the hooks in hooks/ (core.hooksPath)."
    group = "build setup"
    val gitDir = layout.projectDirectory.file(".git").asFile
    val currentHooksPath =
        providers
            .exec {
                commandLine("git", "config", "--get", "core.hooksPath")
                isIgnoreExitValue = true
            }
            .standardOutput
            .asText
            .map { it.trim() }
    onlyIf("it is a git clone") { gitDir.exists() }
    // An existing core.hooksPath (a global hook manager, for example) is left alone: that person's
    // hooks would silently stop running in this repo.
    onlyIf("no core.hooksPath is configured") {
        val current = currentHooksPath.get()
        if (current.isNotEmpty() && current != "hooks") {
            logger.warn(
                "git already uses core.hooksPath=$current, so the hooks in hooks/ are not configured. " +
                    "To use them in this repo: git config core.hooksPath hooks",
            )
        }
        current.isEmpty()
    }
    commandLine("git", "config", "core.hooksPath", "hooks")
}

tasks.compileJava {
    dependsOn(installGitHooks)
}

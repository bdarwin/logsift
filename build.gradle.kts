import java.net.URI
import java.security.MessageDigest

plugins {
    application
}

group = "logsift"
version = "1.5.2"

repositories {
    mavenCentral()
}

/**
 * `-PanyPlatform`: the plain zip that runs on any system with Java 21 (and that programs embed):
 * DuckDB for every system, and no Copilot runtime (it would fit one system only), so the
 * assistant uses the person's own Copilot there. Installers are built without it, one per system.
 */
val anyPlatform = providers.gradleProperty("anyPlatform").isPresent

/** DuckDB's native library for the system building (and later running) this. */
val duckdbClassifier: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch").lowercase().let { it.contains("aarch64") || it.contains("arm") }
    when {
        os.contains("mac") -> if (arm) "macos_arm64" else "macos_amd64"
        os.contains("win") -> if (arm) "windows_arm64" else "windows_amd64"
        else -> if (arm) "linux_arm64" else "linux_amd64"
    }
}

/** Copilot's SDK and the runtime it was made with: always the same version. */
val copilotSdk = "2.0.1"

/** Copilot's runtime for the system building (and later running) this. */
val copilotClassifier: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch").lowercase().let { it.contains("aarch64") || it.contains("arm") }
    when {
        os.contains("mac") -> if (arm) "darwin-arm64" else "darwin-x64"
        os.contains("win") -> if (arm) "win32-arm64" else "win32-x64"
        else -> if (arm) "linux-arm64" else "linux-x64"
    }
}

dependencies {
    implementation("com.formdev:flatlaf:3.7.2")
    // SVG icons (menus, toolbar) in the theme's colors
    implementation("com.formdev:flatlaf-extras:3.7.2")
    // SSH/SFTP for remote logs (maintained fork of JSch)
    implementation("com.github.mwiede:jsch:0.2.20")
    // DuckDB (MIT) for the Query tab: SQL over tables and logs. Only this system's native
    // library: each installer is built on its own system.
    implementation(if (anyPlatform) "org.duckdb:duckdb_jdbc:2.0.0.0" else "org.duckdb:duckdb_jdbc:2.0.0.0:$duckdbClassifier")
    // the big-table cache and the SQL guard: quackjvm, on the DuckDB above (its own would bring
    // every system's native library)
    implementation("io.github.bdarwin:quackjvm-core:1.6.1") { exclude(group = "org.duckdb") }
    implementation("io.github.bdarwin:quackjvm-agent:1.6.1") { exclude(group = "org.duckdb") }
    // GitHub Copilot's SDK (MIT) for the assistant in the window, with the Copilot runtime it was
    // made with, for this system only. Copilot programs people install change their protocol
    // (CLI 1.0.113 broke every 1.x SDK), so Logsift runs its own unless asked otherwise.
    implementation("com.microsoft:copilot-sdk:$copilotSdk")
    if (!anyPlatform) {
        runtimeOnly("com.microsoft:copilot-sdk-runtime:$copilotSdk:$copilotClassifier")
    }
    // Markdown (BSD-2) for the assistant's answers, with tables
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
    // Vineflower (Apache 2.0) decompiles deployed classes for the code tools (code_for, log_origin)
    implementation("org.vineflower:vineflower:1.12.0")

    testImplementation(platform("org.junit:junit-bom:5.14.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    // A real logging library that rotates files, for the rotation test.
    testImplementation("ch.qos.logback:logback-classic:1.5.18")
    // an SFTP server inside the tests, for remote logs
    testImplementation("org.apache.sshd:sshd-core:2.14.0")
    testImplementation("org.apache.sshd:sshd-sftp:2.14.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// async-profiler (Apache 2.0) for profiling JVMs and for thread dumps on servers without JDK
// tools: downloaded once (checksums checked) and packed into the app as resources.
val asyncProfiler = "4.5"
val agentFiles = mapOf(
    "linux-x64" to "89546fbb9ee0fc5496c7edd4099b0709489bc78b0d8057ccbb4b801f6b032b62",
    "linux-arm64" to "64c41d1465d60097439c50d7e924b4946f1f62b1cbd21ce5b034fad09c0d6979",
    "macos" to "46d04ef81f532a065a0b3877e488aa706afa14aa2ea14433b323db9e6fda76dc")
fun agentArchive(platform: String) =
    "async-profiler-$asyncProfiler-$platform" + if (platform == "macos") ".zip" else ".tar.gz"
val agentDownloads = File(gradle.gradleUserHomeDir, "logsift-agents/$asyncProfiler")

val downloadAgents by tasks.registering {
    description = "Downloads async-profiler (once) and checks its checksums."
    val dir = agentDownloads
    val files = agentFiles.mapKeys { agentArchive(it.key) }
    outputs.dir(dir)
    doLast {
        fun sha256(f: File): String = MessageDigest.getInstance("SHA-256")
            .digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        dir.mkdirs()
        files.forEach { (name, sha) ->
            val f = File(dir, name)
            if (!f.exists() || sha256(f) != sha) {
                val url = "https://github.com/async-profiler/async-profiler/releases/download/v$asyncProfiler/$name"
                URI(url).toURL().openStream().use { input -> f.outputStream().use { input.copyTo(it) } }
            }
            check(sha256(f) == sha) { "Wrong checksum for $name: delete $f and build again" }
        }
    }
}

val agents by tasks.registering(Sync::class) {
    description = "Puts async-profiler's launcher and library where the app finds them."
    dependsOn(downloadAgents)
    into(layout.buildDirectory.dir("generated/agents"))
    includeEmptyDirs = false
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    agentFiles.keys.forEach { platform ->
        val archive = File(agentDownloads, agentArchive(platform))
        from(if (platform == "macos") zipTree(archive) else tarTree(resources.gzip(archive))) {
            include("*/bin/asprof", "*/lib/libasyncProfiler.*", "*/LICENSE")
            eachFile {
                path = if (name == "LICENSE") "logsift/agents/LICENSE-async-profiler.txt"
                else "logsift/agents/$platform/$name"
            }
        }
    }
}

sourceSets.main {
    resources.srcDir(agents)
}

// Builds with any JDK 21+; output targets Java 21 (LTS).
tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all,-serial", "-Werror"))
}

// The heap dump reader is compiled for Java 8 into a jar of its own: the app uses it, and it is
// copied to a server to index a dump there with whatever Java the server has.
val heap: SourceSet by sourceSets.creating {
    java.srcDir("src/heap/java")
}
tasks.named<JavaCompile>("compileHeapJava") {
    options.release = 8
    options.compilerArgs.add("-Xlint:-options") // "source value 8 is obsolete": on purpose
}
val heapJar by tasks.registering(Jar::class) {
    description = "The heap dump reader and its server, for Java 8 and later."
    archiveBaseName = "logsift-heap"
    from(heap.output)
    manifest {
        attributes("Implementation-Title" to "Logsift heap", "Implementation-Version" to project.version)
    }
}
dependencies {
    implementation(files(heapJar))
}

// Logsift's look, a FlatLaf theme in a jar of its own: it needs only FlatLaf and its two font
// packages, so any Swing program can use it without the rest of Logsift.
val flatlafInter = "com.formdev:flatlaf-fonts-inter:4.1"
val flatlafMono = "com.formdev:flatlaf-fonts-jetbrains-mono:2.304"
// (src/theme/java and src/theme/resources)
val theme: SourceSet by sourceSets.creating
dependencies {
    "themeImplementation"("com.formdev:flatlaf:3.7.2")
    "themeImplementation"(flatlafInter)
    "themeImplementation"(flatlafMono)
}
val themeJar by tasks.registering(Jar::class) {
    description = "Logsift's look as a FlatLaf theme, for Logsift and any Swing program."
    archiveBaseName = "logsift-theme"
    from(theme.output)
    manifest {
        attributes("Implementation-Title" to "Logsift theme", "Implementation-Version" to project.version)
    }
}
dependencies {
    implementation(files(themeJar))
    implementation(flatlafInter)
    implementation(flatlafMono)
}

// Logsift's forms: a grid to fill in as in a spreadsheet, for any Swing program, in a jar of its own
// beside the theme's. It needs only the theme and FlatLaf; Logsift itself doesn't use it (yet).
// (src/forms/java)
val forms: SourceSet by sourceSets.creating
dependencies {
    "formsImplementation"(theme.output)
    "formsImplementation"("com.formdev:flatlaf:3.7.2")
    "formsImplementation"(flatlafInter)
    "formsImplementation"(flatlafMono)
}
val formsJar by tasks.registering(Jar::class) {
    description = "Logsift's forms: a spreadsheet-like grid to fill in, for any Swing program."
    archiveBaseName = "logsift-forms"
    from(forms.output)
    manifest {
        attributes("Implementation-Title" to "Logsift forms", "Implementation-Version" to project.version)
    }
}
dependencies {
    testImplementation(files(formsJar))
}

application {
    mainClass = "logsift.ui.LogsiftApp"
    applicationDefaultJvmArgs = listOf("-Xmx2g", "-XX:+UseZGC", "--enable-native-access=ALL-UNNAMED")
}

// bin/logsift-mcp next to bin/logsift: Logsift's tools for coding agents, over standard input and output.
val mcpStartScripts by tasks.registering(CreateStartScripts::class) {
    description = "Start scripts for logsift-mcp (Logsift's tools for coding agents)."
    applicationName = "logsift-mcp"
    mainClass = "logsift.agent.mcp.McpMain"
    outputDir = layout.buildDirectory.dir("mcp-scripts").get().asFile
    classpath = tasks.startScripts.get().classpath
    defaultJvmOpts = listOf("-Xmx2g", "-XX:+UseZGC", "--enable-native-access=ALL-UNNAMED", "-Djava.awt.headless=true")
}
// ZGC needs Windows 10 1803 / Server 2019 or later: Java won't start with it on Server 2016 or
// Windows 10 LTSB 1607. The Windows start scripts use G1, which runs everywhere.
listOf(tasks.startScripts, mcpStartScripts).forEach { t ->
    t.configure {
        doLast {
            val bat = outputDir!!.resolve(applicationName + ".bat")
            bat.writeText(bat.readText().replace("-XX:+UseZGC", "-XX:+UseG1GC"))
        }
    }
}
distributions {
    main {
        contents {
            from(mcpStartScripts) { into("bin") }
        }
    }
}
// the forms jar goes with the theme's in the zip programs take them from (Logsift's installers don't need it)
tasks.distZip {
    from(formsJar) { into("logsift-${project.version}/lib") }
}

// Fast unit tests (no UI windows).
tasks.test {
    useJUnitPlatform {
        excludeTags("visual", "perf")
    }
    maxHeapSize = "1g"
    systemProperty("logsift.prefs", "/logsift-test/ui")
    systemProperty("logsift.updateUrl", "none")
    systemProperty("logsift.home", layout.buildDirectory.dir("test-home").get().asFile.absolutePath)
    // no display, as on the Linux build servers: code that needs one fails here too, not only there
    systemProperty("java.awt.headless", "true")
    // ThemeModuleTest loads the theme jar with only FlatLaf beside it
    dependsOn(themeJar)
    val themeAlone = files(themeJar, theme.runtimeClasspath.filter { it.name.endsWith(".jar") })
    inputs.files(themeAlone).withPropertyName("themeAlone")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dlogsift.themeClasspath=" + themeAlone.files.joinToString(File.pathSeparator))
    })
    // FormsModuleTest loads the forms jar with only the theme jar and FlatLaf beside it
    dependsOn(formsJar)
    val formsAlone = files(formsJar, themeJar, forms.runtimeClasspath.filter { it.name.endsWith(".jar") })
    inputs.files(formsAlone).withPropertyName("formsAlone")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dlogsift.formsClasspath=" + formsAlone.files.joinToString(File.pathSeparator))
    })
    // GuideLinksTest checks the user guide's links and pictures: run it again when they change
    inputs.dir("docs/guide").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("docs/screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
}

// Slow measurements (a million-row CSV compare):  ./gradlew perfTest
val perfTest by tasks.registering(Test::class) {
    description = "Measures time and memory of slow operations (not part of the build)."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("perf")
    }
    // -PperfHeap=256m checks it fits in less
    maxHeapSize = (project.findProperty("perfHeap") ?: "1g").toString()
    systemProperty("logsift.prefs", "/logsift-test/ui")
    systemProperty("logsift.updateUrl", "none")
    systemProperty("logsift.home", layout.buildDirectory.dir("test-home").get().asFile.absolutePath)
    testLogging {
        showStandardStreams = true
    }
    outputs.upToDateWhen { false }
}

// Visual tests: generate large log files, open them in the real UI,
// check results and write screenshots to build/screenshots.
//   ./gradlew visualTest                 (1 GB file, default)
//   ./gradlew visualTest -PsizeMb=3072   (bigger file)
val visualTest by tasks.registering(Test::class) {
    description = "Runs UI tests on generated large log files and saves screenshots."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("visual")
    }
    maxHeapSize = "2g"
    jvmArgs("-XX:+UseZGC", "--enable-native-access=ALL-UNNAMED")
    systemProperty("java.awt.headless", "false")
    systemProperty("logsift.visual.sizeMb", (project.findProperty("sizeMb") ?: "1024").toString())
    // -Pwide6000Rows=20000: a bigger table of 6,000 columns for the pivot test
    project.findProperty("wide6000Rows")?.let { systemProperty("wide6000.rows", it.toString()) }
    // -PvisualClassOrder=org.junit.jupiter.api.ClassOrderer\$ClassName: the test classes in a set order
    project.findProperty("visualClassOrder")?.let { systemProperty("junit.jupiter.testclass.order.default", it.toString()) }
    // -PvisualTheme=logsift runs VisualTest in Logsift's look (Classic by default)
    project.findProperty("visualTheme")?.let { systemProperty("logsift.visual.theme", it.toString()) }
    // -PvisualDir=/tmp/logs puts the test logs somewhere neutral (for README screenshots)
    systemProperty("logsift.visual.dir", (project.findProperty("visualDir")
            ?: layout.buildDirectory.dir("visual").get().asFile.absolutePath).toString())
    systemProperty("logsift.screenshots", layout.buildDirectory.dir("screenshots").get().asFile.absolutePath)
    // -Pdemo=/some/dir records a video of the find bar into that folder (DemoRecording)
    project.findProperty("demo")?.let { systemProperty("logsift.demo", it.toString()) }
    // keep tests away from the user's own settings, recent files and ~/.logsift
    systemProperty("logsift.prefs", "/logsift-test/ui")
    systemProperty("logsift.updateUrl", "none")
    systemProperty("logsift.home", layout.buildDirectory.dir("visual/home").get().asFile.absolutePath)
    // tests expect a file's tab right after opening it; allow slow CI machines time for that
    systemProperty("logsift.openWaitMs", "10000")
    // no message boxes that wait for a click (notes go to the status line)
    systemProperty("logsift.visual.noNotes", "true")
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    outputs.upToDateWhen { false }
}

// Generate a sample log:  ./gradlew genLog -Pout=/tmp/sample.log -PsizeMb=500
// Keep appending (for tail testing): add -Pfollow=2000   (lines per second)
val genLog by tasks.registering(JavaExec::class) {
    description = "Generates a realistic sample log file."
    group = "application"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "logsift.tools.LogGenerator"
    val out = (project.findProperty("out") ?: layout.buildDirectory.file("sample.log").get().asFile.absolutePath).toString()
    val size = (project.findProperty("sizeMb") ?: "200").toString()
    val follow = project.findProperty("follow")?.toString()
    args = listOfNotNull(out, size, follow?.let { "--follow=$it" })
}

// Test data to try Logsift by hand, in test-data/ (git ignores it; nothing is checked in):
//   ./gradlew testData                         logs, CSVs, crashes, GC logs, thread and heap dumps
//   ./gradlew testData -PbigMb=20,200,1024     the sizes of the big logs (MB)
//   ./gradlew testData -Pquick                 without running JVMs (no heap dumps or live GC logs)
//   ./gradlew testData -Pfresh                 write everything again
//   ./gradlew testData -PtestDataDir=/some/dir
val testDataDir = (project.findProperty("testDataDir") ?: layout.projectDirectory.dir("test-data").asFile.absolutePath).toString()
val testData by tasks.registering(JavaExec::class) {
    description = "Writes logs, CSVs, crash dumps, GC logs, thread and heap dumps into test-data/."
    group = "application"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "logsift.tools.TestData"
    args = listOfNotNull(testDataDir, "--big=" + (project.findProperty("bigMb") ?: "20,200"),
        if (project.hasProperty("quick")) "--quick" else null,
        if (project.hasProperty("fresh")) "--fresh" else null)
}

// ./gradlew run -PtestSettings --args=test-data/logs/orders-service.log  runs Logsift away from your
// own settings, recent files and ~/.logsift (they go to build/try-home), and checks for no updates
tasks.named<JavaExec>("run") {
    if (project.hasProperty("testSettings")) {
        systemProperty("logsift.prefs", "/logsift-test/try")
        systemProperty("logsift.home", layout.buildDirectory.dir("try-home").get().asFile.absolutePath)
        systemProperty("logsift.updateUrl", "none")
    }
}

// JVMs to attach to (deadlocks, a busy thread, leaks, JMX on 127.0.0.1:9010); Enter stops them:
//   ./gradlew testJvms --console=plain   (-PjmxPort=9011 for another port)
val testJvms by tasks.registering(JavaExec::class) {
    description = "Starts test JVMs to attach Logsift to, until Enter."
    group = "application"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "logsift.tools.TestJvms"
    standardInput = System.`in`
    args = listOf(testDataDir, (project.findProperty("jmxPort") ?: "9010").toString())
}

// Logsift's log viewer, assistant, comparison and JVM views in a program of its own (its own folder
// for what they remember, their actions in its menus, Logsift's tools seeing the same logs):
//   ./gradlew embedDemo                       (a sample log)
//   ./gradlew embedDemo --args="/var/log/app.log"
val embedDemo by tasks.registering(JavaExec::class) {
    description = "Shows Logsift's log viewer, assistant, comparison and JVM views embedded in a plain Swing window."
    group = "application"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "logsift.tools.EmbedDemo"
    workingDir = layout.projectDirectory.asFile
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    // the demo keeps everything in build/embed-demo; these keep Logsift's own settings out of reach too
    // -Plook=metal: the program's own look instead of Logsift's; -Pdark=true: Logsift's dark look
    project.findProperty("look")?.let { systemProperty("look", it.toString()) }
    project.findProperty("dark")?.let { systemProperty("dark", it.toString()) }
    systemProperty("logsift.prefs", "/logsift-test/embed-demo")
    systemProperty("logsift.home", layout.buildDirectory.dir("embed-demo/logsift-home").get().asFile.absolutePath)
    systemProperty("logsift.updateUrl", "none")
}

// Logsift's forms in a plain window: a sample of services to fill in, in Logsift's look
//   ./gradlew formsDemo                (-Pdark=true: dark; -Plook=metal: Swing's own look)
val formsDemo by tasks.registering(JavaExec::class) {
    description = "Shows Logsift's forms grid in a plain Swing window."
    group = "application"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "logsift.forms.FormsDemo"
    project.findProperty("look")?.let { systemProperty("look", it.toString()) }
    project.findProperty("dark")?.let { systemProperty("dark", it.toString()) }
    systemProperty("logsift.prefs", "/logsift-test/forms-demo")
    systemProperty("logsift.home", layout.buildDirectory.dir("forms-demo").get().asFile.absolutePath)
    systemProperty("logsift.updateUrl", "none")
}

// Stress test with very large logs (writes many GB; not part of the normal tests):
//   ./gradlew stress -PstressGb=10 -PstressDir=/some/disk
val stress by tasks.registering(JavaExec::class) {
    description = "Measures Logsift with a multi-GB log, a huge line and 300 million short lines."
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "logsift.tools.Stress"
    jvmArgs("-Xmx2g", "-XX:+UseZGC", "--enable-native-access=ALL-UNNAMED")
    args = listOf((project.findProperty("stressGb") ?: "10").toString(),
        (project.findProperty("stressDir") ?: layout.buildDirectory.dir("stress").get().asFile.absolutePath).toString())
}

// Regenerate the installer icons in packaging/icons (macOS .icns needs iconutil):
//   ./gradlew genIcons && iconutil -c icns packaging/icons/logsift.iconset -o packaging/icons/logsift.icns
val genIcons by tasks.registering(JavaExec::class) {
    description = "Draws the app icon and writes packaging/icons."
    group = "build"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "logsift.tools.IconGenerator"
    args = listOf(layout.projectDirectory.dir("packaging/icons").asFile.absolutePath)
    jvmArgs("-Djava.awt.headless=true")
}

// Regenerate the splash screen in packaging/splash:  ./gradlew genSplash
val genSplash by tasks.registering(JavaExec::class) {
    description = "Draws the splash screen and writes packaging/splash."
    group = "build"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "logsift.tools.SplashGenerator"
    args = listOf(layout.projectDirectory.dir("packaging/splash").asFile.absolutePath)
    jvmArgs("-Djava.awt.headless=true")
}

// Prints the test classpath (used to check the packaged runtime's modules by hand).
val printTestClasspath by tasks.registering {
    doLast { println(sourceSets.test.get().runtimeClasspath.asPath) }
}

// What this build is, for updating itself: a release (a version tag), a snapshot (main), a beta
// (a beta/ branch) or one built here; and its commit. Set from GitHub Actions' own variables.
val buildKind = System.getenv("GITHUB_REF").let { ref ->
    when {
        System.getenv("GITHUB_ACTIONS") != "true" || ref == null -> "dev"
        ref.startsWith("refs/tags/v") -> "release"
        ref.startsWith("refs/heads/beta/") -> "beta"
        ref == "refs/heads/main" -> "snapshot"
        else -> "dev"
    }
}

tasks.jar {
    manifest {
        attributes("Implementation-Title" to "Logsift", "Implementation-Version" to project.version,
            "Logsift-Build" to buildKind, "Logsift-Commit" to (System.getenv("GITHUB_SHA") ?: ""))
    }
}

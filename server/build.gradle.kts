plugins { kotlin("jvm"); kotlin("plugin.serialization"); application }
kotlin { jvmToolchain(21) }
application { mainClass.set("ru.eliseev.stock.MainKt") }
dependencies {
 val ktor = "3.1.3"
 implementation("io.ktor:ktor-server-netty-jvm:$ktor")
 implementation("io.ktor:ktor-server-content-negotiation-jvm:$ktor")
 implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:$ktor")
 implementation("io.ktor:ktor-server-auth-jvm:$ktor")
 implementation("io.ktor:ktor-server-auth-jwt-jvm:$ktor")
 implementation("io.ktor:ktor-server-status-pages-jvm:$ktor")
 implementation("com.zaxxer:HikariCP:6.2.1")
 implementation("org.postgresql:postgresql:42.7.5")
 implementation("at.favre.lib:bcrypt:0.10.2")
 implementation("ch.qos.logback:logback-classic:1.5.18")
 testImplementation("io.ktor:ktor-server-test-host-jvm:$ktor")
 testImplementation("io.ktor:ktor-client-content-negotiation-jvm:$ktor")
 testImplementation("io.zonky.test:embedded-postgres:2.1.0")
 testImplementation(kotlin("test-junit5"))
 testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.4")
}
tasks.test { useJUnitPlatform(); testLogging { events("passed", "failed", "skipped") } }
tasks.register<JavaExec>("localDemo") { group="application"; description="Temporary demo server; database discarded on exit"; classpath=sourceSets.test.get().runtimeClasspath; mainClass.set("ru.eliseev.stock.LocalDemoKt") }
tasks.register<Sync>("bundleRuntime") { dependsOn(tasks.installDist);from(layout.buildDirectory.dir("install/server"));into(rootProject.layout.projectDirectory.dir("release/server")) }
tasks.register("writeDemoClasspath") { dependsOn(tasks.testClasses);doLast{layout.buildDirectory.file("demo-classpath.txt").get().asFile.writeText(sourceSets.test.get().runtimeClasspath.asPath)} }

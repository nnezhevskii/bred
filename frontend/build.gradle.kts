plugins {
    kotlin("jvm") version "2.3.10"
    `java-library`
}

group = "org.nnezh"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    api(project(":typed-ast"))
    implementation(project(":common"))
    implementation(project(":lexer"))
    implementation(project(":parser"))
    implementation(project(":analyzer"))

    testImplementation(project(":"))
    testImplementation(project(":tac"))
    testImplementation(project(":c-backend"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    jvmToolchain(25)
}

tasks.test {
    useJUnitPlatform()
    workingDir = rootProject.projectDir
}

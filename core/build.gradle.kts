import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
sourceSets.main { resources.srcDir("../i18n") }

dependencies {
    api(libs.serialization.json)
    testImplementation(libs.junit)
}

tasks.register<JavaExec>("fakePhone") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.eco.core.sync.FakePhoneKt")
}

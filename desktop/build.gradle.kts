plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

kotlin { jvmToolchain(17) }

dependencies { implementation(project(":shared")) }

application { mainClass.set("com.mikucut.desktop.MainKt") }

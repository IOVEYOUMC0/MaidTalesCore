// 面向附属的 Paper 接口（GPL-2.0）。不依赖本体、CraftBukkit 或 NMS。
plugins {
    java
}

java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:${property("paperApiVersion")}")
}

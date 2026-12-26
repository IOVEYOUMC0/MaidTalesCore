val targetMc = property("mcVersion").toString()
val paperApi = property("paperApiVersion").toString()
require(targetMc in setOf("1.21.5", "1.21.6", "1.21.7", "1.21.8", "1.21.9", "1.21.10", "1.21.11",
        "26.1.2", "26.2", "26.3", "26.4")
        && paperApi.substringBefore(".build.").substringBefore("-R") == targetMc) {
    "Unsupported Minecraft / Paper API pair: $targetMc / $paperApi"
}

// 版本与分组统一从根 gradle.properties 继承；各子模块自行声明 plugins / dependencies
allprojects {
    group = property("group") as String
    version = property("version") as String
}

// 编码统一下沉，杜绝子模块漏配（Windows 默认 GBK 会把中文注释编译报错）
subprojects {
    plugins.withId("java") {
        tasks.withType<JavaCompile>().configureEach {
            options.encoding = "UTF-8"
            // B 是纯 Java 内容包；1.21.x 产物降到 Java 21，26.x 继续 Java 25。
            options.release.set(if (targetMc.startsWith("1.21")) 21 else 25)
        }
    }
}

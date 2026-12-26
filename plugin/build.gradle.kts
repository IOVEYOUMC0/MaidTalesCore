plugins {
    java
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // 只做「释放文件 + 注册服务 + 纯 Java 棋类实现」，不需要 NMS / paperweight
    compileOnly("io.papermc.paper:paper-api:${property("paperApiVersion")}")
    implementation(project(":tlm-folia-api"))
    implementation(project(":tlm-paper-api"))
    implementation(project(":molang"))
    testImplementation("io.papermc.paper:paper-api:${property("paperApiVersion")}")
    testImplementation("org.joml:joml:1.10.8") { isTransitive = false }
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testImplementation("com.google.code.gson:gson:2.14.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.12.2")
}

// 只取手办投影器，表达式求值直接使用共享 Molang 模块。
val previewSources = tasks.register<Sync>("previewSources") {
    from(rootProject.file("converter/src/main/java/io/github/tlm/converter/convert")) {
        include("GarageKitIcons.java", "GarageKitVisibility.java")
    }
    filteringCharset = "UTF-8"
    filter { line: String ->
        line.replace("io.github.tlm.converter.convert", "io.github.tlm.folia.open.preview")
    }
    into(layout.buildDirectory.dir("generated/sources/preview"))
}
sourceSets.main { java.srcDir(previewSources) }

// 在项目作用域取值：processResources 块内的 property() 会解析到任务自身属性
val pluginProps = mapOf(
    "version" to project.version.toString(),
    "apiVersion" to project.property("mcVersion").toString()
)

tasks.processResources {
    val props = pluginProps
    inputs.properties(props)
    filesMatching("paper-plugin.yml") { expand(props) }
}

tasks.test {
    useJUnitPlatform()
}

tasks.jar {
    archiveBaseName = "MaidTalesCore"
    archiveClassifier = "mc${pluginProps.getValue("apiVersion")}"
    // 所有调用方通过前置加载同一个类定义。
    for (module in listOf(":tlm-folia-api", ":tlm-paper-api", ":molang")) {
        val shared = project(module).tasks.named<Jar>("jar")
        dependsOn(shared)
        from(shared.map { zipTree(it.archiveFile) }) { exclude("META-INF/**") }
    }
}

// 保留默认版本的旧文件名，供本地资产检查和已有构建脚本使用。
if (pluginProps["apiVersion"] == "26.3") {
    val defaultJar = tasks.register<Copy>("defaultJar") {
        from(tasks.jar.flatMap { it.archiveFile })
        into(layout.buildDirectory.dir("libs"))
        rename { "MaidTalesCore-${project.version}.jar" }
    }
    tasks.jar { finalizedBy(defaultJar) }
}

/*
 * 资产管线：原模组源码树 → CraftEngine 内容包 / BetterModel 模型 / 运行时清单。
 * 全部为构建期产物，源模组路径只读，可用 -PtlmSource / -PtlmSourceRoot 覆盖。
 */
val tlmPackDir = providers.gradleProperty("tlmSource").map(rootProject::file)
val pecoInput = tlmPackDir.map { it.resolve("assets/littlemaid_peco/sounds/maid") }
val pecoOutput = "content/resourcepack/assets/touhou_little_maid/sounds/maid_peco"
// 即使本地生成过 CE 内容包，也只打包上游声明的音频。
sourceSets.main { resources.exclude("$pecoOutput/**") }
val convertedModelsDir = layout.buildDirectory.dir("generated/models")
// 用户绘制的 GUI 贴图随插件资源包发布；生成器按实际文件注册 guis.yml / images.yml

val converterRuntime = configurations.create("converterRuntime")
dependencies {
    converterRuntime(project(":converter"))
}

val convertModels = tasks.register<JavaExec>("convertModels") {
    group = "tlm"
    description = "把 TLM 默认模型包转换为 BetterModel 的 .bbmodel"
    classpath = converterRuntime
    mainClass = "io.github.tlm.converter.convert.ModelPackConverter"
    val input = file(tlmPackDir.get())
    val output = convertedModelsDir.get().asFile
    inputs.dir(input)
    outputs.dir(output)
    args(input.absolutePath, output.absolutePath)
    doFirst { project.delete(output) }
    jvmArgs("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

val garageIconsDir = layout.buildDirectory.dir("generated/garage-icons")
val maidIconsDir = layout.buildDirectory.dir("generated/maid-icons")
val renderGarageIcons = tasks.register<JavaExec>("renderGarageIcons") {
    group = "tlm"
    dependsOn(convertModels)
    classpath = converterRuntime
    mainClass = "io.github.tlm.converter.convert.GarageKitIcons"
    val base = file("src/main/resources/models/tlm_block_garage_kit.bbmodel")
    inputs.file(base)
    inputs.dir(convertedModelsDir)
    outputs.dir(garageIconsDir)
    outputs.dir(maidIconsDir)
    args(convertedModelsDir.get().asFile, base, garageIconsDir.get().asFile, maidIconsDir.get().asFile)
    doFirst { project.delete(garageIconsDir, maidIconsDir) }
}

val backpackModelsDir = project.file("backpack_models")
val backpackModelsOutput = layout.buildDirectory.dir("generated/backpack-models")

val fairyModelsDir = project.file("fairy_models")
val fairyModelsOutput = layout.buildDirectory.dir("generated/fairy-models")

val convertFairyModels = tasks.register<JavaExec>("convertFairyModels") {
    group = "tlm"
    description = "把模组妖精模型转换为 BetterModel 的 .bbmodel"
    classpath = converterRuntime
    mainClass = "io.github.tlm.converter.convert.FairyModelConverter"
    val output = fairyModelsOutput.get().asFile
    inputs.dir(fairyModelsDir)
    outputs.dir(output)
    args(fairyModelsDir.absolutePath, output.absolutePath)
    doFirst { project.delete(output) }
    jvmArgs("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

val convertBackpackModels = tasks.register<JavaExec>("convertBackpackModels") {
    group = "tlm"
    description = "把 1.20 上游的特殊背包模型转换为 BetterModel 的 .bbmodel"
    classpath = converterRuntime
    mainClass = "io.github.tlm.converter.convert.BackpackModelConverter"
    val output = backpackModelsOutput.get().asFile
    inputs.dir(backpackModelsDir)
    outputs.dir(output)
    args(backpackModelsDir.absolutePath, output.absolutePath)
    doFirst { project.delete(output) }
    jvmArgs("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

tasks.processResources {
    dependsOn(renderGarageIcons, convertBackpackModels, convertFairyModels)
    inputs.dir(pecoInput)
    from(pecoInput) {
        include("**/*.ogg")
        into(pecoOutput)
    }
    from(garageIconsDir) { into("garage-icons") }
    from(maidIconsDir) { into("maid-icons") }
    // 生成器写的 guis.yml / images.yml 与 src 下旧的静态文件同名；后加入的生成产物覆盖静态副本
    duplicatesStrategy = org.gradle.api.file.DuplicatesStrategy.INCLUDE

    // 释放给 BetterModel 的骨骼模型（女仆 + 家具）
    from(convertedModelsDir) { into("models"); exclude("tlm_models.json", "gecko/**") }
    from(backpackModelsOutput) { into("models") }
    from(fairyModelsOutput) { into("models") }
    // 运行时数据：由 A 从 <本插件数据目录>/runtime/ 读取（路径常量见 api 的 TLMContentContract）
    from(convertedModelsDir) { include("tlm_models.json"); into("runtime") }
    from(convertedModelsDir) { include("gecko/**"); into("runtime") }
    // runtime/altar/*.nbt 直接来自 src/main/resources/runtime/altar/，无需额外配置

    // 许可与署名必须随包分发（GPL-2.0 / CC BY-NC-SA 4.0 的义务）
    from(rootProject.file("LICENSE")) { into("META-INF") }
    from(rootProject.file("LICENSE-ASSETS")) { into("META-INF") }
    from(rootProject.file("LICENSE-GUI-IMAGES")) { into("META-INF") }
    from(rootProject.file("THIRD-PARTY.md")) { into("META-INF") }
}

/*
 * 资产回归锁：B 是「资产承运方」，产物数量漂移必须显式失败，
 * 而不是静默产出一个缺模型的包。
 */
val verifyAssets = tasks.register("verifyAssets") {
    group = "verification"
    description = "校验转换产物数量（bbmodel / gecko / CE 内容包 / 运行时清单）"
    dependsOn(tasks.processResources)
    doLast {
        fun count(dir: File, suffix: String): Int =
            if (!dir.isDirectory) 0
            else dir.walkTopDown().count { it.isFile && it.name.endsWith(suffix) }

        val peco = layout.buildDirectory.dir("resources/main/$pecoOutput").get().asFile
        check(count(peco, ".ogg") == 332) { "LittleMaid PECO 音频不完整，请检查 tlmSource" }
        val models = convertedModelsDir.get().asFile
        val content = project.file("src/main/resources/content")
        val runtime = project.file("src/main/resources/runtime")
        val bbmodels = count(models, ".bbmodel") + count(File(project.file("src/main/resources/models"), ""), ".bbmodel")
        val gecko = count(File(models, "gecko"), ".json")
        val expected = models.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith("tlm_maid_") && it.extension == "bbmodel" }
            .map { it.nameWithoutExtension + ".png" }.toSet()
        check(expected.isNotEmpty()) { "未生成女仆模型" }
        for (dir in listOf(garageIconsDir, maidIconsDir)) {
            val icons = dir.get().asFile
            val files = icons.listFiles().orEmpty().filter { it.isFile && it.extension == "png" }
            val names = files.map { it.name }.toSet()
            check(names == expected && files.all { it.length() > 0 }) {
                "${icons.name} 预览不完整，缺少 ${expected - names}，多余 ${names - expected}，空文件 ${files.filter { it.length() == 0L }}"
            }
        }
        val contentFiles = if (content.isDirectory) content.walkTopDown().count { it.isFile } else 0
        val manifests = listOf("altar_recipes.json", "bed_models.json", "board_models.json", "chair_models.json", "joy_models.json")
            .count { File(runtime, it).isFile }

        logger.lifecycle("[资产] bbmodel=$bbmodels gecko=$gecko CE 内容包=$contentFiles 运行时清单=$manifests")
        check(bbmodels >= 315) { "bbmodel 数量异常：期望至少 315，实际 $bbmodels" }
        // extra_textures 变体会增加 gecko/清单数量；只保留下限，防止转换产物被截断。
        check(gecko >= 28) { "gecko 动画数量异常：期望至少 28，实际 $gecko" }
        check(manifests >= 4) { "运行时清单缺失：期望至少 4，实际 $manifests" }
    }
}

tasks.named("check") { dependsOn(verifyAssets) }

// 模型清单回归：同名骨骼、hidden/self_hidden 继承关系、bone_aliases。
val checkModelManifest = tasks.register<Exec>("checkModelManifest") {
    group = "verification"
    description = "校验 tlm_models.json 与 bbmodel 的隐藏骨骼/别名语义"
    dependsOn(convertModels)
    workingDir = rootProject.projectDir
    val mainRoot = providers.gradleProperty("maidTalesRoot").orNull?.let(rootProject::file)
        ?: rootProject.file("../MaidTales").takeIf { it.resolve("tools/check_model_manifest.py").isFile }
        ?: rootProject.file("../..")
    val script = mainRoot.resolve("tools/check_model_manifest.py")
    inputs.file(script)
    commandLine(
        "python",
        script.absolutePath,
        convertedModelsDir.get().asFile.absolutePath
    )
}
tasks.named("check") { dependsOn(checkModelManifest) }

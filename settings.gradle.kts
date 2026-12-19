plugins {
    // 没有这个解析器时，机器上缺 JDK 25 会直接构建失败（不会自动下载）
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "MaidTalesCore"

// 两个共享接口模块均为 GPL-2.0，运行时只由前置提供。
include("tlm-folia-api")
project(":tlm-folia-api").projectDir = file("api")
include("tlm-paper-api")
project(":tlm-paper-api").projectDir = file("paper-api")

// MaidTalesCore 前置（GPL-2.0 代码 + CC BY-NC-SA 4.0 素材）
include("plugin")

// 构建期工具：原模组资源 → CraftEngine/BetterModel 产物（不打进插件）
include("converter")

// 转换器、手办预览和本体动画共享同一套解析器。
include("molang")

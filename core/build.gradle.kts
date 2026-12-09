import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation(libs.junit)
}

// ---------------------------------------------------------------------------------------------
// DeskVR Glass design tokens: design/tokens.json -> generated Kotlin object `GlassTokens`.
// The same JSON produces design/tokens.css for the mockups (tools/gen_tokens_css.py), so the
// app (VR renderer and Compose) and the design reference share one source of truth.
// ---------------------------------------------------------------------------------------------
val tokensJson = rootProject.layout.projectDirectory.file("design/tokens.json")
val tokensOutDir = layout.buildDirectory.dir("generated/glassTokens/kotlin")

val generateGlassTokens = tasks.register("generateGlassTokens") {
    description = "Generates GlassTokens.kt from design/tokens.json."
    inputs.file(tokensJson)
    outputs.dir(tokensOutDir)
    val inFile = tokensJson.asFile
    val outDir = tokensOutDir.get().asFile
    doLast {
        @Suppress("UNCHECKED_CAST")
        val root = groovy.json.JsonSlurper().parse(inFile) as Map<String, Any?>
        val sb = StringBuilder()
        sb.append("// GENERATED from design/tokens.json by :core:generateGlassTokens. Do not edit.\n")
        sb.append("package com.deskvr.core.ui\n\n")
        sb.append("/** DeskVR Glass design tokens. Colours are ARGB Longs; sizes are dp (1 dp = 1 mm at 1 m). */\n")
        sb.append("@Suppress(\"unused\", \"ObjectPropertyName\")\n")
        fun ident(k: String) = k.replace(Regex("[^A-Za-z0-9_]"), "_").let { if (it.first().isDigit()) "_$it" else it }
        fun typeName(k: String) = ident(k).replaceFirstChar { it.uppercase() }
        fun color(hex: String): String {
            val h = hex.removePrefix("#")
            val rgb = h.substring(0, 6); val a = if (h.length == 8) h.substring(6, 8) else "FF"
            return "0x${a}${rgb}L".uppercase().replace("0X", "0x")
        }
        fun num(v: Number): String {
            val d = v.toDouble()
            return if (d == Math.floor(d) && Math.abs(d) < 1e9) "${d.toLong()}f" else "${d}f"
        }
        fun emit(name: String, obj: Map<String, Any?>, indent: String) {
            sb.append("${indent}object ${typeName(name)} {\n")
            for ((k, v) in obj) {
                val n = ident(k)
                when (v) {
                    is Map<*, *> -> { @Suppress("UNCHECKED_CAST") emit(k, v as Map<String, Any?>, "$indent    ") }
                    is String -> if (v.startsWith("#") && (v.length == 7 || v.length == 9))
                        sb.append("$indent    const val $n: Long = ${color(v)}\n")
                    else sb.append("$indent    const val $n: String = \"${v.replace("\\", "\\\\").replace("\"", "\\\"")}\"\n")
                    is Number -> sb.append("$indent    const val $n: Float = ${num(v)}\n")
                    is Boolean -> sb.append("$indent    const val $n: Boolean = $v\n")
                    is List<*> -> sb.append("$indent    val $n: FloatArray = floatArrayOf(${v.joinToString { num(it as Number) }})\n")
                    else -> {}
                }
            }
            sb.append("$indent}\n")
        }
        emit("GlassTokens", root, "")
        val f = File(outDir, "com/deskvr/core/ui/GlassTokens.kt")
        f.parentFile.mkdirs()
        f.writeText(sb.toString())
    }
}

sourceSets["main"].kotlin.srcDir(tokensOutDir)
tasks.named("compileKotlin") { dependsOn(generateGlassTokens) }
tasks.matching { it.name.contains("sourcesJar", ignoreCase = true) }.configureEach { dependsOn(generateGlassTokens) }

// Unit tests read design/tokens.json to check the generated object matches it.
tasks.withType<Test>().configureEach {
    systemProperty("deskvr.tokens", tokensJson.asFile.absolutePath)
    // The render-path test scans the app's VR sources for pointer/cursor drawing.
    systemProperty("deskvr.appSrc", rootProject.layout.projectDirectory.dir("app/src/main/java").asFile.absolutePath)
}

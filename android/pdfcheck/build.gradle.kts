// Laptop tool: runs the app's own PDF extractor and parser on any PDF.
//   ./gradlew -q :pdfcheck:run --args="path/to/a.pdf [more.pdf] [--show N] [--json out.json] [--lines out.json]"
// The extractor source is the app's, compiled against desktop Apache PDFBox (same 2.0 API as
// PdfBox-Android, different package), so what you see here is what the phone does
// (except picture crops, which use Android's renderer).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(17)
}

val syncExtractor by tasks.registering(Sync::class) {
    from("../app/src/main/kotlin/com/examprep/app/pdf/PdfLineExtractor.kt")
    into(layout.buildDirectory.dir("generated/extractor"))
    filter { line ->
        line.replace("com.tom_roush.pdfbox", "org.apache.pdfbox")
            .replace("package com.examprep.app.pdf", "package com.examprep.pdfcheck")
    }
}

kotlin.sourceSets.named("main") { kotlin.srcDir(syncExtractor) }

dependencies {
    implementation(project(":parser"))
    implementation("org.apache.pdfbox:pdfbox:2.0.37")
    implementation(libs.kotlinx.serialization.json)
}

application {
    mainClass.set("com.examprep.pdfcheck.MainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir.parentFile // paths relative to the repo root
}

plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
}

// Versioni condivise con :app (stesse API Java di ONNX Runtime desktop e Android)
val ortVersion = "1.22.0"
val djlVersion = "0.33.0"

kotlin { jvmToolchain(17) }

dependencies {
    // A runtime li fornisce chi usa il modulo: :app (Android) o i test (JVM desktop)
    compileOnly("com.microsoft.onnxruntime:onnxruntime:$ortVersion")
    compileOnly("ai.djl.huggingface:tokenizers:$djlVersion")
    compileOnly("org.json:json:20240303")

    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:$ortVersion")
    testImplementation("ai.djl.huggingface:tokenizers:$djlVersion")
    testImplementation("org.json:json:20240303")
    testRuntimeOnly("org.slf4j:slf4j-simple:2.0.16")
}

tasks.test {
    useJUnit()
    maxHeapSize = "6g"
    testLogging {
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        events("passed", "failed", "skipped")
    }
}

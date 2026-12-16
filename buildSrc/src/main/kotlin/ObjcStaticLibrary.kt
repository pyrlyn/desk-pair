import org.gradle.api.Project
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.TaskProvider
import java.io.File

/** Where [objcStaticLibrary] puts its archive, for `linkerOpts("-L…")`. */
fun Project.objcLibraryDir(): File = layout.buildDirectory.dir("native-lib").get().asFile

/**
 * Compiles the Objective-C files in `src/nativeInterop/objc` into `lib<name>.a` with Xcode's
 * clang. Platform APIs whose Kotlin/Native bindings are awkward (blocks, delegates, CF
 * dictionaries) live in these small first-party wrappers; Kotlin sees them through cinterop.
 * Paths are resolved here so the task stays configuration-cache safe.
 */
fun Project.objcStaticLibrary(name: String): TaskProvider<Exec> {
    val sourceDir = layout.projectDirectory.dir("src/nativeInterop/objc").asFile
    val outDir = objcLibraryDir()
    val sources = sourceDir.listFiles { f -> f.extension == "m" }.orEmpty().sortedBy { it.name }
    val headers = sourceDir.listFiles { f -> f.extension == "h" }.orEmpty().toList()
    val archive = File(outDir, "lib$name.a")
    val script = buildString {
        appendLine("set -e")
        appendLine("SDK=\$(xcrun --sdk macosx --show-sdk-path)")
        appendLine("mkdir -p '${outDir.absolutePath}'")
        val objects = sources.map { File(outDir, it.nameWithoutExtension + ".o") }
        sources.zip(objects).forEach { (src, obj) ->
            appendLine(
                "clang -c '${src.absolutePath}' -o '${obj.absolutePath}' -fobjc-arc -O2 " +
                    "-isysroot \"\$SDK\" -target arm64-apple-macosx13.0 -I '${sourceDir.absolutePath}'",
            )
        }
        appendLine("rm -f '${archive.absolutePath}'")
        appendLine("libtool -static -o '${archive.absolutePath}' ${objects.joinToString(" ") { "'${it.absolutePath}'" }}")
    }
    return tasks.register("compile${name.replaceFirstChar { it.uppercase() }}Objc", Exec::class.java) {
        inputs.files(sources + headers)
        outputs.file(archive)
        commandLine("bash", "-c", script)
    }
}

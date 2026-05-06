package downloader

import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.size !in 2..4) {
        printUsage()
        exitProcess(1)
    }

    try {
        val url = args[0]
        val outputPath = Path.of(args[1])
        val chunkSize = parseLongArg(args.getOrNull(2), 1024L * 1024L, "chunkSize")
        val parallelism = parseIntArg(args.getOrNull(3), 4, "parallelism")

        val downloader = ParallelFileDownloader(
            chunkSize = chunkSize,
            parallelism = parallelism
        )

        val result = downloader.download(url, outputPath)

        println("Downloaded ${result.bytesDownloaded} bytes")
        println("Chunks: ${result.chunksDownloaded}")
        println("Saved to: ${result.outputPath.toAbsolutePath()}")
    } catch (e: Exception) {
        System.err.println("Download failed: ${e.message}")
        exitProcess(1)
    }
}

private fun parseLongArg(value: String?, default: Long, name: String): Long {
    if (value == null) return default
    return value.toLongOrNull()?.takeIf { it > 0 }
        ?: throw IllegalArgumentException("$name must be a positive number")
}

private fun parseIntArg(value: String?, default: Int, name: String): Int {
    if (value == null) return default
    return value.toIntOrNull()?.takeIf { it > 0 }
        ?: throw IllegalArgumentException("$name must be a positive number")
}

private fun printUsage() {
    println(
        """
        Usage:
          ./gradlew run --args="<url> <output-file> [chunk-size-bytes] [parallelism]"
        
        Example:
          ./gradlew run --args="http://localhost:8080/localFile.txt downloaded.txt 5 4"
        """.trimIndent()
    )
}
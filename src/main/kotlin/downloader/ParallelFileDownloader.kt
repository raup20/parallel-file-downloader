package downloader

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors

class ParallelFileDownloader(
    private val chunkSize: Long = 1024L * 1024L,
    private val parallelism: Int = 4,
    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(10))
        .build()
) {
    init {
        require(chunkSize > 0) { "chunkSize must be positive" }
        require(parallelism > 0) { "parallelism must be positive" }
    }

    fun download(url: String, outputPath: Path): DownloadSummary {
        val uri = URI.create(url)
        val metadata = fetchMetadata(uri)

        outputPath.parent?.let { Files.createDirectories(it) }

        val ranges = createRanges(metadata.contentLength)
        val tempOutput = outputPath.resolveSibling(outputPath.fileName.toString() + ".part")

        Files.deleteIfExists(tempOutput)

        if (metadata.contentLength == 0L) {
            Files.write(tempOutput, ByteArray(0))
            moveToFinalPath(tempOutput, outputPath)
            return DownloadSummary(url, outputPath, 0, 0)
        }

        val executor = Executors.newFixedThreadPool(parallelism)
        val completionService = ExecutorCompletionService<DownloadedChunk>(executor)

        try {
            for (range in ranges) {
                completionService.submit {
                    downloadChunk(uri, range)
                }
            }

            FileChannel.open(
                tempOutput,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING
            ).use { channel ->
                repeat(ranges.size) {
                    val chunk = completionService.take().get()
                    writeAt(channel, chunk.bytes, chunk.start)
                }
            }
        } finally {
            executor.shutdownNow()
        }

        moveToFinalPath(tempOutput, outputPath)

        return DownloadSummary(
            url = url,
            outputPath = outputPath,
            bytesDownloaded = metadata.contentLength,
            chunksDownloaded = ranges.size
        )
    }

    private fun fetchMetadata(uri: URI): FileMetadata {
        val request = HttpRequest.newBuilder(uri)
            .method("HEAD", HttpRequest.BodyPublishers.noBody())
            .timeout(Duration.ofSeconds(30))
            .build()

        val response = client.send(request, HttpResponse.BodyHandlers.discarding())

        if (response.statusCode() !in 200..299) {
            throw IOException("HEAD request failed with status ${response.statusCode()}")
        }

        val contentLength = response.headers()
            .firstValue("Content-Length")
            .orElseThrow { IOException("Missing Content-Length header") }
            .toLongOrNull()
            ?: throw IOException("Invalid Content-Length header")

        val supportsRanges = response.headers()
            .allValues("Accept-Ranges")
            .any { it.equals("bytes", ignoreCase = true) }

        if (!supportsRanges) {
            throw IOException("Server does not support byte range requests")
        }

        return FileMetadata(contentLength)
    }

    private fun createRanges(contentLength: Long): List<ByteRange> {
        val ranges = mutableListOf<ByteRange>()
        var start = 0L
        var index = 0

        while (start < contentLength) {
            val end = minOf(start + chunkSize - 1, contentLength - 1)
            ranges += ByteRange(index, start, end)
            start = end + 1
            index++
        }

        return ranges
    }

    private fun downloadChunk(uri: URI, range: ByteRange): DownloadedChunk {
        val request = HttpRequest.newBuilder(uri)
            .GET()
            .header("Range", "bytes=${range.start}-${range.end}")
            .timeout(Duration.ofSeconds(60))
            .build()

        val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())

        if (response.statusCode() != 206) {
            throw IOException(
                "Expected 206 Partial Content for range ${range.start}-${range.end}, got ${response.statusCode()}"
            )
        }

        val bytes = response.body()
        val expectedSize = range.end - range.start + 1

        if (bytes.size.toLong() != expectedSize) {
            throw IOException(
                "Wrong chunk size for range ${range.start}-${range.end}: expected $expectedSize, got ${bytes.size}"
            )
        }

        return DownloadedChunk(range.start, bytes)
    }

    private fun writeAt(channel: FileChannel, bytes: ByteArray, position: Long) {
        val buffer = ByteBuffer.wrap(bytes)
        var currentPosition = position

        while (buffer.hasRemaining()) {
            currentPosition += channel.write(buffer, currentPosition)
        }
    }

    private fun moveToFinalPath(tempOutput: Path, outputPath: Path) {
        try {
            Files.move(
                tempOutput,
                outputPath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tempOutput, outputPath, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

data class DownloadSummary(
    val url: String,
    val outputPath: Path,
    val bytesDownloaded: Long,
    val chunksDownloaded: Int
)

private data class FileMetadata(
    val contentLength: Long
)

private data class ByteRange(
    val index: Int,
    val start: Long,
    val end: Long
)

private data class DownloadedChunk(
    val start: Long,
    val bytes: ByteArray
)
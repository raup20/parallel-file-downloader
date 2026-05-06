package downloader

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlin.io.path.readBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files

class ParallelFileDownloaderTest {
    @Test
    fun `downloads file in parallel chunks and reconstructs original content`() {
        val content = ByteArray(10_000) { (it % 251).toByte() }

        RangeTestServer(content).use { server ->
            val output = Files.createTempFile("downloaded", ".bin")

            val result = ParallelFileDownloader(
                chunkSize = 777,
                parallelism = 4
            ).download(server.url, output)

            assertContentEquals(content, output.readBytes())
            assertEquals(content.size.toLong(), result.bytesDownloaded)
            assertEquals(13, result.chunksDownloaded)
        }
    }

    @Test
    fun `downloads small text file split into many chunks`() {
        val content = "Hello JetBrains downloader test".toByteArray()

        RangeTestServer(content).use { server ->
            val output = Files.createTempFile("downloaded-small", ".txt")

            val result = ParallelFileDownloader(
                chunkSize = 5,
                parallelism = 3
            ).download(server.url, output)

            assertContentEquals(content, output.readBytes())
            assertEquals(7, result.chunksDownloaded)
        }
    }

    @Test
    fun `fails when server does not support range requests`() {
        val content = "No range support".toByteArray()

        NoRangeTestServer(content).use { server ->
            val output = Files.createTempFile("downloaded-no-range", ".txt")

            assertFailsWith<IOException> {
                ParallelFileDownloader().download(server.url, output)
            }
        }
    }
}

private class RangeTestServer(
    private val content: ByteArray
) : AutoCloseable {
    private val server: HttpServer = HttpServer.create(InetSocketAddress(0), 0)

    val url: String
        get() = "http://localhost:${server.address.port}/file"

    init {
        server.createContext("/file") { exchange ->
            when (exchange.requestMethod) {
                "HEAD" -> handleHead(exchange)
                "GET" -> handleGet(exchange)
                else -> exchange.sendResponseHeaders(405, -1)
            }
        }
        server.start()
    }

    private fun handleHead(exchange: HttpExchange) {
        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        exchange.responseHeaders.add("Content-Length", content.size.toString())
        exchange.sendResponseHeaders(200, -1)
        exchange.close()
    }

    private fun handleGet(exchange: HttpExchange) {
        val rangeHeader = exchange.requestHeaders.getFirst("Range")
            ?: throw IOException("Missing Range header")

        val range = parseRange(rangeHeader)
        val chunk = content.copyOfRange(range.first, range.last + 1)

        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        exchange.responseHeaders.add("Content-Length", chunk.size.toString())
        exchange.responseHeaders.add(
            "Content-Range",
            "bytes ${range.first}-${range.last}/${content.size}"
        )

        exchange.sendResponseHeaders(206, chunk.size.toLong())
        exchange.responseBody.use { it.write(chunk) }
    }

    private fun parseRange(header: String): IntRange {
        val value = header.removePrefix("bytes=")
        val parts = value.split("-")

        val start = parts[0].toInt()
        val end = parts[1].toInt()

        require(start >= 0)
        require(end >= start)
        require(end < content.size)

        return start..end
    }

    override fun close() {
        server.stop(0)
    }
}

private class NoRangeTestServer(
    private val content: ByteArray
) : AutoCloseable {
    private val server: HttpServer = HttpServer.create(InetSocketAddress(0), 0)

    val url: String
        get() = "http://localhost:${server.address.port}/file"

    init {
        server.createContext("/file") { exchange ->
            exchange.responseHeaders.add("Content-Length", content.size.toString())
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
    }

    override fun close() {
        server.stop(0)
    }
}

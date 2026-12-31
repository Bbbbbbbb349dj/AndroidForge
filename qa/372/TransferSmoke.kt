package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.linkageSummary
import com.sun.net.httpserver.HttpServer
import java.io.*
import java.net.*
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

internal class DownloadResumeException(message: String): IOException(message)

fun main() = runBlocking {
    val owner = "Lcom/nuvio/app/features/downloads/AndroidDownloadScheduler;"
    val signature = "cancelOwnership\$Nuvio_composeApp(Ljava/lang/String;)V"
    val linkage = NoSuchMethodError("No virtual method $signature in class $owner (declaration in /private/token)")
    check(linkage.linkageSummary() == "Missing method $owner->$signature")
    check(NoSuchMethodError("https://private.invalid/?token=secret").linkageSummary() == null)
    println("PASS missing method extracted without private paths or URLs")
    val data = ByteArray(1024 * 1024 + 17) { (it * 31).toByte() }
    val calls = AtomicInteger()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
        exchange.use {
            calls.incrementAndGet()
            val (a,b) = it.requestHeaders.getFirst("Range").removePrefix("bytes=").split("-").map(String::toInt)
            it.responseHeaders.add("Content-Range","bytes $a-$b/${data.size}")
            it.sendResponseHeaders(206, (b-a+1).toLong())
            it.responseBody.write(data,a,b-a+1)
        }
    }
    server.start()
    try {
        for (lanes in 1..3) {
            val cache = java.util.concurrent.ConcurrentHashMap<Long,ByteArray>()
            val output = ByteArrayOutputStream()
            output.write(data,0,12345)
            fun read(start: Long, length: Long): ByteArray {
                val connection = URI("http://127.0.0.1:${server.address.port}/").toURL().openConnection() as HttpURLConnection
                val end = start+length-1
                connection.setRequestProperty("Range","bytes=$start-$end")
                check(connection.responseCode == 206)
                validatePartialResponse(start,end,connection.getHeaderField("Content-Range"),connection.contentLengthLong)
                return connection.inputStream.use { it.readBytes() }
            }
            calls.set(0)
            transferRangeWindow(12345,data.size.toLong(),65536,lanes,
                load = { start,n -> cache[start] = read(start,n) },
                drain = { start,n,local ->
                    val bytes = if (local) checkNotNull(cache.remove(start)) else read(start,n)
                    copyDownloadStream(bytes.inputStream(),output,start,n)
                })
            check(output.toByteArray().contentEquals(data) && cache.isEmpty() && calls.get()==16)
            println("PASS resumed HTTP lanes=$lanes, 16 disjoint requests")
        }
        for (header in listOf("bytes 1-4/5","bytes 0-3/3","bytes 0-2/4","bytes 0-3/999999999999999999999","invalid")) {
            check(runCatching { validatePartialResponse(0,3,header,4) }.exceptionOrNull() is IOException)
        }
        check(runCatching { validatePartialResponse(0,3,"bytes 0-3/4",3) }.exceptionOrNull() is IOException)
        check(runCatching { copyDownloadStream(data.inputStream(),null,0,data.size+1L) }.exceptionOrNull() is EOFException)
        println("PASS malformed ranges, inconsistent length, premature EOF")
    } finally { server.stop(0) }
}

package com.serverlukas.mystrom.ui

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Starts the real Python server and fake plugs as child processes, so the
 * UI tests exercise the whole chain. Needs MYSTROM_PYTHON (a Python with
 * mystrom-server installed) and MYSTROM_SERVER_DIR (the server/ folder).
 */
class TestServer private constructor(
    val baseUrl: String,
    val apiKey: String,
    private val processes: List<Process>,
    val plugPorts: List<Int>,
) {
    private val http = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()

    fun stop() = processes.forEach { it.destroy(); it.waitFor(5, TimeUnit.SECONDS) }

    fun api(method: String, path: String, body: String? = null): String {
        val req = Request.Builder().url(baseUrl + path.removePrefix("/"))
            .header("Authorization", "Bearer $apiKey")
            .method(method, body?.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { return it.body.string() }
    }

    /** The fake plug's own view of its relay, independent of the server. */
    fun plugRelay(index: Int = 0): Boolean {
        val req = Request.Builder().url("http://127.0.0.1:${plugPorts[index]}/report")
            .header("Referer", "http://127.0.0.1/").build()
        http.newCall(req).execute().use { return JSONObject(it.body.string()).getBoolean("relay") }
    }

    /** Optional features of the server under test; empty for 0.1 servers. */
    val features: Set<String> by lazy {
        val arr = JSONObject(api("GET", "api/v1/system")).optJSONArray("features") ?: org.json.JSONArray()
        (0 until arr.length()).map { arr.getString(it) }.toSet()
    }

    /** Removes everything a previous test created; the server process is shared. */
    fun reset() {
        for (kind in listOf("rules", "schedules", "scenes", "groups", "devices")) {
            val list = org.json.JSONArray(api("GET", "api/v1/$kind"))
            for (i in 0 until list.length()) api("DELETE", "api/v1/$kind/${list.getJSONObject(i).getInt("id")}")
        }
        val timers = org.json.JSONArray(api("GET", "api/v1/timers"))
        for (i in 0 until timers.length()) api("DELETE", "api/v1/timers/${timers.getJSONObject(i).getInt("id")}")
    }

    fun addPlug(index: Int, name: String): Int =
        JSONObject(api("POST", "api/v1/devices", """{"host":"127.0.0.1","port":${plugPorts[index]},"name":"$name"}"""))
            .getInt("id")

    companion object {
        fun available(): Boolean = System.getenv("MYSTROM_PYTHON") != null && System.getenv("MYSTROM_SERVER_DIR") != null

        private fun freePort(): Int = ServerSocket(0).use { it.localPort }

        fun start(plugs: Int = 2): TestServer {
            val python = System.getenv("MYSTROM_PYTHON")!!
            val dir = File(System.getenv("MYSTROM_SERVER_DIR")!!)
            val work = Files.createTempDirectory("mystrom-it").toFile()
            val keys = ProcessBuilder(python, "-m", "mystrom_server.cli", "gen-key").directory(dir).start()
                .inputStream.bufferedReader().readLines()
            val key = keys.first { it.startsWith("api_key =") }.substringAfter("= ").trim()
            val hash = keys.first { it.startsWith("api_key_sha256") }.substringAfter("= ").trim()
            val port = freePort()
            val config = File(work, "config.toml")
            config.writeText(
                """
                [server]
                host = "127.0.0.1"
                port = $port
                api_key_sha256 = "$hash"
                [database]
                path = "${File(work, "m.db").absolutePath}"
                [polling]
                interval_seconds = 2
                [discovery]
                enabled = false
                """.trimIndent(),
            )
            val processes = mutableListOf<Process>()
            val plugPorts = (0 until plugs).map { freePort() }
            plugPorts.forEach { p ->
                processes += ProcessBuilder(python, "-m", "tests.fakeplug", "--port", "$p").directory(dir)
                    .redirectErrorStream(true).redirectOutput(File(work, "plug-$p.log")).start()
            }
            processes += ProcessBuilder(python, "-m", "mystrom_server.cli", "--config", config.absolutePath, "serve")
                .directory(dir).redirectErrorStream(true).redirectOutput(File(work, "server.log")).start()
            val server = TestServer("http://127.0.0.1:$port/", key, processes, plugPorts)
            val deadline = System.currentTimeMillis() + 20_000
            while (true) {
                val ok = runCatching { server.api("GET", "healthz").contains("ok") }.getOrDefault(false)
                if (ok) return server
                check(System.currentTimeMillis() < deadline) { "server did not start, see ${work}/server.log" }
                Thread.sleep(200)
            }
        }
    }
}

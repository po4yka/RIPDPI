package com.poyka.ripdpi.integration.network

import androidx.test.platform.app.InstrumentationRegistry
import com.poyka.ripdpi.core.LearnedHostNativeBindings
import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.RipDpiProxyNativeBindings
import com.poyka.ripdpi.core.runtime.RipDpiProxy
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.e2e.awaitUntil
import com.poyka.ripdpi.e2e.reserveLoopbackPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files

class LearnedHostBridgeInstrumentedTest {
    @Test
    fun forgettingOneLiveEntrySurvivesNativeShutdown() =
        runBlocking {
            val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
            val directory = Files.createTempDirectory(cache.toPath(), "learned-hosts").toFile()
            try {
                val store = File(directory, "host-autolearn-v2.json")
                val port = reserveLoopbackPort()
                withProxy(store, port) {}
                val saved = JSONObject(store.readText())
                val hosts = JSONObject().put("one.example", learnedRecord()).put("two.example", learnedRecord())
                val otherNetwork = JSONObject().put("one.example", learnedRecord())
                saved.put(
                    "scopes",
                    JSONObject()
                        .put("default", JSONObject().put("hosts", hosts))
                        .put("other", JSONObject().put("hosts", otherNetwork)),
                )
                store.writeText(saved.toString())
                withProxy(store, port) {
                    val page = manage(store, JSONObject().put("action", "list"))
                    assertEquals("default", page.getString("activeScopeKey"))
                    val sameHost = entries(page).filter { it.getString("host") == "one.example" }
                    val selected = sameHost.single { it.getString("scopeKey") == "default" }
                    val other = sameHost.single { it.getString("scopeKey") == "other" }
                    assertEquals("unavailable", manage(store, action("recheck", other)).getString("status"))
                    assertEquals(3, selected.getJSONArray("groupStats").getJSONObject(0).getInt("successCount"))
                    assertEquals("ok", manage(store, action("forget", selected)).getString("status"))
                    assertEquals("stale", manage(store, action("forget", selected)).getString("status"))
                    assertEquals(2, entries(manage(store, JSONObject().put("action", "list"))).size)
                }
                val offline = entries(manage(store, JSONObject().put("action", "list")))
                val remaining = offline.map { it.getString("scopeKey") to it.getString("host") }.toSet()
                assertEquals(setOf("default" to "two.example", "other" to "one.example"), remaining)
                val other = offline.single { it.getString("scopeKey") == "other" }
                assertEquals("unavailable", manage(store, action("recheck", other)).getString("status"))
                assertEquals("ok", manage(store, action("forget", other)).getString("status"))
                val remainingHost = entries(manage(store, JSONObject().put("action", "list"))).single()
                assertEquals("two.example", remainingHost.getString("host"))
            } finally {
                directory.deleteRecursively()
            }
        }

    private fun learnedRecord() =
        JSONObject(
            """
            {"preferred_groups":[0],"group_stats":{"0":{"success_count":3,"failure_count":1,
             "penalty_until_ms":0,"last_success_at_ms":10,"last_failure_at_ms":9}},"updated_at_ms":10}
            """.trimIndent(),
        )

    private fun manage(
        store: File,
        request: JSONObject,
    ): JSONObject = JSONObject(LearnedHostNativeBindings.jniManage(store.absolutePath, request.toString()))

    private fun entries(page: JSONObject): List<JSONObject> =
        page.getJSONArray("entries").let { rows -> List(rows.length()) { rows.getJSONObject(it) } }

    private fun action(
        name: String,
        entry: JSONObject,
    ): JSONObject =
        JSONObject().put("action", name).apply {
            listOf("scopeKey", "host", "revision").forEach { put(it, entry.get(it)) }
        }

    private suspend fun withProxy(
        store: File,
        port: Int,
        check: () -> Unit,
    ) = coroutineScope {
        val proxy = RipDpiProxy(RipDpiProxyNativeBindings())
        val preferences =
            RipDpiProxyCmdPreferences(
                cmd = "--ip 127.0.0.1 --port $port --host-autolearn",
                hostAutolearnStorePath = store.absolutePath,
                runtimeContext = null,
            )
        val worker = async(Dispatchers.IO) { proxy.startProxy(preferences) }
        try {
            awaitUntil {
                runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) } }.isSuccess
            }
            proxy.awaitReady(timeoutMillis = 5_000)
            proxy.updateNetworkSnapshot(NativeNetworkSnapshot(transport = "wifi", validated = true))
            check()
        } finally {
            proxy.stopProxy()
            val exitCode = worker.await()
            assertTrue("Unexpected native proxy exit: $exitCode", exitCode == 0 || exitCode == 22)
        }
    }
}

package com.poyka.ripdpi.diagnostics.dpi.reach

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainReachabilityBlockpageTest {
    @Test
    fun tlsVerifiedRedirectIsIndependentOfAnIncompleteResponseBody() =
        runTest {
            withHttpsServer { server, runner ->
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(302)
                        .addHeader("Location", "//blocked.mts.ru/")
                        .body("partial")
                        .setHeader("Content-Length", 12345)
                        .build(),
                )
                val result = runner("example.com", ReachabilityProbeKind.TLS13, emptySet())
                assertEquals(AttemptStatus.ISP_PAGE, result.status)
                assertEquals("mts_block", result.blockpageFingerprint)
            }
        }

    @Test
    fun httpAndTlsConfirmOnlyAnIndependentlyIdentifiedPage() =
        runTest {
            suspend fun verify(
                server: MockWebServer,
                runner: OkHttpDomainReachabilityAttemptRunner,
                kind: ReachabilityProbeKind,
            ) {
                val denialPage = "<html><title>Доступ ограничен</title><p>eais.rkn.gov.ru</p></html>"
                val news = "<html><title>Новости</title><p>Справка: доступ ограничен. См. eais.rkn.gov.ru</p></html>"
                val longPage = denialPage + " ".repeat(10_000)
                val longArticle = news + " ".repeat(10_000)
                val examples =
                    listOf(
                        denialPage to "text/html",
                        longPage to "text/html",
                        longArticle to "text/html",
                        denialPage to "text/plain",
                        "<html><!--$denialPage--><script>$denialPage</script><template>$denialPage</template></html>" to
                            "text/html",
                    )
                for ((index, example) in examples.withIndex()) {
                    val (body, mediaType) = example
                    server.enqueue(
                        MockResponse
                            .Builder()
                            .addHeader("Content-Type", "$mediaType; charset=UTF-8")
                            .body(body)
                            .build(),
                    )
                    val result = runner("example.com", kind, emptySet())
                    if (index < 2) {
                        assertEquals(kind.name, AttemptStatus.ISP_PAGE, result.status)
                        assertEquals("rkn_nap", result.blockpageFingerprint)
                    } else {
                        assertTrue("$kind case $index", result.status != AttemptStatus.ISP_PAGE)
                    }
                }
            }
            MockWebServer().use { server ->
                server.start()
                verify(server, mockHttpRunner(server), ReachabilityProbeKind.HTTP)
            }
            withHttpsServer { server, runner -> verify(server, runner, ReachabilityProbeKind.TLS13) }
        }

    @Test
    fun redirectsMatchOnlyACataloguedDestination() =
        runTest {
            MockWebServer().use { server ->
                server.start()
                val runner = mockHttpRunner(server)
                val urls =
                    listOf(
                        "https://blocked.mts.ru/page",
                        "https://blocked.mts.ru.fake.example/page",
                        "https://blocked.mts.ru@fake.example/page",
                        "https://fake.example/?url=blocked.mts.ru",
                        "http://100.64.0.5/",
                    )
                for (url in urls) {
                    server.enqueue(
                        MockResponse
                            .Builder()
                            .code(302)
                            .addHeader("Location", url)
                            .build(),
                    )
                    val result = runner("example.com", ReachabilityProbeKind.HTTP, setOf("100.64.0.5"))
                    assertEquals(
                        url,
                        if (url ==
                            urls.first()
                        ) {
                            AttemptStatus.ISP_PAGE
                        } else {
                            AttemptStatus.REDIR_SUSPICIOUS
                        },
                        result.status,
                    )
                    assertEquals(url, result.detail)
                    assertEquals(url == urls.last(), result.dnsStubCandidate)
                    assertEquals(if (url == urls.first()) "mts_block" else null, result.blockpageFingerprint)
                }
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(301)
                        .addHeader("Location", "/login")
                        .build(),
                )
                assertEquals(
                    AttemptStatus.REDIR_OK,
                    runner("example.com", ReachabilityProbeKind.HTTP, emptySet()).status,
                )
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(302)
                        .addHeader("Location", "//blocked.mts.ru/")
                        .build(),
                )
                assertEquals(
                    AttemptStatus.ISP_PAGE,
                    runner("example.com", ReachabilityProbeKind.HTTP, emptySet()).status,
                )
                assertEquals(urls.size + 2, server.requestCount)
            }
        }

    @Test
    fun httpRequiresCompletePageAndIgnoresSignaturesInHeadersAndRedirectTextInABody() =
        runTest {
            MockWebServer().use { server ->
                server.start()
                val runner = mockHttpRunner(server)
                val body = "<h1>Доступ ограничен</h1> eais.rkn.gov.ru"
                server.enqueue(
                    MockResponse
                        .Builder()
                        .body(body)
                        .setHeader("Content-Length", body.toByteArray().size + 100)
                        .build(),
                )
                server.enqueue(
                    MockResponse
                        .Builder()
                        .addHeader("X-Notice", body.replace("Доступ ограничен", "Restricted"))
                        .body("Forbidden")
                        .build(),
                )
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(302)
                        .body("Location: https://blocked.mts.ru/")
                        .build(),
                )

                repeat(3) {
                    assertTrue(
                        runner("example.com", ReachabilityProbeKind.HTTP, emptySet()).status != AttemptStatus.ISP_PAGE,
                    )
                }
            }
        }
}

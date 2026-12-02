package com.poyka.ripdpi.proxyimport

import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.proxyimport.read.StalledImportProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowToast
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Robolectric tests for [ImportHandlerActivity]: given an inbound VIEW intent, the
 * activity classifies it and either hands a typed import payload onward to
 * [com.poyka.ripdpi.activities.MainActivity] (via a launch-route extra) or, for
 * malformed input, finishes without crashing while surfacing a typed error.
 */
@RunWith(RobolectricTestRunner::class)
class ImportHandlerActivityTest {
    @Test
    fun `destroying the activity cancels a stalled provider without a late launch`() {
        val provider = StalledImportProvider()
        val uri = provider.register("destroyed-import")
        val context = ApplicationProvider.getApplicationContext<Context>()
        org.robolectric.Shadows.shadowOf(context.packageManager).addOrUpdateProvider(
            ProviderInfo().apply {
                authority = uri.authority
                packageName = "com.example.documents"
                name = "com.example.documents.TestProvider"
                exported = true
            },
        )
        val intent =
            Intent(
                Intent.ACTION_SEND,
                null,
                ApplicationProvider.getApplicationContext(),
                ImportHandlerActivity::class.java,
            ).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
        val controller = Robolectric.buildActivity(ImportHandlerActivity::class.java, intent).create()
        try {
            assertTrue(provider.entered.await(2, TimeUnit.SECONDS))
            controller.destroy()
            assertTrue(provider.cancellationEntered.await(1, TimeUnit.SECONDS))
        } finally {
            provider.release()
            assertTrue(provider.returned.await(2, TimeUnit.SECONDS))
        }
        org.robolectric.Shadows
            .shadowOf(android.os.Looper.getMainLooper())
            .idle()
        assertNull(shadowOf(controller.get()).nextStartedActivity)
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun launch(uri: String): ActivityController<ImportHandlerActivity> {
        val intent =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse(uri),
                ApplicationProvider.getApplicationContext(),
                ImportHandlerActivity::class.java,
            )
        return Robolectric.buildActivity(ImportHandlerActivity::class.java, intent)
    }

    private fun shadowOf(activity: ImportHandlerActivity): ShadowActivity = org.robolectric.Shadows.shadowOf(activity)

    @Test
    fun `proxy uri share link forwards a profile import route to main activity`() {
        val controller =
            launch("vless://11111111-2222-3333-4444-555555555555@example.com:443#Edge").create()

        val activity = controller.get()
        val forwarded = shadowOf(activity).nextStartedActivity

        assertEquals(
            com.poyka.ripdpi.activities.MainActivity::class.java.name,
            forwarded.component?.className,
        )
        assertEquals(
            ImportLaunchRoute.PROFILE_CONFIRM,
            forwarded.getStringExtra(ImportHandlerActivity.EXTRA_IMPORT_ROUTE),
        )
        val importToken = forwarded.getStringExtra(ImportHandlerActivity.EXTRA_PROFILE_IMPORT_TOKEN)
        assertNotNull(importToken)
        assertFalse(
            forwarded.extras?.keySet()?.contains("com.poyka.ripdpi.extra.IMPORT_PROFILE_JSON") == true,
        )
        assertEquals(
            "11111111-2222-3333-4444-555555555555",
            PendingProxyImportStore.process.claim(requireNotNull(importToken))?.let {
                (it as com.poyka.ripdpi.data.ProxyProfile.Vless).uuid
            },
        )
        assertTrue(activity.isFinishing)
        controller.destroy()
    }

    @Test
    fun `v2rayng install config view forwards the embedded proxy profile`() {
        val proxy = "trojan://p%2Bw%25@example.com:8443?sni=edge.example#Edge"
        val controller = launch("v2rayng://install-config?url=${enc(proxy)}").create()
        try {
            val forwarded = shadowOf(controller.get()).nextStartedActivity

            assertEquals(
                ImportLaunchRoute.PROFILE_CONFIRM,
                forwarded.getStringExtra(ImportHandlerActivity.EXTRA_IMPORT_ROUTE),
            )
            val token = requireNotNull(forwarded.getStringExtra(ImportHandlerActivity.EXTRA_PROFILE_IMPORT_TOKEN))
            val profile = PendingProxyImportStore.process.claim(token) as ProxyProfile.Trojan
            assertEquals("p+w%", profile.password)
            assertEquals("edge.example", profile.serverName)
            assertEquals("Edge", profile.displayName)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `singbox deep link forwards a subscription import route to main activity`() {
        val link =
            "singbox://import-remote-profile?url=${enc("https://sub.example.com/c")}" +
                "&name=${enc("Fleet")}"
        val controller = launch(link).create()

        val activity = controller.get()
        val forwarded = shadowOf(activity).nextStartedActivity

        assertEquals(
            ImportLaunchRoute.SUBSCRIPTION_CONFIRM,
            forwarded.getStringExtra(ImportHandlerActivity.EXTRA_IMPORT_ROUTE),
        )
        val importToken = forwarded.getStringExtra(ImportHandlerActivity.EXTRA_SUBSCRIPTION_IMPORT_TOKEN)
        assertNotNull(importToken)
        assertEquals(
            PendingSubscriptionImportRequest("https://sub.example.com/c", "Fleet", false),
            PendingProxyImportStore.process.claimSubscription(requireNotNull(importToken)),
        )
        assertTrue(activity.isFinishing)
        controller.destroy()
    }

    @Test
    fun `shared wireguard conf text forwards an editor route without the key in extras`() {
        val conf =
            "[Interface]\nPrivateKey = shared-secret==\n\n[Peer]\nPublicKey = p==\nEndpoint = vpn.example.com:51820"
        val intent =
            Intent(
                Intent.ACTION_SEND,
                null,
                ApplicationProvider.getApplicationContext(),
                ImportHandlerActivity::class.java,
            ).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, conf)
        val controller = Robolectric.buildActivity(ImportHandlerActivity::class.java, intent).create()

        val forwarded = shadowOf(controller.get()).nextStartedActivity

        assertEquals(
            ImportLaunchRoute.AMNEZIAWG_EDITOR,
            forwarded.getStringExtra(ImportHandlerActivity.EXTRA_IMPORT_ROUTE),
        )
        assertFalse(forwarded.extras.toString().contains("shared-secret"))
        val importToken = requireNotNull(forwarded.getStringExtra(ImportHandlerActivity.EXTRA_AMNEZIAWG_IMPORT_TOKEN))
        assertEquals(conf, PendingProxyImportStore.process.claimAmneziaWgConf(importToken))
        controller.destroy()
    }

    @Test
    fun `shared file uri is refused so the app never reads its own private files for the sender`() {
        val intent =
            Intent(
                Intent.ACTION_SEND,
                null,
                ApplicationProvider.getApplicationContext(),
                ImportHandlerActivity::class.java,
            ).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///data/data/com.poyka.ripdpi/shared_prefs/x.xml"))
        val controller = Robolectric.buildActivity(ImportHandlerActivity::class.java, intent).create()

        assertEquals(null, shadowOf(controller.get()).nextStartedActivity)
        assertTrue(controller.get().isFinishing)
        controller.destroy()
    }

    @Test
    fun `shared content with an unresolved provider owner is refused`() {
        val provider = StalledImportProvider()
        val uri = provider.register("unresolved-import")
        val intent =
            Intent(
                Intent.ACTION_SEND,
                null,
                ApplicationProvider.getApplicationContext(),
                ImportHandlerActivity::class.java,
            ).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
        val controller = Robolectric.buildActivity(ImportHandlerActivity::class.java, intent).create()
        try {
            assertTrue(controller.get().isFinishing)
            assertNull(shadowOf(controller.get()).nextStartedActivity)
            assertEquals(1L, provider.entered.count)
        } finally {
            provider.release()
            controller.destroy()
        }
    }

    @Test
    fun `shared subscription link forwards a subscription route`() {
        val intent =
            Intent(
                Intent.ACTION_SEND,
                null,
                ApplicationProvider.getApplicationContext(),
                ImportHandlerActivity::class.java,
            ).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "https://sub.example.com/s/token")
        val controller = Robolectric.buildActivity(ImportHandlerActivity::class.java, intent).create()

        val forwarded = shadowOf(controller.get()).nextStartedActivity

        assertEquals(
            ImportLaunchRoute.SUBSCRIPTION_CONFIRM,
            forwarded.getStringExtra(ImportHandlerActivity.EXTRA_IMPORT_ROUTE),
        )
        controller.destroy()
    }

    @Test
    fun `bootstrap deep link forwards the bootstrap flag`() {
        val link =
            "singbox://import-remote-profile?url=" +
                enc("https://sub.example.com/bootstrap/token-abc")
        val controller = launch(link).create()

        val forwarded = shadowOf(controller.get()).nextStartedActivity

        val importToken = forwarded.getStringExtra(ImportHandlerActivity.EXTRA_SUBSCRIPTION_IMPORT_TOKEN)
        assertTrue(PendingProxyImportStore.process.claimSubscription(requireNotNull(importToken))?.bootstrap == true)
        controller.destroy()
    }

    @Test
    fun `malformed subscription deep links show the specific input error`() {
        val cases =
            mapOf(
                "singbox://import-remote-profile" to R.string.import_error_missing_url,
                "singbox://import-remote-profile?url=%ZZ" to R.string.import_error_bad_encoding,
            )
        cases.forEach { (link, error) ->
            val controller = launch(link).create()
            try {
                val activity = controller.get()

                assertNull(shadowOf(activity).nextStartedActivity)
                assertTrue(activity.isFinishing)
                assertEquals(activity.getString(error), ShadowToast.getTextOfLatestToast())
            } finally {
                controller.destroy()
            }
        }
    }

    @Test
    fun `unsupported proxy scheme finishes without forwarding`() {
        val controller = launch("gopher://example.com:70").create()

        val activity = controller.get()
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue(activity.isFinishing)
        controller.destroy()
    }
}

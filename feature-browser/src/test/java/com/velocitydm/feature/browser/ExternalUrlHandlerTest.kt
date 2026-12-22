package com.velocitydm.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalUrlHandlerTest {
    @Test
    fun extractSchemeParsesStandardAndCustomSchemesCaseInsensitively() {
        assertEquals(
            "intent",
            ExternalUrlHandler.extractScheme(
                "INTENT://play.google.com/store/apps/details?id=com.lasertag.lightwars#Intent;package=com.android.vending;end"
            )
        )
        assertEquals("https", ExternalUrlHandler.extractScheme("  https://example.com  "))
        assertEquals("market", ExternalUrlHandler.extractScheme("market://details?id=com.android.vending"))
        assertEquals("tel", ExternalUrlHandler.extractScheme("tel:+15551234567"))
        assertEquals("vnd.youtube", ExternalUrlHandler.extractScheme("vnd.youtube://watch?v=123"))
        assertNull(ExternalUrlHandler.extractScheme("example.com/path"))
        assertNull(ExternalUrlHandler.extractScheme("   "))
    }

    @Test
    fun isExternalSchemeFiltersInternalWebSchemes() {
        assertFalse(ExternalUrlHandler.isExternalScheme("https://play.google.com/store/apps"))
        assertFalse(ExternalUrlHandler.isExternalScheme("http://localhost:8080"))
        assertFalse(ExternalUrlHandler.isExternalScheme("about:blank"))
        assertFalse(ExternalUrlHandler.isExternalScheme("javascript:void(0)"))
        assertFalse(ExternalUrlHandler.isExternalScheme("data:text/html,hi"))
        assertFalse(ExternalUrlHandler.isExternalScheme("blob:https://example.com/123"))
        assertFalse(ExternalUrlHandler.isExternalScheme("file:///etc/passwd"))
        assertFalse(ExternalUrlHandler.isExternalScheme("content://com.example/item"))
        assertFalse(ExternalUrlHandler.isExternalScheme("velocity://home"))

        assertTrue(
            ExternalUrlHandler.isExternalScheme(
                "intent://play.google.com/store/apps/details?id=com.lasertag.lightwars#Intent;scheme=https;package=com.android.vending;end"
            )
        )
        assertTrue(ExternalUrlHandler.isExternalScheme("market://details?id=com.lasertag.lightwars"))
        assertTrue(ExternalUrlHandler.isExternalScheme("mailto:test@example.com"))
        assertTrue(ExternalUrlHandler.isExternalScheme("whatsapp://send?text=hi"))
        assertTrue(ExternalUrlHandler.isExternalScheme("magnet:?xt=urn:btih:0123456789abcdef"))
    }

    @Test
    fun isHttpOrHttpsUrlOnlyAcceptsValidWebFallbackUrls() {
        assertTrue(ExternalUrlHandler.isHttpOrHttpsUrl("https://play.google.com/store/apps"))
        assertTrue(ExternalUrlHandler.isHttpOrHttpsUrl("HTTPS://Example.com/path?a=1#frag"))
        assertTrue(ExternalUrlHandler.isHttpOrHttpsUrl("http://127.0.0.1:8080/test"))
        assertFalse(ExternalUrlHandler.isHttpOrHttpsUrl("javascript:alert(1)"))
        assertFalse(ExternalUrlHandler.isHttpOrHttpsUrl("https:alert(1)"))
        assertFalse(ExternalUrlHandler.isHttpOrHttpsUrl("http:foo"))
        assertFalse(ExternalUrlHandler.isHttpOrHttpsUrl("https://"))
        assertFalse(ExternalUrlHandler.isHttpOrHttpsUrl("http://"))
        assertFalse(ExternalUrlHandler.isHttpOrHttpsUrl("file:///etc/passwd"))
        assertFalse(ExternalUrlHandler.isHttpOrHttpsUrl("intent://foo#Intent;end"))
        assertFalse(ExternalUrlHandler.isHttpOrHttpsUrl(null))
    }

    @Test
    fun isAllowedIntentDataSchemeBlocksUnsafeInternalSchemes() {
        assertFalse(ExternalUrlHandler.isAllowedIntentDataScheme("javascript"))
        assertFalse(ExternalUrlHandler.isAllowedIntentDataScheme("JAVASCRIPT"))
        assertFalse(ExternalUrlHandler.isAllowedIntentDataScheme("data"))
        assertFalse(ExternalUrlHandler.isAllowedIntentDataScheme("file"))
        assertFalse(ExternalUrlHandler.isAllowedIntentDataScheme("content"))
        assertFalse(ExternalUrlHandler.isAllowedIntentDataScheme("blob"))
        assertFalse(ExternalUrlHandler.isAllowedIntentDataScheme("about"))
        assertFalse(ExternalUrlHandler.isAllowedIntentDataScheme("velocity"))

        assertTrue(ExternalUrlHandler.isAllowedIntentDataScheme(null))
        assertTrue(ExternalUrlHandler.isAllowedIntentDataScheme("https"))
        assertTrue(ExternalUrlHandler.isAllowedIntentDataScheme("market"))
        assertTrue(ExternalUrlHandler.isAllowedIntentDataScheme("whatsapp"))
    }

    @Test
    fun isValidPackageNameValidatesAndroidPackageIdentifiers() {
        assertTrue(ExternalUrlHandler.isValidPackageName("com.android.vending"))
        assertTrue(ExternalUrlHandler.isValidPackageName("org.example.app_1"))
        assertFalse(ExternalUrlHandler.isValidPackageName(null))
        assertFalse(ExternalUrlHandler.isValidPackageName(""))
        assertFalse(ExternalUrlHandler.isValidPackageName("singleword"))
        assertFalse(ExternalUrlHandler.isValidPackageName("com.foo;end"))
        assertFalse(ExternalUrlHandler.isValidPackageName("../evil"))
        assertFalse(ExternalUrlHandler.isValidPackageName("123.invalid"))
    }
}

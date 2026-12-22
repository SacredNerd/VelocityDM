package com.velocitydm.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

class UBlockFilterEngineTest {

    @Test
    fun blocksDomainSubdomainsAndRespectsExceptions() {
        val engine = UBlockFilterEngine()
        engine.loadFilterLists(
            sequenceOf(
                "! Comment line",
                "||doubleclick.net^",
                "||tracker.example.com^\$3p",
                "@@||allow.doubleclick.net^",
                "0.0.0.0 popads.net"
            )
        )

        assertTrue(
            engine.evaluateRequest(
                "https://ad.doubleclick.net/pagead/ads.js",
                "https://news.ycombinator.com",
                FilterResourceType.SCRIPT,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )

        assertFalse(
            engine.evaluateRequest(
                "https://allow.doubleclick.net/safe.js",
                "https://news.ycombinator.com",
                FilterResourceType.SCRIPT,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )

        // 3p rule blocks on other site, allows on same site
        assertTrue(
            engine.evaluateRequest(
                "https://tracker.example.com/pixel.png",
                "https://other.org/article",
                FilterResourceType.IMAGE,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )
        assertFalse(
            engine.evaluateRequest(
                "https://tracker.example.com/pixel.png",
                "https://www.example.com/home",
                FilterResourceType.IMAGE,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )

        assertTrue(
            engine.evaluateRequest(
                "https://serve.popads.net/c.js",
                "https://streaming.example.org",
                FilterResourceType.SCRIPT,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )
    }

    @Test
    fun respectsResourceTypesDomainConstraintsAndSkipsReplaceRules() {
        val engine = UBlockFilterEngine()
        engine.loadFilterLists(
            sequenceOf(
                "/ads/banner-\$image,domain=news.com|~exempt.news.com",
                "||www.youtube.com/youtubei/v1/player?\$xhr,1p,replace=/\"adPlacements\"/\"no_ads\"/",
                "*/fuckadblock.\$script,redirect=noopjs"
            )
        )

        // Matches image on news.com
        assertTrue(
            engine.evaluateRequest(
                "https://cdn.other.com/ads/banner-top.jpg",
                "https://www.news.com/story",
                FilterResourceType.IMAGE,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )

        // Skips when excluded domain
        assertFalse(
            engine.evaluateRequest(
                "https://cdn.other.com/ads/banner-top.jpg",
                "https://exempt.news.com/story",
                FilterResourceType.IMAGE,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )

        // Must NOT block YouTube player JSON API just because uBO has a $replace= rule
        assertFalse(
            engine.evaluateRequest(
                "https://www.youtube.com/youtubei/v1/player?key=123",
                "https://www.youtube.com/watch?v=abc",
                FilterResourceType.XHR,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )

        // Redirect rule returns fuckadblock anti-adblock shim JS
        val fabDecision = engine.evaluateRequest(
            "https://site.com/js/fuckadblock.js",
            "https://site.com/",
            FilterResourceType.SCRIPT,
            adBlockEnabled = true,
            adultBlockEnabled = false
        )
        assertTrue(fabDecision.isBlocked)
        assertEquals(FilterRedirectKind.FUCKADBLOCK_SHIM, fabDecision.redirectKind)
    }

    @Test
    fun buildsCosmeticCssAndRespectsExceptionsAndGhide() {
        val engine = UBlockFilterEngine()
        engine.loadFilterLists(
            sequenceOf(
                "##.global-ad-banner",
                "news.com##.promo-box",
                "news.com#@#.global-ad-banner",
                "##+js(set, ytInitialPlayerResponse.adPlacements, undefined)",
                "clean.org##.bad:has-text(Sponsored)",
                "@@||clean.org^\$ghide"
            )
        )

        val newsCss = engine.buildCosmeticCssForPage("https://www.news.com/article")
        assertNotNull(newsCss)
        assertTrue(newsCss!!.contains(".promo-box"))
        assertFalse(newsCss.contains(".global-ad-banner"))

        val cleanCss = engine.buildCosmeticCssForPage("https://clean.org/")
        assertEquals(null, cleanCss)
    }

    @Test
    fun blocksAdultDomainsOnlyWhenAdultBlockEnabled() {
        val engine = UBlockFilterEngine()
        engine.loadAdultHosts(
            sequenceOf(
                "# StevenBlack test",
                "0.0.0.0 localhost",
                "0.0.0.0 example-adult-site.com",
                "127.0.0.1 sub.nsfw-host.net"
            )
        )

        assertFalse(
            engine.evaluateRequest(
                "https://www.example-adult-site.com/video",
                null,
                FilterResourceType.DOCUMENT,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )

        val blocked = engine.evaluateRequest(
            "https://www.example-adult-site.com/video",
            null,
            FilterResourceType.DOCUMENT,
            adBlockEnabled = false,
            adultBlockEnabled = true
        )
        assertEquals(FilterDecisionKind.BLOCK_ADULT, blocked.kind)
        assertTrue(engine.isAdultUrl("https://cdn.sub.nsfw-host.net/thumb.jpg"))
    }

    @Test
    fun loadsRealBundledAssetsAndBlocksCommonAdsAndAdultSites() {
        val assetsDir = listOf(
            File("src/main/assets/ublock"),
            File("feature-browser/src/main/assets/ublock")
        ).firstOrNull { it.isDirectory }
        if (assetsDir == null) return

        val engine = UBlockFilterEngine()
        val adFiles = listOf(
            "filters.min.txt.gzbin",
            "privacy.min.txt.gzbin",
            "quick-fixes.min.txt.gzbin",
            "badware.min.txt.gzbin",
            "unbreak.min.txt.gzbin",
            "easylist.txt.gzbin",
            "easyprivacy.txt.gzbin",
            "peterlowe.txt.gzbin"
        )
        val t0 = System.currentTimeMillis()
        engine.loadFilterLists(sequence {
            for (name in adFiles) {
                val f = File(assetsDir, name)
                if (!f.exists()) continue
                GZIPInputStream(f.inputStream()).bufferedReader().useLines { yieldAll(it) }
            }
        })
        val loadAdMs = System.currentTimeMillis() - t0

        val pornFile = File(assetsDir, "porn_hosts.txt.gzbin")
        if (pornFile.exists()) {
            GZIPInputStream(pornFile.inputStream()).bufferedReader().useLines {
                engine.loadAdultHosts(it)
            }
        }
        println("REAL_ASSETS loaded rules=${engine.totalRuleCount}, adult=${engine.adultHostCount}, timeMs=$loadAdMs")
        assertTrue(engine.totalRuleCount > 150_000)
        assertTrue(engine.adultHostCount > 50_000)

        // Ensure generic cosmetic selectors weren't truncated before .adsbygoogle / #div-gpt-ad
        val selectors = engine.buildCosmeticSelectorsForPage("https://example.com/")
        assertTrue("Expected >10000 cosmetic selectors, got ${selectors.size}", selectors.size > 10_000)
        assertFalse("Generic bait .adsbox must not be injected", ".adsbox" in selectors)

        // Verify wildcard TLD scriptlet & cosmetic matching for anti-adblock bypass on movies4u.*
        val movies4uScriptlets = engine.getScriptletsForPage("https://new11.movies4u.garden/")
        assertTrue(
            "Expected aopr(antiAdBlockerHandler) for new11.movies4u.garden, got $movies4uScriptlets",
            movies4uScriptlets.any { it.name == "aopr" && it.args.firstOrNull() == "antiAdBlockerHandler" }
        )
        assertTrue(
            "Expected nowoif for new11.movies4u.garden",
            movies4uScriptlets.any { it.name == "nowoif" }
        )
        val movies4uCosmetic = engine.getDomainCosmeticSelectors("https://new11.movies4u.garden/")
        assertTrue(
            "Expected .ads-btns cosmetic rule for new11.movies4u.garden",
            ".ads-btns" in movies4uCosmetic
        )

        // Verify adsbygoogle.js returns benign stub instead of empty 0-byte break
        val adsenseDecision = engine.evaluateRequest(
            "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            "https://new11.movies4u.garden/",
            FilterResourceType.SCRIPT,
            adBlockEnabled = true,
            adultBlockEnabled = false
        )
        assertEquals(FilterDecisionKind.BLOCK_AD, adsenseDecision.kind)
        assertEquals(FilterRedirectKind.ADSBYGOOGLE_SHIM, adsenseDecision.redirectKind)

        val mustBlockAds = listOf(
            Triple("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "https://example.com/", FilterResourceType.SCRIPT),
            Triple("https://googleads.g.doubleclick.net/pagead/id", "https://www.youtube.com/watch?v=123", FilterResourceType.XHR),
            Triple("https://www.google-analytics.com/analytics.js", "https://example.com/", FilterResourceType.SCRIPT),
            Triple("https://c.amazon-adsystem.com/aax2/apstag.js", "https://www.imdb.com/", FilterResourceType.SCRIPT),
            Triple("https://cdn.taboola.com/libtrc/impl.js", "https://example.com/", FilterResourceType.SCRIPT),
            Triple("https://widgets.outbrain.com/outbrain.js", "https://example.com/", FilterResourceType.SCRIPT),
            Triple("https://static.ads-twitter.com/uwt.js", "https://example.com/", FilterResourceType.SCRIPT),
            Triple("https://jsc.mgid.com/m/g/mgid.js", "https://animesite.to/", FilterResourceType.SCRIPT),
            Triple("https://www.popads.net/pop.js", "https://streaming.site/", FilterResourceType.OTHER),
            Triple("https://a.exoclick.com/ads.js", "https://streaming.site/", FilterResourceType.OTHER),
            Triple("https://news.com/ads/300x250.png", "https://news.com/", FilterResourceType.IMAGE),
            Triple("https://ad.doubleclick.net/tag?id=123", "https://example.com/", FilterResourceType.OTHER)
        )
        for ((url, page, rtype) in mustBlockAds) {
            val d = engine.evaluateRequest(
                requestUrl = url,
                pageUrl = page,
                resourceType = rtype,
                adBlockEnabled = true,
                adultBlockEnabled = false,
                isAmbiguousSubresource = (rtype == FilterResourceType.OTHER)
            )
            assertTrue("Expected BLOCK_AD for $url (got ${d.kind})", d.kind == FilterDecisionKind.BLOCK_AD)
        }

        // Ensure normal websites load cleanly!
        val normalPages = listOf(
            "https://www.google.com/",
            "https://www.google.com/search?q=hello",
            "https://example.com/",
            "https://en.wikipedia.org/wiki/Android",
            "https://github.com/trending",
            "https://www.youtube.com/",
            "https://www.reddit.com/",
            "https://www.amazon.com/"
        )
        for (url in normalPages) {
            for (rtype in listOf(
                FilterResourceType.DOCUMENT,
                FilterResourceType.SCRIPT,
                FilterResourceType.STYLESHEET,
                FilterResourceType.XHR,
                FilterResourceType.IMAGE
            )) {
                val d = engine.evaluateRequest(
                    requestUrl = url,
                    pageUrl = url,
                    resourceType = rtype,
                    adBlockEnabled = true,
                    adultBlockEnabled = true,
                    isAmbiguousSubresource = false
                )
                assertFalse("Expected ALLOW for normal $rtype $url, got ${d.kind} (${d.matchedRule})", d.isBlocked)
            }
        }

        // Adult sites must be blocked when adultBlockEnabled=true (regardless of adBlockEnabled)
        for (adultUrl in listOf("https://www.pornhub.com/", "https://xvideos.com/", "https://xnxx.com/")) {
            assertTrue("Expected adult block for $adultUrl", engine.isAdultUrl(adultUrl))
            val d = engine.evaluateRequest(
                requestUrl = adultUrl,
                pageUrl = null,
                resourceType = FilterResourceType.DOCUMENT,
                adBlockEnabled = true,
                adultBlockEnabled = true
            )
            assertEquals(FilterDecisionKind.BLOCK_ADULT, d.kind)
        }
    }

    @Test
    fun supportsBadfilterRedirectRuleImaShimAndProtectsAmbiguousVideoStreams() {
        val engine = UBlockFilterEngine()
        engine.loadFilterLists(
            sequenceOf(
                "||cdn.videohost.com^",
                "||cdn.videohost.com^\$badfilter",
                "/chunk-\$image",
                "||imasdk.googleapis.com/js/sdkloader/ima3.js\$script,redirect-rule=google-ima.js",
                "||ads.example.com/vast.xml\$xhr",
                "##.ad-banner",
                "##.real-ad-slot",
                "movies4u.*##^script:has-text(antiAdBlockerHandler)"
            )
        )

        // $badfilter must cancel the overblocking rule
        assertFalse(
            engine.evaluateRequest(
                "https://cdn.videohost.com/player/stream.mp4",
                "https://watch.example.com/",
                FilterResourceType.MEDIA,
                adBlockEnabled = true,
                adultBlockEnabled = false
            ).isBlocked
        )

        // Ambiguous subresource without extension/Sec-Fetch-Dest must not match $image rule
        assertFalse(
            engine.evaluateRequest(
                "https://stream.cdn.net/chunk-001",
                "https://watch.example.com/",
                FilterResourceType.OTHER,
                adBlockEnabled = true,
                adultBlockEnabled = false,
                isAmbiguousSubresource = true
            ).isBlocked
        )

        // Google IMA SDK blocked with functional IMA_SHIM so video players don't crash
        val ima = engine.evaluateRequest(
            "https://imasdk.googleapis.com/js/sdkloader/ima3.js",
            "https://watch.example.com/",
            FilterResourceType.SCRIPT,
            adBlockEnabled = true,
            adultBlockEnabled = false
        )
        assertTrue(ima.isBlocked)
        assertEquals(FilterRedirectKind.IMA_SHIM, ima.redirectKind)

        // VAST XHR returns valid empty VAST XML
        val vast = engine.evaluateRequest(
            "https://ads.example.com/vast.xml",
            "https://watch.example.com/",
            FilterResourceType.XHR,
            adBlockEnabled = true,
            adultBlockEnabled = false
        )
        assertTrue(vast.isBlocked)
        assertEquals(FilterRedirectKind.VAST_XML, vast.redirectKind)

        // Bait CSS selector .ad-banner must not be generically injected
        val selectors = engine.buildCosmeticSelectorsForPage("https://example.com/")
        assertFalse(".ad-banner" in selectors)
        assertTrue(".real-ad-slot" in selectors)

        // ##^script:has-text(...) parsed as remove-script-text scriptlet
        val scriptlets = engine.getScriptletsForPage("https://new11.movies4u.garden/")
        assertTrue(scriptlets.any { it.name == "remove-script-text" && it.args.firstOrNull() == "antiAdBlockerHandler" })
    }

    @Test
    fun blocksAdultMirrorsTldsAndListFormatsWithoutFalsePositives() {
        val engine = UBlockFilterEngine()
        engine.loadAdultHosts(
            sequenceOf(
                "! Comment",
                "custom-nsfw-site.org",
                "*.wild-adult.net",
                "||abp-adult.io^"
            )
        )

        val mustBlock = listOf(
            "https://custom-nsfw-site.org/",
            "https://sub.wild-adult.net/watch",
            "https://abp-adult.io/",
            "https://sample.xxx/",
            "https://portal.porn/videos",
            "https://xhamster43.desi/",
            "https://123av.com/en",
            "https://erome.com/a/123",
            "https://fansly.com/user"
        )
        for (u in mustBlock) {
            assertTrue("Expected adult block for $u", engine.isAdultUrl(u))
        }

        val mustAllow = listOf(
            "https://www.adultswim.com/",
            "https://www.essex.ac.uk/",
            "https://www.sussex.ac.uk/",
            "https://github.com/android"
        )
        for (u in mustAllow) {
            assertFalse("Expected safe allow for $u", engine.isAdultUrl(u))
        }
    }
}

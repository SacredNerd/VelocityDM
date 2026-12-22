package com.velocitydm.feature.browser

import java.util.Locale

enum class FilterResourceType {
    DOCUMENT,
    POPUP,
    SCRIPT,
    IMAGE,
    STYLESHEET,
    XHR,
    SUBDOCUMENT,
    MEDIA,
    FONT,
    OTHER
}

enum class FilterDecisionKind {
    ALLOW,
    BLOCK_AD,
    BLOCK_ADULT
}

enum class FilterRedirectKind(val mimeType: String, val bodyBytes: ByteArray) {
    NONE("text/plain", ByteArray(0)),
    JS("application/javascript", "/* ubo-noop */\n".toByteArray()),
    ADSBYGOOGLE_SHIM(
        "application/javascript",
        "(function(){var a=window.adsbygoogle=window.adsbygoogle||[];a.loaded=true;a.push=function(){try{var els=document.querySelectorAll('ins.adsbygoogle');for(var i=0;i<els.length;i++){if(!els[i].getAttribute('data-adsbygoogle-status'))els[i].setAttribute('data-adsbygoogle-status','done');}}catch(_){}return 0;};window.canRunAds=true;window.isAdBlockActive=false;window.ads_loaded=true;window.google_ad_status=1;})();\n".toByteArray()
    ),
    FUCKADBLOCK_SHIM(
        "application/javascript",
        "(function(){function N(){this._cb=[];}N.prototype={on:function(d,f){if(!d&&typeof f==='function'){try{f();}catch(_){}}return this;},onDetected:function(){return this;},onNotDetected:function(f){if(typeof f==='function'){try{f();}catch(_){}}return this;},check:function(){return false;},emitEvent:function(){return this;},clearEvent:function(){},setOption:function(){return this;}};var i=new N();window.FuckAdBlock=window.BlockAdBlock=window.SniffAdBlock=N;window.fuckAdBlock=window.blockAdBlock=window.sniffAdBlock=i;window.canRunAds=true;window.isAdBlockActive=false;window.adBlockEnabled=false;})();\n".toByteArray()
    ),
    GPT_SHIM(
        "application/javascript",
        "(function(){var g=window.googletag=window.googletag||{};g.apiReady=true;g.pubadsReady=true;g.cmd=g.cmd||[];var p={addEventListener:function(){return p;},removeEventListener:function(){return true;},setTargeting:function(){return p;},clearTargeting:function(){return p;},enableSingleRequest:function(){return p;},collapseEmptyDivs:function(){return p;},refresh:function(){},disableInitialLoad:function(){},getSlots:function(){return[];},setPrivacySettings:function(){return p;},setCentering:function(){}};var s={addService:function(){return s;},setTargeting:function(){return s;},defineSizeMapping:function(){return s;},getSlotElementId:function(){return '';}};g.pubads=function(){return p;};g.companionAds=function(){return{setRefreshUnfilledSlots:function(){}};};g.defineSlot=function(){return s;};g.defineOutOfPageSlot=function(){return s;};g.destroySlots=function(){return true;};g.enableServices=function(){};g.display=function(){};g.sizeMapping=function(){return{addSize:function(){return this;},build:function(){return[];}};};var q=g.cmd;g.cmd={push:function(f){if(typeof f==='function'){try{f();}catch(_){}}}};if(Array.isArray(q)){for(var i=0;i<q.length;i++){g.cmd.push(q[i]);}}})();\n".toByteArray()
    ),
    IMA_SHIM(
        "application/javascript",
        "(function(){var g=window.google=window.google||{};if(g.ima)return;var Evt=function(t,d){this.type=t;this.data=d||{};};Evt.prototype={getAd:function(){return null;},getAdData:function(){return{};},getError:function(){return{getMessage:function(){return '';},getErrorCode:function(){return 0;}};},getAdsManager:function(){return new Mgr();},getUserRequestContext:function(){return{};}};function Mgr(){}Mgr.prototype={init:function(){},start:function(){},resize:function(){},destroy:function(){},pause:function(){},resume:function(){},stop:function(){},setVolume:function(){},getVolume:function(){return 1;},getRemainingTime:function(){return 0;},getCuePoints:function(){return[];},addEventListener:function(t,cb){if(t==='allAdsCompleted'||t==='contentResumeRequested'){try{setTimeout(function(){cb(new Evt(t));},0);}catch(_){}}},removeEventListener:function(){}};function Loader(){}Loader.prototype={addEventListener:function(t,cb){if(t==='adsManagerLoaded'){this._loadedCb=cb;}},removeEventListener:function(){},contentComplete:function(){},destroy:function(){},getSettings:function(){return settings;},requestAds:function(req){var cb=this._loadedCb;if(typeof cb==='function'){setTimeout(function(){cb(new Evt('adsManagerLoaded'));},0);}}};var settings={setVpaidMode:function(){},setLocale:function(){},setDisableCustomPlaybackForIOS10Plus:function(){},setAutoPlayAdBreaks:function(){},setPlayerType:function(){},setPlayerVersion:function(){}};function Cont(){}Cont.prototype={initialize:function(){},destroy:function(){}};function Req(){this.adTagUrl='';}g.ima={AdDisplayContainer:Cont,AdsLoader:Loader,AdsRequest:Req,AdsRenderingSettings:function(){},AdsManagerLoadedEvent:{Type:{ADS_MANAGER_LOADED:'adsManagerLoaded'}},AdErrorEvent:{Type:{AD_ERROR:'adError'}},AdEvent:{Type:{ALL_ADS_COMPLETED:'allAdsCompleted',CONTENT_PAUSE_REQUESTED:'contentPauseRequested',CONTENT_RESUME_REQUESTED:'contentResumeRequested',COMPLETE:'complete',LOADED:'loaded',STARTED:'started'}},ImaSdkSettings:{VpaidMode:{DISABLED:0,ENABLED:1,INSECURE:2}},ViewMode:{NORMAL:'normal',FULLSCREEN:'fullscreen'},settings:settings,VERSION:'3.0.0'};})();\n".toByteArray()
    ),
    ANALYTICS_SHIM(
        "application/javascript",
        "(function(){var n=function(){var a=arguments;var l=a.length?a[a.length-1]:null;if(typeof l==='function'){try{l();}catch(_){}}else if(l&&typeof l==='object'&&typeof l.hitCallback==='function'){try{l.hitCallback();}catch(_){}}};window.ga=window.ga||n;window.ga.l=Date.now();window.ga.q=window.ga.q||[];window.dataLayer=window.dataLayer||[];window.gtag=window.gtag||function(){window.dataLayer.push(arguments);};})();\n".toByteArray()
    ),
    VAST_XML("application/xml", "<VAST version=\"3.0\"></VAST>\n".toByteArray()),
    JSON_EMPTY("application/json", "{}\n".toByteArray()),
    CSS("text/css", "/* ubo-noop */\n".toByteArray()),
    HTML("text/html", "<!doctype html><html><body></body></html>".toByteArray()),
    GIF_1X1(
        "image/gif",
        byteArrayOf(
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
            0x80.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0x21, 0xF9.toByte(), 0x04, 0x01,
            0x00, 0x00, 0x00, 0x00, 0x2C, 0x00, 0x00, 0x00, 0x00, 0x01,
            0x00, 0x01, 0x00, 0x00, 0x02, 0x02, 0x44, 0x01, 0x00, 0x3B
        )
    )
}

data class ScriptletCall(
    val name: String,
    val args: List<String>
)

data class FilterDecision(
    val kind: FilterDecisionKind,
    val redirectKind: FilterRedirectKind = FilterRedirectKind.NONE,
    val matchedRule: String? = null
) {
    val isBlocked: Boolean
        get() = kind == FilterDecisionKind.BLOCK_AD || kind == FilterDecisionKind.BLOCK_ADULT
}

internal enum class PartyMode {
    ANY,
    THIRD_PARTY,
    FIRST_PARTY
}

internal data class NetworkFilterRule(
    val isException: Boolean,
    val isImportant: Boolean = false,
    val anchorHost: String?,
    val startAnchored: Boolean,
    val endAnchored: Boolean,
    val pattern: String,
    val partyMode: PartyMode,
    val includedTypesMask: Int,
    val excludedTypesMask: Int,
    val includedDomains: Set<String>?,
    val excludedDomains: Set<String>?,
    val includedToDomains: Set<String>?,
    val excludedToDomains: Set<String>?,
    val denyAllowDomains: Set<String>?,
    val redirectKind: FilterRedirectKind
)

internal class FilterSnapshot(
    val hostBlockAny: Set<String>,
    val hostBlockThirdParty: Set<String>,
    val hostExceptionAny: Set<String>,
    val hostExceptionThirdParty: Set<String>,
    val hostGenericHide: Set<String>,
    val anchoredBlockingByHost: Map<String, List<NetworkFilterRule>>,
    val anchoredExceptionsByHost: Map<String, List<NetworkFilterRule>>,
    val blockingByToken: Map<String, List<NetworkFilterRule>>,
    val exceptionsByToken: Map<String, List<NetworkFilterRule>>,
    val shortBlockingRules: List<NetworkFilterRule>,
    val shortExceptionRules: List<NetworkFilterRule>,
    val genericCosmeticSelectors: List<String>,
    val domainCosmeticInclude: Map<String, List<String>>,
    val domainCosmeticExclude: Map<String, Set<String>>,
    val genericScriptlets: List<ScriptletCall>,
    val domainScriptletsInclude: Map<String, List<ScriptletCall>>,
    val domainScriptletsExclude: Map<String, Set<ScriptletCall>>,
    val totalRuleCount: Int
)

/**
 * Pure-Kotlin static network + cosmetic + scriptlet filtering engine compatible with
 * uBlock Origin (`uAssets`), EasyList, EasyPrivacy, Peter Lowe, and hosts blocklists.
 */
class UBlockFilterEngine {

    @Volatile
    private var snapshot: FilterSnapshot = EMPTY_SNAPSHOT

    @Volatile
    private var adultHosts: Set<String> = emptySet()

    val totalRuleCount: Int
        get() = snapshot.totalRuleCount

    val adultHostCount: Int
        get() = adultHosts.size

    val genericCosmeticSelectorsSnapshot: List<String>
        get() = snapshot.genericCosmeticSelectors

    fun loadFilterLists(ruleLines: Sequence<String>) {
        val builder = FilterBuilder()
        builder.parseLines(ruleLines)
        snapshot = builder.build()
    }

    fun loadAdultHosts(lines: Sequence<String>) {
        val parsed = HashSet<String>(16384)
        for (rawLine in lines) {
            val host = parseAdultEntry(rawLine) ?: continue
            parsed.add(host)
        }
        adultHosts = parsed
    }

    fun clearAdultHosts() {
        adultHosts = emptySet()
    }

    fun isAdultUrl(url: String): Boolean {
        val trimmed = url.trim()
        val host = extractHost(trimmed) ?: return false
        if (matchesAdultHeuristic(host, trimmed)) return true
        val hosts = adultHosts
        if (hosts.isEmpty()) return false
        return matchesHostSet(host, hosts)
    }

    fun evaluateRequest(
        requestUrl: String,
        pageUrl: String?,
        resourceType: FilterResourceType,
        adBlockEnabled: Boolean,
        adultBlockEnabled: Boolean,
        isAmbiguousSubresource: Boolean = false
    ): FilterDecision {
        val trimmed = requestUrl.trim()
        val scheme = extractScheme(trimmed) ?: return FilterDecision(FilterDecisionKind.ALLOW)
        if (scheme != "http" && scheme != "https" && scheme != "ws" && scheme != "wss") {
            return FilterDecision(FilterDecisionKind.ALLOW)
        }
        val reqHost = extractHost(trimmed) ?: return FilterDecision(FilterDecisionKind.ALLOW)

        if (adultBlockEnabled && (matchesHostSet(reqHost, adultHosts) || matchesAdultHeuristic(reqHost, trimmed))) {
            return FilterDecision(FilterDecisionKind.BLOCK_ADULT, matchedRule = "adult:$reqHost")
        }

        if (!adBlockEnabled) {
            return FilterDecision(FilterDecisionKind.ALLOW)
        }

        val snap = snapshot
        if (snap.totalRuleCount == 0) {
            return FilterDecision(FilterDecisionKind.ALLOW)
        }

        val pageHost = pageUrl?.let(::extractHost)
        val isThirdParty = if (pageHost != null) {
            isThirdPartyHost(reqHost, pageHost)
        } else {
            false
        }
        val reqUrlLower = trimmed.lowercase(Locale.ROOT)
        val typeBit = if (isAmbiguousSubresource && resourceType == FilterResourceType.OTHER) {
            AMBIGUOUS_SUBRESOURCE_MASK
        } else {
            1 shl resourceType.ordinal
        }

        // 1. Bare host exceptions
        if (matchesHostSet(reqHost, snap.hostExceptionAny)) {
            return FilterDecision(FilterDecisionKind.ALLOW)
        }
        if (isThirdParty && matchesHostSet(reqHost, snap.hostExceptionThirdParty)) {
            return FilterDecision(FilterDecisionKind.ALLOW)
        }

        // 2. Pattern / option exceptions (anchored + token-indexed + short)
        val matchedException = matchesRuleIndex(
            urlLower = reqUrlLower,
            reqHost = reqHost,
            pageHost = pageHost,
            isThirdParty = isThirdParty,
            typeBit = typeBit,
            resourceType = resourceType,
            anchoredMap = snap.anchoredExceptionsByHost,
            tokenMap = snap.exceptionsByToken,
            shortRules = snap.shortExceptionRules
        )

        // 3. Bare host blocks
        if (matchedException == null) {
            if (resourceType != FilterResourceType.DOCUMENT) {
                if (matchesHostSet(reqHost, snap.hostBlockAny)) {
                    return FilterDecision(
                        kind = FilterDecisionKind.BLOCK_AD,
                        redirectKind = defaultRedirectForRequest(reqUrlLower, resourceType),
                        matchedRule = "host:$reqHost"
                    )
                }
                if (isThirdParty && matchesHostSet(reqHost, snap.hostBlockThirdParty)) {
                    return FilterDecision(
                        kind = FilterDecisionKind.BLOCK_AD,
                        redirectKind = defaultRedirectForRequest(reqUrlLower, resourceType),
                        matchedRule = "host3p:$reqHost"
                    )
                }
            } else {
                if (isThirdParty && (matchesHostSet(reqHost, snap.hostBlockAny) || matchesHostSet(reqHost, snap.hostBlockThirdParty))) {
                    return FilterDecision(
                        kind = FilterDecisionKind.BLOCK_AD,
                        redirectKind = FilterRedirectKind.HTML,
                        matchedRule = "nav:$reqHost"
                    )
                }
            }
        }

        // 4. Anchored + token-indexed + short network rules
        val matched = matchesRuleIndex(
            urlLower = reqUrlLower,
            reqHost = reqHost,
            pageHost = pageHost,
            isThirdParty = isThirdParty,
            typeBit = typeBit,
            resourceType = resourceType,
            anchoredMap = snap.anchoredBlockingByHost,
            tokenMap = snap.blockingByToken,
            shortRules = snap.shortBlockingRules
        )
        if (matchedException != null && (matched == null || !matched.isImportant || matchedException.isImportant)) {
            return FilterDecision(FilterDecisionKind.ALLOW)
        }
        if (matched != null) {
            val defaultRedirect = defaultRedirectForRequest(reqUrlLower, resourceType)
            val redirect = when {
                defaultRedirect == FilterRedirectKind.ADSBYGOOGLE_SHIM ||
                    defaultRedirect == FilterRedirectKind.FUCKADBLOCK_SHIM ||
                    defaultRedirect == FilterRedirectKind.GPT_SHIM ||
                    defaultRedirect == FilterRedirectKind.IMA_SHIM -> defaultRedirect
                matched.redirectKind != FilterRedirectKind.NONE -> matched.redirectKind
                else -> defaultRedirect
            }
            return FilterDecision(
                kind = FilterDecisionKind.BLOCK_AD,
                redirectKind = redirect,
                matchedRule = matched.pattern
            )
        }

        return FilterDecision(FilterDecisionKind.ALLOW)
    }

    /**
     * Checks whether a popup / navigation click should be blocked as an ad/popup redirect.
     */
    fun shouldBlockPopupNavigation(targetUrl: String, currentPageUrl: String?): Boolean {
        val trimmed = targetUrl.trim()
        val targetHost = extractHost(trimmed) ?: return false
        val pageHost = currentPageUrl?.let(::extractHost)
        val isThirdParty = pageHost != null && isThirdPartyHost(targetHost, pageHost)

        val snap = snapshot
        if (matchesHostSet(targetHost, snap.hostExceptionAny)) return false
        if (isThirdParty && matchesHostSet(targetHost, snap.hostExceptionThirdParty)) return false

        val lower = trimmed.lowercase(Locale.ROOT)
        val popupMask = (1 shl FilterResourceType.POPUP.ordinal) or (1 shl FilterResourceType.DOCUMENT.ordinal)

        if (matchesRuleIndex(
                urlLower = lower,
                reqHost = targetHost,
                pageHost = pageHost,
                isThirdParty = isThirdParty,
                typeBit = popupMask,
                resourceType = FilterResourceType.POPUP,
                anchoredMap = snap.anchoredExceptionsByHost,
                tokenMap = snap.exceptionsByToken,
                shortRules = snap.shortExceptionRules
            ) != null
        ) {
            return false
        }

        if (isThirdParty && (matchesHostSet(targetHost, snap.hostBlockAny) || matchesHostSet(targetHost, snap.hostBlockThirdParty))) {
            return true
        }

        return matchesRuleIndex(
            urlLower = lower,
            reqHost = targetHost,
            pageHost = pageHost,
            isThirdParty = isThirdParty,
            typeBit = popupMask,
            resourceType = FilterResourceType.POPUP,
            anchoredMap = snap.anchoredBlockingByHost,
            tokenMap = snap.blockingByToken,
            shortRules = snap.shortBlockingRules
        ) != null
    }

    fun isGenericCosmeticHidden(pageUrl: String?): Boolean {
        val pageHost = pageUrl?.let(::extractHost) ?: return false
        return matchesDomainConstraint(pageHost, snapshot.hostGenericHide)
    }

    fun getDomainCosmeticSelectors(pageUrl: String?): List<String> {
        val snap = snapshot
        val pageHost = pageUrl?.let(::extractHost) ?: return emptyList()
        val excluded = collectExcludedCosmetic(pageHost, snap.domainCosmeticExclude)
        val out = ArrayList<String>(16)
        walkHostLabelsAndWildcards(pageHost) { label ->
            snap.domainCosmeticInclude[label]?.forEach { sel ->
                if (sel !in excluded) out.add(sel)
            }
        }
        return out
    }

    fun getExcludedGenericCosmeticSelectors(pageUrl: String?): Set<String> {
        val pageHost = pageUrl?.let(::extractHost) ?: return emptySet()
        return collectExcludedCosmetic(pageHost, snapshot.domainCosmeticExclude)
    }

    fun buildCosmeticSelectorsForPage(pageUrl: String?): List<String> {
        val snap = snapshot
        val pageHost = pageUrl?.let(::extractHost)
        val genericHidden = pageHost != null && matchesDomainConstraint(pageHost, snap.hostGenericHide)
        val excluded = if (pageHost != null) {
            collectExcludedCosmetic(pageHost, snap.domainCosmeticExclude)
        } else {
            emptySet()
        }

        val selectors = ArrayList<String>(512)
        if (pageHost != null) {
            walkHostLabelsAndWildcards(pageHost) { label ->
                snap.domainCosmeticInclude[label]?.forEach { sel ->
                    if (sel !in excluded) selectors.add(sel)
                }
            }
        }
        if (!genericHidden) {
            for (sel in snap.genericCosmeticSelectors) {
                if (sel !in excluded) selectors.add(sel)
            }
        }
        return selectors
    }

    fun getScriptletsForPage(pageUrl: String?): List<ScriptletCall> {
        val snap = snapshot
        val pageHost = pageUrl?.let(::extractHost)
        val excluded = if (pageHost != null) {
            val acc = HashSet<ScriptletCall>()
            walkHostLabelsAndWildcards(pageHost) { label ->
                snap.domainScriptletsExclude[label]?.let { acc.addAll(it) }
            }
            acc
        } else {
            emptySet()
        }

        val out = ArrayList<ScriptletCall>(12)
        val seen = HashSet<ScriptletCall>()
        if (pageHost != null) {
            walkHostLabelsAndWildcards(pageHost) { label ->
                snap.domainScriptletsInclude[label]?.forEach { call ->
                    if (call !in excluded && seen.add(call)) {
                        out.add(call)
                    }
                }
            }
        }
        for (call in snap.genericScriptlets) {
            if (call !in excluded && seen.add(call)) {
                out.add(call)
            }
        }
        return out
    }

    fun buildCosmeticCssForPage(pageUrl: String?): String? {
        val selectors = buildCosmeticSelectorsForPage(pageUrl)
        if (selectors.isEmpty()) return null

        val sb = StringBuilder(selectors.size * 28)
        var i = 0
        val chunkSize = 40
        while (i < selectors.size) {
            val end = minOf(i + chunkSize, selectors.size)
            for (j in i until end) {
                if (j > i) sb.append(',')
                sb.append(selectors[j])
            }
            sb.append("{display:none!important;visibility:hidden!important;}\n")
            i = end
        }
        return sb.toString()
    }

    private fun collectExcludedCosmetic(
        pageHost: String,
        excludeMap: Map<String, Set<String>>
    ): Set<String> {
        if (excludeMap.isEmpty()) return emptySet()
        val acc = HashSet<String>()
        walkHostLabelsAndWildcards(pageHost) { label ->
            excludeMap[label]?.let { acc.addAll(it) }
        }
        return acc
    }

    private fun matchesRuleIndex(
        urlLower: String,
        reqHost: String,
        pageHost: String?,
        isThirdParty: Boolean,
        typeBit: Int,
        resourceType: FilterResourceType,
        anchoredMap: Map<String, List<NetworkFilterRule>>,
        tokenMap: Map<String, List<NetworkFilterRule>>,
        shortRules: List<NetworkFilterRule>
    ): NetworkFilterRule? {
        if (anchoredMap.isNotEmpty()) {
            var matched: NetworkFilterRule? = null
            walkHostLabels(reqHost) { label ->
                if (matched == null) {
                    val bucket = anchoredMap[label]
                    if (bucket != null) {
                        for (rule in bucket) {
                            if (ruleMatches(rule, urlLower, reqHost, pageHost, isThirdParty, typeBit, resourceType)) {
                                matched = rule
                                break
                            }
                        }
                    }
                }
            }
            if (matched != null) return matched
        }

        if (tokenMap.isNotEmpty()) {
            val len = urlLower.length
            var idx = 0
            while (idx < len) {
                while (idx < len && !isTokenChar(urlLower[idx])) idx++
                val start = idx
                while (idx < len && isTokenChar(urlLower[idx])) idx++
                if (idx - start >= 4) {
                    val token = urlLower.substring(start, idx)
                    val bucket = tokenMap[token]
                    if (bucket != null) {
                        for (rule in bucket) {
                            if (ruleMatches(rule, urlLower, reqHost, pageHost, isThirdParty, typeBit, resourceType)) {
                                return rule
                            }
                        }
                    }
                }
            }
        }

        for (rule in shortRules) {
            if (ruleMatches(rule, urlLower, reqHost, pageHost, isThirdParty, typeBit, resourceType)) {
                return rule
            }
        }
        return null
    }

    private fun ruleMatches(
        rule: NetworkFilterRule,
        urlLower: String,
        reqHost: String,
        pageHost: String?,
        isThirdParty: Boolean,
        typeBit: Int,
        resourceType: FilterResourceType
    ): Boolean {
        when (rule.partyMode) {
            PartyMode.THIRD_PARTY -> if (!isThirdParty) return false
            PartyMode.FIRST_PARTY -> if (isThirdParty) return false
            PartyMode.ANY -> Unit
        }

        if (rule.includedTypesMask != 0) {
            if ((rule.includedTypesMask and typeBit) == 0) return false
        } else if (resourceType == FilterResourceType.DOCUMENT) {
            return false
        }
        if ((typeBit and rule.excludedTypesMask.inv()) == 0) return false

        val incDomains = rule.includedDomains
        if (incDomains != null) {
            if (pageHost == null || !matchesDomainConstraint(pageHost, incDomains)) return false
        }
        val excDomains = rule.excludedDomains
        if (excDomains != null && pageHost != null && matchesDomainConstraint(pageHost, excDomains)) {
            return false
        }

        val incTo = rule.includedToDomains
        if (incTo != null && !matchesDomainConstraint(reqHost, incTo)) {
            return false
        }
        val excTo = rule.excludedToDomains
        if (excTo != null && matchesDomainConstraint(reqHost, excTo)) {
            return false
        }
        val denyAllow = rule.denyAllowDomains
        if (denyAllow != null && matchesDomainConstraint(reqHost, denyAllow)) {
            return false
        }

        if (rule.anchorHost != null) {
            if (!hostIsOrSubdomainOf(reqHost, rule.anchorHost)) return false
            val hostPos = urlLower.indexOf(rule.anchorHost)
            if (hostPos < 0) return false
            val startPos = hostPos + rule.anchorHost.length
            return if (rule.pattern.isEmpty()) {
                startPos >= urlLower.length || isSeparator(urlLower[startPos])
            } else {
                matchPatternAt(urlLower, startPos, rule.pattern, requireStartMatch = true, requireEndMatch = rule.endAnchored)
            }
        }

        if (rule.startAnchored) {
            return matchPatternAt(urlLower, 0, rule.pattern, requireStartMatch = true, requireEndMatch = rule.endAnchored)
        }

        return matchPatternAnywhere(urlLower, rule.pattern, requireEndMatch = rule.endAnchored)
    }

    private fun defaultRedirectForRequest(urlLower: String, type: FilterResourceType): FilterRedirectKind {
        if (type == FilterResourceType.SCRIPT || urlLower.contains(".js")) {
            return when {
                urlLower.contains("adsbygoogle") -> FilterRedirectKind.ADSBYGOOGLE_SHIM
                urlLower.contains("fuckadblock") || urlLower.contains("blockadblock") -> FilterRedirectKind.FUCKADBLOCK_SHIM
                urlLower.contains("/gpt.js") || urlLower.contains("pubads_impl") -> FilterRedirectKind.GPT_SHIM
                urlLower.contains("imasdk.googleapis.com") || urlLower.contains("/ima3.js") -> FilterRedirectKind.IMA_SHIM
                urlLower.contains("google-analytics.com") || urlLower.contains("googletagmanager.com") -> FilterRedirectKind.ANALYTICS_SHIM
                else -> FilterRedirectKind.JS
            }
        }
        return when (type) {
            FilterResourceType.STYLESHEET -> FilterRedirectKind.CSS
            FilterResourceType.IMAGE -> FilterRedirectKind.GIF_1X1
            FilterResourceType.DOCUMENT, FilterResourceType.SUBDOCUMENT, FilterResourceType.POPUP -> FilterRedirectKind.HTML
            FilterResourceType.XHR -> when {
                urlLower.contains("vast") || urlLower.contains("vmap") || urlLower.endsWith(".xml") -> FilterRedirectKind.VAST_XML
                else -> FilterRedirectKind.JSON_EMPTY
            }
            else -> FilterRedirectKind.NONE
        }
    }

    private class FilterBuilder {
        val hostBlockAny = HashSet<String>(32768)
        val hostBlockThirdParty = HashSet<String>(8192)
        val hostExceptionAny = HashSet<String>(2048)
        val hostExceptionThirdParty = HashSet<String>(1024)
        val hostGenericHide = HashSet<String>(1024)

        val anchoredBlockingByHost = HashMap<String, MutableList<NetworkFilterRule>>(4096)
        val anchoredExceptionsByHost = HashMap<String, MutableList<NetworkFilterRule>>(1024)
        val blockingByToken = HashMap<String, MutableList<NetworkFilterRule>>(4096)
        val exceptionsByToken = HashMap<String, MutableList<NetworkFilterRule>>(512)
        val shortBlockingRules = ArrayList<NetworkFilterRule>()
        val shortExceptionRules = ArrayList<NetworkFilterRule>()

        val genericCosmeticSelectors = LinkedHashSet<String>(16384)
        val domainCosmeticInclude = HashMap<String, MutableList<String>>(4096)
        val domainCosmeticExclude = HashMap<String, MutableSet<String>>(512)

        val genericScriptlets = ArrayList<ScriptletCall>(16)
        val domainScriptletsInclude = HashMap<String, MutableList<ScriptletCall>>(2048)
        val domainScriptletsExclude = HashMap<String, MutableSet<ScriptletCall>>(256)

        val badFilterSignatures = HashSet<String>(512)
        val pendingRules = ArrayList<NetworkFilterRule>(16384)
        var totalRuleCount = 0

        fun parseLines(lines: Sequence<String>) {
            val ifStack = ArrayDeque<Boolean>()
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty()) continue

                if (line.startsWith("!#if ")) {
                    val cond = line.removePrefix("!#if ").trim()
                    val parentActive = ifStack.lastOrNull() ?: true
                    ifStack.addLast(parentActive && evaluatePreprocCondition(cond))
                    continue
                }
                if (line.startsWith("!#else")) {
                    if (ifStack.isNotEmpty()) {
                        val cur = ifStack.removeLast()
                        val parentActive = ifStack.lastOrNull() ?: true
                        ifStack.addLast(parentActive && !cur)
                    }
                    continue
                }
                if (line.startsWith("!#endif")) {
                    if (ifStack.isNotEmpty()) ifStack.removeLast()
                    continue
                }
                if (ifStack.lastOrNull() == false) continue

                if (line.startsWith("!") || line.startsWith("[")) continue

                val hostEntry = parseHostEntry(line)
                if (hostEntry != null) {
                    hostBlockAny.add(hostEntry)
                    totalRuleCount++
                    continue
                }

                if (tryParseCosmeticOrScriptlet(line)) {
                    continue
                }

                parseNetworkRule(line)
            }
        }

        private fun evaluatePreprocCondition(cond: String): Boolean {
            val clean = cond.trim().removePrefix("(").removeSuffix(")").trim()
            if (clean.contains("||")) {
                return clean.split("||").any { evaluatePreprocCondition(it) }
            }
            if (clean.contains("&&")) {
                return clean.split("&&").all { evaluatePreprocCondition(it) }
            }
            val negated = clean.startsWith("!")
            val token = if (negated) clean.substring(1).trim() else clean
            val flag = when (token) {
                "env_chromium", "env_mobile", "ext_ublock", "cap_user_stylesheet" -> true
                "cap_html_filtering", "cap_ipaddress", "env_firefox", "env_safari",
                "env_edge", "env_mv3", "ext_ubol", "ext_devbuild", "adguard" -> false
                else -> false
            }
            return if (negated) !flag else flag
        }

        private fun tryParseCosmeticOrScriptlet(line: String): Boolean {
            val excIdx = line.indexOf("#@#")
            val hideIdx = line.indexOf("##")
            val procIdx = line.indexOf("#?#")
            val styleIdx = line.indexOf("#$#")

            if (procIdx >= 0 || styleIdx >= 0) return true
            if (excIdx < 0 && hideIdx < 0) return false

            val isException = excIdx >= 0 && (hideIdx < 0 || excIdx < hideIdx)
            val sepIdx = if (isException) excIdx else hideIdx
            val sepLen = if (isException) 3 else 2

            val domainPart = line.substring(0, sepIdx)
            val body = line.substring(sepIdx + sepLen).trim()
            if (body.isEmpty()) return true
            if (body.startsWith("^") && !body.startsWith("^script:has-text(")) return true

            // Scriptlet: ##+js(...) or #@#+js(...)
            if (body.startsWith("+js(") && body.endsWith(")")) {
                val inner = body.substring(4, body.length - 1).trim()
                val call = parseScriptletCall(inner) ?: return true
                if (domainPart.isEmpty()) {
                    if (!isException) {
                        genericScriptlets.add(call)
                        totalRuleCount++
                    }
                    return true
                }
                for (rawDom in domainPart.split(',')) {
                    val dom = rawDom.trim().lowercase(Locale.ROOT)
                    if (dom.isEmpty() || dom.startsWith("/")) continue
                    if (dom.startsWith("~")) {
                        val clean = dom.substring(1)
                        if (clean.isNotEmpty()) {
                            domainScriptletsExclude.getOrPut(clean) { HashSet(2) }.add(call)
                        }
                    } else if (isException) {
                        domainScriptletsExclude.getOrPut(dom) { HashSet(2) }.add(call)
                        totalRuleCount++
                    } else {
                        domainScriptletsInclude.getOrPut(dom) { ArrayList(2) }.add(call)
                        totalRuleCount++
                    }
                }
                return true
            }

            // HTML inline script filter: ##^script:has-text(token)
            if (body.startsWith("^script:has-text(") && body.endsWith(")")) {
                val needle = body.substring("^script:has-text(".length, body.length - 1).trim()
                if (needle.isNotEmpty() && !isException && domainPart.isNotEmpty()) {
                    val call = ScriptletCall(name = "remove-script-text", args = listOf(needle))
                    for (rawDom in domainPart.split(',')) {
                        val dom = rawDom.trim().lowercase(Locale.ROOT)
                        if (dom.isEmpty() || dom.startsWith("/") || dom.startsWith("~")) continue
                        domainScriptletsInclude.getOrPut(dom) { ArrayList(2) }.add(call)
                        totalRuleCount++
                    }
                }
                return true
            }

            if (!isSafeCssSelector(body)) return true

            if (domainPart.isEmpty()) {
                if (!isException && body !in GENERIC_BAIT_SELECTORS) {
                    if (genericCosmeticSelectors.add(body)) {
                        totalRuleCount++
                    }
                }
                return true
            }

            val domains = domainPart.split(',')
            for (rawDom in domains) {
                val dom = rawDom.trim().lowercase(Locale.ROOT)
                if (dom.isEmpty() || dom.startsWith("/")) continue
                if (dom.startsWith("~")) {
                    val clean = dom.substring(1)
                    if (clean.isNotEmpty()) {
                        domainCosmeticExclude.getOrPut(clean) { HashSet(4) }.add(body)
                    }
                } else if (isException) {
                    domainCosmeticExclude.getOrPut(dom) { HashSet(4) }.add(body)
                    totalRuleCount++
                } else {
                    domainCosmeticInclude.getOrPut(dom) { ArrayList(4) }.add(body)
                    totalRuleCount++
                }
            }
            return true
        }

        private fun parseNetworkRule(rawLine: String) {
            if (rawLine.startsWith("#")) return
            var line = rawLine
            val isException = line.startsWith("@@")
            if (isException) {
                line = line.substring(2)
            }
            if (line.isEmpty()) return

            var patternPart = line
            var optionsPart: String? = null
            val lastDollar = line.lastIndexOf('$')
            if (lastDollar > 0 && !(line.startsWith("/") && lastDollar < line.lastIndexOf('/'))) {
                val candidateOpts = line.substring(lastDollar + 1)
                if (candidateOpts.isNotEmpty() && !candidateOpts.contains("/")) {
                    patternPart = line.substring(0, lastDollar)
                    optionsPart = candidateOpts
                } else if (candidateOpts.contains("domain=") || candidateOpts.contains("replace=") ||
                    candidateOpts.contains("redirect=") || candidateOpts.contains("from=") ||
                    candidateOpts.contains("to=") || candidateOpts.contains("denyallow=")
                ) {
                    patternPart = line.substring(0, lastDollar)
                    optionsPart = candidateOpts
                }
            }

            if (patternPart.isEmpty()) return
            if (patternPart.startsWith("/") && patternPart.endsWith("/") && patternPart.length > 2) return

            var partyMode = PartyMode.ANY
            var includedMask = 0
            var excludedMask = 0
            var incDomains: HashSet<String>? = null
            var excDomains: HashSet<String>? = null
            var incToDomains: HashSet<String>? = null
            var excToDomains: HashSet<String>? = null
            var denyAllowDomains: HashSet<String>? = null
            var redirectKind = FilterRedirectKind.NONE
            var isGenericHide = false
            var isBadFilter = false
            var isImportant = false

            if (!optionsPart.isNullOrBlank()) {
                val tokens = optionsPart.split(',')
                for (rawOpt in tokens) {
                    val opt = rawOpt.trim().lowercase(Locale.ROOT)
                    if (opt.isEmpty()) continue
                    when {
                        opt == "badfilter" -> isBadFilter = true
                        opt.startsWith("replace=") || opt.startsWith("csp=") ||
                            opt.startsWith("removeparam=") || opt.startsWith("header=") ||
                            opt.startsWith("permissions=") || opt.startsWith("uritransform=") ||
                            opt.startsWith("urlskip=") -> return
                        opt == "ghide" || opt == "generichide" || opt == "ehide" || opt == "elemhide" -> {
                            isGenericHide = true
                        }
                        opt == "important" -> isImportant = true
                        opt == "shide" || opt == "specifichide" || opt == "match-case" ||
                            opt == "strict1p" || opt == "cname" -> Unit
                        opt == "3p" || opt == "third-party" -> partyMode = PartyMode.THIRD_PARTY
                        opt == "1p" || opt == "first-party" || opt == "~3p" || opt == "~third-party" -> partyMode = PartyMode.FIRST_PARTY
                        opt == "all" -> {
                            includedMask = includedMask or (1 shl FilterResourceType.DOCUMENT.ordinal) or
                                (1 shl FilterResourceType.POPUP.ordinal) or (1 shl FilterResourceType.SUBDOCUMENT.ordinal) or
                                (1 shl FilterResourceType.SCRIPT.ordinal) or (1 shl FilterResourceType.IMAGE.ordinal) or
                                (1 shl FilterResourceType.STYLESHEET.ordinal) or (1 shl FilterResourceType.XHR.ordinal) or
                                (1 shl FilterResourceType.MEDIA.ordinal) or (1 shl FilterResourceType.FONT.ordinal) or
                                (1 shl FilterResourceType.OTHER.ordinal)
                        }
                        opt == "script" -> includedMask = includedMask or (1 shl FilterResourceType.SCRIPT.ordinal)
                        opt == "~script" -> excludedMask = excludedMask or (1 shl FilterResourceType.SCRIPT.ordinal)
                        opt == "image" -> includedMask = includedMask or (1 shl FilterResourceType.IMAGE.ordinal)
                        opt == "~image" -> excludedMask = excludedMask or (1 shl FilterResourceType.IMAGE.ordinal)
                        opt == "stylesheet" || opt == "css" -> includedMask = includedMask or (1 shl FilterResourceType.STYLESHEET.ordinal)
                        opt == "~stylesheet" || opt == "~css" -> excludedMask = excludedMask or (1 shl FilterResourceType.STYLESHEET.ordinal)
                        opt == "xmlhttprequest" || opt == "xhr" -> includedMask = includedMask or (1 shl FilterResourceType.XHR.ordinal)
                        opt == "~xmlhttprequest" || opt == "~xhr" -> excludedMask = excludedMask or (1 shl FilterResourceType.XHR.ordinal)
                        opt == "subdocument" || opt == "frame" -> includedMask = includedMask or (1 shl FilterResourceType.SUBDOCUMENT.ordinal)
                        opt == "~subdocument" || opt == "~frame" -> excludedMask = excludedMask or (1 shl FilterResourceType.SUBDOCUMENT.ordinal)
                        opt == "media" -> includedMask = includedMask or (1 shl FilterResourceType.MEDIA.ordinal)
                        opt == "~media" -> excludedMask = excludedMask or (1 shl FilterResourceType.MEDIA.ordinal)
                        opt == "font" -> includedMask = includedMask or (1 shl FilterResourceType.FONT.ordinal)
                        opt == "~font" -> excludedMask = excludedMask or (1 shl FilterResourceType.FONT.ordinal)
                        opt == "document" || opt == "doc" -> includedMask = includedMask or (1 shl FilterResourceType.DOCUMENT.ordinal)
                        opt == "~document" || opt == "~doc" -> excludedMask = excludedMask or (1 shl FilterResourceType.DOCUMENT.ordinal)
                        opt == "popup" || opt == "popunder" -> includedMask = includedMask or (1 shl FilterResourceType.POPUP.ordinal)
                        opt == "other" || opt == "object" || opt == "ping" || opt == "websocket" -> {
                            includedMask = includedMask or (1 shl FilterResourceType.OTHER.ordinal)
                        }
                        opt.startsWith("~other") || opt.startsWith("~object") || opt.startsWith("~ping") ||
                            opt.startsWith("~websocket") || opt.startsWith("~popup") || opt.startsWith("~popunder") -> Unit
                        opt == "redirect-rule" -> Unit
                        opt.startsWith("redirect=") || opt.startsWith("redirect-rule=") -> {
                            val target = opt.substringAfter('=')
                            redirectKind = when {
                                target.contains("fuckadblock") || target.contains("blockadblock") -> FilterRedirectKind.FUCKADBLOCK_SHIM
                                target.contains("gpt") || target.contains("googletagservices") -> FilterRedirectKind.GPT_SHIM
                                target.contains("google-ima") || target.contains("ima3") -> FilterRedirectKind.IMA_SHIM
                                target.contains("analytics") || target.contains("gtag") -> FilterRedirectKind.ANALYTICS_SHIM
                                target.contains("adsbygoogle") -> FilterRedirectKind.ADSBYGOOGLE_SHIM
                                target.contains("vast") || target.contains("vmap") || target.contains(".xml") -> FilterRedirectKind.VAST_XML
                                target.contains("json") -> FilterRedirectKind.JSON_EMPTY
                                target.contains("js") || target.contains("adblock") -> FilterRedirectKind.JS
                                target.contains("css") -> FilterRedirectKind.CSS
                                target.contains("gif") || target.contains("png") -> FilterRedirectKind.GIF_1X1
                                target.contains("html") -> FilterRedirectKind.HTML
                                else -> FilterRedirectKind.JS
                            }
                        }
                        opt.startsWith("domain=") || opt.startsWith("from=") -> {
                            val rawList = opt.substringAfter('=')
                            for (d in rawList.split('|')) {
                                val clean = d.trim()
                                if (clean.isEmpty() || clean.startsWith("/")) continue
                                if (clean.startsWith("~")) {
                                    val dom = clean.substring(1)
                                    if (dom.isNotEmpty()) {
                                        if (excDomains == null) excDomains = HashSet(4)
                                        excDomains.add(dom)
                                    }
                                } else {
                                    if (incDomains == null) incDomains = HashSet(4)
                                    incDomains.add(clean)
                                }
                            }
                        }
                        opt.startsWith("to=") -> {
                            val rawList = opt.substringAfter('=')
                            for (d in rawList.split('|')) {
                                val clean = d.trim()
                                if (clean.isEmpty() || clean.startsWith("/")) continue
                                if (clean.startsWith("~")) {
                                    val dom = clean.substring(1)
                                    if (dom.isNotEmpty()) {
                                        if (excToDomains == null) excToDomains = HashSet(4)
                                        excToDomains.add(dom)
                                    }
                                } else {
                                    if (incToDomains == null) incToDomains = HashSet(4)
                                    incToDomains.add(clean)
                                }
                            }
                        }
                        opt.startsWith("denyallow=") -> {
                            val rawList = opt.substringAfter('=')
                            for (d in rawList.split('|')) {
                                val clean = d.trim()
                                if (clean.isNotEmpty() && !clean.startsWith("/")) {
                                    if (denyAllowDomains == null) denyAllowDomains = HashSet(4)
                                    denyAllowDomains.add(clean)
                                }
                            }
                        }
                        else -> return
                    }
                }
            }

            val lowerPattern = patternPart.lowercase(Locale.ROOT)
            if (!isBadFilter && isException && isGenericHide && lowerPattern.startsWith("||")) {
                val bareHost = extractBareDomainOrWildcardRule(lowerPattern)
                if (bareHost != null) {
                    hostGenericHide.add(bareHost)
                    totalRuleCount++
                }
                if (includedMask == 0 && excDomains == null && incDomains == null && incToDomains == null) {
                    return
                }
            }

            if (includedMask == 0 && excludedMask == 0 && incDomains == null && excDomains == null &&
                incToDomains == null && excToDomains == null && denyAllowDomains == null &&
                redirectKind == FilterRedirectKind.NONE && !isImportant && lowerPattern.startsWith("||")
            ) {
                val bareHost = extractBareDomainRule(lowerPattern)
                if (bareHost != null) {
                    if (isBadFilter) {
                        badFilterSignatures.add(
                            bareHostSignature(isException, bareHost, partyMode)
                        )
                        return
                    }
                    when {
                        isException && partyMode == PartyMode.ANY -> hostExceptionAny.add(bareHost)
                        isException && partyMode == PartyMode.THIRD_PARTY -> hostExceptionThirdParty.add(bareHost)
                        !isException && partyMode == PartyMode.ANY -> hostBlockAny.add(bareHost)
                        !isException && partyMode == PartyMode.THIRD_PARTY -> hostBlockThirdParty.add(bareHost)
                        else -> pendingRules.add(
                            NetworkFilterRule(
                                isException = isException,
                                isImportant = isImportant,
                                anchorHost = bareHost,
                                startAnchored = false,
                                endAnchored = false,
                                pattern = "",
                                partyMode = partyMode,
                                includedTypesMask = 0,
                                excludedTypesMask = 0,
                                includedDomains = null,
                                excludedDomains = null,
                                includedToDomains = null,
                                excludedToDomains = null,
                                denyAllowDomains = null,
                                redirectKind = FilterRedirectKind.NONE
                            )
                        )
                    }
                    if (isException && partyMode == PartyMode.ANY ||
                        isException && partyMode == PartyMode.THIRD_PARTY ||
                        !isException && partyMode == PartyMode.ANY ||
                        !isException && partyMode == PartyMode.THIRD_PARTY
                    ) {
                        totalRuleCount++
                    }
                    return
                }
            }

            var startAnchored = false
            var endAnchored = false
            var cleanedPattern = lowerPattern
            var anchorHost: String? = null

            if (cleanedPattern.endsWith("|")) {
                endAnchored = true
                cleanedPattern = cleanedPattern.dropLast(1)
            }
            if (cleanedPattern.startsWith("||")) {
                val rest = cleanedPattern.substring(2)
                var sepPos = 0
                while (sepPos < rest.length) {
                    val ch = rest[sepPos]
                    if (ch == '/' || ch == '^' || ch == '*' || ch == '?' || ch == '=' || ch == ':') break
                    sepPos++
                }
                val candidateHost = rest.substring(0, sepPos)
                if (isValidHostToken(candidateHost)) {
                    anchorHost = candidateHost
                    cleanedPattern = rest.substring(sepPos)
                    if (cleanedPattern.length >= 2 && cleanedPattern[0] == '^' &&
                        (cleanedPattern[1] == '/' || cleanedPattern[1] == '?' || cleanedPattern[1] == ':')
                    ) {
                        cleanedPattern = cleanedPattern.substring(1)
                    }
                } else {
                    cleanedPattern = rest
                }
            } else if (cleanedPattern.startsWith("|")) {
                startAnchored = true
                cleanedPattern = cleanedPattern.substring(1)
            }

            val hasMeaningfulPattern = anchorHost != null ||
                cleanedPattern.any { it != '*' && it != '^' && it != '/' }
            if (!hasMeaningfulPattern && incDomains == null && incToDomains == null) {
                return
            }

            val rule = NetworkFilterRule(
                isException = isException,
                isImportant = isImportant,
                anchorHost = anchorHost,
                startAnchored = startAnchored,
                endAnchored = endAnchored,
                pattern = cleanedPattern,
                partyMode = partyMode,
                includedTypesMask = includedMask,
                excludedTypesMask = excludedMask,
                includedDomains = incDomains,
                excludedDomains = excDomains,
                includedToDomains = incToDomains,
                excludedToDomains = excToDomains,
                denyAllowDomains = denyAllowDomains,
                redirectKind = redirectKind
            )
            if (isBadFilter) {
                badFilterSignatures.add(networkRuleSignature(rule))
                if (rule.anchorHost != null && rule.pattern.isEmpty() && !rule.endAnchored &&
                    rule.includedTypesMask == 0 && rule.excludedTypesMask == 0 &&
                    rule.includedDomains == null && rule.excludedDomains == null
                ) {
                    badFilterSignatures.add(bareHostSignature(isException, rule.anchorHost, partyMode))
                }
                return
            }
            pendingRules.add(rule)
        }

        private fun bareHostSignature(isException: Boolean, host: String, partyMode: PartyMode): String {
            return "H|${if (isException) 1 else 0}|$host|${partyMode.ordinal}"
        }

        private fun networkRuleSignature(rule: NetworkFilterRule): String {
            val incD = rule.includedDomains?.sorted()?.joinToString(",") ?: ""
            val excD = rule.excludedDomains?.sorted()?.joinToString(",") ?: ""
            return "R|${if (rule.isException) 1 else 0}|${rule.anchorHost.orEmpty()}|${if (rule.startAnchored) 1 else 0}|${if (rule.endAnchored) 1 else 0}|${rule.pattern}|${rule.partyMode.ordinal}|${rule.includedTypesMask}|${rule.excludedTypesMask}|$incD|$excD"
        }

        private fun addIndexedNetworkRule(rule: NetworkFilterRule) {
            if (rule.anchorHost != null) {
                val map = if (rule.isException) anchoredExceptionsByHost else anchoredBlockingByHost
                map.getOrPut(rule.anchorHost) { ArrayList(2) }.add(rule)
                return
            }
            val token = pickBestToken(rule.pattern)
            if (token != null) {
                val map = if (rule.isException) exceptionsByToken else blockingByToken
                map.getOrPut(token) { ArrayList(2) }.add(rule)
            } else {
                val list = if (rule.isException) shortExceptionRules else shortBlockingRules
                list.add(rule)
            }
        }

        fun build(): FilterSnapshot {
            if (badFilterSignatures.isNotEmpty()) {
                val iterAny = hostBlockAny.iterator()
                while (iterAny.hasNext()) {
                    val h = iterAny.next()
                    if (bareHostSignature(false, h, PartyMode.ANY) in badFilterSignatures) {
                        iterAny.remove()
                        totalRuleCount = (totalRuleCount - 1).coerceAtLeast(0)
                    }
                }
                val iter3p = hostBlockThirdParty.iterator()
                while (iter3p.hasNext()) {
                    val h = iter3p.next()
                    if (bareHostSignature(false, h, PartyMode.THIRD_PARTY) in badFilterSignatures) {
                        iter3p.remove()
                        totalRuleCount = (totalRuleCount - 1).coerceAtLeast(0)
                    }
                }
                val iterExcAny = hostExceptionAny.iterator()
                while (iterExcAny.hasNext()) {
                    val h = iterExcAny.next()
                    if (bareHostSignature(true, h, PartyMode.ANY) in badFilterSignatures) {
                        iterExcAny.remove()
                        totalRuleCount = (totalRuleCount - 1).coerceAtLeast(0)
                    }
                }
                val iterExc3p = hostExceptionThirdParty.iterator()
                while (iterExc3p.hasNext()) {
                    val h = iterExc3p.next()
                    if (bareHostSignature(true, h, PartyMode.THIRD_PARTY) in badFilterSignatures) {
                        iterExc3p.remove()
                        totalRuleCount = (totalRuleCount - 1).coerceAtLeast(0)
                    }
                }
            }
            for (rule in pendingRules) {
                if (badFilterSignatures.isNotEmpty() && networkRuleSignature(rule) in badFilterSignatures) {
                    continue
                }
                addIndexedNetworkRule(rule)
                totalRuleCount++
            }
            pendingRules.clear()

            return FilterSnapshot(
                hostBlockAny = hostBlockAny,
                hostBlockThirdParty = hostBlockThirdParty,
                hostExceptionAny = hostExceptionAny,
                hostExceptionThirdParty = hostExceptionThirdParty,
                hostGenericHide = hostGenericHide,
                anchoredBlockingByHost = anchoredBlockingByHost,
                anchoredExceptionsByHost = anchoredExceptionsByHost,
                blockingByToken = blockingByToken,
                exceptionsByToken = exceptionsByToken,
                shortBlockingRules = shortBlockingRules,
                shortExceptionRules = shortExceptionRules,
                genericCosmeticSelectors = genericCosmeticSelectors.toList(),
                domainCosmeticInclude = domainCosmeticInclude,
                domainCosmeticExclude = domainCosmeticExclude,
                genericScriptlets = genericScriptlets,
                domainScriptletsInclude = domainScriptletsInclude,
                domainScriptletsExclude = domainScriptletsExclude,
                totalRuleCount = totalRuleCount
            )
        }
    }

    companion object {
        private val EMPTY_SNAPSHOT = FilterSnapshot(
            hostBlockAny = emptySet(),
            hostBlockThirdParty = emptySet(),
            hostExceptionAny = emptySet(),
            hostExceptionThirdParty = emptySet(),
            hostGenericHide = emptySet(),
            anchoredBlockingByHost = emptyMap(),
            anchoredExceptionsByHost = emptyMap(),
            blockingByToken = emptyMap(),
            exceptionsByToken = emptyMap(),
            shortBlockingRules = emptyList(),
            shortExceptionRules = emptyList(),
            genericCosmeticSelectors = emptyList(),
            domainCosmeticInclude = emptyMap(),
            domainCosmeticExclude = emptyMap(),
            genericScriptlets = emptyList(),
            domainScriptletsInclude = emptyMap(),
            domainScriptletsExclude = emptyMap(),
            totalRuleCount = 0
        )

        private val AMBIGUOUS_SUBRESOURCE_MASK: Int =
            (1 shl FilterResourceType.XHR.ordinal) or
                (1 shl FilterResourceType.MEDIA.ordinal) or
                (1 shl FilterResourceType.OTHER.ordinal)

        /**
         * Selectors used as synthetic DOM bait probes by anti-adblockers
         * (e.g. creating `<div class="adsbox">&nbsp;</div>` or `<div class="ad-banner">`
         * and checking `offsetHeight === 0` or `getComputedStyle(el).display === 'none'`).
         * Excluding them from generic CSS avoids tripping generic detectors while domain rules remain intact.
         */
        private val GENERIC_BAIT_SELECTORS = setOf(
            ".ad",
            ".ads",
            "#ad",
            "#ads",
            ".adsbox",
            "#adsbox",
            ".adbox",
            "#adbox",
            ".ad-box",
            ".ad_box",
            "#ad-box",
            "#ad_box",
            ".ad-banner",
            ".ad_banner",
            ".banner-ad",
            ".banner_ad",
            ".bannerads",
            "#ad-banner",
            "#ad_banner",
            "#banner-ad",
            "#banner_ad",
            ".ad-slot",
            ".ad_slot",
            "#ad-slot",
            "#ad_slot",
            ".ad-unit",
            ".ad_unit",
            ".ad-zone",
            ".ad-placement",
            ".ad-container",
            "#ad-container",
            ".ad-wrapper",
            "#ad_wrapper",
            ".adsense",
            "#adsense",
            ".adsbygoogle",
            "ins.adsbygoogle",
            ".google-ad",
            ".sponsor-ad",
            ".sponsored-ad",
            ".pub_300x250",
            ".pub_300x250m",
            ".pub_728x90",
            ".text-ad",
            ".textAd",
            ".text_ad",
            ".text_ads",
            ".text-ads",
            ".text-ad-links",
            "#chp_ads_blocker-detector"
        )

        private val ADULT_TLDS = setOf("xxx", "porn", "sex", "adult")

        private val ADULT_BRAND_PREFIXES = setOf(
            "pornhub", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "youjizz",
            "spankbang", "eporner", "chaturbate", "stripchat", "bongacams", "livejasmin",
            "camsoda", "myfreecams", "flirt4free", "streamate", "onlyfans", "fansly",
            "brazzers", "bangbros", "realitykings", "naughtyamerica", "evilangel",
            "rule34", "nhentai", "hanime", "hentaihaven", "hentaigasm", "hentai2read",
            "missav", "123av", "supjav", "jable", "javhd", "javmost", "javguru", "javbus",
            "erome", "fapello", "simpcity", "bunkr", "coomer", "hqporner", "porntrex",
            "pornhd", "txxx", "tnaflix", "tube8", "beeg", "motherless", "imagefap",
            "daftsex", "desipapa", "masahub", "fsiblog", "antarvasna", "kamababa",
            "vporn", "drtuber", "empflix", "extremetube", "keezmovies", "mofosex",
            "nuvid", "pornerbros", "pornone", "slutload", "xcafe", "xfantazy", "xtube"
        )

        private val ADULT_TOKEN_WORDS = setOf(
            "porn", "porno", "hentai", "nsfw", "xxx", "erotica", "camgirl", "camgirls", "sexvideos", "xnxx", "xvideos"
        )

        private val ADULT_SAFE_ALLOWLIST = setOf(
            "adultswim.com", "essex.ac.uk", "essex.gov.uk", "sussex.ac.uk", "middlesex.edu"
        )

        private val COMMON_WEAK_TOKENS = setOf("http", "https", "html", "com", "www", "net", "org")

        private val UNSUPPORTED_PSEUDO_CLASSES = listOf(
            ":has-text(",
            ":matches-css(",
            ":matches-attr(",
            ":matches-path(",
            ":min-text-length(",
            ":watch-attr(",
            ":xpath(",
            ":upward(",
            ":nth-ancestor(",
            ":remove(",
            ":style(",
            ":-abp-",
            ":-moz-",
            ":-webkit-any("
        )

        internal fun parseScriptletCall(inner: String): ScriptletCall? {
            if (inner.isEmpty()) return null
            val parts = ArrayList<String>(4)
            val cur = StringBuilder()
            var escaped = false
            for (ch in inner) {
                if (escaped) {
                    if (ch != ',') cur.append('\\')
                    cur.append(ch)
                    escaped = false
                    continue
                }
                if (ch == '\\') {
                    escaped = true
                    continue
                }
                if (ch == ',') {
                    parts.add(cur.toString().trim())
                    cur.setLength(0)
                } else {
                    cur.append(ch)
                }
            }
            if (escaped) cur.append('\\')
            parts.add(cur.toString().trim())

            val rawName = parts.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return null
            val canonicalName = canonicalScriptletName(rawName.lowercase(Locale.ROOT))
            val args = if (parts.size > 1) parts.drop(1) else emptyList()
            return ScriptletCall(name = canonicalName, args = args)
        }

        private fun canonicalScriptletName(raw: String): String = when (raw) {
            "set-constant", "set", "trusted-set-constant", "trusted-set" -> "set"
            "abort-on-property-read", "aopr" -> "aopr"
            "abort-on-property-write", "aopw" -> "aopw"
            "abort-on-stack-trace", "aost" -> "aost"
            "abort-current-script", "acs" -> "acs"
            "addEventListener-defuser", "addeventlistener-defuser", "aeld" -> "aeld"
            "no-settimeout-if", "nostif", "settimeout-defuser", "std" -> "nostif"
            "no-setinterval-if", "nosiif", "setinterval-defuser", "sid" -> "nosiif"
            "nano-settimeout-booster", "nano-stb" -> "nano-stb"
            "nano-setinterval-booster", "nano-sib" -> "nano-sib"
            "no-window-open-if", "nowoif", "window.open-defuser" -> "nowoif"
            "no-fetch-if" -> "no-fetch-if"
            "no-xhr-if" -> "no-xhr-if"
            "noeval-if" -> "noeval-if"
            "noeval" -> "noeval"
            "remove-attr", "ra" -> "ra"
            "remove-class", "rc" -> "rc"
            "remove-node-text", "rmnt" -> "rmnt"
            "replace-node-text", "rpnt", "trusted-rpnt", "trusted-replace-node-text" -> "rpnt"
            "href-sanitizer" -> "href-sanitizer"
            "bab-defuser", "nobab" -> "nobab"
            "nofab", "fuckadblock" -> "nofab"
            "json-prune" -> "json-prune"
            "json-prune-fetch-response" -> "json-prune-fetch-response"
            "json-prune-xhr-response" -> "json-prune-xhr-response"
            "set-local-storage-item" -> "set-local-storage-item"
            "set-session-storage-item" -> "set-session-storage-item"
            "set-cookie", "trusted-set-cookie" -> "set-cookie"
            "remove-cookie", "cookie-remover" -> "remove-cookie"
            "nowebrtc" -> "nowebrtc"
            else -> raw
        }

        internal fun parseAdultEntry(rawLine: String): String? {
            parseHostEntry(rawLine)?.let { return it }
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) return null
            var candidate = line.substringBefore('#').trim().lowercase(Locale.ROOT)
            if (candidate.startsWith("||")) {
                candidate = candidate.removePrefix("||").removeSuffix("^").removeSuffix("|")
            } else if (candidate.startsWith("*.")) {
                candidate = candidate.removePrefix("*.")
            }
            if (!isValidHostToken(candidate)) return null
            if (candidate == "localhost" || candidate == "localhost.localdomain" || candidate == "broadcasthost" ||
                candidate == "local" || candidate == "0.0.0.0"
            ) {
                return null
            }
            return candidate
        }

        internal fun matchesAdultHeuristic(host: String, fullUrl: String): Boolean {
            val lowerHost = host.lowercase(Locale.ROOT)
            if (ADULT_SAFE_ALLOWLIST.any { lowerHost == it || lowerHost.endsWith(".$it") }) {
                return false
            }
            val tld = lowerHost.substringAfterLast('.', "")
            if (tld in ADULT_TLDS) return true
            val labels = lowerHost.split('.')
            for (lbl in labels) {
                if (lbl.isEmpty()) continue
                val strippedDigits = lbl.trimEnd { it in '0'..'9' }
                if (strippedDigits in ADULT_BRAND_PREFIXES || lbl in ADULT_BRAND_PREFIXES) {
                    return true
                }
                val subTokens = lbl.split('-', '_')
                if (subTokens.any { it in ADULT_TOKEN_WORDS }) {
                    return true
                }
            }
            return false
        }

        internal fun extractBareDomainOrWildcardRule(lowerPattern: String): String? {
            extractBareDomainRule(lowerPattern)?.let { return it }
            if (!lowerPattern.startsWith("||")) return null
            var body = lowerPattern.substring(2)
            if (body.endsWith("|")) body = body.dropLast(1)
            if (body.endsWith("^")) body = body.dropLast(1)
            if (body.endsWith(".*")) {
                val prefix = body.dropLast(2)
                if (prefix.isNotEmpty() && prefix.all { (it in 'a'..'z') || (it in '0'..'9') || it == '.' || it == '-' || it == '_' }) {
                    return body
                }
            }
            return null
        }

        internal fun parseHostEntry(rawLine: String): String? {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) return null
            val prefixLen = when {
                line.startsWith("0.0.0.0 ") || line.startsWith("0.0.0.0\t") -> 8
                line.startsWith("127.0.0.1 ") || line.startsWith("127.0.0.1\t") -> 10
                else -> return null
            }
            val rest = line.substring(prefixLen).substringBefore('#').trim()
            if (rest.isEmpty()) return null
            val host = rest.split(' ', '\t').firstOrNull()?.lowercase(Locale.ROOT) ?: return null
            if (host == "localhost" || host == "localhost.localdomain" || host == "broadcasthost" ||
                host == "local" || host == "0.0.0.0" || !isValidHostToken(host)
            ) {
                return null
            }
            return host
        }

        internal fun extractBareDomainRule(lowerPattern: String): String? {
            if (!lowerPattern.startsWith("||")) return null
            var body = lowerPattern.substring(2)
            if (body.endsWith("|")) body = body.dropLast(1)
            if (body.endsWith("^")) body = body.dropLast(1)
            if (body.isEmpty()) return null
            if (!isValidHostToken(body)) return null
            return body
        }

        internal fun isValidHostToken(candidate: String): Boolean {
            if (candidate.length < 3 || !candidate.contains('.')) return false
            if (candidate.startsWith('.') || candidate.endsWith('.')) return false
            for (ch in candidate) {
                val ok = (ch in 'a'..'z') || (ch in '0'..'9') || ch == '.' || ch == '-' || ch == '_'
                if (!ok) return false
            }
            return true
        }

        internal fun isSafeCssSelector(selector: String): Boolean {
            if (selector.length > 220 || selector.contains('{') || selector.contains('}') ||
                selector.contains('\n') || selector.contains('\r') || selector.contains("javascript:")
            ) {
                return false
            }
            val lower = selector.lowercase(Locale.ROOT)
            if (UNSUPPORTED_PSEUDO_CLASSES.any { lower.contains(it) }) return false
            var paren = 0
            var bracket = 0
            var inSingle = false
            var inDouble = false
            var escaped = false
            for (ch in selector) {
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\') {
                    escaped = true
                    continue
                }
                if (inSingle) {
                    if (ch == '\'') inSingle = false
                    continue
                }
                if (inDouble) {
                    if (ch == '"') inDouble = false
                    continue
                }
                when (ch) {
                    '\'' -> inSingle = true
                    '"' -> inDouble = true
                    '(' -> paren++
                    ')' -> {
                        paren--
                        if (paren < 0) return false
                    }
                    '[' -> bracket++
                    ']' -> {
                        bracket--
                        if (bracket < 0) return false
                    }
                }
            }
            return paren == 0 && bracket == 0 && !inSingle && !inDouble
        }

        internal fun extractScheme(url: String): String? {
            val colon = url.indexOf(':')
            if (colon <= 0 || colon > 12) return null
            return url.substring(0, colon).lowercase(Locale.ROOT)
        }

        internal fun extractHost(url: String): String? {
            val schemeIdx = url.indexOf("://")
            val start = if (schemeIdx >= 0) schemeIdx + 3 else return null
            if (start >= url.length) return null
            var end = start
            while (end < url.length) {
                val c = url[end]
                if (c == '/' || c == '?' || c == '#' || c == ':') break
                end++
            }
            if (end <= start) return null
            val rawHost = url.substring(start, end).substringAfterLast('@').lowercase(Locale.ROOT)
            return rawHost.takeIf { it.isNotBlank() }
        }

        internal fun isThirdPartyHost(reqHost: String, pageHost: String): Boolean {
            if (reqHost == pageHost) return false
            val reqBase = registrableDomain(reqHost)
            val pageBase = registrableDomain(pageHost)
            return reqBase != pageBase
        }

        internal fun registrableDomain(host: String): String {
            val parts = host.split('.')
            if (parts.size <= 2) return host
            val last = parts.last()
            val secondLast = parts[parts.size - 2]
            return if (last.length == 2 && secondLast.length <= 3 && parts.size >= 3) {
                "${parts[parts.size - 3]}.$secondLast.$last"
            } else {
                "$secondLast.$last"
            }
        }

        private inline fun walkHostLabels(host: String, action: (String) -> Unit) {
            var current = host
            while (current.isNotEmpty()) {
                action(current)
                val dot = current.indexOf('.')
                if (dot < 0 || dot + 1 >= current.length) break
                val next = current.substring(dot + 1)
                if (!next.contains('.')) break
                current = next
            }
        }

        private inline fun walkHostLabelsAndWildcards(host: String, action: (String) -> Unit) {
            walkHostLabels(host, action)
            val lastDot = host.lastIndexOf('.')
            if (lastDot > 0) {
                walkHostLabels("${host.substring(0, lastDot)}.*", action)
                val parts = host.split('.')
                if (parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2].length <= 3) {
                    val secondLastDot = host.lastIndexOf('.', lastDot - 1)
                    if (secondLastDot > 0) {
                        walkHostLabels("${host.substring(0, secondLastDot)}.*", action)
                    }
                }
            }
        }

        private fun matchesDomainConstraint(host: String, set: Set<String>): Boolean {
            if (set.isEmpty()) return false
            if (matchesHostSet(host, set)) return true
            val firstDot = host.lastIndexOf('.')
            if (firstDot > 0) {
                val wildcardTld = host.substring(0, firstDot) + ".*"
                if (matchesHostSet(wildcardTld, set)) return true
                val secondLastDot = host.lastIndexOf('.', firstDot - 1)
                if (secondLastDot >= 0) {
                    val regWildcard = host.substring(secondLastDot + 1, firstDot) + ".*"
                    if (regWildcard in set) return true
                }
            }
            return false
        }

        private fun matchesHostSet(host: String, set: Set<String>): Boolean {
            if (set.isEmpty()) return false
            var current = host
            while (current.isNotEmpty()) {
                if (current in set) return true
                val dot = current.indexOf('.')
                if (dot < 0 || dot + 1 >= current.length) break
                val next = current.substring(dot + 1)
                if (!next.contains('.')) break
                current = next
            }
            return false
        }

        private fun hostIsOrSubdomainOf(host: String, parent: String): Boolean {
            return host == parent || host.endsWith(".$parent")
        }

        private fun isTokenChar(c: Char): Boolean {
            return (c in 'a'..'z') || (c in '0'..'9')
        }

        private fun isSeparator(c: Char): Boolean {
            return !((c in 'a'..'z') || (c in '0'..'9') || c == '_' || c == '.' || c == '%' || c == '-')
        }

        private fun pickBestToken(pattern: String): String? {
            var best: String? = null
            var i = 0
            while (i < pattern.length) {
                while (i < pattern.length && !isTokenChar(pattern[i])) i++
                val start = i
                while (i < pattern.length && isTokenChar(pattern[i])) i++
                if (i - start >= 4) {
                    val tok = pattern.substring(start, i)
                    if (tok !in COMMON_WEAK_TOKENS) {
                        if (best == null || tok.length > best.length) {
                            best = tok
                        }
                    }
                }
            }
            return best
        }

        internal fun matchPatternAnywhere(text: String, pattern: String, requireEndMatch: Boolean): Boolean {
            if (pattern.isEmpty()) return true
            for (start in text.indices) {
                if (matchPatternAt(text, start, pattern, requireStartMatch = true, requireEndMatch = requireEndMatch)) {
                    return true
                }
            }
            return false
        }

        internal fun matchPatternAt(
            text: String,
            textStart: Int,
            pattern: String,
            requireStartMatch: Boolean,
            requireEndMatch: Boolean
        ): Boolean {
            var ti = textStart
            var pi = 0
            var starPi = -1
            var starTi = -1

            while (pi < pattern.length) {
                val p = pattern[pi]
                if (p == '*') {
                    starPi = pi
                    starTi = ti
                    pi++
                    continue
                }
                if (p == '^') {
                    if (ti == text.length) {
                        if (pi == pattern.length - 1) {
                            pi++
                            continue
                        }
                    } else if (isSeparator(text[ti])) {
                        ti++
                        pi++
                        continue
                    }
                } else if (ti < text.length && text[ti] == p) {
                    ti++
                    pi++
                    continue
                }

                if (starPi != -1 && starTi < text.length) {
                    starTi++
                    ti = starTi
                    pi = starPi + 1
                } else if (!requireStartMatch && starPi == -1) {
                    return false
                } else {
                    return false
                }
            }

            if (requireEndMatch) {
                return ti == text.length
            }
            return true
        }
    }
}

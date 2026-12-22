package com.velocitydm.feature.browser

import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject

/**
 * Synchronous `@JavascriptInterface` bridge + `document-start` JavaScript runtime implementing
 * uBlock Origin scriptlets (`set`, `aopr`, `aopw`, `acs`, `aeld`, `nostif`, `nosiif`, `nano-stb`,
 * `nano-sib`, `nowoif`, `no-fetch-if`, `no-xhr-if`, `noeval-if`, `ra`, `rc`, `href-sanitizer`,
 * `nobab`, `nofab`, `json-prune`, `json-prune-fetch-response`, `nowebrtc`) and anti-adblock bypasses.
 */
internal class UBlockJsBridge(
    private val uBlockRepo: UBlockFilterRepository,
    private val onAdultDetected: ((String) -> Unit)? = null
) {
    @Volatile
    private var cachedSelectorsRef: List<String>? = null

    @Volatile
    private var cachedGenericSelectorsJson: String = "[]"

    @JavascriptInterface
    fun getDocumentStartConfig(pageUrl: String?): String {
        if (!uBlockRepo.latestAdBlockEnabled) {
            return """{"enabled":false}"""
        }
        if (uBlockRepo.latestAdultBlockEnabled) {
            uBlockRepo.ensureAdultLoadedBlocking()
        } else {
            uBlockRepo.ensureInitializedBlocking()
        }
        val engine = uBlockRepo.engine

        val scriptletsArr = JSONArray()
        for (call in engine.getScriptletsForPage(pageUrl)) {
            val item = JSONArray()
            item.put(call.name)
            for (arg in call.args) {
                item.put(arg)
            }
            scriptletsArr.put(item)
        }

        val domainArr = JSONArray()
        for (sel in engine.getDomainCosmeticSelectors(pageUrl)) {
            domainArr.put(sel)
        }

        val hideGeneric = engine.isGenericCosmeticHidden(pageUrl)
        val genericJson = if (hideGeneric) {
            "[]"
        } else {
            val currentGeneric = engine.genericCosmeticSelectorsSnapshot
            if (currentGeneric !== cachedSelectorsRef) {
                synchronized(this) {
                    if (currentGeneric !== cachedSelectorsRef) {
                        val arr = JSONArray()
                        for (sel in currentGeneric) {
                            arr.put(sel)
                        }
                        cachedGenericSelectorsJson = arr.toString()
                        cachedSelectorsRef = currentGeneric
                    }
                }
            }
            cachedGenericSelectorsJson
        }

        val excludedArr = JSONArray()
        for (sel in engine.getExcludedGenericCosmeticSelectors(pageUrl)) {
            excludedArr.put(sel)
        }

        return """{"enabled":true,"adultBlockEnabled":${uBlockRepo.latestAdultBlockEnabled},"scriptlets":$scriptletsArr,"domainSelectors":$domainArr,"genericSelectors":$genericJson,"excludedSelectors":$excludedArr}"""
    }

    @JavascriptInterface
    fun isAdultBlockActive(): Boolean = uBlockRepo.latestAdultBlockEnabled

    @JavascriptInterface
    fun onAdultMetaDetected(pageUrl: String?) {
        if (!uBlockRepo.latestAdultBlockEnabled || pageUrl.isNullOrBlank()) return
        onAdultDetected?.invoke(pageUrl)
    }
}

internal object UBlockScriptletRuntime {
    val DOCUMENT_START_JS: String = """
        (function() {
            try {
                if (window.__velocityUboDocStart) return;
                window.__velocityUboDocStart = true;

                window.__velocityRunUbo = function(rawCfg) {
                    if (!rawCfg || typeof rawCfg !== 'string') return;
                    var cfg;
                    try { cfg = JSON.parse(rawCfg); } catch (_) { return; }
                    if (!cfg) return;
                    if (cfg.adultBlockEnabled) {
                        installAdultMetaWatcher();
                    }
                    if (!cfg.enabled) return;

                    if (!window.__velocityUboInit) {
                        window.__velocityUboInit = true;
                        installStealthAndScriptlets(cfg.scriptlets || []);
                    }
                    installCosmeticStyle(
                        cfg.domainSelectors || [],
                        cfg.genericSelectors || [],
                        cfg.excludedSelectors || []
                    );
                };

                function checkAdultMetaNow() {
                    try {
                        if (!window.VelocityUBlockBridge || !window.VelocityUBlockBridge.onAdultMetaDetected) return false;
                        var metas = document.querySelectorAll('meta[name="rating" i], meta[name="RATING" i]');
                        for (var i = 0; i < metas.length; i++) {
                            var content = (metas[i].getAttribute('content') || '').toLowerCase();
                            if (content.indexOf('rta-5042-1996-1400-1577-rta') !== -1 ||
                                content === 'adult' ||
                                content === 'mature' ||
                                content.indexOf('18+') !== -1) {
                                window.VelocityUBlockBridge.onAdultMetaDetected(location.href);
                                return true;
                            }
                        }
                    } catch (_) {}
                    return false;
                }

                function installAdultMetaWatcher() {
                    if (window.__velocityAdultMetaWatched) return;
                    window.__velocityAdultMetaWatched = true;
                    if (checkAdultMetaNow()) return;
                    try {
                        var obs = new MutationObserver(function() {
                            if (checkAdultMetaNow()) obs.disconnect();
                        });
                        obs.observe(document, { childList: true, subtree: true });
                        document.addEventListener('DOMContentLoaded', checkAdultMetaNow);
                    } catch (_) {}
                }

                function toRegExp(str) {
                    if (!str) return null;
                    if (str.length >= 2 && str[0] === '/' && str.lastIndexOf('/') > 0) {
                        var last = str.lastIndexOf('/');
                        try {
                            return new RegExp(str.slice(1, last), str.slice(last + 1));
                        } catch (_) {}
                    }
                    var escaped = str.replace(/[.*+?^${'$'}{}()|[\]\\]/g, '\\${'$'}&');
                    try { return new RegExp(escaped); } catch (_) { return null; }
                }

                function resolveConstValue(rawVal) {
                    if (rawVal === undefined || rawVal === '' || rawVal === 'undefined') return undefined;
                    if (rawVal === 'true') return true;
                    if (rawVal === 'false') return false;
                    if (rawVal === 'null') return null;
                    if (rawVal === 'noopFunc') return function() {};
                    if (rawVal === 'trueFunc') return function() { return true; };
                    if (rawVal === 'falseFunc') return function() { return false; };
                    if (rawVal === 'noopPromiseResolve') return function() { return Promise.resolve(); };
                    if (rawVal === 'noopPromiseReject') return function() { return Promise.reject(); };
                    if (rawVal === 'emptyObj') return {};
                    if (rawVal === 'emptyArr') return [];
                    if (rawVal === 'emptyStr' || rawVal === "''" || rawVal === '""') return '';
                    if (/^-?\d+(\.\d+)?$/.test(rawVal)) return Number(rawVal);
                    return rawVal;
                }

                function trapChain(chain, onAccess, onAssign, lockConfigurable) {
                    var parts = String(chain || '').split('.').filter(Boolean);
                    if (!parts.length) return;
                    function installOn(owner, idx) {
                        if (!owner || (typeof owner !== 'object' && typeof owner !== 'function')) return;
                        var prop = parts[idx];
                        if (idx === parts.length - 1) {
                            var cur = owner[prop];
                            try {
                                Object.defineProperty(owner, prop, {
                                    configurable: !lockConfigurable,
                                    get: function() {
                                        return onAccess ? onAccess(cur) : cur;
                                    },
                                    set: function(v) {
                                        if (onAssign) v = onAssign(v);
                                        cur = v;
                                    }
                                });
                            } catch (_) {}
                            return;
                        }
                        var child = owner[prop];
                        if (child && (typeof child === 'object' || typeof child === 'function')) {
                            installOn(child, idx + 1);
                            return;
                        }
                        try {
                            var stored = child;
                            Object.defineProperty(owner, prop, {
                                configurable: true,
                                get: function() { return stored; },
                                set: function(v) {
                                    stored = v;
                                    if (v && (typeof v === 'object' || typeof v === 'function')) {
                                        installOn(v, idx + 1);
                                    }
                                }
                            });
                        } catch (_) {}
                    }
                    installOn(window, 0);
                }

                function prunePath(obj, rawPath) {
                    if (!obj || typeof obj !== 'object' || !rawPath) return;
                    var segs = rawPath.split('.');
                    function walk(node, i) {
                        if (!node || typeof node !== 'object') return;
                        var seg = segs[i];
                        if (seg === '[-]' && Array.isArray(node)) {
                            for (var k = 0; k < node.length; k++) walk(node[k], i + 1);
                            return;
                        }
                        if (i === segs.length - 1) {
                            if (seg in node) delete node[seg];
                            return;
                        }
                        if (seg in node) walk(node[seg], i + 1);
                    }
                    walk(obj, 0);
                }

                function installStealthAndScriptlets(scriptlets) {
                    // Baseline non-breaking ad-detector neutrality
                    try {
                        if (window.canRunAds === undefined) window.canRunAds = true;
                        if (window.isAdBlockActive === undefined) window.isAdBlockActive = false;
                        if (window.adBlockEnabled === undefined) window.adBlockEnabled = false;
                        if (window.ads_loaded === undefined) window.ads_loaded = true;
                        if (window.google_ad_status === undefined) window.google_ad_status = 1;
                    } catch (_) {}

                    for (var i = 0; i < scriptlets.length; i++) {
                        var call = scriptlets[i];
                        if (!call || !call.length) continue;
                        var name = call[0];
                        var a1 = call[1] || '';
                        var a2 = call[2] || '';
                        var a3 = call[3] || '';

                        try {
                            if (name === 'set') {
                                (function(propChain, valStr) {
                                    var cval = resolveConstValue(valStr);
                                    trapChain(propChain, function() { return cval; }, function() { return cval; }, false);
                                })(a1, a2);
                            } else if (name === 'aopr') {
                                (function(propChain) {
                                    trapChain(propChain, function() {
                                        throw new ReferenceError('uBO abort-on-property-read');
                                    }, function() {
                                        throw new ReferenceError('uBO abort-on-property-read');
                                    }, true);
                                })(a1);
                            } else if (name === 'aopw') {
                                (function(propChain) {
                                    trapChain(propChain, null, function() {
                                        throw new ReferenceError('uBO abort-on-property-write');
                                    }, true);
                                })(a1);
                            } else if (name === 'aost') {
                                (function(propChain, stackNeedle) {
                                    var re = toRegExp(stackNeedle);
                                    trapChain(propChain, function(cur) {
                                        var st = (new Error()).stack || '';
                                        if (!re || re.test(st)) {
                                            throw new ReferenceError('uBO abort-on-stack-trace');
                                        }
                                        return cur;
                                    }, function(v) {
                                        var st = (new Error()).stack || '';
                                        if (!re || re.test(st)) {
                                            throw new ReferenceError('uBO abort-on-stack-trace');
                                        }
                                        return v;
                                    }, false);
                                })(a1, a2);
                            } else if (name === 'acs') {
                                (function(propChain, needleStr) {
                                    var re = toRegExp(needleStr);
                                    trapChain(propChain, function(cur) {
                                        var cs = document.currentScript;
                                        var txt = cs ? ((cs.textContent || '') + ' ' + (cs.src || '')) : '';
                                        if (!re || re.test(txt)) {
                                            throw new ReferenceError('uBO abort-current-script');
                                        }
                                        return cur;
                                    }, null, false);
                                })(a1, a2);
                            } else if (name === 'aeld') {
                                (function(typeNeedle, fnNeedle) {
                                    var reType = toRegExp(typeNeedle);
                                    var reFn = toRegExp(fnNeedle);
                                    var origAdd = EventTarget.prototype.addEventListener;
                                    EventTarget.prototype.addEventListener = function(type, fn, opts) {
                                        try {
                                            var tOk = !reType || reType.test(String(type || ''));
                                            var fnStr = typeof fn === 'function' ? fn.toString() : String(fn || '');
                                            var fOk = !reFn || reFn.test(fnStr);
                                            if (tOk && fOk) return;
                                        } catch (_) {}
                                        return origAdd.apply(this, arguments);
                                    };
                                })(a1, a2);
                            } else if (name === 'nostif' || name === 'nosiif') {
                                (function(isInterval, needleStr, delayStr) {
                                    var re = toRegExp(needleStr);
                                    var targetDelay = /^\d+$/.test(delayStr) ? Number(delayStr) : null;
                                    var origFn = isInterval ? window.setInterval : window.setTimeout;
                                    var wrapped = function(cb, delay) {
                                        try {
                                            var body = typeof cb === 'function' ? cb.toString() : String(cb || '');
                                            var nOk = !re || re.test(body);
                                            var dOk = targetDelay === null || Number(delay || 0) === targetDelay;
                                            if (nOk && dOk) return 0;
                                        } catch (_) {}
                                        return origFn.apply(this, arguments);
                                    };
                                    if (isInterval) window.setInterval = wrapped;
                                    else window.setTimeout = wrapped;
                                })(name === 'nosiif', a1, a2);
                            } else if (name === 'nano-stb' || name === 'nano-sib') {
                                (function(isInterval, needleStr, delayStr, boostStr) {
                                    var re = toRegExp(needleStr);
                                    var targetDelay = /^\d+$/.test(delayStr) ? Number(delayStr) : null;
                                    var boost = Number(boostStr);
                                    if (!isFinite(boost) || boost <= 0) boost = 0.05;
                                    var origFn = isInterval ? window.setInterval : window.setTimeout;
                                    var wrapped = function(cb, delay) {
                                        var args = Array.prototype.slice.call(arguments);
                                        try {
                                            var body = typeof cb === 'function' ? cb.toString() : String(cb || '');
                                            var nOk = !re || re.test(body);
                                            var dOk = targetDelay === null || Number(delay || 0) === targetDelay;
                                            if (nOk && dOk) {
                                                args[1] = Math.max(1, Math.floor((Number(delay) || 0) * boost));
                                            }
                                        } catch (_) {}
                                        return origFn.apply(this, args);
                                    };
                                    if (isInterval) window.setInterval = wrapped;
                                    else window.setTimeout = wrapped;
                                })(name === 'nano-sib', a1, a2, a3);
                            } else if (name === 'nowoif') {
                                (function(needleStr) {
                                    var negate = needleStr && needleStr[0] === '!';
                                    var re = toRegExp(negate ? needleStr.slice(1) : needleStr);
                                    var origOpen = window.open;
                                    window.open = function(url) {
                                        var u = String(url || '');
                                        if (!re) return null;
                                        var matches = re.test(u);
                                        if (negate ? !matches : matches) return null;
                                        return origOpen ? origOpen.apply(this, arguments) : null;
                                    };
                                })(a1);
                            } else if (name === 'no-fetch-if') {
                                (function(needleStr) {
                                    var re = toRegExp(needleStr);
                                    var origFetch = window.fetch;
                                    window.fetch = function(input) {
                                        var url = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                                        if (!re || re.test(url)) {
                                            return Promise.resolve(new Response('', { status: 200, statusText: 'OK' }));
                                        }
                                        return origFetch.apply(this, arguments);
                                    };
                                })(a1);
                            } else if (name === 'no-xhr-if') {
                                (function(needleStr) {
                                    var re = toRegExp(needleStr);
                                    var origOpen = XMLHttpRequest.prototype.open;
                                    var origSend = XMLHttpRequest.prototype.send;
                                    XMLHttpRequest.prototype.open = function(method, url) {
                                        this.__uboUrl = String(url || '');
                                        return origOpen.apply(this, arguments);
                                    };
                                    XMLHttpRequest.prototype.send = function() {
                                        if (!re || re.test(this.__uboUrl || '')) {
                                            try {
                                                Object.defineProperty(this, 'status', { get: function() { return 200; } });
                                                Object.defineProperty(this, 'readyState', { get: function() { return 4; } });
                                                Object.defineProperty(this, 'responseText', { get: function() { return ''; } });
                                                if (typeof this.onload === 'function') this.onload();
                                            } catch (_) {}
                                            return;
                                        }
                                        return origSend.apply(this, arguments);
                                    };
                                })(a1);
                            } else if (name === 'noeval' || name === 'noeval-if') {
                                (function(needleStr) {
                                    var re = needleStr ? toRegExp(needleStr) : null;
                                    var origEval = window.eval;
                                    window.eval = function(code) {
                                        var s = String(code || '');
                                        if (!re || re.test(s)) return undefined;
                                        return origEval.call(this, code);
                                    };
                                    var origFn = window.Function;
                                    window.Function = function() {
                                        var body = arguments.length ? String(arguments[arguments.length - 1] || '') : '';
                                        if (!re || re.test(body)) return function() {};
                                        return origFn.apply(this, arguments);
                                    };
                                    window.Function.prototype = origFn.prototype;
                                })(a1);
                            } else if (name === 'nobab' || name === 'nofab') {
                                var Stub = function() { this._fn = []; };
                                Stub.prototype = {
                                    on: function(d, f) { if (!d && typeof f === 'function') try { f(); } catch (_) {} return this; },
                                    onDetected: function() { return this; },
                                    onNotDetected: function(f) { if (typeof f === 'function') try { f(); } catch (_) {} return this; },
                                    check: function() { return false; },
                                    emitEvent: function() { return this; },
                                    clearEvent: function() {},
                                    setOption: function() { return this; }
                                };
                                window.FuckAdBlock = window.BlockAdBlock = Stub;
                                window.fuckAdBlock = window.blockAdBlock = new Stub();
                            } else if (name === 'ra' || name === 'rc') {
                                (function(isClass, attrOrCls, selectorStr) {
                                    var run = function() {
                                        var list = (attrOrCls || '').split('|').filter(Boolean);
                                        var els = selectorStr ? document.querySelectorAll(selectorStr) : [document.documentElement, document.body];
                                        for (var e = 0; e < els.length; e++) {
                                            var el = els[e];
                                            if (!el) continue;
                                            for (var p = 0; p < list.length; p++) {
                                                if (isClass && el.classList) el.classList.remove(list[p]);
                                                else if (!isClass && el.removeAttribute) el.removeAttribute(list[p]);
                                            }
                                        }
                                    };
                                    document.addEventListener('DOMContentLoaded', run);
                                    setInterval(run, 600);
                                })(name === 'rc', a1, a2);
                            } else if (name === 'href-sanitizer') {
                                (function(selectorStr, transformArg) {
                                    if (!selectorStr) return;
                                    var sanitize = function() {
                                        try {
                                            var links = document.querySelectorAll(selectorStr);
                                            for (var l = 0; l < links.length; l++) {
                                                var a = links[l];
                                                var href = a.getAttribute('href');
                                                if (!href) continue;
                                                var paramName = (transformArg || '').replace(/^\?/, '');
                                                if (paramName) {
                                                    var u = new URL(href, location.href);
                                                    var target = u.searchParams.get(paramName);
                                                    if (target && /^https?:\/\//i.test(target)) {
                                                        a.setAttribute('href', target);
                                                    }
                                                }
                                            }
                                        } catch (_) {}
                                    };
                                    document.addEventListener('DOMContentLoaded', sanitize);
                                    setInterval(sanitize, 500);
                                })(a1, a2);
                            } else if (name === 'json-prune' || name === 'json-prune-fetch-response') {
                                (function(pathsStr) {
                                    var paths = (pathsStr || '').split(/\s+/).filter(Boolean);
                                    if (!paths.length) return;
                                    var origParse = JSON.parse;
                                    JSON.parse = function(txt, rev) {
                                        var res = origParse.call(this, txt, rev);
                                        if (res && typeof res === 'object') {
                                            for (var p = 0; p < paths.length; p++) prunePath(res, paths[p]);
                                        }
                                        return res;
                                    };
                                })(a1);
                            } else if (name === 'json-prune-xhr-response') {
                                (function(pathsStr) {
                                    var paths = (pathsStr || '').split(/\s+/).filter(Boolean);
                                    if (!paths.length) return;
                                    var origRespDesc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'response');
                                    var origTextDesc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'responseText');
                                    if (origTextDesc && origTextDesc.get) {
                                        Object.defineProperty(XMLHttpRequest.prototype, 'responseText', {
                                            configurable: true,
                                            get: function() {
                                                var raw = origTextDesc.get.call(this);
                                                try {
                                                    if (typeof raw === 'string' && raw.trim().charAt(0) === '{') {
                                                        var parsed = JSON.parse(raw);
                                                        for (var p = 0; p < paths.length; p++) prunePath(parsed, paths[p]);
                                                        return JSON.stringify(parsed);
                                                    }
                                                } catch (_) {}
                                                return raw;
                                            }
                                        });
                                    }
                                    if (origRespDesc && origRespDesc.get) {
                                        Object.defineProperty(XMLHttpRequest.prototype, 'response', {
                                            configurable: true,
                                            get: function() {
                                                var res = origRespDesc.get.call(this);
                                                if (res && typeof res === 'object' && !(res instanceof ArrayBuffer) && !(res instanceof Blob)) {
                                                    for (var p = 0; p < paths.length; p++) prunePath(res, paths[p]);
                                                }
                                                return res;
                                            }
                                        });
                                    }
                                })(a1);
                            } else if (name === 'rmnt' || name === 'remove-script-text') {
                                (function(nodeSel, needleStr) {
                                    var re = toRegExp(needleStr);
                                    var targetTag = nodeSel ? nodeSel.toLowerCase() : 'script';
                                    var cleanNodes = function(root) {
                                        if (!root || !root.querySelectorAll) return;
                                        var nodes = root.querySelectorAll(targetTag);
                                        for (var n = 0; n < nodes.length; n++) {
                                            var nd = nodes[n];
                                            var txt = nd.textContent || '';
                                            if (!re || re.test(txt)) {
                                                nd.textContent = '';
                                                if (nd.parentNode) nd.parentNode.removeChild(nd);
                                            }
                                        }
                                    };
                                    var obs = new MutationObserver(function(muts) {
                                        for (var m = 0; m < muts.length; m++) {
                                            var added = muts[m].addedNodes;
                                            for (var k = 0; k < added.length; k++) {
                                                var node = added[k];
                                                if (node.nodeType === 1) {
                                                    if (node.tagName && node.tagName.toLowerCase() === targetTag) {
                                                        var t = node.textContent || '';
                                                        if (!re || re.test(t)) {
                                                            node.textContent = '';
                                                            if (node.parentNode) node.parentNode.removeChild(node);
                                                        }
                                                    } else {
                                                        cleanNodes(node);
                                                    }
                                                }
                                            }
                                        }
                                    });
                                    obs.observe(document, { childList: true, subtree: true });
                                })(name === 'remove-script-text' ? 'script' : a1, name === 'remove-script-text' ? a1 : a2);
                            } else if (name === 'rpnt') {
                                (function(nodeSel, needleStr, repStr) {
                                    var re = toRegExp(needleStr);
                                    var targetTag = nodeSel ? nodeSel.toLowerCase() : 'script';
                                    if (!re) return;
                                    var obs = new MutationObserver(function(muts) {
                                        for (var m = 0; m < muts.length; m++) {
                                            var added = muts[m].addedNodes;
                                            for (var k = 0; k < added.length; k++) {
                                                var node = added[k];
                                                if (node.nodeType === 1 && node.tagName && node.tagName.toLowerCase() === targetTag) {
                                                    var txt = node.textContent || '';
                                                    if (re.test(txt)) {
                                                        node.textContent = txt.replace(re, repStr || '');
                                                    }
                                                }
                                            }
                                        }
                                    });
                                    obs.observe(document, { childList: true, subtree: true });
                                })(a1, a2, a3);
                            } else if (name === 'set-local-storage-item' || name === 'set-session-storage-item') {
                                (function(isSession, k, v) {
                                    if (!k) return;
                                    var store = isSession ? window.sessionStorage : window.localStorage;
                                    if (!store) return;
                                    if (v === '\u0024remove\u0024') store.removeItem(k);
                                    else store.setItem(k, v === 'emptyStr' ? '' : v);
                                })(name === 'set-session-storage-item', a1, a2);
                            } else if (name === 'set-cookie') {
                                (function(k, v) {
                                    if (k) document.cookie = k + '=' + (v || '') + '; path=/';
                                })(a1, a2);
                            } else if (name === 'remove-cookie') {
                                (function(needleStr) {
                                    var re = toRegExp(needleStr);
                                    var parts = (document.cookie || '').split(';');
                                    for (var c = 0; c < parts.length; c++) {
                                        var cname = parts[c].split('=')[0].trim();
                                        if (cname && (!re || re.test(cname))) {
                                            document.cookie = cname + '=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
                                        }
                                    }
                                })(a1);
                            } else if (name === 'nowebrtc') {
                                try {
                                    window.RTCPeerConnection = function() { throw new Error('blocked'); };
                                    window.webkitRTCPeerConnection = window.RTCPeerConnection;
                                } catch (_) {}
                            }
                        } catch (_) {}
                    }
                }

                function installCosmeticStyle(domainSel, genericSel, excludedSel) {
                    var excludedMap = {};
                    for (var e = 0; e < excludedSel.length; e++) excludedMap[excludedSel[e]] = true;

                    var combined = [];
                    for (var d = 0; d < domainSel.length; d++) {
                        if (!excludedMap[domainSel[d]]) combined.push(domainSel[d]);
                    }
                    for (var g = 0; g < genericSel.length; g++) {
                        if (!excludedMap[genericSel[g]]) combined.push(genericSel[g]);
                    }
                    if (!combined.length) return;

                    function applyNow() {
                        var parent = document.head || document.documentElement;
                        if (!parent) return false;
                        var style = document.getElementById('__velocity_ubo_css');
                        if (style && style.getAttribute('data-url') === location.href) return true;
                        if (!style) {
                            style = document.createElement('style');
                            style.id = '__velocity_ubo_css';
                            parent.appendChild(style);
                        } else {
                            style.textContent = '';
                        }
                        style.setAttribute('data-url', location.href);
                        var sheet = style.sheet;
                        if (!sheet) return true;
                        var decl = '{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;}';
                        for (var i = 0; i < combined.length; i += 50) {
                            var slice = combined.slice(i, i + 50);
                            try {
                                sheet.insertRule(slice.join(',') + decl, sheet.cssRules.length);
                            } catch (_) {
                                for (var k = 0; k < slice.length; k++) {
                                    try { sheet.insertRule(slice[k] + decl, sheet.cssRules.length); } catch (__) {}
                                }
                            }
                        }
                        return true;
                    }

                    if (!applyNow()) {
                        var obs = new MutationObserver(function() {
                            if (applyNow()) obs.disconnect();
                        });
                        obs.observe(document, { childList: true, subtree: true });
                    }
                }

                if (window.VelocityUBlockBridge && window.VelocityUBlockBridge.getDocumentStartConfig) {
                    var raw = window.VelocityUBlockBridge.getDocumentStartConfig(location.href);
                    window.__velocityRunUbo(raw);
                }
            } catch (_) {}
        })();
    """.trimIndent()
}

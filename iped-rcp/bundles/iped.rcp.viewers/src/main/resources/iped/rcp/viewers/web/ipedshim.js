/*
 * Shim of the pages of the IPED web viewers (task T128; research R15.5 and R15.6).
 *
 * The application injects it at the start of the <head> of a page, after the meta charset,
 * before the scripts of the page (BrowserShims, WebPageAssembler), with its options in
 * window.__ipedConfig. It changes nothing in the evidence shown and loads nothing:
 *  - the user agent gets " JavaFX": chat.js and threema.js, saved in the HTML of the chats of
 *    existing cases, behave as an exported report without it (they remove the attachment
 *    boxes and navigate to evidence paths, chat.js:2,18,34,138);
 *  - window.close() does nothing: SWT disposes the Browser of the viewer when a page closes
 *    its window, and the legacy JavaFX WebView ignored it;
 *  - a click on a link (an HTML or SVG a, with href or the older xlink:href, or an area) to another
 *    page does nothing, and window.open gives no window:
 *    the navigation veto of the application stops a navigation only after the engine sent its
 *    request (the Edge WebView2 raises NavigationStarting after the request is on its way, and a
 *    refused new window still opens a connection to its origin: spike S1), so the page must not
 *    start them. Fragments of the document, the empty href (which reloads the item) and
 *    javascript: links stay;
 *  - window.app and window.msgApp, as the legacy viewers exposed them, forward to the
 *    BrowserFunctions of the application. On Edge (SWT 3.126) a BrowserFunction is defined
 *    only after the inline scripts of the page ran (spike S1): the objects exist at once and
 *    call the functions when a method runs, which is an event of the page (a click);
 *  - the violations of the Content-Security-Policy go to the application
 *    (__ipedViolation), queued until that function exists;
 *  - no WebRTC (task T128 (c)): a peer connection sends its STUN and its media over UDP
 *    outside the proxy of the browser process, which the dead proxy of the application does
 *    not hold, and the WebView2 ignores the switch that would keep WebRTC off UDP
 *    (--force-webrtc-ip-handling-policy, read by the content shell of Chromium only). The
 *    profile preference that does it is set by the application (BrowserDataFolder); here, as a
 *    second layer, the peer connection constructors of this window and of the frames found
 *    after each change of the document throw (the legacy JavaFX WebView had no WebRTC).
 *
 * ASCII only, and no closing script tag: the text goes inline into a script element.
 */
(function () {
    'use strict';
    var config = window.__ipedConfig || {};

    try {
        var agent = navigator.userAgent;
        if (agent.indexOf('JavaFX') < 0) {
            var shimmed = agent + ' JavaFX';
            Object.defineProperty(navigator, 'userAgent', {
                configurable: true,
                get: function () {
                    return shimmed;
                }
            });
        }
    } catch (e) {
        // a navigator that cannot take the property: the page sees the engine's agent
    }

    try {
        window.close = function () {
        };
        window.open = function () {
            return null;
        };
    } catch (e) {
        // read-only in this engine
    }

    var RTC_NAMES = ['RTCPeerConnection', 'webkitRTCPeerConnection'];

    function refuseWebRtc() {
        throw new TypeError('WebRTC is not available in the IPED viewers');
    }

    // the peer connection constructors of a window throw; a window of another origin is left
    function withoutWebRtc(view) {
        try {
            for (var i = 0; i < RTC_NAMES.length; i++) {
                var name = RTC_NAMES[i];
                if (view && name in view && view[name] !== refuseWebRtc) {
                    Object.defineProperty(view, name, {
                        configurable: false,
                        enumerable: false,
                        writable: false,
                        value: refuseWebRtc
                    });
                }
            }
        } catch (e) {
            // a frame of another origin, or a property this engine does not let change
        }
    }

    function withoutFrameWebRtc() {
        try {
            for (var i = 0; i < window.length; i++) {
                withoutWebRtc(window[i]);
            }
        } catch (e) {
            // a frame went away
        }
    }

    withoutWebRtc(window);
    try {
        new MutationObserver(withoutFrameWebRtc).observe(document, { childList: true, subtree: true });
    } catch (e) {
        // no observer in this engine
    }

    var XLINK = 'http://www.w3.org/1999/xlink';

    function withoutFragment(url) {
        var hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    function hasXlinkHref(element) {
        return typeof element.hasAttributeNS === 'function' && element.hasAttributeNS(XLINK, 'href');
    }

    // the link (an HTML or SVG a, or an area) that holds the target of an event, or null. An SVG
    // link may name its target only in xlink:href, an attribute of the XLink namespace that the
    // selector a[href] does not match, so the ancestors are looked at one by one
    function linkOf(target) {
        var node = target && target.nodeType === 3 ? target.parentNode : target;
        for (; node && node.nodeType === 1; node = node.parentNode) {
            var name = node.localName;
            if ((name === 'a' || name === 'area') && (node.hasAttribute('href') || hasXlinkHref(node))) {
                return node;
            }
        }
        return null;
    }

    // a link to another page: its href, resolved; null for one that stays on this page
    function otherPage(element) {
        var raw = element.href;
        if (raw && typeof raw === 'object' && typeof raw.baseVal === 'string') {
            // SVG link: href, else the older xlink:href
            raw = raw.baseVal || element.getAttribute('href')
                    || (hasXlinkHref(element) ? element.getAttributeNS(XLINK, 'href') : null);
        }
        if (typeof raw !== 'string') {
            return null;
        }
        var url;
        try {
            url = new URL(raw, document.baseURI);
        } catch (e) {
            return null;
        }
        if (url.protocol === 'javascript:') {
            return null;
        }
        return withoutFragment(url.href) === withoutFragment(location.href) ? null : url.href;
    }

    function keepOnThePage(event) {
        var link = linkOf(event.target);
        if (link && otherPage(link) !== null) {
            event.preventDefault();
        }
    }

    document.addEventListener('click', keepOnThePage, true);
    document.addEventListener('auxclick', keepOnThePage, true);

    function bridge(name) {
        return function () {
            var target = window[name];
            if (typeof target !== 'function') {
                return undefined;
            }
            return target.apply(window, Array.prototype.slice.call(arguments));
        };
    }

    if (config.app) {
        window.app = {
            open: bridge('__ipedOpen'),
            check: bridge('__ipedCheck'),
            isChecked: bridge('__ipedCheckedOf'),
            openExternal: bridge('__ipedOpenExternal')
        };
    }
    if (config.msgApp) {
        window.msgApp = {
            selectMessage: bridge('__ipedSelectMsg'),
            isSelected: bridge('__ipedSelectedOf')
        };
    }

    var MAX_PENDING = 200;
    var pending = [];

    function flush() {
        var report = window.__ipedViolation;
        if (typeof report !== 'function') {
            return;
        }
        while (pending.length > 0) {
            var line = pending.shift();
            try {
                report(line);
            } catch (e) {
                return;
            }
        }
    }

    document.addEventListener('securitypolicyviolation', function (event) {
        if (pending.length < MAX_PENDING) {
            pending.push(String(event.violatedDirective) + ' ' + String(event.blockedURI));
        }
        flush();
    }, true);
    window.addEventListener('load', flush);
    window.__ipedFlushViolations = flush;
})();

/*
 * Shim of the map page of the IPED RCP analysis UI (task T137; research R15.7).
 *
 * The application puts it first in the <head> of the map page of iped-geo (main.html), with the
 * options of the page in window.__ipedMapConfig ({gen, tiles}), before the scripts of the page:
 *  - window.app is the object the legacy JavaFX map exposed (JSInterfaceFunctionsOpenStreet):
 *    every method the pages call (L.KML.js, main.html, toolbar.html) forwards to a BrowserFunction
 *    of the application (__ipedMap*), with the generation of the page, so a page the application
 *    replaced is ignored. On Edge (SWT 3.126) a BrowserFunction is defined only after the inline
 *    scripts of the page ran (spike S1): the methods call the functions when they run, which is an
 *    event of the page (a click). The selection by area or radius goes in blocks of 2000 marker
 *    ids (the arguments of a BrowserFunction go in the URL of a request on WebKitGTK);
 *  - alert() writes to the log of the application (the legacy WebView sent it to the console),
 *    queued until the page loaded, never a dialog;
 *  - the page signals that it loaded (__ipedMapReady), after the initialize() of its body;
 *  - the context menu of the engine and the reload keys (F5, Ctrl+R, Ctrl+Shift+R, Ctrl+F5) are
 *    off: a reload would drop the page the application assembled and the state of its markers
 *    (divergence DV-99); F12 still opens the DevTools;
 *  - a click on a link to another page does nothing, window.open gives no window and
 *    window.close does nothing (as the shim of the web viewers): the navigation veto of the
 *    application stops a navigation only after the engine sent its request. The fragment links
 *    of the page (the toolbar's <a href="#">) stay;
 *  - no WebRTC (task T128 (c)), as in the web viewers;
 *  - the violations of the Content-Security-Policy go to the application (__ipedViolation, the
 *    report every browser of the application has), queued until that function exists;
 *  - in the Google mode, a failure to load the script of the Maps JavaScript API (script#mapsapi,
 *    which the dead proxy of the application lets reach the hosts of Google Maps, task T137 (b))
 *    goes to the application (__ipedMapApi, a WARN of its log), once the function exists.
 *
 * ASCII only, and no closing script tag: the text goes inline into a script element.
 */
(function () {
    'use strict';
    var config = window.__ipedMapConfig || {};
    var generation = typeof config.gen === 'number' ? config.gen : 0;

    function call(name, args) {
        var target = window[name];
        if (typeof target !== 'function') {
            return undefined;
        }
        try {
            return target.apply(window, args);
        } catch (e) {
            return undefined;
        }
    }

    // the log of the page: alerts and the errors of its scripts, flushed once the
    // BrowserFunction exists (after the inline scripts)
    var MAX_NOTES = 200;
    var notes = [];

    function flushNotes() {
        if (typeof window.__ipedMapNote !== 'function') {
            return;
        }
        while (notes.length > 0) {
            call('__ipedMapNote', [generation, notes.shift()]);
        }
    }

    function note(text) {
        if (notes.length < MAX_NOTES) {
            notes.push(String(text));
        }
        flushNotes();
    }

    window.__ipedMapLog = note;

    try {
        window.alert = function (text) {
            note('alert: ' + text);
        };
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
        throw new TypeError('WebRTC is not available in the IPED map');
    }

    for (var r = 0; r < RTC_NAMES.length; r++) {
        try {
            if (RTC_NAMES[r] in window) {
                Object.defineProperty(window, RTC_NAMES[r], {
                    configurable: false,
                    enumerable: false,
                    writable: false,
                    value: refuseWebRtc
                });
            }
        } catch (e) {
            // a property this engine does not let change
        }
    }

    var SELECTION_BLOCK = 2000;

    window.app = {
        selectMarkerBF: function (markers) {
            var ids = [];
            if (markers && typeof markers.length === 'number') {
                for (var i = 0; i < markers.length; i++) {
                    ids.push(String(markers[i]));
                }
            }
            var blocks = Math.max(1, Math.ceil(ids.length / SELECTION_BLOCK));
            for (var b = 0; b < blocks; b++) {
                call('__ipedMapSelect', [generation, b, blocks,
                        ids.slice(b * SELECTION_BLOCK, (b + 1) * SELECTION_BLOCK)]);
            }
        },
        markerMouseClickedBF: function (markerId, button, modifiers) {
            call('__ipedMapClick', [generation, String(markerId), Number(button) || 0,
                    modifiers === undefined || modifiers === null ? '' : String(modifiers)]);
        },
        markerMouseDblClickedBF: function (markerId, button) {
            window.app.markerMouseClickedBF(markerId, button, '');
        },
        markerMousePressedBF: function (markerId) {
        },
        markerMouseReleasedBF: function (markerId) {
        },
        markerMouseEnteredBF: function (markerId) {
        },
        markerMouseExitedBF: function (markerId) {
        },
        checkMarkerBF: function (markerId, checked) {
            call('__ipedMapCheck', [generation, String(markerId), checked === true || checked === 'true']);
        },
        exportKmlBF: function () {
            call('__ipedMapKml', [generation]);
        },
        alert: function (text) {
            note('app.alert: ' + text);
        },
        getMap: function () {
            return {
                fireChangeTileServer: function () {
                    call('__ipedMapTiles', [generation]);
                }
            };
        }
    };

    function withoutFragment(url) {
        var hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    function linkOf(target) {
        var node = target && target.nodeType === 3 ? target.parentNode : target;
        for (; node && node.nodeType === 1; node = node.parentNode) {
            var name = node.localName;
            if ((name === 'a' || name === 'area')
                    && (node.hasAttribute('href') || (typeof node.hasAttributeNS === 'function'
                            && node.hasAttributeNS('http://www.w3.org/1999/xlink', 'href')))) {
                return node;
            }
        }
        return null;
    }

    function keepOnThePage(event) {
        var link = linkOf(event.target);
        if (!link) {
            return;
        }
        var raw = link.href;
        if (raw && typeof raw === 'object' && typeof raw.baseVal === 'string') {
            raw = raw.baseVal || link.getAttribute('href')
                    || link.getAttributeNS('http://www.w3.org/1999/xlink', 'href');
        }
        if (typeof raw !== 'string') {
            return;
        }
        var url;
        try {
            url = new URL(raw, document.baseURI);
        } catch (e) {
            event.preventDefault();
            return;
        }
        if (url.protocol === 'javascript:') {
            return;
        }
        if (withoutFragment(url.href) !== withoutFragment(location.href)) {
            event.preventDefault();
        }
    }

    document.addEventListener('click', keepOnThePage, true);
    document.addEventListener('auxclick', keepOnThePage, true);

    // no context menu of the engine, as in the legacy map where L.KML.js stops it
    document.addEventListener('contextmenu', function (event) {
        event.preventDefault();
    }, true);

    // no reload: F5, Ctrl+F5, Ctrl+R, Ctrl+Shift+R (and the Meta key on macOS)
    window.addEventListener('keydown', function (event) {
        var key = event.key;
        var reload = key === 'F5' || key === 'BrowserRefresh'
                || ((event.ctrlKey || event.metaKey) && (key === 'r' || key === 'R'));
        if (reload) {
            event.preventDefault();
            event.stopImmediatePropagation();
        }
    }, true);

    // the Maps JavaScript API of the Google mode (task T137 (b)): the error event of its script does
    // not bubble, so a listener of the capture phase of the window sees it
    var apiFailed = false;
    var apiReported = false;

    function flushApi() {
        if (apiFailed && !apiReported && typeof window.__ipedMapApi === 'function') {
            apiReported = true;
            call('__ipedMapApi', [generation]);
        }
    }

    window.addEventListener('error', function (event) {
        var target = event.target;
        if (target && target.nodeType === 1 && target.localName === 'script' && target.id === 'mapsapi') {
            apiFailed = true;
            note('the Maps JavaScript API did not load');
            flushApi();
        }
    }, true);

    var MAX_PENDING = 200;
    var pending = [];

    function flushViolations() {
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
        flushViolations();
    }, true);
    window.__ipedFlushViolations = flushViolations;

    // the page loaded: this listener runs before the onload handler of its body, which makes
    // the map (initialize()), so the signal waits for the end of the load event; then the
    // application may send its commands. It also asks again when the engine reports the end of
    // the navigation, in case this call came before the BrowserFunction existed
    window.addEventListener('load', function () {
        setTimeout(function () {
            window.__ipedMapLoaded = true;
            flushNotes();
            flushViolations();
            flushApi();
            call('__ipedMapReady', [generation]);
        }, 0);
    });
    window.__ipedMapAnnounce = function () {
        flushApi();
        if (window.__ipedMapLoaded) {
            flushNotes();
            flushViolations();
            call('__ipedMapReady', [generation]);
        }
    };
})();

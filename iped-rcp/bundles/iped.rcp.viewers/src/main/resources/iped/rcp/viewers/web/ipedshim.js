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
 *  - window.app and window.msgApp, as the legacy viewers exposed them, forward to the
 *    BrowserFunctions of the application. On Edge (SWT 3.126) a BrowserFunction is defined
 *    only after the inline scripts of the page ran (spike S1): the objects exist at once and
 *    call the functions when a method runs, which is an event of the page (a click);
 *  - the violations of the Content-Security-Policy go to the application
 *    (__ipedViolation), queued until that function exists.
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
    } catch (e) {
        // read-only in this engine
    }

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

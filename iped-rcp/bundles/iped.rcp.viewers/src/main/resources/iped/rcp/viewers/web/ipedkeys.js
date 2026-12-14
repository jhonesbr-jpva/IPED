/*
 * Keyboard shim of the IPED web viewers (task T128; research R15.5; inventory KB-07).
 *
 * The Edge WebView2 of SWT 3.126 delivers no key event to SWT, so the key bindings of the
 * workbench window do not fire while the focus is inside a Browser; in the legacy UI those
 * shortcuts were global (App.java:899-929). A keydown listener in the capture phase of the
 * window hands the window shortcuts the application lists in window.__ipedKeyConfig to the
 * BrowserFunction __ipedKey, which runs the command of the binding; the page never sees
 * those keys. Every other key goes on to the page and to the engine (F12, Ctrl+Shift+I, F5,
 * Ctrl+R, Ctrl+P, Ctrl+S: user decision DS-05 (b); Alt+Left/Right reach the navigation veto).
 *
 * Each entry of window.__ipedKeyConfig: {id, ctrl, alt, shift, meta, key}, where key is the
 * lower-case character of the key, or the name of the KeyboardEvent.key of a named key (F5,
 * ArrowLeft...). Installed once per document: by the head injection, or by the application
 * with execute after the page loads.
 *
 * ASCII only, and no closing script tag: the text goes inline into a script element.
 */
(function () {
    'use strict';
    if (window.__ipedKeysInstalled) {
        return;
    }
    var keys = window.__ipedKeyConfig;
    if (!keys || !keys.length) {
        return;
    }
    window.__ipedKeysInstalled = true;

    function printable(text) {
        return /^[\x20-\x7e]$/.test(text);
    }

    function matches(event, key) {
        if (event.ctrlKey !== key.ctrl || event.altKey !== key.alt || event.shiftKey !== key.shift
                || event.metaKey !== key.meta) {
            return false;
        }
        var pressed = event.key;
        if (typeof pressed !== 'string' || pressed.length === 0) {
            return false;
        }
        if (key.key.length !== 1) {
            return pressed === key.key;
        }
        if (pressed.length === 1 && printable(pressed)) {
            return pressed.toLowerCase() === key.key;
        }
        // a layout without that character (Cyrillic, Greek...): the key of the US layout
        var code = typeof event.code === 'string' ? event.code : '';
        return code === 'Key' + key.key.toUpperCase() || code === 'Digit' + key.key;
    }

    window.addEventListener('keydown', function (event) {
        for (var i = 0; i < keys.length; i++) {
            if (matches(event, keys[i])) {
                event.preventDefault();
                event.stopImmediatePropagation();
                if (!event.repeat) {
                    var forward = window.__ipedKey;
                    if (typeof forward === 'function') {
                        forward(keys[i].id);
                    }
                }
                return;
            }
        }
    }, true);
})();

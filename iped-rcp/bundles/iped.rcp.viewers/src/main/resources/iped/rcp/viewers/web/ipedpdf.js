/*
 * Page script of the PDF viewer of the preview (task T136; user decision DS-01 (a) of 2026-12-08;
 * research R15.8 and R15.11, spike S2).
 *
 * The application serves the page of pdf.js (web/viewer.html of the pdf.js 6.5.438 legacy dist,
 * PdfJsPage) with this classic script in its head, before the modules of pdf.js, and its options
 * in a JSON data block (id ipedPdfConfig: base URL of the dist, URL of the item, locale, theme,
 * terms, toolbar, minimum engine). It runs before pdf.js and:
 *  - keeps localStorage in memory: pdf.js stores the view history of every document (its
 *    fingerprint) and its preferences there, which would stay in the data folder of the engine;
 *  - sets the options of the viewer on webviewerloaded, before pdf.js reads them: the document is
 *    the item served by the local delivery, by byte ranges (disableAutoFetch, disableStream),
 *    scripting and the annotation editor off, no history, the sidebar closed, the locale of IPED,
 *    the theme of the viewer frame (viewerCssTheme; the pages are shown as they are) and the
 *    absolute URLs of the worker, cmaps, fonts, wasm decoders and ICC profiles of the dist;
 *  - replaces the download of pdf.js (the button, Ctrl+S) by __ipedSavePdf: the application saves
 *    a copy with its own file dialog, and the engine never downloads anything;
 *  - hides "Open file" and refuses Ctrl+O and dropped files: only the item is shown;
 *  - forwards a click on a link of the document to another page to __ipedPdfLink (the application
 *    opens http, https and mailto in the browser of the system, as the legacy viewer did) and never
 *    lets the page navigate to it; the destinations inside the document stay with pdf.js;
 *  - highlights the terms of the query with the find of pdf.js (whole words, any case, every
 *    match), and moves to the previous or next match without wrapping (__ipedPdf.next);
 *  - reports to the application: pdf.js did not start in this engine (__ipedPdfFailed), the
 *    document could not be opened (__ipedPdfError), the document loaded (__ipedPdfLoaded), the
 *    image of the current page for "copy viewer image" (__ipedPdfImage) and the violations of the
 *    policy of the page (__ipedViolation, the report every browser of the application has).
 * Every call carries the stamp of the input first (config.stamp, a string), so the application
 * drops what a page of an older input reports. The BrowserFunctions of the application may not
 * exist yet when the page starts (spike S1): calls wait in a queue, flushed when they appear.
 *
 * ASCII only.
 */
(function () {
    'use strict';

    var configNode = document.getElementById('ipedPdfConfig');
    var config;
    try {
        config = JSON.parse(configNode ? configNode.textContent : '{}');
    } catch (e) {
        config = {};
    }
    var terms = Array.isArray(config.terms) ? config.terms : [];
    var stamp = String(config.stamp || '');

    var state = {
        phase: 'loading',
        pages: 0,
        reason: null,
        saveRequests: 0,
        downloads: 0,
        links: [],
        toolbar: config.toolbar !== false
    };
    window.__ipedPdf = state;

    // ---- calls to the application, queued until the BrowserFunction exists --------------------
    var queue = [];
    var flushTimer = null;
    var flushDeadline = 0;

    function flush() {
        var pending = queue;
        queue = [];
        for (var i = 0; i < pending.length; i++) {
            var fn = window[pending[i].name];
            if (typeof fn === 'function') {
                try {
                    fn.apply(window, pending[i].args);
                } catch (e) {
                    // the application side logs its own failures
                }
            } else {
                queue.push(pending[i]);
            }
        }
        if (queue.length === 0 || Date.now() > flushDeadline) {
            if (flushTimer !== null) {
                clearInterval(flushTimer);
                flushTimer = null;
            }
        }
    }

    function call(name) {
        var args = Array.prototype.slice.call(arguments, 1);
        var fn = window[name];
        if (typeof fn === 'function' && queue.length === 0) {
            try {
                return fn.apply(window, args);
            } catch (e) {
                return undefined;
            }
        }
        queue.push({ name: name, args: args });
        flushDeadline = Date.now() + 20000;
        if (flushTimer === null) {
            flushTimer = setInterval(flush, 50);
        }
        return undefined;
    }
    state.flush = flush;

    // ---- localStorage in memory -----------------------------------------------------------------
    var memory = Object.create(null);
    var storage = {
        getItem: function (key) {
            key = String(key);
            return Object.prototype.hasOwnProperty.call(memory, key) ? memory[key] : null;
        },
        setItem: function (key, value) {
            memory[String(key)] = String(value);
        },
        removeItem: function (key) {
            delete memory[String(key)];
        },
        clear: function () {
            memory = Object.create(null);
        },
        key: function (index) {
            var keys = Object.keys(memory);
            return index >= 0 && index < keys.length ? keys[index] : null;
        },
        get length() {
            return Object.keys(memory).length;
        }
    };
    try {
        Object.defineProperty(window, 'localStorage', {
            configurable: true,
            enumerable: true,
            get: function () {
                return storage;
            }
        });
    } catch (e) {
        state.storageShim = String(e);
    }
    state.memoryStorage = storage;

    // ---- violations of the policy of the page (logged by the application at DEBUG) -------------
    state.violations = [];
    document.addEventListener('securitypolicyviolation', function (event) {
        var line = String(event.effectiveDirective || event.violatedDirective) + ' '
                + String(event.blockedURI || '') + ' ' + String(event.sourceFile || '') + ':'
                + String(event.lineNumber || 0);
        state.violations.push(line);
        call('__ipedViolation', line);
    });

    // ---- failures -------------------------------------------------------------------------------
    function failed(reason) {
        if (state.phase === 'failed') {
            return;
        }
        state.phase = 'failed';
        state.reason = String(reason);
        call('__ipedPdfFailed', stamp, state.reason);
    }

    var engine = /\bChrome\/(\d+)/.exec(navigator.userAgent);
    if (engine && config.minChrome && Number(engine[1]) < config.minChrome) {
        failed('engine Chrome/' + engine[1] + ' below ' + config.minChrome);
    }
    var scriptErrors = [];
    window.addEventListener('error', function (event) {
        if (!window.PDFViewerApplication) {
            scriptErrors.push(String(event.message || event.type));
        }
    }, true);
    window.addEventListener('load', function () {
        if (!window.PDFViewerApplication || !window.PDFViewerApplicationOptions) {
            failed('pdf.js did not start' + (scriptErrors.length ? ': ' + scriptErrors.join('; ') : ''));
        }
    });

    // ---- what the page may not do ---------------------------------------------------------------
    function linkOf(target) {
        for (var node = target; node && node !== document; node = node.parentNode) {
            if (node.nodeType === 1 && (node.localName === 'a' || node.localName === 'area')
                    && node.hasAttribute('href')) {
                return node;
            }
        }
        return null;
    }

    function withoutFragment(url) {
        var hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    function leavesTheDocument(link) {
        var href = link.href;
        return typeof href === 'string' && href !== ''
                && withoutFragment(href) !== withoutFragment(String(window.location.href));
    }

    document.addEventListener('click', function (event) {
        var link = linkOf(event.target);
        if (!link || !leavesTheDocument(link)) {
            return;
        }
        event.preventDefault();
        event.stopImmediatePropagation();
        if (event.button === 0) {
            state.links.push(link.href);
            call('__ipedPdfLink', stamp, link.href);
        }
    }, true);
    document.addEventListener('auxclick', function (event) {
        var link = linkOf(event.target);
        if (link && leavesTheDocument(link)) {
            event.preventDefault();
            event.stopImmediatePropagation();
        }
    }, true);
    window.addEventListener('keydown', function (event) {
        var key = String(event.key || '').toLowerCase();
        if ((event.ctrlKey || event.metaKey) && !event.altKey && key === 'o') {
            event.preventDefault();
            event.stopImmediatePropagation();
        }
    }, true);
    window.addEventListener('dragover', function (event) {
        event.preventDefault();
        event.stopImmediatePropagation();
        if (event.dataTransfer) {
            event.dataTransfer.dropEffect = 'none';
        }
    }, true);
    window.addEventListener('drop', function (event) {
        event.preventDefault();
        event.stopImmediatePropagation();
    }, true);

    // ---- toolbar of the viewer (the "show/hide toolbar" of the part) -----------------------------
    function applyToolbar() {
        document.documentElement.classList.toggle('ipedNoToolbar', !state.toolbar);
    }
    state.setToolbar = function (visible) {
        state.toolbar = !!visible;
        applyToolbar();
    };
    applyToolbar();

    // ---- options of pdf.js ----------------------------------------------------------------------
    var base = String(config.base || '');
    document.addEventListener('webviewerloaded', function () {
        var app = window.PDFViewerApplication;
        var options = window.PDFViewerApplicationOptions;
        if (!app || !options) {
            return;
        }
        var values = {
            disablePreferences: true,
            defaultUrl: String(config.file || ''),
            disableAutoFetch: true,
            disableStream: true,
            disableRange: false,
            disableHistory: true,
            historyUpdateUrl: false,
            viewOnLoad: 1,
            sidebarViewOnLoad: 0,
            enableScripting: false,
            annotationEditorMode: -1,
            enableAltText: false,
            enableAltTextModelDownload: false,
            enableGuessAltText: false,
            enableNewAltTextWhenAddingImage: false,
            enableSignatureEditor: false,
            enableComment: false,
            enableHighlightFloatingButton: false,
            enableAutoLinking: false,
            pdfBugEnabled: false,
            externalLinkTarget: 0,
            viewerCssTheme: config.dark ? 2 : 1,
            localeProperties: { lang: String(config.locale || 'en-US') },
            workerSrc: base + 'build/pdf.worker.mjs',
            rendererSrc: base + 'build/pdf.renderer.mjs',
            sandboxBundleSrc: '',
            debuggerSrc: base + 'web/debugger.mjs',
            cMapUrl: base + 'web/cmaps/',
            standardFontDataUrl: base + 'web/standard_fonts/',
            wasmUrl: base + 'web/wasm/',
            iccUrl: base + 'web/iccs/',
            imageResourcesPath: base + 'web/images/'
        };
        for (var name in values) {
            if (Object.prototype.hasOwnProperty.call(values, name)) {
                options.set(name, values[name]);
            }
        }
        // the download of pdf.js saves through the application (bound when the viewer starts)
        var save = function () {
            state.saveRequests++;
            call('__ipedSavePdf', stamp);
            return Promise.resolve();
        };
        app.downloadOrSave = save;
        app.download = save;
        app.save = save;
        app.initializedPromise.then(function () {
            var bus = app.eventBus;
            // the document is open once its first page is set up: documentloaded comes only after
            // the whole file was downloaded, which a document read by byte ranges never is
            bus.on('pagesinit', function () {
                state.phase = 'loaded';
                state.pages = app.pagesCount;
                call('__ipedPdfLoaded', stamp, app.pagesCount);
                find('', false);
            });
            bus.on('documenterror', function (event) {
                state.phase = 'error';
                state.reason = String(event && event.reason ? event.reason : (event && event.message) || 'error');
                call('__ipedPdfError', stamp, state.reason);
            });
            if (app.downloadManager) {
                var manager = app.downloadManager;
                var refused = function () {
                    state.downloads++;
                };
                manager.download = refused;
                manager.downloadData = refused;
                manager.openOrDownloadData = refused;
            }
        }, function (error) {
            failed('pdf.js did not initialize: ' + error);
        });
    });

    // ---- terms of the query ---------------------------------------------------------------------
    function find(type, findPrevious) {
        var app = window.PDFViewerApplication;
        if (!app || !app.eventBus || terms.length === 0) {
            return;
        }
        app.eventBus.dispatch('find', {
            source: state,
            type: type,
            query: terms,
            caseSensitive: false,
            entireWord: true,
            highlightAll: true,
            findPrevious: !!findPrevious,
            matchDiacritics: true
        });
    }

    function hasMatchBeyond(controller, pagesCount, forward) {
        var matches = controller.pageMatches || [];
        var selected = controller.selected || { pageIdx: -1, matchIdx: -1 };
        if (selected.pageIdx < 0) {
            return true;
        }
        var page;
        if (forward) {
            if (matches[selected.pageIdx] && selected.matchIdx < matches[selected.pageIdx].length - 1) {
                return true;
            }
            for (page = selected.pageIdx + 1; page < pagesCount; page++) {
                if (!matches[page] || matches[page].length > 0) {
                    return true;
                }
            }
            return false;
        }
        if (selected.matchIdx > 0) {
            return true;
        }
        for (page = selected.pageIdx - 1; page >= 0; page--) {
            if (!matches[page] || matches[page].length > 0) {
                return true;
            }
        }
        return false;
    }

    /** The previous or next match of the terms, without wrapping (legacy scrollToNextHit). */
    state.next = function (forward) {
        var app = window.PDFViewerApplication;
        if (!app || !app.findController || terms.length === 0) {
            return;
        }
        if (!hasMatchBeyond(app.findController, app.pagesCount, !!forward)) {
            return;
        }
        find('again', !forward);
    };

    // ---- image of the current page ("copy viewer image": scale 2, with the rotation) -------------
    var CHUNK = 262144;
    state.snapshot = function (request) {
        var app = window.PDFViewerApplication;
        if (!app || !app.pdfDocument) {
            call('__ipedPdfImage', stamp, request, 0, 0, '');
            return;
        }
        var number = app.page;
        var rotation = app.pdfViewer ? app.pdfViewer.pagesRotation : 0;
        app.pdfDocument.getPage(number).then(function (page) {
            var viewport = page.getViewport({ scale: 2, rotation: (page.rotate + rotation) % 360 });
            var canvas = document.createElement('canvas');
            canvas.width = Math.ceil(viewport.width);
            canvas.height = Math.ceil(viewport.height);
            var context = canvas.getContext('2d');
            context.fillStyle = '#ffffff';
            context.fillRect(0, 0, canvas.width, canvas.height);
            return page.render({ canvasContext: context, canvas: canvas, viewport: viewport, background: '#ffffff' }).promise
                .then(function () {
                    var url = canvas.toDataURL('image/png');
                    var data = url.substring(url.indexOf(',') + 1);
                    var count = Math.max(1, Math.ceil(data.length / CHUNK));
                    for (var i = 0; i < count; i++) {
                        call('__ipedPdfImage', stamp, request, i, count, data.substring(i * CHUNK, (i + 1) * CHUNK));
                    }
                });
        }).catch(function () {
            call('__ipedPdfImage', stamp, request, 0, 0, '');
        });
    };
})();

/*
 * Highlight and hit navigation of the IPED web viewers (task T128; research R15.4): a port of
 * the legacy HtmlViewer (HtmlViewer.java:341-614), which walked the DOM of the JavaFX WebView
 * from Java. The options come in window.__ipedConfig.highlight:
 *   terms       the terms to highlight (the query terms), matched without case;
 *   scrollId    the id of the element to scroll to once loaded (legacy idToScroll), or null;
 *   scrollName  the name of the element to scroll to once loaded (legacy nameToScroll), or null.
 *
 * As the legacy viewer: only text inside the body is searched, never inside script or style;
 * each hit becomes a span with the id ipedHit-<n> and the legacy hit style, the first one the
 * selected style; the ancestors <details> of every hit open when the page has any; the first
 * hit scrolls into view unless an element is to be scrolled to; previous/next move the
 * selected style, with or without wrapping; the in-viewer search replaces the terms by one.
 * The legacy branch for a page without a DOM (window.find) has no object here: the engine
 * always gives a document.
 *
 * The application drives it through window.__ipedHL with execute (never evaluate inside a
 * callback) and gets the position back through the BrowserFunction __ipedHits(current, total)
 * (current 1-based, 0 when no hit is selected).
 *
 * ASCII only, and no closing script tag: the text goes inline into a script element.
 */
(function () {
    'use strict';
    if (window.__ipedHL) {
        return;
    }
    var HIT_STYLE = 'color:#2F3603; background-color:#FDFE2D';
    var SELECTED_STYLE = 'color:#2F0201; background-color:#F79131';
    var HIT_ID_PREFIX = 'ipedHit-';
    var options = (window.__ipedConfig && window.__ipedConfig.highlight) || {};

    var state = {
        terms: lowered(options.terms || []),
        hits: [],
        current: -1,
        idToScroll: options.scrollId || null,
        nameToScroll: options.scrollName || null,
        scrollDone: false,
        navigableTree: false
    };

    function lowered(terms) {
        var result = [];
        for (var i = 0; i < terms.length; i++) {
            var term = String(terms[i]).toLowerCase();
            if (term.length > 0) {
                result.push(term);
            }
        }
        return result;
    }

    function shouldScrollToHit() {
        return state.idToScroll === null && state.nameToScroll === null && !state.scrollDone;
    }

    // legacy HtmlViewer.scrollIntoView: keeps the element 96 px below the top and 32 px
    // inside the other borders of the view
    function scrollIntoView(element) {
        var margin = 32;
        var marginTop = 96;
        var rect = element.getBoundingClientRect();
        var y = window.scrollY;
        if (rect.top < marginTop) {
            y += rect.top - marginTop;
        } else if (rect.bottom > window.innerHeight - margin) {
            y += rect.bottom - window.innerHeight + margin;
        }
        var x = window.scrollX;
        if (rect.left < margin) {
            x += rect.left - margin;
        } else if (rect.right > window.innerWidth - margin) {
            x += rect.right - window.innerWidth + margin;
        }
        window.scrollTo(x, y);
    }

    function openDetails(element) {
        for (var node = element; node; node = node.parentElement) {
            if (node.tagName === 'DETAILS') {
                node.open = true;
            }
        }
    }

    // the text nodes of the body outside script and style, in document order
    function visibleTextNodes() {
        var nodes = [];
        if (!document.body) {
            return nodes;
        }
        var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
            acceptNode: function (node) {
                if (node.nodeType === 1) {
                    var name = node.nodeName.toLowerCase();
                    return name === 'script' || name === 'style' ? NodeFilter.FILTER_REJECT
                            : NodeFilter.FILTER_SKIP;
                }
                return NodeFilter.FILTER_ACCEPT;
            }
        });
        for (var node = walker.nextNode(); node; node = walker.nextNode()) {
            nodes.push(node);
        }
        return nodes;
    }

    // legacy highlightNode: the earliest occurrence of any term, the first term of the list on
    // a tie, split off into a span, until the text holds none
    function highlightText(text) {
        var parent = text.parentNode;
        for (;;) {
            var value = text.nodeValue;
            var lower = value.toLowerCase();
            var index = -1;
            var term = null;
            for (var i = 0; i < state.terms.length; i++) {
                var at = lower.indexOf(state.terms[i]);
                if (at !== -1 && (index === -1 || at < index)) {
                    index = at;
                    term = state.terms[i];
                }
            }
            if (term === null) {
                return;
            }
            parent.insertBefore(document.createTextNode(value.substring(0, index)), text);
            var span = document.createElement('span');
            span.setAttribute('style', HIT_STYLE);
            span.appendChild(document.createTextNode(value.substring(index, index + term.length)));
            span.setAttribute('id', HIT_ID_PREFIX + state.hits.length);
            state.hits.push(span);
            parent.insertBefore(span, text);
            text.nodeValue = value.substring(index + term.length);
            if (state.navigableTree) {
                openDetails(span);
            }
            if (state.hits.length === 1) {
                span.setAttribute('style', SELECTED_STYLE);
                if (shouldScrollToHit()) {
                    state.current++;
                    scrollIntoView(span);
                }
            }
        }
    }

    function highlight() {
        if (state.terms.length === 0) {
            return;
        }
        var nodes = visibleTextNodes();
        for (var i = 0; i < nodes.length; i++) {
            highlightText(nodes[i]);
        }
    }

    function clear() {
        for (var i = 0; i < state.hits.length; i++) {
            var span = state.hits[i];
            var parent = span.parentNode;
            if (parent) {
                parent.replaceChild(document.createTextNode(span.textContent), span);
                parent.normalize();
            }
        }
        state.hits = [];
        state.current = -1;
    }

    // legacy scrollToPosition: the element of scrollId, else the first one named scrollName
    function scrollToPosition() {
        var done = false;
        try {
            if (state.idToScroll !== null) {
                var byId = document.getElementById(state.idToScroll);
                if (byId) {
                    scrollIntoView(byId);
                    done = true;
                }
            } else if (state.nameToScroll !== null) {
                var byName = document.getElementsByName(state.nameToScroll);
                if (byName && byName.length > 0) {
                    scrollIntoView(byName[0]);
                    done = true;
                }
            }
        } catch (e) {
            done = true;
        }
        if (done) {
            state.scrollDone = true;
            state.idToScroll = null;
            state.nameToScroll = null;
        }
    }

    function report() {
        var target = window.__ipedHits;
        if (typeof target === 'function') {
            try {
                target(state.current + 1, state.hits.length);
            } catch (e) {
                // the application is gone
            }
        }
    }

    // legacy scrollToNextHit(forward, wrap, updater) over the hits of the DOM
    function next(forward, wrap) {
        var total = state.hits.length;
        if (total <= 0) {
            return;
        }
        if (forward) {
            if (state.current < total - 1 || (state.current === total - 1 && wrap)) {
                if (state.current >= 0) {
                    state.hits[state.current].setAttribute('style', HIT_STYLE);
                }
                if (++state.current >= total) {
                    state.current = 0;
                }
                state.hits[state.current].setAttribute('style', SELECTED_STYLE);
                scrollIntoView(state.hits[state.current]);
            }
        } else if (state.current > 0 || (state.current === 0 && wrap)) {
            state.hits[state.current].setAttribute('style', HIT_STYLE);
            if (--state.current < 0) {
                state.current = total - 1;
            }
            state.hits[state.current].setAttribute('style', SELECTED_STYLE);
            scrollIntoView(state.hits[state.current]);
        }
        report();
    }

    // legacy searchInViewer: one term, or none to clear
    function search(term) {
        clear();
        state.terms = term === null || term === undefined || String(term).trim().length === 0 ? []
                : [String(term).toLowerCase()];
        if (state.terms.length > 0) {
            highlight();
            scrollToPosition();
        }
        report();
    }

    function scrollToId(id) {
        state.idToScroll = id === undefined ? null : id;
        state.nameToScroll = null;
        scrollToPosition();
    }

    function scrollToName(name) {
        state.idToScroll = null;
        state.nameToScroll = name === undefined ? null : name;
        scrollToPosition();
    }

    function start() {
        state.navigableTree = document.querySelector('details') !== null;
        highlight();
        scrollToPosition();
        report();
    }

    window.__ipedHL = {
        next: next,
        search: search,
        scrollToId: scrollToId,
        scrollToName: scrollToName,
        report: report,
        count: function () {
            return state.hits.length;
        },
        current: function () {
            return state.current;
        }
    };

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', start);
    } else {
        start();
    }
})();

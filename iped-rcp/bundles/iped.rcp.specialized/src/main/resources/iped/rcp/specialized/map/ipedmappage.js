/*
 * Additions of the IPED RCP analysis UI to the map page of iped-geo (task T137), put right
 * after L.KML.js, before the scripts of main.html that make the map:
 *  - the tiles through the local delivery of the map (the network exception of the map, user
 *    decision of 2026-12-14, option (c) of the row "T128 (rede do WebView2)"): the browser
 *    process has no network (the dead proxy of the application), so each tile URL that Leaflet
 *    makes from the template of the source (with the {quad} support of L.KML.js) goes, encoded,
 *    in the path of the tile delivery of the application (window.__ipedMapConfig.tiles), which
 *    fetches only the URLs of that template, in Java. Without a delivery (the Google mode, whose
 *    layer is no tile layer) no tile URL is made;
 *  - window.__ipedMapTheme(dark, satellite): the dark or light theme of main.html
 *    (applyDarkTheme/applyLightTheme) and, for a source of satellite imagery in the dark theme,
 *    the tiles without the inversion filter (user decision DS-06(c) of 2026-12-08).
 *
 * ASCII only, and no closing script tag: the text goes inline into a script element.
 */
(function () {
    'use strict';
    var config = window.__ipedMapConfig || {};

    var templateTileUrl = L.TileLayer.prototype.getTileUrl;
    L.TileLayer.include({
        getTileUrl: function (coords) {
            var url = templateTileUrl.call(this, coords);
            var base = config.tiles;
            if (typeof base !== 'string' || base.length === 0 || typeof url !== 'string' || url.length === 0) {
                return '';
            }
            return base + encodeURIComponent(url);
        }
    });

    function note(text) {
        if (typeof window.__ipedMapLog === 'function') {
            window.__ipedMapLog(text);
        }
    }

    // the theme sheet of main.html (applyDarkTheme/applyLightTheme): MarkerCluster.css
    function tileFilterOff() {
        var sheet = document.styleSheets[2];
        var rules = sheet.cssRules;
        for (var i = rules.length - 1; i >= 0; i--) {
            var selector = rules[i].selectorText;
            if (typeof selector === 'string' && selector.indexOf('img.leaflet-tile') >= 0) {
                sheet.deleteRule(i);
            }
        }
        sheet.insertRule('img.leaflet-tile {filter: }', 0);
    }

    window.__ipedMapTheme = function (dark, satellite) {
        try {
            if (dark) {
                applyDarkTheme();
                if (satellite) {
                    tileFilterOff();
                }
            } else {
                applyLightTheme();
            }
        } catch (e) {
            note('theme: ' + e);
        }
    };
})();

package iped.rcp.viewers.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import iped.rcp.viewers.web.WebSurface.NavigationGuard;
import iped.rcp.viewers.web.WebSurface.NavigationGuard.Decision;

/**
 * T128 (2/2; research R15.3; user decision DS-05 (b) of 2026-12-08; DV-87
 * part (1)) — the rule of the navigation veto of the web viewers, headless:
 * only the exact URL of the last {@code setUrl} (again and again: Reload, the
 * {@code href=""} of the e-mail attachment links) and the fragments of its
 * document pass; after a {@code setText}, its first navigation
 * ({@code about:blank}, or the {@code data:} URL the engine gives the text)
 * and then only that URL; a {@code javascript:} URL runs in the page; every
 * other navigation is vetoed: another stamp of the same origin
 * (Back/Forward), a query, another host, a frame. The engine at work is the
 * SWTBot {@code WebContentSafetyTest}.
 */
class NavigationVetoTest {

    private static final String DOC = "http://127.0.0.1:50123/0123456789abcdef0123456789abcdef/doc/41/";
    private static final String OTHER_STAMP = "http://127.0.0.1:50123/0123456789abcdef0123456789abcdef/doc/40/";

    @Test
    void onlyTheUrlOfTheApplicationAndItsFragmentsPass() {
        assertEquals(Decision.ALLOW, NavigationGuard.decide(DOC, DOC, false));
        assertEquals(Decision.ALLOW, NavigationGuard.decide(DOC + "#ipedHit-3", DOC, false), "a fragment of the document");
        assertEquals(Decision.ALLOW, NavigationGuard.decide(DOC + "#", DOC, false), "the href=\"#\" of a toolbar");
        assertEquals(Decision.VETO, NavigationGuard.decide(OTHER_STAMP, DOC, false), "Back/Forward to another item");
        assertEquals(Decision.VETO, NavigationGuard.decide(DOC + "?x=1", DOC, false), "a query is another URL");
        assertEquals(Decision.VETO, NavigationGuard.decide(DOC + "att/0", DOC, false));
        assertEquals(Decision.VETO, NavigationGuard.decide("http://example.com/", DOC, false));
        assertEquals(Decision.VETO, NavigationGuard.decide("file:///C:/Windows/win.ini", DOC, false));
        assertEquals(Decision.VETO, NavigationGuard.decide("about:blank", DOC, false), "the empty page of a frame");
        assertEquals(Decision.VETO, NavigationGuard.decide("data:text/html,<p>x</p>", DOC, false));
        assertEquals(Decision.VETO, NavigationGuard.decide(null, DOC, false));
        assertEquals(Decision.VETO, NavigationGuard.decide(DOC, null, false), "nothing shown yet");
        assertEquals(Decision.ALLOW, NavigationGuard.decide("javascript:void(0)", DOC, false),
                "runs in the page, under its policy");
        assertEquals(Decision.ALLOW, NavigationGuard.decide("JavaScript:showMessage('m')", null, false));
    }

    @Test
    void theFirstNavigationAfterTheTextPassesThenOnlyItsUrl() {
        assertEquals(Decision.ALLOW_TEXT, NavigationGuard.decide("about:blank", null, true), "WebKitGTK and Edge");
        assertEquals(Decision.ALLOW_TEXT,
                NavigationGuard.decide("data:text/html;charset=utf-8;base64,PGh0bWw+PC9odG1sPg==", null, true),
                "the data URL of a NavigateToString");
        assertEquals(Decision.VETO, NavigationGuard.decide(DOC, null, true), "a page while the text is awaited");

        NavigationGuard guard = new NavigationGuard();
        guard.expectText();
        assertEquals(Decision.ALLOW_TEXT, decide(guard, "about:blank"));
        assertEquals(Decision.ALLOW, decide(guard, "about:blank"), "its Reload");
        assertEquals(Decision.ALLOW, decide(guard, "about:blank#top"), "its fragments");
        assertEquals(Decision.VETO, decide(guard, "data:text/html,<p>a page of the page</p>"),
                "once the text navigated, no other data URL");
        guard.expectUrl(DOC + "#scroll");
        assertEquals(Decision.ALLOW, decide(guard, DOC));
        assertEquals(Decision.VETO, decide(guard, "about:blank"), "Back to the text of before");
    }

    private static Decision decide(NavigationGuard guard, String location) {
        return guard.apply(location);
    }

    @Test
    void anExtraRuleOfTheOwnerLetsItsUrlsPass() {
        NavigationGuard guard = new NavigationGuard();
        guard.expectText();
        guard.apply("about:blank");
        assertEquals(Decision.VETO, guard.apply("https://maps.example.com/frame"));
        guard.extra = url -> url.startsWith("https://maps.example.com/");
        assertEquals(Decision.ALLOW, guard.apply("https://maps.example.com/frame"), "the frames of the map (T137)");
        assertEquals(Decision.VETO, guard.apply("https://example.com/"));
    }
}

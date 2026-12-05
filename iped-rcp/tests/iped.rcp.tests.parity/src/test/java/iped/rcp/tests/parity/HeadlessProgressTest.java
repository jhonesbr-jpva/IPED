package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import iped.app.processing.ui.ProgressConsole;
import iped.app.processing.ui.ProgressUiChooser;
import iped.app.processing.ui.ProgressUiChooser.ProgressUi;
import iped.engine.Version;
import iped.engine.core.Worker;
import iped.engine.util.UIPropertyListenerProvider;
import iped.rcp.progress.ProgressWindow;

/**
 * T037 (US4) — headless fallback contract of the processing progress UI
 * (contracts/progress-ui-events.contract.md, FR-026):
 *
 * <ul>
 * <li>without a display the SWT progress window must NOT open — processing
 * falls back to {@link ProgressConsole} and completes (acceptance criterion 4
 * of the contract);</li>
 * <li>{@code --nogui} always selects the console, regardless of display
 * availability (criterion 3 — console output itself is unchanged);</li>
 * <li>the console consumes the full event set published by
 * {@link UIPropertyListenerProvider} without breaking the processing
 * thread;</li>
 * <li>T118 (parity inventory PG-14): the {@code output} event puts the case
 * folder in the window title, as the legacy {@code ProgressFrame} does, and
 * does not start the stopwatch of the rates and of the ETA; {@code close()}
 * returns once the display is disposed, so the next window of this class
 * does not race that disposal (one display per process on GTK);</li>
 * <li>T123 (PG-11, FR-031): whether a display exists is an SWT probe, never
 * AWT — on Linux the {@code DISPLAY}/{@code WAYLAND_DISPLAY} variables, then
 * {@code new Display()} —, so a {@code -Djava.awt.headless=true} that reaches
 * the processing JVM does not keep the window closed on a desktop.</li>
 * </ul>
 *
 * <p>
 * A real no-display environment cannot be simulated on a Windows desktop
 * (SWT always finds the interactive window station), so the deterministic
 * legs use the {@link ProgressWindow#FORCE_HEADLESS_PROP} test hook and the
 * probe's rule over a given environment
 * ({@link ProgressWindow#hasDisplay(String, Map)}); the true no-display path
 * is the Linux leg of task T154, a CI step without {@code xvfb-run}, where
 * {@code DISPLAY} and {@code WAYLAND_DISPLAY} are unset.
 */
class HeadlessProgressTest {

    private static final String AWT_HEADLESS_PROP = "java.awt.headless";

    @AfterEach
    void clearForcedHeadless() {
        System.clearProperty(ProgressWindow.FORCE_HEADLESS_PROP);
    }

    @Test
    void windowDoesNotOpenWithoutDisplay() {
        System.setProperty(ProgressWindow.FORCE_HEADLESS_PROP, "true");
        UIPropertyListenerProvider provider = UIPropertyListenerProvider.getInstance();
        ProgressWindow window = ProgressWindow.open(provider);
        assertNull(window, "ProgressWindow must not open in a headless environment");
    }

    /**
     * T123: the display probe's rule. A Linux session without {@code DISPLAY}
     * and without {@code WAYLAND_DISPLAY} has no display, and the window does
     * not even try one; with either variable, and on the other systems, the
     * {@code new Display()} of the window decides.
     */
    @Test
    void displayProbeReadsTheDisplayVariablesOnLinux() {
        assertFalse(ProgressWindow.hasDisplay("Linux", Map.of()), "no display variable: no display");
        assertFalse(ProgressWindow.hasDisplay("Linux", Map.of("DISPLAY", "", "WAYLAND_DISPLAY", " ")),
                "blank display variables: no display");
        assertTrue(ProgressWindow.hasDisplay("Linux", Map.of("DISPLAY", ":0")), "X11 session");
        assertTrue(ProgressWindow.hasDisplay("Linux", Map.of("WAYLAND_DISPLAY", "wayland-0")), "Wayland session");
        assertTrue(ProgressWindow.hasDisplay("Windows 11", Map.of()), "Windows: new Display() decides");
        assertTrue(ProgressWindow.hasDisplay("Mac OS X", Map.of()), "macOS: new Display() decides");
    }

    /**
     * T123: {@code Bootstrap} forwards its JVM arguments to the processing
     * JVM, so a {@code -Djava.awt.headless=true} there must not keep the
     * window closed when a display exists. The window opens first without the
     * flag (no display: the leg is skipped), then with it.
     */
    @Test
    void theAwtHeadlessFlagDoesNotKeepTheWindowClosed() {
        UIPropertyListenerProvider provider = UIPropertyListenerProvider.getInstance();
        ProgressWindow baseline = ProgressWindow.open(provider);
        assumeTrue(baseline != null, "no display available, window leg skipped");
        baseline.close();

        String previous = System.getProperty(AWT_HEADLESS_PROP);
        ProgressWindow window = null;
        try {
            System.setProperty(AWT_HEADLESS_PROP, "true");
            window = ProgressWindow.open(provider);
            assertNotNull(window, "the window must open on a display whatever java.awt.headless says");
        } finally {
            if (previous == null) {
                System.clearProperty(AWT_HEADLESS_PROP);
            } else {
                System.setProperty(AWT_HEADLESS_PROP, previous);
            }
            if (window != null) {
                window.close();
            }
        }
    }

    @Test
    void chooserMatrixMatchesContract() {
        // --nogui always wins (criterion 3), even with a display available
        assertEquals(ProgressUi.CONSOLE, ProgressUiChooser.choose(true, true, false));
        assertEquals(ProgressUi.CONSOLE, ProgressUiChooser.choose(true, false, true));
        // SWT window opened -> it is the progress UI (FR-026)
        assertEquals(ProgressUi.SWT_WINDOW, ProgressUiChooser.choose(false, true, false));
        // no SWT window + headless -> automatic console fallback (criterion 4)
        assertEquals(ProgressUi.CONSOLE, ProgressUiChooser.choose(false, false, true));
        // no SWT window + display present -> legacy Swing frame (until the
        // cut-over T059 retires it)
        assertEquals(ProgressUi.LEGACY_FRAME, ProgressUiChooser.choose(false, false, false));
    }

    @Test
    void consoleConsumesEventStormAndProcessingCompletes() {
        UIPropertyListenerProvider provider = UIPropertyListenerProvider.getInstance();
        ProgressConsole console = new ProgressConsole();
        provider.addPropertyChangeListener(console, false);

        // synthetic processing: the exact property set fired by the engine
        // (Manager/Statistics) towards progress consumers
        provider.firePropertyChange("mensagem", "", "Synthetic processing started");
        provider.firePropertyChange("workers", null, new Worker[0]);
        provider.firePropertyChange("decodingDir", null, "evidence1");
        for (int i = 0; i < 5; i++) {
            provider.firePropertyChange("update", null, null);
        }
        provider.firePropertyChange("discoverEnded", null, null);
        provider.firePropertyChange("update", null, null);
        provider.firePropertyChange("mensagem", "", "Synthetic processing finished");

        assertFalse(provider.isCancelled(), "event consumption must not cancel the processing");
    }

    @Test
    void windowOpensAndConsumesEventsWhenDisplayAvailable() {
        UIPropertyListenerProvider provider = UIPropertyListenerProvider.getInstance();
        ProgressWindow window = ProgressWindow.open(provider);
        // headless CI: open() correctly refuses, nothing else to assert here
        assumeTrue(window != null, "no display available, window leg skipped");
        try {
            provider.firePropertyChange("workers", null, new Worker[0]);
            provider.firePropertyChange("mensagem", "", "Probe message");
            provider.firePropertyChange("update", null, null);
            // updates are marshaled via Display.asyncExec; probe runs syncExec
            assertEquals("Probe message", window.probeMessageText());
            assertFalse(provider.isCancelled());
        } finally {
            window.close();
        }
    }

    /**
     * T118 (PG-14): the {@code Manager} fires {@code output} with the case
     * folder before it opens the index; the window shows it in the title like
     * {@code ProgressFrame} ({@code Version.APP_NAME + " - [" + folder + "]"})
     * and starts the stopwatch only on the first event that is not
     * {@code output}. The title text is checked without a display too.
     */
    @Test
    void outputEventSetsTheTitleWithoutStartingTheStopwatch() {
        String folder = new File(System.getProperty("java.io.tmpdir"), "iped-t118 case").getAbsolutePath();
        String expected = Version.APP_NAME + " - [" + folder + "]";
        assertEquals(expected, ProgressWindow.titleFor(folder), "title text of the legacy ProgressFrame");

        UIPropertyListenerProvider provider = UIPropertyListenerProvider.getInstance();
        ProgressWindow window = ProgressWindow.open(provider);
        assumeTrue(window != null, "no display available, window leg skipped");
        try {
            assertEquals(Version.APP_NAME, window.probeTitle(), "fixed title before the output event");
            assertFalse(window.probeStopwatchStarted(), "no event yet, the stopwatch must not run");

            provider.firePropertyChange("output", "", folder);
            assertEquals(expected, window.probeTitle(), "the output event must put the case folder in the title");
            assertFalse(window.probeStopwatchStarted(), "the output event must not start the stopwatch");

            provider.firePropertyChange("mensagem", "", "Probe after output");
            assertEquals("Probe after output", window.probeMessageText());
            assertTrue(window.probeStopwatchStarted(), "the first event that is not output starts the stopwatch");
            assertEquals(expected, window.probeTitle(), "later events keep the title");
            assertFalse(provider.isCancelled());
        } finally {
            window.close();
        }
        // this class opens one window per test: SWT on GTK allows one display
        // per process, so close() must return with the display already gone
        // (otherwise the next window races its disposal and open() fails)
        assertTrue(window.probeDisplayDisposed(), "close() must return once the display is disposed");
    }
}

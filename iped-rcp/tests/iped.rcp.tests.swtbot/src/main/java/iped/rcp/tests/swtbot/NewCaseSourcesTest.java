package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.window.Window;
import org.eclipse.jface.wizard.IWizardPage;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotList;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.junit.AfterClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.rcp.casecreation.wizard.NewCaseWizard;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.ProcessingLaunchService;

/**
 * SWTBot check of the New Case sources page against a file system that does
 * not answer (feature 005, FR-008): the existence check of a typed path runs
 * off the UI thread ({@code SourcePathCheck}), so a path on an unreachable
 * share leaves the wizard responsive.
 *
 * <ol>
 * <li>A UNC path to 192.0.2.1 (TEST-NET-1, RFC 5737: never routed, so the SMB
 * connect only fails after tens of seconds) is typed and added. Add returns at
 * once, and the page says the path is being checked. Add and Next stay
 * disabled, and nothing is listed.</li>
 * <li>Editing the path abandons that check: a local evidence folder is then
 * added at once.</li>
 * <li>A second unreachable path is added and left alone. Once the file system
 * answers, or the page's own timeout expires, the page reports it, lists
 * nothing more and enables Add again for a retry. The late answer of the
 * abandoned first check never shows up.</li>
 * </ol>
 *
 * <p>
 * Windows only (UNC paths). Skipped when no IPED installation is found (New
 * Case then shows a message instead of the wizard, see
 * {@link NewCaseWizardTest}) or when the network stack answers at once, so that
 * there is no slow check to observe. The wizard is cancelled, so nothing is
 * created. Widgets are looked up by the SWTBot ids of {@link NewCaseWizard}
 * and by {@link Messages}/JFace labels (locale-independent).
 */
public class NewCaseSourcesTest {

    private static final String FIRST_UNREACHABLE = "\\\\192.0.2.1\\iped-swtbot-first\\evidence.E01";
    private static final String SECOND_UNREACHABLE = "\\\\192.0.2.1\\iped-swtbot-second\\evidence.E01";

    /** A check on the UI thread blocked for about 40 s here; the page waits 0.2 s at most. */
    private static final long ADD_RETURNS_WITHIN_MS = 5_000;

    /** Longer than the 60 s after which the page reports an unanswered check. */
    private static final long ANSWER_TIMEOUT_MS = 120_000;

    private static final long UI_TIMEOUT_MS = 30_000;

    private final SWTBot bot = MainWindow.bot();

    @Test
    public void anUnreachableShareKeepsTheSourcesPageResponsive() throws IOException {
        assumeTrue("UNC paths need Windows",
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"));
        assumeTrue("no IPED installation: New Case shows a message instead of the wizard",
                service(ProcessingLaunchService.class).profilesDir() != null);
        Path evidence = Files.createTempDirectory("iped-rcp-sources-check");
        try {
            SWTBotShell wizard = openNewCaseWizard();
            SWTBot w = wizard.bot();
            SWTBotText path = w.textWithId(NewCaseWizard.SOURCE_PATH_WIDGET_ID);
            SWTBotButton add = w.buttonWithId(NewCaseWizard.SOURCE_ADD_WIDGET_ID);
            SWTBotList list = w.listWithId(NewCaseWizard.SOURCE_LIST_WIDGET_ID);
            SWTBotButton next = w.button(label(IDialogConstants.NEXT_LABEL));

            // (1) the check of an unreachable path does not run on the UI thread
            path.setText(FIRST_UNREACHABLE);
            long start = System.nanoTime();
            QuietButton.click(add);
            long addMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue("Add waited " + addMillis + " ms for the file system on the UI thread",
                    addMillis < ADD_RETURNS_WITHIN_MS);
            assumeTrue("the network answered at once for " + FIRST_UNREACHABLE + " ("
                    + currentPage(wizard, IWizardPage::getErrorMessage) + "): no slow check to observe",
                    message("NewCaseWizard.sources.checking", FIRST_UNREACHABLE)
                            .equals(currentPage(wizard, IWizardPage::getMessage)));
            assertFalse("Add must stay disabled while the path is checked", add.isEnabled());
            assertFalse("a path being checked must block advancing", next.isEnabled());
            assertEquals("nothing may be listed before the check answers", 0, list.itemCount());
            long pendingMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue("the UI thread must stay free while the path is checked (" + pendingMillis + " ms)",
                    pendingMillis < ADD_RETURNS_WITHIN_MS);

            // (2) editing the path abandons the check: a local folder is added at once
            path.setText(evidence.toString());
            assertTrue("editing the path must enable Add again", add.isEnabled());
            QuietButton.click(add);
            assertEquals("the local folder must be listed at once", 1, list.itemCount());
            assertEquals("the path field is cleared once added", "", path.getText());
            assertTrue(next.isEnabled());

            // (3) an unreachable path left alone: the page reports the answer when it comes
            path.setText(SECOND_UNREACHABLE);
            QuietButton.click(add);
            Set<String> answers = Set.of(message("NewCaseWizard.sources.notFound", SECOND_UNREACHABLE),
                    message("NewCaseWizard.sources.noAnswer", SECOND_UNREACHABLE));
            List<String> errorsSeen = new ArrayList<>();
            bot.waitUntil(condition(() -> {
                String error = currentPage(wizard, IWizardPage::getErrorMessage);
                if (error == null) {
                    return false; // still being checked (Set.of rejects contains(null))
                }
                if (!errorsSeen.contains(error)) {
                    errorsSeen.add(error);
                }
                return answers.contains(error);
            }, () -> "the page never reported the answer for " + SECOND_UNREACHABLE + "; errors seen: " + errorsSeen),
                    ANSWER_TIMEOUT_MS, 500);
            assertTrue("the abandoned check of " + FIRST_UNREACHABLE + " must stay silent: " + errorsSeen,
                    errorsSeen.stream().noneMatch(e -> e.contains(FIRST_UNREACHABLE)));
            assertEquals("an unverified path must not be listed", 1, list.itemCount());
            assertTrue("Add must be enabled again for a retry", add.isEnabled());
            assertFalse("the path still in the field must block advancing", next.isEnabled());

            w.button(label(IDialogConstants.CANCEL_LABEL)).click();
            bot.waitUntil(Conditions.shellCloses(wizard), UI_TIMEOUT_MS);
        } finally {
            closeOpenDialogs();
            reactivateMainWindow();
            deleteTree(evidence);
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private SWTBotShell openNewCaseWizard() {
        Shell main = mainShell();
        assertNotNull("main window not found", main);
        new SWTBotShell(main).menu().menu(Messages.getString("RcpMenu.File"), Messages.getString("RcpMenu.NewCase"))
                .click();
        String title = Messages.getString("NewCaseWizard.title");
        bot.waitUntil(condition(() -> findShell(title) != null, () -> "no dialog titled '" + title + "'"),
                UI_TIMEOUT_MS);
        return new SWTBotShell(findShell(title));
    }

    /** Reads the current wizard page on the UI thread (its message or error message). */
    private static String currentPage(SWTBotShell wizard, Function<IWizardPage, String> read) {
        return UIThreadRunnable.syncExec((StringResult) () -> {
            if (wizard.widget.isDisposed() || !(wizard.widget.getData() instanceof WizardDialog dialog)
                    || dialog.getCurrentPage() == null) {
                return null;
            }
            return read.apply(dialog.getCurrentPage());
        });
    }

    /** A catalog message with one argument; (Object) selects the formatting overload. */
    private static String message(String key, String argument) {
        return Messages.getString(key, (Object) argument);
    }

    /** JFace labels carry mnemonics; SWTBot matches the text without them. */
    private static String label(String jfaceLabel) {
        return jfaceLabel.replace("&", "");
    }

    /** @return the visible shell with this exact title, or null. */
    private static Shell findShell(String title) {
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.isVisible() && title.equals(shell.getText())) {
                    return shell;
                }
            }
            return null;
        });
    }

    /** The main product window (the renderer puts its MWindow in the shell data). */
    private static Shell mainShell() {
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow) {
                    return shell;
                }
            }
            return null;
        });
    }

    /** The next UI tests look widgets up through the active shell: give the focus back to the main window. */
    private static void reactivateMainWindow() {
        Shell main = mainShell();
        if (main == null) {
            return;
        }
        try {
            new SWTBotShell(main).activate();
        } catch (RuntimeException e) {
            // the window manager may refuse to switch the foreground window; nothing else to do
        }
    }

    /** Closes every open JFace dialog, innermost first (each one then cancels). */
    private static void closeOpenDialogs() {
        for (int i = 0; i < 20; i++) {
            Boolean closed = UIThreadRunnable.syncExec((BoolResult) () -> {
                for (Shell shell : Display.getDefault().getShells()) {
                    if (isOpenDialog(shell)
                            && Arrays.stream(shell.getShells()).noneMatch(NewCaseSourcesTest::isOpenDialog)) {
                        shell.close();
                        return true;
                    }
                }
                return false;
            });
            if (!Boolean.TRUE.equals(closed)) {
                return;
            }
        }
    }

    private static boolean isOpenDialog(Shell shell) {
        return !shell.isDisposed() && shell.isVisible() && shell.getData() instanceof Window
                && !(shell.getData("modelElement") instanceof MWindow);
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            // best effort: a leftover stays in the temp folder
        }
    }

    /** A wait condition whose failure message is built when the wait fails. */
    private static DefaultCondition condition(BooleanSupplier test, Supplier<String> failureMessage) {
        return new DefaultCondition() {
            @Override
            public boolean test() {
                return test.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage.get();
            }
        };
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(NewCaseSourcesTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered by iped.rcp.core", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}

package iped.rcp.tests.swtbot;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Task T145 (inventory AN-08; FR-031): the runtime probe of the toolkits in the
 * JVM of the workbench under test. Every SWTBot class calls
 * {@link #assertToolkitFree()} in an {@code @AfterClass}, so a leak fails the
 * class that caused it; a leg may call it too. Each call checks what happened
 * since the previous call:
 *
 * <ul>
 * <li>the JVM runs headless ({@code -Djava.awt.headless=true}, the flag of the
 * product), so no AWT window or dialog can be made;</li>
 * <li>no thread of the AWT or JavaFX toolkits is alive ({@code AWT-EventQueue-*},
 * {@code AWT-Shutdown}, {@code AWT-Windows}, {@code AWT-XAWT},
 * {@code AWT-AppKit}, {@code TimerQueue}, {@code JavaFX Application Thread},
 * {@code QuantumRenderer-*}, {@code InvokeLaterDispatcher}); the
 * {@code Java2D Disposer} is allowed: headless Java2D uses it. A thread is
 * reported once, by the first call that sees it;</li>
 * <li>the class load record of the harness ({@code -Xlog:class+load},
 * {@code target/swtbot-class-load.log}) has no class of JavaFX
 * ({@code javafx.*}) and no {@code org.eclipse.swt.awt.SWT_AWT};</li>
 * <li>the class initialization record ({@code -Xlog:class+init},
 * {@code target/swtbot-class-init.log}) has no initialization of an AWT or
 * Swing component class: {@code java.awt.Container} (every Swing component and
 * every AWT container, window and dialog), the other direct subclasses of
 * {@code java.awt.Component} in {@code java.awt} ({@code Canvas},
 * {@code Button}, {@code Checkbox}, {@code Choice}, {@code Label}, {@code List},
 * {@code Scrollbar}, {@code TextComponent}) and {@code javax.swing.JComponent},
 * nor of a class of JavaFX or of {@code SWT_AWT}.</li>
 * </ul>
 *
 * <p>
 * Dormant means loaded at most (the T145 line): the engine loads the legacy
 * {@code iped.viewers.HtmlViewer} without initializing it at every case open,
 * the verifier loads {@code java.awt.Component} and
 * {@code javax.swing.JComponent} when it checks the ICO and CUR readers of the
 * engine plugins (TwelveMonkeys {@code DIBImageReader}), and Java2D initializes
 * {@code java.awt.Component} itself, headless, on Windows
 * ({@code BufferedImage.createGraphics}): none of them is a toolkit in use, so
 * the record of the loads denies only JavaFX and {@code SWT_AWT}, and the
 * record of the initializations denies the component classes. The
 * {@code java.awt.Toolkit} is not checked: {@code ColorModel} loads it even
 * headless. On Windows a call of {@code Toolkit.getDefaultToolkit()} starts
 * {@code AWT-Windows} even headless (JDK 21 {@code WToolkit}), so that thread
 * is the sign of the toolkit there; the keyboard layout detector of SWTBot,
 * which would start it in every run, is woven out by
 * {@link SwtBotLayoutDetectorWeaver}. Test code is outside FR-031 (research
 * R17): the probe watches the JVM, whoever starts the toolkit.
 */
public final class ToolkitProbe {

    /** Exact names of the toolkit threads. */
    static final Set<String> TOOLKIT_THREADS = Set.of("AWT-Shutdown", "AWT-Windows", "AWT-XAWT", "AWT-AppKit", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "TimerQueue", "JavaFX Application Thread", "InvokeLaterDispatcher"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    /** Name prefixes of the numbered toolkit threads. */
    static final List<String> TOOLKIT_THREAD_PREFIXES = List.of("AWT-EventQueue-", "QuantumRenderer-"); //$NON-NLS-1$ //$NON-NLS-2$

    /** Classes whose initialization makes an AWT or Swing component (internal names). */
    static final Set<String> DENIED_INITIALIZATIONS = Set.of("java/awt/Container", "java/awt/Canvas", //$NON-NLS-1$ //$NON-NLS-2$
            "java/awt/Button", "java/awt/Checkbox", "java/awt/Choice", "java/awt/Label", "java/awt/List", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            "java/awt/Scrollbar", "java/awt/TextComponent", "javax/swing/JComponent", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "org/eclipse/swt/awt/SWT_AWT"); //$NON-NLS-1$

    /** The class of the SWT_AWT bridge (T143 deleted the RCP code that used it). */
    static final String SWT_AWT = "org.eclipse.swt.awt.SWT_AWT"; //$NON-NLS-1$

    /** Internal name of {@link InitSentinel}, whose initialization the probe denies like the component classes. */
    static final String INIT_SENTINEL = "iped/rcp/tests/swtbot/ToolkitProbe$InitSentinel"; //$NON-NLS-1$

    /**
     * A class of the harness whose initialization the probe reports like that
     * of a component class: {@code AllPartsToolkitTest.f_} initializes it to
     * show that the initialization record is read, instead of a real AWT
     * component class, which a JVM initializes once and the probe could then
     * no longer see in the classes that run after it (review of wave 6 lane
     * C). Nothing else uses it.
     */
    static final class InitSentinel {

        /** Gives the class an initializer of its own. */
        static final long INITIALIZED = System.nanoTime();

        private InitSentinel() {
        }
    }

    /** The most lines of a record a failure lists. */
    private static final int MAX_LINES = 40;

    private static final String LOAD_TAG = "[class,load] "; //$NON-NLS-1$
    private static final String INIT_MARK = " Initializing '"; //$NON-NLS-1$

    private static final Set<Long> REPORTED_THREADS = new HashSet<>();
    private static long loadOffset;
    private static long initOffset;

    private ToolkitProbe() {
    }

    /**
     * Fails when the JVM is not headless, or when, since the previous call, a
     * toolkit thread started, a class of JavaFX or {@code SWT_AWT} was loaded,
     * or an AWT or Swing component class was initialized.
     *
     * @throws AssertionError with every problem found, the lines of the
     *                        records and the stacks of the threads
     */
    public static synchronized void assertToolkitFree() {
        List<String> problems = new ArrayList<>();
        if (!Boolean.getBoolean("java.awt.headless")) { //$NON-NLS-1$
            problems.add("the JVM is not headless: the harness runs with -Djava.awt.headless=true, the flag of the" //$NON-NLS-1$
                    + " product (pom argLine)"); //$NON-NLS-1$
        }
        problems.addAll(newToolkitThreads());
        try {
            Path loads = recordOf("class+load"); //$NON-NLS-1$
            List<String> loaded = new ArrayList<>();
            loadOffset = read(loads, loadOffset, line -> {
                String name = loadedClass(line);
                if (name != null && (name.startsWith("javafx.") || name.equals(SWT_AWT) //$NON-NLS-1$
                        || name.startsWith(SWT_AWT + "$"))) { //$NON-NLS-1$
                    loaded.add(line);
                }
            });
            if (!loaded.isEmpty()) {
                problems.add(loaded.size() + " class(es) of JavaFX or of SWT_AWT loaded (" + loads.getFileName() + "):\n" //$NON-NLS-1$ //$NON-NLS-2$
                        + lines(loaded));
            }
            Path inits = recordOf("class+init"); //$NON-NLS-1$
            List<String> initialized = new ArrayList<>();
            initOffset = read(inits, initOffset, line -> {
                String name = initializedClass(line);
                if (name != null && (DENIED_INITIALIZATIONS.contains(name) || name.startsWith("javafx/") //$NON-NLS-1$
                        || INIT_SENTINEL.equals(name))) {
                    initialized.add(line);
                }
            });
            if (!initialized.isEmpty()) {
                problems.add(initialized.size() + " AWT, Swing or JavaFX class(es) initialized (" + inits.getFileName() //$NON-NLS-1$
                        + "):\n" + lines(initialized)); //$NON-NLS-1$
            }
        } catch (IOException e) {
            problems.add("cannot read the class records of the harness: " + e); //$NON-NLS-1$
        }
        if (!problems.isEmpty()) {
            throw new AssertionError("T145 toolkit probe, since its previous call: " + String.join("\n", problems)); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * The probe at the end of an {@code @AfterClass} whose clean-up may have
     * failed: with {@code earlier} (the failure of the clean-up, being thrown
     * from its {@code finally}) a failure of the probe is added to it as
     * suppressed instead of replacing it; with {@code null}, as
     * {@link #assertToolkitFree()}.
     */
    public static void assertToolkitFree(Throwable earlier) {
        try {
            assertToolkitFree();
        } catch (AssertionError e) {
            if (earlier == null) {
                throw e;
            }
            earlier.addSuppressed(e);
        }
    }

    /** Whether {@code name} is the name of a toolkit thread. */
    static boolean isToolkitThread(String name) {
        return TOOLKIT_THREADS.contains(name) || TOOLKIT_THREAD_PREFIXES.stream().anyMatch(name::startsWith);
    }

    /** The toolkit threads alive now that no call reported yet, each with its stack. */
    private static List<String> newToolkitThreads() {
        List<String> found = new ArrayList<>();
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            Thread thread = entry.getKey();
            if (!thread.isAlive() || !isToolkitThread(thread.getName()) || !REPORTED_THREADS.add(thread.threadId())) {
                continue;
            }
            String stack = Arrays.stream(entry.getValue()).limit(12).map(frame -> "\n        at " + frame) //$NON-NLS-1$
                    .collect(Collectors.joining());
            found.add("toolkit thread alive: \"" + thread.getName() + "\"" + stack); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (!found.isEmpty() && found.stream().anyMatch(text -> text.contains("\"AWT-Windows\""))) { //$NON-NLS-1$
            found.add("on Windows Toolkit.getDefaultToolkit() starts AWT-Windows even headless (JDK 21 WToolkit): find" //$NON-NLS-1$
                    + " its caller (an AWT input context, Image.getScaledInstance...); the weaving of the SWTBot" //$NON-NLS-1$
                    + " keyboard layout detector: " + SwtBotLayoutDetectorWeaver.outcome()); //$NON-NLS-1$
        }
        return found;
    }

    /** The file of the {@code -Xlog:<tags>} option of this JVM. */
    private static Path recordOf(String tags) throws IOException {
        Optional<Path> file = xlogFile(tags);
        if (file.isEmpty()) {
            throw new IOException("this JVM has no -Xlog:" + tags + "=info:file=... option (pom argLine)"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (!Files.isRegularFile(file.get())) {
            throw new IOException("the record " + file.get() + " of -Xlog:" + tags + " does not exist"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        return file.get();
    }

    /**
     * The file of the {@code -Xlog} option of this JVM that starts with
     * {@code -Xlog:<tags>} and names a file (a drive letter of Windows kept).
     */
    static Optional<Path> xlogFile(String tags) {
        for (String argument : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            Optional<Path> file = xlogFile(argument, tags);
            if (file.isPresent()) {
                return file;
            }
        }
        return Optional.empty();
    }

    /** The file of {@code argument} when it is a {@code -Xlog:<tags>...:file=...} option. */
    static Optional<Path> xlogFile(String argument, String tags) {
        if (!argument.startsWith("-Xlog:" + tags) || !argument.contains("file=")) { //$NON-NLS-1$ //$NON-NLS-2$
            return Optional.empty();
        }
        String file = argument.substring(argument.indexOf("file=") + "file=".length()); //$NON-NLS-1$ //$NON-NLS-2$
        if (file.startsWith("\"")) { //$NON-NLS-1$
            int close = file.indexOf('"', 1);
            return Optional.of(Path.of(close < 0 ? file.substring(1) : file.substring(1, close)));
        }
        int end = file.indexOf(':', file.length() > 2 && file.charAt(1) == ':' ? 2 : 0);
        return Optional.of(Path.of(end < 0 ? file : file.substring(0, end)));
    }

    /** The class of a line of the load record, or {@code null}. */
    static String loadedClass(String line) {
        int tag = line.indexOf(LOAD_TAG);
        if (tag < 0) {
            return null;
        }
        int start = tag + LOAD_TAG.length();
        int end = line.indexOf(' ', start);
        return end < 0 ? line.substring(start) : line.substring(start, end);
    }

    /** The class (internal name) of an initialization line of the init record, or {@code null}. */
    static String initializedClass(String line) {
        int mark = line.indexOf(INIT_MARK);
        if (mark < 0) {
            return null;
        }
        int start = mark + INIT_MARK.length();
        int end = line.indexOf('\'', start);
        return end < 0 ? null : line.substring(start, end);
    }

    /**
     * Reads the complete lines of {@code file} from {@code offset} (a line the
     * JVM is still writing waits for the next call).
     *
     * @return the offset after the last complete line read
     */
    private static long read(Path file, long offset, java.util.function.Consumer<String> sink) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) { //$NON-NLS-1$
            long length = in.length();
            if (length < offset) {
                // the JVM truncates the record only when it starts; a shorter file is another run's
                offset = 0;
            }
            if (length == offset) {
                return offset;
            }
            byte[] bytes = new byte[Math.toIntExact(length - offset)];
            in.seek(offset);
            in.readFully(bytes);
            int last = -1;
            for (int i = bytes.length - 1; i >= 0; i--) {
                if (bytes[i] == '\n') {
                    last = i;
                    break;
                }
            }
            if (last < 0) {
                return offset;
            }
            String text = new String(bytes, 0, last, StandardCharsets.ISO_8859_1);
            for (String line : text.split("\r?\n")) { //$NON-NLS-1$
                sink.accept(line);
            }
            return offset + last + 1;
        }
    }

    private static String lines(List<String> lines) {
        String shown = lines.stream().limit(MAX_LINES).map(line -> "    " + line).collect(Collectors.joining("\n")); //$NON-NLS-1$ //$NON-NLS-2$
        return lines.size() > MAX_LINES ? shown + "\n    ... " + (lines.size() - MAX_LINES) + " more" : shown; //$NON-NLS-1$ //$NON-NLS-2$
    }
}

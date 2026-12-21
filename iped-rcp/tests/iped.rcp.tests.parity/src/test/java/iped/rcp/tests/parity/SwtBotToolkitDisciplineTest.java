package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Task T145 (inventory AN-08; FR-031): the guard of the discipline of the
 * SWTBot suite, over the sources of {@code iped.rcp.tests.swtbot} (this
 * module builds before it, so it reads its sources, not its classes; it runs
 * in every {@code verify}, also on the CI, whatever {@code skipUiTests} says):
 *
 * <ul>
 * <li>every SWTBot test class (a class with {@code @Test}) calls
 * {@code ToolkitProbe.assertToolkitFree} in an {@code @AfterClass}, so a
 * toolkit leak fails the class that caused it;</li>
 * <li>no class posts global input: no call of {@code Display.post} (a
 * {@code post} with one argument, or a reference to {@code ::post}; the
 * {@code post(topic, data)} of the event broker has two) and no
 * {@code java.awt.Robot};</li>
 * <li>no class picks the AWT or the SWT keyboard strategy of SWTBot
 * ({@code AWTKeyboardStrategy}, {@code java.awt.Robot}, impossible headless;
 * {@code SWTKeyboardStrategy}, {@code Display.post}, which is
 * {@code SendInput} on win32 and fails on a locked desktop), by name, by
 * {@code KeyboardFactory.getAWTKeyboard}/{@code getSWTKeyboard} or by the
 * {@code Keyboard} constructor without a strategy (the AWT one), and none
 * writes the strategy ({@code SWTBotPreferences.KEYBOARD_STRATEGY} or the
 * property {@code org.eclipse.swtbot.keyboard.strategy}): the harness pins
 * the strategy of SWT events sent to the widget ({@code MockKeyboardStrategy});</li>
 * <li>the {@code argLine} of the module runs the JVM headless, with that
 * strategy and the records of the probe ({@code -Xlog:class+load} and
 * {@code -Xlog:class+init}), and without {@code -Dcase.dir} the suite is the
 * variant without a case ({@code AllPartsToolkitTest}).</li>
 * </ul>
 * Comments are left out of the scan; string literals are kept for the names of
 * the strategies and of {@code java.awt.Robot}.
 */
class SwtBotToolkitDisciplineTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(SwtBotToolkitDisciplineTest.class);

    private static final String MODULE = "iped-rcp/tests/iped.rcp.tests.swtbot"; //$NON-NLS-1$

    private static final Pattern TEST = Pattern.compile("@(?:org\\.junit\\.)?Test(?![\\w$])"); //$NON-NLS-1$
    private static final Pattern AFTER_CLASS = Pattern.compile("@(?:org\\.junit\\.)?AfterClass(?![\\w$])"); //$NON-NLS-1$
    private static final Pattern PROBE = Pattern.compile("ToolkitProbe\\s*(?:\\.\\s*assertToolkitFree\\s*\\(|::\\s*assertToolkitFree\\b)"); //$NON-NLS-1$
    private static final Pattern ROBOT = Pattern.compile("(?<![\\w$])Robot(?![\\w$])"); //$NON-NLS-1$
    private static final Pattern POST_CALL = Pattern.compile("\\.\\s*post\\s*\\("); //$NON-NLS-1$
    private static final Pattern POST_REFERENCE = Pattern.compile("::\\s*post(?![\\w$])"); //$NON-NLS-1$
    private static final Pattern STRATEGY_NAME = Pattern.compile("(?:AWT|SWT)KeyboardStrategy"); //$NON-NLS-1$
    private static final Pattern STRATEGY_FACTORY = Pattern.compile("get(?:AWT|SWT)Keyboard\\s*\\("); //$NON-NLS-1$
    private static final Pattern DEFAULT_KEYBOARD = Pattern.compile("new\\s+(?:[\\w.]*\\.)?Keyboard\\s*\\(\\s*\\)"); //$NON-NLS-1$
    private static final Pattern STRATEGY_FIELD = Pattern.compile("KEYBOARD_STRATEGY\\s*=(?!=)"); //$NON-NLS-1$
    private static final Pattern STRATEGY_PROPERTY = Pattern.compile("setProperty\\s*\\(\\s*\"org\\.eclipse\\.swtbot\\.keyboard\\.strategy\""); //$NON-NLS-1$

    /** The flags the {@code argLine} of the module must have. */
    static final List<String> ARG_LINE_FLAGS = List.of("-Djava.awt.headless=true", //$NON-NLS-1$
            "-Dorg.eclipse.swtbot.keyboard.strategy=org.eclipse.swtbot.swt.finder.keyboard.MockKeyboardStrategy", //$NON-NLS-1$
            "-Dorg.eclipse.swtbot.keyboard.layout=EN_US", //$NON-NLS-1$
            "-Xlog:class+load=info:file=${project.build.directory}/swtbot-class-load.log::filecount=0", //$NON-NLS-1$
            "-Xlog:class+init=info:file=${project.build.directory}/swtbot-class-init.log::filecount=0"); //$NON-NLS-1$

    @Test
    void everySwtBotClassEndsWithTheProbeAndPostsNoGlobalInput() throws IOException {
        Path sources = moduleRoot().resolve("src/main/java"); //$NON-NLS-1$
        assertTrue(Files.isDirectory(sources), "the sources of the SWTBot module: " + sources);
        List<String> problems = new ArrayList<>();
        int testClasses = 0;
        int files = 0;
        try (Stream<Path> walk = Files.walk(sources)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).sorted().toList()) { //$NON-NLS-1$
                files++;
                String name = sources.relativize(file).toString().replace('\\', '/');
                Scan scan = Scan.of(Files.readString(file, StandardCharsets.UTF_8));
                if (scan.isTestClass()) {
                    testClasses++;
                }
                problems.addAll(scan.problems().stream().map(problem -> name + ": " + problem).toList());
            }
        }
        LOGGER.info("SWTBot discipline (T145): {} test classes in {} files, {} problem(s)", testClasses, files,
                problems.size());
        assertTrue(testClasses > 50, "the SWTBot module has its test classes: " + testClasses);
        assertTrue(problems.isEmpty(), () -> "SWTBot discipline (T145): " + problems.size() + " problem(s)\n - "
                + String.join("\n - ", problems));
    }

    @Test
    void theHarnessRunsHeadlessWithTheKeyboardOfSwtEventsAndTheRecordsOfTheProbe() throws IOException {
        String pom = Files.readString(moduleRoot().resolve("pom.xml"), StandardCharsets.UTF_8); //$NON-NLS-1$
        Matcher argLine = Pattern.compile("<argLine>(.*?)</argLine>", Pattern.DOTALL).matcher(pom); //$NON-NLS-1$
        assertTrue(argLine.find(), "the SWTBot pom has an argLine");
        List<String> flags = List.of(argLine.group(1).trim().split("\\s+")); //$NON-NLS-1$
        for (String flag : ARG_LINE_FLAGS) {
            assertEquals(1, flags.stream().filter(flag::equals).count(), "the argLine has " + flag + " once: " + flags);
        }
        assertTrue(flags.stream().noneMatch(f -> f.startsWith("-Djava.awt.headless=") && !f.equals(ARG_LINE_FLAGS.get(0))), //$NON-NLS-1$
                "no other java.awt.headless: " + flags);
        Matcher profile = Pattern.compile("<id>swtbot-no-case</id>(.*?)</profile>", Pattern.DOTALL).matcher(pom); //$NON-NLS-1$
        assertTrue(profile.find(), "the SWTBot pom has the profile swtbot-no-case");
        assertTrue(profile.group(1).contains("<name>!case.dir</name>"), "active without -Dcase.dir: " + profile.group(1));
        assertTrue(profile.group(1).contains("<swtbot.includes>**/AllPartsToolkitTest.java</swtbot.includes>"),
                "the variant without a case: " + profile.group(1));
        assertTrue(pom.contains("<include>${swtbot.includes}</include>"), "the includes of tycho-surefire read the property");
    }

    /** {@code iped-rcp/tests/iped.rcp.tests.swtbot} of the source tree. */
    private static Path moduleRoot() {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath(); //$NON-NLS-1$
        while (base != null) {
            if (Files.isRegularFile(base.resolve("pom.xml")) && Files.isRegularFile(base.resolve("iped-rcp/pom.xml"))) { //$NON-NLS-1$ //$NON-NLS-2$
                return base.resolve(MODULE);
            }
            base = base.getParent();
        }
        return fail("the source tree (pom.xml and iped-rcp/pom.xml) is not above " + System.getProperty("user.dir")); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------------
    // The scan of one source file
    // ------------------------------------------------------------------------

    /**
     * One source file: its code without comments ({@link #code}, string and
     * character literals kept) and without comments and literals
     * ({@link #bare}, literals blanked), same offsets.
     */
    record Scan(String code, String bare) {

        static Scan of(String source) {
            StringBuilder code = new StringBuilder(source.length());
            StringBuilder bare = new StringBuilder(source.length());
            int i = 0;
            int n = source.length();
            while (i < n) {
                char c = source.charAt(i);
                char next = i + 1 < n ? source.charAt(i + 1) : '\0';
                if (c == '/' && next == '/') {
                    while (i < n && source.charAt(i) != '\n') {
                        code.append(' ');
                        bare.append(' ');
                        i++;
                    }
                } else if (c == '/' && next == '*') {
                    int end = source.indexOf("*/", i + 2); //$NON-NLS-1$
                    end = end < 0 ? n : end + 2;
                    for (; i < end; i++) {
                        char blank = source.charAt(i) == '\n' ? '\n' : ' ';
                        code.append(blank);
                        bare.append(blank);
                    }
                } else if (c == '"' && source.startsWith("\"\"\"", i)) { //$NON-NLS-1$
                    int end = source.indexOf("\"\"\"", i + 3); //$NON-NLS-1$
                    end = end < 0 ? n : end + 3;
                    for (; i < end; i++) {
                        code.append(source.charAt(i));
                        bare.append(source.charAt(i) == '\n' ? '\n' : ' ');
                    }
                } else if (c == '"' || c == '\'') {
                    int j = i + 1;
                    while (j < n && source.charAt(j) != c && source.charAt(j) != '\n') {
                        j += source.charAt(j) == '\\' ? 2 : 1;
                    }
                    int end = Math.min(n, j + 1);
                    code.append(source, i, end);
                    bare.append(c);
                    for (int k = i + 1; k < end - 1; k++) {
                        bare.append(' ');
                    }
                    if (end - 1 > i) {
                        bare.append(source.charAt(end - 1));
                    }
                    i = end;
                } else {
                    code.append(c);
                    bare.append(c);
                    i++;
                }
            }
            return new Scan(code.toString(), bare.toString());
        }

        boolean isTestClass() {
            return TEST.matcher(bare).find();
        }

        /** The problems of the file. */
        List<String> problems() {
            List<String> problems = new ArrayList<>();
            if (isTestClass() && !probeInAfterClass()) {
                problems.add("no @AfterClass calls ToolkitProbe.assertToolkitFree (a leak would fail no class)"); //$NON-NLS-1$
            }
            if (code.contains("java.awt.Robot") || ROBOT.matcher(bare).find()) { //$NON-NLS-1$
                problems.add("uses java.awt.Robot (global input, impossible headless)"); //$NON-NLS-1$
            }
            if (POST_REFERENCE.matcher(bare).find()) {
                problems.add("refers to a post method (::post): Display.post posts global input"); //$NON-NLS-1$
            }
            Matcher post = POST_CALL.matcher(bare);
            while (post.find()) {
                if (arguments(post.end()) == 1) {
                    problems.add("calls post with one argument at offset " + post.start() //$NON-NLS-1$
                            + ": Display.post(Event) posts global input (SendInput on win32)"); //$NON-NLS-1$
                }
            }
            if (STRATEGY_NAME.matcher(code).find() || STRATEGY_FACTORY.matcher(bare).find()
                    || DEFAULT_KEYBOARD.matcher(bare).find()) {
                problems.add("picks the AWT or the SWT keyboard strategy of SWTBot (only the SWT events of the" //$NON-NLS-1$
                        + " MockKeyboardStrategy the harness pins)"); //$NON-NLS-1$
            }
            if (STRATEGY_FIELD.matcher(bare).find() || STRATEGY_PROPERTY.matcher(code).find()) {
                problems.add("writes the keyboard strategy of SWTBot (the harness pins it in the pom)"); //$NON-NLS-1$
            }
            return problems;
        }

        /** Whether an {@code @AfterClass} method calls the probe in its body. */
        boolean probeInAfterClass() {
            Matcher annotation = AFTER_CLASS.matcher(bare);
            while (annotation.find()) {
                int open = bare.indexOf('{', annotation.end());
                if (open < 0) {
                    return false;
                }
                int close = matching(open);
                if (close > open && PROBE.matcher(bare.substring(open, close)).find()) {
                    return true;
                }
            }
            return false;
        }

        /** The offset of the brace that closes the one at {@code open} (literals are blank in {@link #bare}). */
        int matching(int open) {
            int depth = 0;
            for (int i = open; i < bare.length(); i++) {
                char c = bare.charAt(i);
                if (c == '{') {
                    depth++;
                } else if (c == '}' && --depth == 0) {
                    return i;
                }
            }
            return -1;
        }

        /** The number of arguments of the call whose list opens just before {@code start}. */
        int arguments(int start) {
            int depth = 0;
            int commas = 0;
            boolean any = false;
            for (int i = start; i < bare.length(); i++) {
                char c = bare.charAt(i);
                if (c == '(' || c == '[' || c == '{') {
                    depth++;
                } else if (c == ')' || c == ']' || c == '}') {
                    if (depth == 0) {
                        return any ? commas + 1 : 0;
                    }
                    depth--;
                } else if (c == ',' && depth == 0) {
                    commas++;
                } else if (!Character.isWhitespace(c)) {
                    any = true;
                }
            }
            return -1;
        }
    }

    // ------------------------------------------------------------------------
    // Unit tests of the scan
    // ------------------------------------------------------------------------

    @Nested
    class TheScan {

        private static final String HEAD = "package p;\nimport org.junit.AfterClass;\nimport org.junit.Test;\npublic class X {\n"; //$NON-NLS-1$

        private List<String> problems(String body) {
            return Scan.of(HEAD + body + "}\n").problems(); //$NON-NLS-1$
        }

        @Test
        void aTestClassWithTheProbeInItsAfterClassPasses() {
            assertEquals(List.of(), problems("@Test public void t() {}\n"
                    + "@AfterClass public static void toolkitProbe() { ToolkitProbe.assertToolkitFree(); }\n"));
            assertEquals(List.of(), problems("@Test public void t() {}\n@AfterClass public static void after() {\n"
                    + " Throwable failure = null; try { if (x) { y(); } } finally { ToolkitProbe.assertToolkitFree(failure); }\n}\n"));
            assertEquals(List.of(), problems("@Test public void t() {}\n@AfterClass public static void after() {\n"
                    + " attempt(failures, ToolkitProbe::assertToolkitFree);\n}\n"));
        }

        @Test
        void aTestClassWithoutTheProbeFails() {
            List<String> problems = problems("@Test public void t() {}\n@AfterClass public static void after() { clean(); }\n"
                    + "void other() { ToolkitProbe.assertToolkitFree(); }\n");
            assertEquals(1, problems.size(), problems::toString);
            assertTrue(problems.get(0).contains("no @AfterClass"), problems::toString);
            assertEquals(1, problems("@Test public void t() {}\n"
                    + "@AfterClass public static void after() { // ToolkitProbe.assertToolkitFree();\n clean(); }\n").size(),
                    "a probe in a comment does not count");
            assertEquals(1, problems("@Test public void t() {}\n"
                    + "@AfterClass public static void after() { log(\"ToolkitProbe.assertToolkitFree()\"); }\n").size(),
                    "a probe in a string does not count");
            assertEquals(List.of(), problems("void helper() {}\n"), "a helper class needs no probe");
        }

        @Test
        void globalInputAndTheOtherKeyboardStrategiesFail() {
            String probe = "@Test public void t() {}\n@AfterClass public static void a() { ToolkitProbe.assertToolkitFree(); }\n";
            assertEquals(1, problems(probe + "void k() { display.post(event); }\n").size(), "Display.post");
            assertEquals(1, problems(probe + "void k() { Runnable r = d::post; }\n").size(), "::post");
            assertEquals(List.of(), problems(probe + "void k() { broker.post(TOPIC, data); }\n"), "the broker post");
            assertEquals(List.of(), problems(probe + "void k() { broker.post(\"a,b\" + f(x, y), data(z)); }\n"),
                    "the broker post with nested commas");
            assertEquals(1, problems(probe + "void k() { new java.awt.Robot(); }\n").size(), "Robot");
            assertEquals(1, problems(probe + "void k() { Class.forName(\"java.awt.Robot\"); }\n").size(), "Robot by name");
            assertEquals(1, problems(probe + "void k() { KeyboardFactory.getAWTKeyboard(); }\n").size(), "AWT keyboard");
            assertEquals(1, problems(probe + "void k() { KeyboardFactory.getSWTKeyboard(); }\n").size(), "SWT keyboard");
            assertEquals(1, problems(probe + "void k() { new Keyboard(); }\n").size(), "the AWT default keyboard");
            assertEquals(List.of(), problems(probe + "void k() { new Keyboard(strategy); }\n"), "a keyboard of a strategy");
            assertEquals(1, problems(probe + "void k() { x(\"org.eclipse.swtbot.swt.finder.keyboard.SWTKeyboardStrategy\"); }\n")
                    .size(), "the SWT strategy by name");
            assertEquals(1, problems(probe + "void k() { SWTBotPreferences.KEYBOARD_STRATEGY = s; }\n").size(),
                    "writes the strategy field");
            assertEquals(List.of(), problems(probe + "void k() { assertEquals(m, SWTBotPreferences.KEYBOARD_STRATEGY); }\n"),
                    "reads the strategy field");
            assertEquals(1, problems(probe
                    + "void k() { System.setProperty(\"org.eclipse.swtbot.keyboard.strategy\", m); }\n").size(),
                    "writes the strategy property");
            assertEquals(List.of(), problems(probe + "// display.post(event); new Robot(); AWTKeyboardStrategy\n"),
                    "comments do not count");
        }
    }
}

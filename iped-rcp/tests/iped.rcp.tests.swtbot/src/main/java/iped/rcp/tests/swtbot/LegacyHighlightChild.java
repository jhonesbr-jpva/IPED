package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.Platform;
import org.osgi.framework.Bundle;
import org.osgi.framework.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Task T145: the client of the legacy highlight oracle
 * ({@code iped.rcp.tests.swtbot.oracle.LegacyHighlightOracle}), which runs in a
 * JVM of its own. The oracle loads the legacy {@code iped.viewers.HtmlViewer},
 * and with it the JavaFX classes of its fields; in the JVM of the workbench
 * under test the toolkit probe ({@link ToolkitProbe}) would see them, so the
 * highlight the legacy computes for a document is asked to this JVM instead,
 * with the same code and the same input (the classes of the HTML family:
 * {@code HtmlViewerTest}, {@code ChatViewerTest}, {@code MailViewerTest},
 * {@code ViewerStackTest}).
 *
 * <p>
 * The JVM is the {@code java} of this one ({@code java.home}), headless, with
 * the jars of the wrapper bundle {@code iped.rcp.libs} (its
 * {@code Bundle-ClassPath}) and the oracle class file, copied out of this
 * bundle into {@code target/legacy-oracle}, on its class path (an argument
 * file); its standard error goes to {@code target/legacy-oracle/oracle.log}.
 * It starts at the first question, answers every later one, and ends with
 * this JVM (its input ends; a shutdown hook also stops it).
 */
final class LegacyHighlightChild {

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyHighlightChild.class);

    private static final String ORACLE = "iped.rcp.tests.swtbot.oracle.LegacyHighlightOracle"; //$NON-NLS-1$
    private static final String WRAPPER = "iped.rcp.libs"; //$NON-NLS-1$
    private static final long ANSWER_TIMEOUT_S = 120;

    private static Process process;
    private static Writer toOracle;
    private static BufferedReader fromOracle;
    private static ExecutorService reader;

    private LegacyHighlightChild() {
    }

    /** The legacy hits of the document of {@code json} for {@code terms}, from the oracle JVM. */
    static synchronized HtmlViewerTest.Highlight of(String json, Set<String> terms) throws Exception {
        JsonObject request = new JsonObject();
        JsonArray array = new JsonArray();
        // the iteration order of the caller, which the oracle keeps when it fills its HashSet
        terms.forEach(array::add);
        request.add("terms", array); //$NON-NLS-1$
        request.add("doc", JsonParser.parseString(json)); //$NON-NLS-1$
        String line = ask(request.toString());
        JsonObject answer = JsonParser.parseString(line).getAsJsonObject();
        if (answer.has("error")) { //$NON-NLS-1$
            throw new AssertionError(answer.get("error").getAsString()); //$NON-NLS-1$
        }
        List<String> texts = new ArrayList<>();
        for (JsonElement text : answer.getAsJsonArray("texts")) { //$NON-NLS-1$
            texts.add(text.getAsString());
        }
        return new HtmlViewerTest.Highlight(answer.get("count").getAsInt(), texts); //$NON-NLS-1$
    }

    private static String ask(String request) throws Exception {
        if (process == null || !process.isAlive()) {
            start();
        }
        toOracle.write(request);
        toOracle.write('\n');
        toOracle.flush();
        Future<String> answer = reader.submit(fromOracle::readLine);
        String line;
        try {
            line = answer.get(ANSWER_TIMEOUT_S, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            stop();
            throw new AssertionError("the legacy highlight oracle gave no answer in " + ANSWER_TIMEOUT_S + " s", e);
        }
        if (line == null) {
            int exit = process.waitFor(10, TimeUnit.SECONDS) ? process.exitValue() : -1;
            stop();
            throw new AssertionError("the legacy highlight oracle ended (exit " + exit + "); see its log " + log());
        }
        return line;
    }

    private static void start() throws IOException {
        Path folder = folder();
        Path classes = folder.resolve("classes"); //$NON-NLS-1$
        String resource = ORACLE.replace('.', '/') + ".class"; //$NON-NLS-1$
        Path classFile = classes.resolve(resource);
        Files.createDirectories(classFile.getParent());
        // read as a resource: the class itself is never loaded in this JVM
        try (InputStream in = LegacyHighlightChild.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull("the test bundle has the oracle class " + resource, in);
            Files.copy(in, classFile, StandardCopyOption.REPLACE_EXISTING);
        }
        List<String> classPath = new ArrayList<>();
        classPath.add(classes.toString());
        classPath.addAll(wrapperClassPath());
        Path arguments = folder.resolve("oracle.args"); //$NON-NLS-1$
        String joined = String.join(File.pathSeparator, classPath).replace('\\', '/');
        Files.writeString(arguments, "-cp \"" + joined + "\"\n", StandardCharsets.UTF_8); //$NON-NLS-1$ //$NON-NLS-2$
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Path java = Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-Djava.awt.headless=true", "-Xmx512m", //$NON-NLS-1$ //$NON-NLS-2$
                "-Dfile.encoding=UTF-8", "@" + arguments, ORACLE); //$NON-NLS-1$ //$NON-NLS-2$
        builder.redirectError(ProcessBuilder.Redirect.appendTo(log().toFile()));
        builder.directory(folder.toFile());
        process = builder.start();
        toOracle = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
        fromOracle = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        reader = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "T145 legacy highlight oracle reader"); //$NON-NLS-1$
            thread.setDaemon(true);
            return thread;
        });
        Process started = process;
        Runtime.getRuntime().addShutdownHook(new Thread(started::destroyForcibly, "T145 legacy highlight oracle stop")); //$NON-NLS-1$
        LOGGER.info("T145: the legacy highlight oracle runs in its own JVM (pid {}), {} class path entries", //$NON-NLS-1$
                process.pid(), classPath.size());
    }

    private static void stop() {
        if (process != null) {
            process.destroyForcibly();
        }
        if (reader != null) {
            reader.shutdownNow();
        }
        process = null;
        reader = null;
    }

    /** The jars of the wrapper bundle, in the order of its {@code Bundle-ClassPath}. */
    private static List<String> wrapperClassPath() throws IOException {
        Bundle wrapper = Platform.getBundle(WRAPPER);
        assertNotNull("the test runtime has the bundle " + WRAPPER, wrapper);
        File root = FileLocator.getBundleFileLocation(wrapper)
                .orElseThrow(() -> new IOException("no file for the bundle " + WRAPPER));
        assertTrue(WRAPPER + " is a folder bundle (T204): " + root, root.isDirectory());
        String header = wrapper.getHeaders("").get(Constants.BUNDLE_CLASSPATH); //$NON-NLS-1$
        List<String> entries = new ArrayList<>();
        for (String entry : (header == null ? "." : header).split(",")) { //$NON-NLS-1$ //$NON-NLS-2$
            String name = entry.trim();
            int parameters = name.indexOf(';');
            if (parameters >= 0) {
                name = name.substring(0, parameters).trim();
            }
            if (name.isEmpty()) {
                continue;
            }
            File file = ".".equals(name) ? root : new File(root, name); //$NON-NLS-1$
            if (file.exists()) {
                entries.add(file.getAbsolutePath());
            }
        }
        return entries;
    }

    private static Path folder() throws IOException {
        Path target = OfficeFixtures.targetDir();
        assertNotNull("the harness points no file into target/ (-Diped.rcp.recentcases.file)", target);
        return Files.createDirectories(target.resolve("legacy-oracle")); //$NON-NLS-1$
    }

    private static Path log() throws IOException {
        return folder().resolve("oracle.log"); //$NON-NLS-1$
    }
}

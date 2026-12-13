package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.search.Query;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.app.ui.DuplicatesTableModel;
import iped.app.ui.ParentTableModel;
import iped.app.ui.SubitemTableModel;
import iped.properties.BasicProps;

/**
 * Task T207: the SWTBot oracle of the tables of related items and of the check
 * keys ({@code iped.rcp.tests.swtbot.LegacyRelatedQueries}, tasks T151 and
 * T108) holds copies of the {@code createQuery} of the legacy
 * {@code SubitemTableModel}, {@code ParentTableModel} and
 * {@code DuplicatesTableModel}, because the SWTBot bundle no longer reaches the
 * legacy models through the iped-app classes jar of the {@code iped.rcp.libs}
 * wrapper, which leaves it in task T144. An OSGi test bundle and this plain-JVM
 * harness share no classes, so this test compiles the source file of the
 * SWTBot bundle with the JDK compiler against the test class path, where the
 * classes jar is, and compares the queries of the three copies with the ones of
 * the legacy models (Lucene query equality and text) for documents with and
 * without the fields they read. The compiled oracle names no class of iped-app.
 */
class LegacyRelatedQueriesCopiesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyRelatedQueriesCopiesTest.class);

    /**
     * System property with the source folder of the SWTBot bundle
     * ({@code tests/iped.rcp.tests.swtbot/src/main/java}), set by the surefire
     * configuration of this module; without it the folder is found from the
     * working directory of the module.
     */
    static final String SOURCES_PROPERTY = "iped.rcp.test.swtbot.sources";

    private static final String CLASS_NAME = "iped.rcp.tests.swtbot.LegacyRelatedQueries";

    @TempDir
    static Path classes;

    private static URLClassLoader loader;
    private static Class<?> oracle;

    @BeforeAll
    static void compileTheOracleOfTheSwtbotBundle() throws Exception {
        Path source = sourceFile();
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "the JDK compiler (module jdk.compiler) is needed: build with a JDK");
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, Locale.ROOT,
                StandardCharsets.UTF_8)) {
            List<String> options = List.of("-proc:none", "--release", "21", "-classpath",
                    System.getProperty("java.class.path"), "-d", classes.toString());
            Boolean compiled = compiler.getTask(null, files, diagnostics, options, null,
                    files.getJavaFileObjects(source.toFile())).call();
            assertTrue(Boolean.TRUE.equals(compiled),
                    () -> "javac failed on " + source + ": " + diagnostics.getDiagnostics());
        }
        loader = new URLClassLoader(new URL[] { classes.toUri().toURL() },
                LegacyRelatedQueriesCopiesTest.class.getClassLoader());
        oracle = Class.forName(CLASS_NAME, true, loader);
        LOGGER.info("T207: compiled {} from {}", CLASS_NAME, source);
    }

    @AfterAll
    static void closeTheLoader() throws IOException {
        if (loader != null) {
            loader.close();
        }
    }

    @Test
    void theCopiesBuildTheQueriesOfTheLegacyModels() throws Exception {
        int compared = 0;
        for (Document doc : documents()) {
            String what = describe(doc);
            compared += compare("subitems", doc, new SubitemTableModel()::createQuery, what);
            compared += compare("parent", doc, new ParentTableModel()::createQuery, what);
            compared += compare("duplicates", doc, new DuplicatesTableModel()::createQuery, what);
        }
        LOGGER.info("T207: {} queries of the SWTBot oracle equal to the legacy models", compared);
    }

    @Test
    void theOracleNamesNoClassOfIpedApp() throws IOException {
        byte[] bytes = Files.readAllBytes(classes.resolve(CLASS_NAME.replace('.', '/') + ".class"));
        RcpToolkitFreeBytecodeTest.ClassRefs refs = RcpToolkitFreeBytecodeTest.ConstantPoolReader.read(bytes);
        List<String> ipedApp = refs.types().stream().filter(type -> type.startsWith("iped/app/")).toList();
        assertEquals(List.of(), ipedApp, "classes of iped-app named by the oracle of the SWTBot bundle");
    }

    /**
     * The legacy query and the copy for one document: both {@code null}, or
     * equal Lucene queries with the same text. Returns 1 when a query was
     * compared, 0 when both are {@code null}.
     */
    private static int compare(String copy, Document doc, Function<Document, Query> legacy, String what)
            throws ReflectiveOperationException {
        Query expected = legacy.apply(doc);
        Query actual = copyOf(copy, doc);
        if (expected == null) {
            assertNull(actual, () -> copy + " of " + what + ": the legacy model builds no query");
            return 0;
        }
        assertNotNull(actual, () -> copy + " of " + what + ": the legacy model builds " + expected);
        assertEquals(expected.toString(), actual.toString(), () -> copy + " of " + what);
        assertEquals(expected, actual, () -> copy + " of " + what);
        return 1;
    }

    private static Query copyOf(String name, Document doc) throws ReflectiveOperationException {
        Method method = oracle.getDeclaredMethod(name, Document.class);
        method.setAccessible(true);
        try {
            return (Query) method.invoke(null, doc);
        } catch (InvocationTargetException e) {
            throw new AssertionError(name + " of the oracle failed", e.getCause());
        }
    }

    /**
     * Items with every field the three models read, without a parent, with a
     * blank or no hash, with a lower-case or an upper-case hash.
     */
    private static List<Document> documents() {
        List<Document> docs = new ArrayList<>();
        docs.add(document("42", "7", "0f8fad5b-d9cb-469f-a165-70867728950e", "0123456789ABCDEF0123456789ABCDEF"));
        docs.add(document("0", "0", "7c9e6679-7425-40de-944b-e07fc1f90ae7", "d41d8cd98f00b204e9800998ecf8427e"));
        docs.add(document("1", null, "7c9e6679-7425-40de-944b-e07fc1f90ae7", "AbCdEf0123456789aBcDeF0123456789"));
        docs.add(document("502283", "17", "0f8fad5b-d9cb-469f-a165-70867728950e", "   "));
        docs.add(document("9", null, "0f8fad5b-d9cb-469f-a165-70867728950e", null));
        return docs;
    }

    private static Document document(String id, String parentId, String evidenceUuid, String hash) {
        Document doc = new Document();
        doc.add(new StoredField(BasicProps.ID, id));
        if (parentId != null) {
            doc.add(new StoredField(BasicProps.PARENTID, parentId));
        }
        doc.add(new StoredField(BasicProps.EVIDENCE_UUID, evidenceUuid));
        if (hash != null) {
            doc.add(new StoredField(BasicProps.HASH, hash));
        }
        return doc;
    }

    private static String describe(Document doc) {
        return "id=" + doc.get(BasicProps.ID) + " parentId=" + doc.get(BasicProps.PARENTID) + " hash='"
                + doc.get(BasicProps.HASH) + "'";
    }

    /** {@code iped/rcp/tests/swtbot/LegacyRelatedQueries.java} of the source folder of the SWTBot bundle. */
    private static Path sourceFile() throws IOException {
        String property = System.getProperty(SOURCES_PROPERTY);
        Path folder = property == null || property.isBlank() || property.contains("${")
                ? Path.of(System.getProperty("user.dir")).resolve("../iped.rcp.tests.swtbot/src/main/java")
                : Path.of(property);
        Path source = folder.resolve(CLASS_NAME.replace('.', '/') + ".java").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(source), () -> "the oracle of the SWTBot bundle is not at " + source);
        return source;
    }
}

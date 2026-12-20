package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;

import org.eclipse.osgi.launch.EquinoxFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleException;
import org.osgi.framework.Constants;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.wiring.BundleRevision;
import org.osgi.framework.wiring.BundleWire;
import org.osgi.framework.wiring.BundleWiring;
import org.osgi.framework.wiring.FrameworkWiring;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.EnginePlugins;

/**
 * T119 (inventory VW-20): the jars of the engine plugin folder join the class
 * space of the engine wrapper bundle, as the {@code <plugin folder>/*} of the
 * class path of the legacy UI JVM ({@code Bootstrap.java:144-145}).
 *
 * <p>
 * A child JVM starts the Equinox of the product (from the class path of this
 * harness, configured as the product launcher starts it), installs the
 * {@code iped.rcp.libs} wrapper of this reactor in the shape the product ships
 * it, the folder {@code plugins/iped.rcp.libs_<version>/} of the materialized
 * product (task T204), and adds to it a plugin folder
 * with the plugins the release ships ({@code java-dbx},
 * {@code telegram-decoder-impl}) and the JPEG 2000 plugin
 * {@code PDFTextParser} names ({@code jai-imageio-jpeg2000}), through
 * {@link EnginePlugins#attach}, which the case session runs when it opens the
 * first case of the UI. Before: the engine finds no plugin (no DBX
 * implementation nor Telegram decoder, a DBX parser without types). After:
 * the fragment is attached to the resolved wrapper, without refreshing it
 * (same class loader); the plugin classes are defined by the class loader of
 * the wrapper; the DBX parser of the engine expands the mailbox of the parser
 * tests into the 28 messages of {@code OutlookDBXParserTest}, with the same
 * MD5s; the Telegram parser decodes the account of {@code TelegramParserTest}
 * with the decoder, which implements the Telegram API of the wrapper; ImageIO
 * has the JPEG 2000 reader the PDF parser checks for, from the class loader
 * of the wrapper, and it decodes the JP2 image of the parser tests.
 *
 * <p>
 * The fragment is installed by reference from a jar of the process (review of
 * the wave 3 integration): its location is a {@code reference:file:} URL and
 * the configuration area holds no copy of it, so two UIs of one installation
 * cannot clash over the copy of a fragment. Neither the jars nested in the
 * wrapper folder nor the plugin jars are extracted into the configuration
 * area: Equinox reads all of them in place (T204).
 *
 * <p>
 * Then the framework stops without detaching, as a UI that did not end
 * normally, and starts again over the same configuration with the path
 * properties gone, as the next process: the stale fragment is attached again
 * with entries that resolve to nothing, and attaching the folder removes it
 * and works; the fragment is then uninstalled, as when the UI exits.
 *
 * <p>
 * The wrapper comes from the product the reactor materializes
 * ({@link MaterializedProduct}), the plugin jars from the dependencies of this
 * module (not on its class path), the fixtures from {@code iped-parsers-impl};
 * without them (a run outside the reactor build) the test is skipped.
 */
class EnginePluginsFrameworkTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(EnginePluginsFrameworkTest.class);

    /** The default DBX implementation of {@code OutlookDBXParser}, in {@code java-dbx}. */
    static final String DBX_IMPL = "dpf.sp.gpinf.indexer.parsers.OutlookDBXParserImpl";
    /** The decoder of {@code Extractor.DECODER_CLASS}, in {@code telegram-decoder-impl}. */
    static final String TELEGRAM_DECODER = "telegramdecoder.DecoderTelegram";
    /** The Telegram API the decoder implements, embedded in the wrapper. */
    static final String TELEGRAM_API = "dpf.ap.gpinf.interfacetelegram.DecoderTelegramInterface";

    /** The MD5s of the 28 messages of the DBX fixture ({@code OutlookDBXParserTest}). */
    static final List<String> DBX_MD5S = List.of("6852BF85343E903FDF6F83C33F582B2E", "25CC4C447656C7961F69E0018717672F",
            "584BD9FDEAF57819153C7B9E01AF440B", "C5CE683823FF491D2F944FBC64FE8B18", "0846BD4DF6258CBA0B892946AD1F0DF3",
            "9C8A8AE7D00ABFAC8BB4BF2E60433A15", "0A3C8FB6FA4F843E220C575938DB1141", "75A0EADE18F1467022D4188D0A6F56AD",
            "F2135B4C558744DC91F29BFC060ADB64", "7A539664E4D5B130E99E066DBBCEC60E", "BCD8CA051ED61F2797366D76285DE71C",
            "F19B84D4AC955AA2EB795AF5D774CCFF", "86260A093D50B11C781690CFCE4D7A92", "AA242F8AC1D2EE29E228F45B4AD47A6A",
            "54F2A1BBE225F029ED0BA1B3105AFB41", "27BF46CDD514E04B398752D0A1E86D3B", "905BA8015060B9AED5E2336F2A70DFF5",
            "58E67362CDA2A19A0BA14C5082CD10E3", "3844BF0F91E04203BA9A4BAEC9AD1C29", "A122B72898F0E330B1F880050D1797DF",
            "C6797BCFAAABC9D429626E357AE7EF15", "45986C53AF20AF7899117823DAB09283", "90EC5C5A40D552A7CA5A6BD669903C42",
            "9EF09431216BA3CD65C688F2ABA89101", "B86F747AA859EBF68A63B037DE117D5B", "DF01055F040B2D1D05586D0110D3AC25",
            "A77AADBD2365CAF89AF9AF00610BD02F", "58F528FF2A6C7BF215AE07C0AFB8FB53");

    private static final String LINE = "T119-";
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);

    @TempDir
    Path work;

    @Test
    void thePluginFolderJoinsTheClassSpaceOfTheEngineWrapper() throws Exception {
        Path productPlugins = MaterializedProduct.currentPluginFolder();
        Path libs = productPlugins == null ? null : MaterializedProduct.bundle(productPlugins, "iped.rcp.libs");
        Path dbx = file("iped.rcp.test.plugin.dbx");
        Path telegram = file("iped.rcp.test.plugin.telegram");
        Path jpeg2000 = file("iped.rcp.test.plugin.jpeg2000");
        Path fixtures = file("iped.rcp.test.parser.fixtures");
        assumeTrue(libs != null && dbx != null && telegram != null && jpeg2000 != null && fixtures != null,
                "the materialized product and the plugin and fixture paths of the reactor build are not set,"
                        + " skipping");
        assertTrue(Files.isDirectory(libs), "the wrapper is a folder in the product (T204): " + libs);

        Path plugins = Files.createDirectory(work.resolve("plugins"));
        for (Path jar : List.of(dbx, telegram, jpeg2000)) {
            Files.copy(jar, plugins.resolve(jar.getFileName()));
        }
        // the release folder also has a Readme.txt, which is no plugin
        Files.writeString(plugins.resolve("Readme.txt"), "not a plugin", StandardCharsets.UTF_8);

        List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, libs.toString(), plugins.toString(),
                fixtures.toString(), work.resolve("configuration").toString());
        Map<String, String> values = values(lines);
        String output = String.join("\n", lines);

        Set<String> names = new TreeSet<>();
        for (Path jar : List.of(dbx, telegram, jpeg2000)) {
            names.add(jar.getFileName().toString());
        }
        assertEquals(String.join(", ", names), values.get("JARS"), "the jars of the folder, by name");
        assertEquals("RESOLVED", values.get("LIBS"), output);

        assertEquals("false", values.get("BEFORE-DBX"), "no DBX implementation before");
        assertEquals("false", values.get("BEFORE-TELEGRAM"), "no Telegram decoder before");
        assertEquals("[]", values.get("BEFORE-DBX-TYPES"), "the DBX parser has no type without its plugin");

        assertTrue(values.get("FRAGMENT").startsWith("RESOLVED " + EnginePlugins.FRAGMENT_NAME_PREFIX + "."), output);
        assertTrue(values.get("LOCATION").startsWith("reference:file:"), "installed by reference: "
                + values.get("LOCATION"));
        assertEquals("0", values.get("COPIES"), "no copy of a bundle in the configuration area");
        assertEquals("0", values.get("EXTRACTED"),
                "the jars nested in the wrapper folder and the plugin jars are read in place (T204)");
        assertEquals("true", values.get("ATTACHED"), "attached to the resolved wrapper");
        assertEquals("true", values.get("SAME-LOADER"), "the wrapper was not refreshed");
        assertEquals("true", values.get("DBX-LOADER"), "defined by the class loader of the wrapper");
        assertFalse(values.get("DBX-TYPES").equals("[]"), "the DBX parser has its types: " + values.get("DBX-TYPES"));
        assertEquals("28", values.get("DBX-COUNT"), "the messages of the mailbox (OutlookDBXParserTest)");
        assertEquals(String.join(",", DBX_MD5S), values.get("DBX-MD5"), "the messages of OutlookDBXParserTest");
        assertEquals("true", values.get("TELEGRAM-API"), "the decoder implements the Telegram API of the wrapper");
        assertEquals("Guilherme|5561986143035|guileb", values.get("TELEGRAM-ACCOUNT"),
                "the account of TelegramParserTest, decoded");
        assertEquals("com.github.jaiimageio.jpeg2000.impl.J2KImageReader true", values.get("JP2-READER"),
                "the JPEG 2000 reader PDFTextParser looks for, from the class loader of the wrapper");
        assertTrue(values.get("JP2-IMAGE").matches("[1-9]\\d*x[1-9]\\d*"), "decoded: " + values.get("JP2-IMAGE"));

        assertTrue(values.get("RESTART-STALE").startsWith("1 RESOLVED true"),
                "the fragment of the process that did not end is back: " + values.get("RESTART-STALE"));
        assertEquals("false", values.get("RESTART-BEFORE-DBX"), "its entries resolve to nothing");
        assertEquals("UNINSTALLED", values.get("RESTART-STALE-AFTER"), "removed by the next attach");
        assertEquals("true", values.get("RESTART-ATTACHED"));
        assertEquals("true", values.get("RESTART-DBX"));
        assertEquals("UNINSTALLED 0", values.get("RESTART-DETACHED"), "uninstalled on exit, none left");

        LOGGER.info("T119 engine plugins attached in {} ms, then {} ms after a restart; DBX types {}; JP2 image {}",
                values.get("ATTACH-MS"), values.get("RESTART-ATTACH-MS"), values.get("DBX-TYPES"),
                values.get("JP2-IMAGE"));
    }

    /** The path of a property of the reactor build, or null when it is not set. */
    private static Path file(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank() || value.contains("${")) {
            return null;
        }
        Path path = Path.of(value).toAbsolutePath().normalize();
        return Files.exists(path) ? path : null;
    }

    /** The {@code T119-<KEY> <value>} lines of the child. */
    private static Map<String, String> values(List<String> lines) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : lines) {
            if (line.startsWith(LINE)) {
                int space = line.indexOf(' ');
                String key = line.substring(LINE.length(), space < 0 ? line.length() : space);
                values.put(key, space < 0 ? "" : line.substring(space + 1));
            }
        }
        if (values.containsKey("FAILED")) {
            throw new AssertionError("the child failed: " + values.get("FAILED") + "\n" + String.join("\n", lines));
        }
        return values;
    }

    /**
     * Entry point of the child JVM: the wrapper location (the folder of the
     * product), the plugin folder, the parser fixtures folder and the
     * configuration (framework storage) folder.
     */
    static final class Child {

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                run(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), Path.of(args[3]), out);
            } catch (Throwable e) {
                LoggerFactory.getLogger(Child.class).error("T119 framework child failed", e);
                out.println(LINE + "FAILED " + e);
                status = 1;
            }
            System.exit(status);
        }

        private static void run(Path libsLocation, Path plugins, Path fixtures, Path storage, PrintStream out)
                throws Exception {
            List<Path> jars = EnginePlugins.pluginJars(plugins);
            // the jars of the fragments, next to the configuration (the temporary folder of the test)
            Path fragmentJars = storage.resolveSibling("fragments");
            List<String> names = new ArrayList<>();
            jars.forEach(jar -> names.add(jar.getFileName().toString()));
            out.println(LINE + "JARS " + String.join(", ", names));

            Framework framework = start(storage);
            try {
                BundleContext context = framework.getBundleContext();
                Bundle libs = context.installBundle("reference:" + libsLocation.toUri());
                resolve(context, libs);
                out.println(LINE + "LIBS " + state(libs));
                ClassLoader loader = libs.adapt(BundleWiring.class).getClassLoader();
                out.println(LINE + "BEFORE-DBX " + loadable(loader, DBX_IMPL));
                out.println(LINE + "BEFORE-TELEGRAM " + loadable(loader, TELEGRAM_DECODER));
                out.println(LINE + "BEFORE-DBX-TYPES " + dbxTypes(loader));

                long start = System.nanoTime();
                Bundle fragment = EnginePlugins.attach(context, libs, jars, fragmentJars);
                out.println(LINE + "ATTACH-MS " + (System.nanoTime() - start) / 1_000_000);
                out.println(LINE + "FRAGMENT " + state(fragment) + " " + fragment.getSymbolicName());
                out.println(LINE + "LOCATION " + fragment.getLocation());
                out.println(LINE + "COPIES " + bundleFiles(storage));
                out.println(LINE + "ATTACHED " + attached(libs, fragment));
                out.println(LINE + "SAME-LOADER " + (libs.adapt(BundleWiring.class).getClassLoader() == loader));
                out.println(LINE + "DBX-LOADER " + (Class.forName(DBX_IMPL, false, loader).getClassLoader() == loader));
                out.println(LINE + "DBX-TYPES " + dbxTypes(loader));
                List<String> md5s = parseDbx(loader, fixtures.resolve("test_OutlookDBX.dbx"));
                out.println(LINE + "DBX-COUNT " + md5s.size());
                out.println(LINE + "DBX-MD5 " + String.join(",", md5s));
                out.println(LINE + "TELEGRAM-API " + decoderImplementsApi(loader));
                out.println(LINE + "TELEGRAM-ACCOUNT "
                        + decodeAccount(loader, fixtures.resolve("test_telegramUserConfing.xml")));
                out.println(LINE + "JP2-READER " + jp2Reader(loader));
                out.println(LINE + "JP2-IMAGE " + decode(fixtures.resolve("test_lenaJp2.jp2")));
                out.println(LINE + "EXTRACTED " + WrapperBundleShapeTest.extractedFiles(storage));
            } finally {
                // without uninstalling the fragment: a UI that did not end normally
                stop(framework);
            }

            // the next process over the same configuration: the path properties of this one are gone
            for (String name : System.getProperties().stringPropertyNames()) {
                if (name.startsWith(EnginePlugins.PATH_PROPERTY_PREFIX)) {
                    System.clearProperty(name);
                }
            }
            Framework again = start(storage);
            try {
                BundleContext context = again.getBundleContext();
                Bundle libs = bundle(context, "iped.rcp.libs");
                resolve(context, libs);
                List<Bundle> stale = fragments(context);
                out.println(LINE + "RESTART-STALE " + stale.size()
                        + (stale.isEmpty() ? "" : " " + state(stale.get(0)) + " " + attached(libs, stale.get(0))));
                ClassLoader loader = libs.adapt(BundleWiring.class).getClassLoader();
                out.println(LINE + "RESTART-BEFORE-DBX " + loadable(loader, DBX_IMPL));
                long start = System.nanoTime();
                Bundle fragment = EnginePlugins.attach(context, libs, jars, fragmentJars);
                out.println(LINE + "RESTART-ATTACH-MS " + (System.nanoTime() - start) / 1_000_000);
                out.println(LINE + "RESTART-STALE-AFTER " + (stale.isEmpty() ? "" : state(stale.get(0))));
                out.println(LINE + "RESTART-ATTACHED " + attached(libs, fragment));
                out.println(LINE + "RESTART-DBX " + loadable(loader, DBX_IMPL));
                // EnginePlugins.detach when the UI exits
                fragment.uninstall();
                out.println(LINE + "RESTART-DETACHED " + state(fragment) + " " + fragments(context).size());
            } finally {
                stop(again);
            }
        }

        /**
         * The Equinox of the product, configured as its launcher configures
         * it ({@code EclipseStarter} defaults and the vmArgs of
         * {@code iped-ui.product}).
         */
        private static Framework start(Path storage) throws BundleException {
            Map<String, String> config = new HashMap<>();
            config.put(Constants.FRAMEWORK_STORAGE, storage.toString());
            config.put("osgi.framework.useSystemProperties", "true");
            config.put("osgi.compatibility.bootdelegation", "true");
            config.put(Constants.FRAMEWORK_BOOTDELEGATION, "com.sun.*,jdk.*"); // the product's, since T143
            config.put("osgi.bundlefile.limit", "2000");
            Framework framework = new EquinoxFactory().newFramework(config);
            framework.start();
            return framework;
        }

        private static void stop(Framework framework) throws BundleException, InterruptedException {
            framework.stop();
            framework.waitForStop(Duration.ofMinutes(1).toMillis());
        }

        private static void resolve(BundleContext context, Bundle bundle) {
            context.getBundle(Constants.SYSTEM_BUNDLE_ID).adapt(FrameworkWiring.class)
                    .resolveBundles(List.of(bundle));
        }

        private static Bundle bundle(BundleContext context, String symbolicName) {
            for (Bundle bundle : context.getBundles()) {
                if (symbolicName.equals(bundle.getSymbolicName())) {
                    return bundle;
                }
            }
            throw new AssertionError("no bundle " + symbolicName);
        }

        private static List<Bundle> fragments(BundleContext context) {
            List<Bundle> fragments = new ArrayList<>();
            for (Bundle bundle : context.getBundles()) {
                String name = bundle.getSymbolicName();
                if (name != null && name.startsWith(EnginePlugins.FRAGMENT_NAME_PREFIX + ".")) {
                    fragments.add(bundle);
                }
            }
            return fragments;
        }

        private static boolean attached(Bundle host, Bundle fragment) {
            BundleWiring wiring = host.adapt(BundleWiring.class);
            for (BundleWire wire : wiring.getProvidedWires(BundleRevision.HOST_NAMESPACE)) {
                if (fragment.equals(wire.getRequirer().getBundle())) {
                    return true;
                }
            }
            return false;
        }

        private static String state(Bundle bundle) {
            return switch (bundle.getState()) {
                case Bundle.INSTALLED -> "INSTALLED";
                case Bundle.RESOLVED -> "RESOLVED";
                case Bundle.STARTING -> "STARTING";
                case Bundle.ACTIVE -> "ACTIVE";
                case Bundle.STOPPING -> "STOPPING";
                case Bundle.UNINSTALLED -> "UNINSTALLED";
                default -> String.valueOf(bundle.getState());
            };
        }

        /** How many bundle copies ({@code bundleFile}) the configuration area holds. */
        private static long bundleFiles(Path storage) throws IOException {
            if (!Files.exists(storage)) {
                return 0;
            }
            try (java.util.stream.Stream<Path> files = Files.walk(storage)) {
                return files.filter(file -> file.getFileName().toString().equals("bundleFile")).count();
            }
        }

        private static boolean loadable(ClassLoader loader, String name) {
            try {
                Class.forName(name, false, loader);
                return true;
            } catch (ClassNotFoundException | LinkageError e) {
                return false;
            }
        }

        /** The types of the DBX parser of the engine, which asks for its implementation each time. */
        private static String dbxTypes(ClassLoader loader) throws ReflectiveOperationException {
            Class<?> parserType = Class.forName("iped.parsers.mail.OutlookDBXParser", true, loader);
            Class<?> contextType = Class.forName("org.apache.tika.parser.ParseContext", true, loader);
            Object parser = parserType.getConstructor().newInstance();
            Set<?> types = (Set<?>) parserType.getMethod("getSupportedTypes", contextType).invoke(parser,
                    contextType.getConstructor().newInstance());
            Set<String> names = new TreeSet<>();
            types.forEach(type -> names.add(type.toString()));
            return names.toString();
        }

        /**
         * The MD5s of the messages the DBX parser of the engine extracts from
         * {@code dbx}, in order (as the tracking parser of
         * {@code OutlookDBXParserTest}).
         */
        private static List<String> parseDbx(ClassLoader loader, Path dbx) throws Exception {
            Class<?> parserType = Class.forName("iped.parsers.mail.OutlookDBXParser", true, loader);
            Class<?> contextType = Class.forName("org.apache.tika.parser.ParseContext", true, loader);
            Class<?> metadataType = Class.forName("org.apache.tika.metadata.Metadata", true, loader);
            Class<?> extractorType = Class.forName("org.apache.tika.extractor.EmbeddedDocumentExtractor", true, loader);
            Class<?> handlerType = Class.forName("org.apache.tika.sax.BodyContentHandler", true, loader);
            Object parser = parserType.getConstructor().newInstance();
            Object context = contextType.getConstructor().newInstance();
            List<String> md5s = new ArrayList<>();
            Object extractor = Proxy.newProxyInstance(loader, new Class<?>[] { extractorType },
                    (proxy, method, args) -> switch (method.getName()) {
                        case "shouldParseEmbedded" -> Boolean.TRUE;
                        case "parseEmbedded" -> {
                            md5s.add(md5((InputStream) args[0]));
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "T119 extractor";
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
            contextType.getMethod("set", Class.class, Object.class).invoke(context, extractorType, extractor);
            // the parser picks its implementation when asked for its types, as Tika does first
            parserType.getMethod("getSupportedTypes", contextType).invoke(parser, context);
            Method parse = method(parserType, "parse", 4);
            try (InputStream in = Files.newInputStream(dbx)) {
                parse.invoke(parser, in, handlerType.getConstructor(int.class).newInstance(-1),
                        metadataType.getConstructor().newInstance(), context);
            }
            return md5s;
        }

        private static String md5(InputStream in) throws Exception {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().withUpperCase().formatHex(digest.digest());
        }

        private static boolean decoderImplementsApi(ClassLoader loader) throws ClassNotFoundException {
            Class<?> decoder = Class.forName(TELEGRAM_DECODER, false, loader);
            Class<?> api = Class.forName(TELEGRAM_API, false, loader);
            return api.isAssignableFrom(decoder) && decoder.getClassLoader() == loader && api.getClassLoader() == loader;
        }

        /**
         * The account the Telegram parser of the engine decodes from an
         * Android {@code userconfing.xml} with the decoder
         * ({@code TelegramParserTest.testTelegramParserAndroidAcc}): name,
         * phone and user name.
         */
        private static String decodeAccount(ClassLoader loader, Path xml) throws Exception {
            Class<?> parserType = Class.forName("iped.parsers.telegram.TelegramParser", true, loader);
            Object parser = parserType.getConstructor().newInstance();
            Method decode = parserType.getDeclaredMethod("decodeAndroidAccount", InputStream.class);
            decode.setAccessible(true);
            Object contact;
            try (InputStream in = Files.newInputStream(xml)) {
                contact = decode.invoke(parser, in);
            }
            return String.join("|", (String) contact.getClass().getMethod("getName").invoke(contact),
                    (String) contact.getClass().getMethod("getPhone").invoke(contact),
                    (String) contact.getClass().getMethod("getUsername").invoke(contact));
        }

        /**
         * The reader {@code PDFTextParser} finds (the first JP2 reader that
         * can read rasters) and whether the wrapper class loader defined it.
         */
        private static String jp2Reader(ClassLoader loader) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersBySuffix("jp2");
            while (readers.hasNext()) {
                ImageReader reader = readers.next();
                if (reader != null && reader.canReadRaster()) {
                    return reader.getClass().getName() + " " + (reader.getClass().getClassLoader() == loader);
                }
            }
            return "none";
        }

        private static String decode(Path image) throws IOException {
            BufferedImage decoded = ImageIO.read(image.toFile());
            return decoded == null ? "null" : decoded.getWidth() + "x" + decoded.getHeight();
        }

        private static Method method(Class<?> type, String name, int parameters) {
            for (Method method : type.getMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == parameters) {
                    return method;
                }
            }
            throw new AssertionError("no " + name + " with " + parameters + " parameters in " + type.getName());
        }
    }
}

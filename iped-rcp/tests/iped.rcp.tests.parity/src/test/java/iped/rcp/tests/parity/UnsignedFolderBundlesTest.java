package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Permission;
import java.security.Policy;
import java.security.ProtectionDomain;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.eclipse.osgi.launch.EquinoxFactory;
import org.eclipse.osgi.signedcontent.SignedContent;
import org.eclipse.osgi.signedcontent.SignedContentFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceRegistration;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.wiring.BundleWiring;
import org.osgi.framework.wiring.FrameworkWiring;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.app.startup.UnsignedFolderBundles;

/**
 * T204 (inventory CI-08): {@link UnsignedFolderBundles}, which the activator
 * of {@code iped.rcp.app} registers, answers at once that the folder bundles of
 * the product are not signed. Equinox 3.20 works that out by streaming every
 * file of a folder bundle one byte at a time: ~12 s for the folder of
 * {@code iped.rcp.libs} (1.9 s for the same bundle as a jar), which the first
 * {@code getBundleContext()} of the wrapper paid once the engine had installed
 * its {@code SecurityManager} (log4j asks for that context each time a bundle
 * logs for the first time), before the window of every UI that opened a case.
 *
 * <ul>
 * <li>{@link #anUnsignedFolderIsAnsweredWithoutTheFrameworkAndTheRestGoesToIt()}:
 * the decision, on bundles of folders and files of this test, with a factory of
 * the framework that counts its calls: only a folder whose {@code META-INF}
 * holds no signature file is answered here.</li>
 * <li>{@link #theWrapperFolderIsAnsweredAtOnceUnderTheSecurityManagerOfTheEngine()}:
 * in a child JVM, the Equinox of the product with the factory registered as the
 * activator registers it is the factory the framework uses; the folder of the
 * wrapper of the materialized product is not signed, at once; a signed folder of
 * the product (the launcher fragment) keeps its signer; and, under a
 * {@code SecurityManager}, the log4j of the wrapper starts (the call that paid
 * the scan in the product) in a fraction of the time of the scan.</li>
 * <li>{@link #withoutTheFactoryTheSecurityManagerPaysTheScan()} (opt-in,
 * {@code -Diped.rcp.test.t204.controls=true}): the same child without the
 * factory pays the scan, which proves the leg above exercises it.</li>
 * </ul>
 */
class UnsignedFolderBundlesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnsignedFolderBundlesTest.class);

    private static final String LINE = "T204S-";
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(5);

    /**
     * Bound of the start of the log4j of the wrapper under the security
     * manager: about 1 s with the factory, the scan of Equinox (~12 s here)
     * more without it.
     */
    private static final long LOG4J_BOUND_MS = 8_000;

    @TempDir
    Path work;

    @Test
    void anUnsignedFolderIsAnsweredWithoutTheFrameworkAndTheRestGoesToIt() throws Exception {
        Path unsigned = folder("unsigned", "MANIFEST.MF");
        Path signed = folder("signed", "MANIFEST.MF", "ECLIPSE_.SF", "ECLIPSE_.RSA");
        Path blockOnly = folder("block", "MANIFEST.MF", "KEY.dsa");
        Path noMetaInf = Files.createDirectories(work.resolve("bare"));
        Path jar = Files.writeString(work.resolve("bundle.jar"), "not read", StandardCharsets.UTF_8);

        AtomicInteger calls = new AtomicInteger();
        SignedContent fromFramework = signedContent();
        SignedContentFactory framework = (SignedContentFactory) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] { SignedContentFactory.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "getSignedContent" -> {
                        calls.incrementAndGet();
                        yield fromFramework;
                    }
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> "framework factory";
                });
        UnsignedFolderBundles factory = new UnsignedFolderBundles(framework);

        SignedContent answer = factory.getSignedContent(bundle(unsigned.toFile()));
        assertFalse(answer.isSigned(), "a folder without signature files is not signed");
        assertEquals(0, answer.getSignerInfos().length);
        assertEquals(0, answer.getSignedEntries().length);
        assertEquals(0, calls.get(), "answered without the framework");

        assertSame(fromFramework, factory.getSignedContent(bundle(signed.toFile())), "a signed folder");
        assertSame(fromFramework, factory.getSignedContent(bundle(blockOnly.toFile())), "a signature block file");
        assertSame(fromFramework, factory.getSignedContent(bundle(noMetaInf.toFile())), "no META-INF to list");
        assertSame(fromFramework, factory.getSignedContent(bundle(jar.toFile())), "a jar bundle");
        assertSame(fromFramework, factory.getSignedContent(bundle(null)), "no content file");
        assertSame(fromFramework, factory.getSignedContent(bundle(new SecurityException("denied"))),
                "a content file the caller may not see");
        assertSame(fromFramework, factory.getSignedContent(unsigned.toFile()), "a file request");
        assertEquals(7, calls.get(), "everything else went to the framework");
    }

    @Test
    void theWrapperFolderIsAnsweredAtOnceUnderTheSecurityManagerOfTheEngine() throws Exception {
        Path plugins = MaterializedProduct.currentPluginFolder();
        assumeTrue(plugins != null, "the product of the reactor build is not materialized, skipping");
        Path libs = MaterializedProduct.bundle(plugins, "iped.rcp.libs");
        Path signed = signedFolder(plugins);
        assertTrue(Files.isDirectory(libs), "the wrapper is a folder: " + libs);

        List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, libs.toString(), signed.toString(),
                work.resolve("configuration").toString(), "register");
        Map<String, String> values = values(lines);
        String output = String.join("\n", lines);

        assertEquals("true", values.get("REGISTERED"), output);
        assertEquals(UnsignedFolderBundles.class.getName(), values.get("TOP"),
                "the factory the framework follows: " + output);
        assertEquals("true", values.get("LOG4J"), output);
        assertTrue(Long.parseLong(values.get("LOG4J-MS")) < LOG4J_BOUND_MS,
                "log4j of the wrapper starts under the security manager without the scan: " + output);
        assertEquals("0", values.get("LIBS-SIGNERS"), output);
        assertTrue(Integer.parseInt(values.get("SIGNED-SIGNERS")) > 0, "the signed folder keeps its signer: "
                + output);
        LOGGER.info("T204 log4j of the wrapper folder under a security manager started in {} ms; signed folder {}"
                + " with {} signer(s)", values.get("LOG4J-MS"), signed.getFileName(), values.get("SIGNED-SIGNERS"));
    }

    @Test
    void withoutTheFactoryTheSecurityManagerPaysTheScan() throws Exception {
        assumeTrue(Boolean.getBoolean(WrapperBundleShapeTest.CONTROLS_PROPERTY), "control leg: -D"
                + WrapperBundleShapeTest.CONTROLS_PROPERTY + "=true");
        Path plugins = MaterializedProduct.currentPluginFolder();
        assumeTrue(plugins != null, "the product of the reactor build is not materialized, skipping");
        Path libs = MaterializedProduct.bundle(plugins, "iped.rcp.libs");

        List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, libs.toString(), signedFolder(plugins).toString(),
                work.resolve("configuration").toString(), "skip");
        Map<String, String> values = values(lines);
        LOGGER.info("T204 control, without the factory: log4j of the wrapper folder under a security manager started"
                + " in {} ms", values.get("LOG4J-MS"));
        assertEquals("false", values.get("REGISTERED"), String.join("\n", lines));
        assertTrue(Long.parseLong(values.get("LOG4J-MS")) >= LOG4J_BOUND_MS,
                "this start pays the scan of the folder without the factory: " + String.join("\n", lines));
    }

    /** A signed content as the factory of the framework would give for a signed bundle. */
    private static SignedContent signedContent() {
        return (SignedContent) Proxy.newProxyInstance(UnsignedFolderBundlesTest.class.getClassLoader(),
                new Class<?>[] { SignedContent.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "isSigned" -> Boolean.TRUE;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "signed content of the framework";
                    default -> null;
                });
    }

    /** A folder of this test with the given names in its {@code META-INF}. */
    private Path folder(String name, String... metaInf) throws IOException {
        Path folder = Files.createDirectories(work.resolve(name).resolve("META-INF"));
        for (String file : metaInf) {
            Files.writeString(folder.resolve(file), "x", StandardCharsets.UTF_8);
        }
        return folder.getParent();
    }

    /**
     * A bundle whose {@code adapt(File.class)} gives {@code content}, or throws
     * it when it is a runtime exception; its other methods are not used.
     */
    private static Bundle bundle(Object content) {
        return (Bundle) Proxy.newProxyInstance(UnsignedFolderBundlesTest.class.getClassLoader(),
                new Class<?>[] { Bundle.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "adapt" -> {
                        if (content instanceof RuntimeException e) {
                            throw e;
                        }
                        yield args[0] == File.class ? content : null;
                    }
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "bundle of " + content;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    /** A folder bundle of {@code plugins} with a signature file (the launcher fragment of the product). */
    private static Path signedFolder(Path plugins) throws IOException {
        try (Stream<Path> list = Files.list(plugins)) {
            for (Path folder : (Iterable<Path>) list.filter(Files::isDirectory).sorted()::iterator) {
                Path metaInf = folder.resolve("META-INF");
                if (Files.isDirectory(metaInf)) {
                    try (Stream<Path> files = Files.list(metaInf)) {
                        if (files.anyMatch(file -> file.getFileName().toString().toUpperCase().endsWith(".SF"))) {
                            return folder;
                        }
                    }
                }
            }
        }
        throw new AssertionError("no signed folder bundle in " + plugins);
    }

    /** The {@code T204S-<KEY> <value>} lines of the child. */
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
     * Entry point of the child JVM: the wrapper folder, a signed folder bundle,
     * the configuration (framework storage) folder and {@code register} (as the
     * activator of {@code iped.rcp.app}) or {@code skip}.
     */
    static final class Child {

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                run(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), "register".equals(args[3]), out);
            } catch (Throwable e) {
                LoggerFactory.getLogger(Child.class).error("T204 signed content child failed", e);
                out.println(LINE + "FAILED " + e);
                status = 1;
            }
            System.exit(status);
        }

        @SuppressWarnings("removal")
        private static void run(Path libsFolder, Path signedFolder, Path storage, boolean register, PrintStream out)
                throws Exception {
            Map<String, String> config = new HashMap<>();
            config.put(Constants.FRAMEWORK_STORAGE, storage.toString());
            config.put("osgi.framework.useSystemProperties", "true");
            config.put("osgi.compatibility.bootdelegation", "true");
            config.put(Constants.FRAMEWORK_BOOTDELEGATION, "com.sun.*,jdk.*"); // the product's, since T143
            config.put("osgi.bundlefile.limit", "2000");
            Framework framework = new EquinoxFactory().newFramework(config);
            framework.start();
            try {
                BundleContext context = framework.getBundleContext();
                // as the activator of iped.rcp.app does, before anything asks for a signer
                ServiceRegistration<SignedContentFactory> registration = register
                        ? UnsignedFolderBundles.register(context)
                        : null;
                out.println(LINE + "REGISTERED " + (registration != null));
                SignedContentFactory top = context.getService(context.getServiceReference(SignedContentFactory.class));
                out.println(LINE + "TOP " + top.getClass().getName());

                Bundle libs = context.installBundle("reference:" + libsFolder.toUri());
                Bundle signed = context.installBundle("reference:" + signedFolder.toUri());
                context.getBundle(Constants.SYSTEM_BUNDLE_ID).adapt(FrameworkWiring.class)
                        .resolveBundles(List.of(libs));

                // the engine installs a security manager when it loads the configuration of a case
                Policy.setPolicy(new Policy() {
                    @Override
                    public boolean implies(ProtectionDomain domain, Permission permission) {
                        return true;
                    }
                });
                System.setSecurityManager(new SecurityManager());

                // log4j of the wrapper asks for the context of its bundle when it starts: the
                // AdminPermission check of that call reads the signer property of the wrapper
                ClassLoader loader = libs.adapt(BundleWiring.class).getClassLoader();
                long start = System.nanoTime();
                Class<?> logManager = Class.forName("org.apache.logging.log4j.LogManager", true, loader);
                Object logContext = logManager.getMethod("getContext", ClassLoader.class, boolean.class).invoke(null,
                        loader, false);
                out.println(LINE + "LOG4J-MS " + (System.nanoTime() - start) / 1_000_000);
                out.println(LINE + "LOG4J " + (logContext != null));

                out.println(LINE + "LIBS-SIGNERS " + libs.getSignerCertificates(Bundle.SIGNERS_ALL).size());
                out.println(LINE + "SIGNED-SIGNERS " + signed.getSignerCertificates(Bundle.SIGNERS_ALL).size());
            } finally {
                framework.stop();
                framework.waitForStop(Duration.ofMinutes(1).toMillis());
            }
        }
    }
}

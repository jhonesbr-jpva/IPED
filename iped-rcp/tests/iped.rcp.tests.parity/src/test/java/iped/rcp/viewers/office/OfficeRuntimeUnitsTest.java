package iped.rcp.viewers.office;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.sun.star.uno.UnoRuntime;

/**
 * Units of the toolkit-free runtime of the Office viewer (task T095, step 1/4;
 * spike S3, research R15.11), with no document and no LibreOffice: the command
 * line and the environment of {@code soffice}, the profile it starts with, the
 * stop of a process tree, the installation lookup and the child-first class
 * loader of the UNO side. The embedded window and the documents are covered by
 * the SWTBot {@code OfficeViewerTest}.
 */
class OfficeRuntimeUnitsTest {

    private static final String XCU_NS = "http://openoffice.org/2001/registry"; //$NON-NLS-1$

    // ------------------------------------------------------------------
    // command line and environment

    @Test
    void theCommandHasTheProfileTheLegacyOptionsAndThePipe(@TempDir Path dir) throws Exception {
        Path profile = Files.createDirectories(dir.resolve("prof ile"));
        Path exe = dir.resolve("program").resolve("soffice.exe");
        List<String> command = OfficeCommand.command(exe, "iped-office-0123", profile.toUri());
        List<String> expected = new ArrayList<>();
        expected.add(exe.toString());
        expected.add("-env:UserInstallation=" + OfficeCommand.profileUrl(profile.toUri()));
        // LibreOfficeViewer.java:199-210, with the double dash of a path with "libre"
        expected.addAll(List.of("--invisible", "--nologo", "--nodefault", "--norestore", "--nocrashreport",
                "--nolockcheck"));
        expected.add("--accept=pipe,name=iped-office-0123;urp;");
        assertEquals(expected, command);
        String url = OfficeCommand.profileUrl(profile.toUri());
        assertTrue(url.startsWith("file:/"), url);
        assertFalse(url.endsWith("/"), "no trailing slash: " + url);
        assertTrue(url.contains("prof%20ile"), "ASCII URL: " + url);
        assertEquals(profile.toAbsolutePath(), Path.of(URI.create(url)));
    }

    @Test
    void aProfileUrlIsAsciiEvenForANonAsciiFolder(@TempDir Path dir) throws Exception {
        Path profile = Files.createDirectories(dir.resolve("perfil-çãé"));
        String url = OfficeCommand.profileUrl(profile.toUri());
        assertTrue(url.chars().allMatch(c -> c < 128), url);
        assertEquals(profile.toAbsolutePath(), Path.of(URI.create(url)));
    }

    @Test
    void theEnvironmentGivesTheTemporaryFolderAndTheGenPluginOutsideWindows(@TempDir Path temp) {
        Map<String, String> windows = OfficeCommand.environment(temp, true);
        assertEquals(Map.of("TMP", temp.toAbsolutePath().toString(), "TEMP", temp.toAbsolutePath().toString()),
                windows);
        Map<String, String> linux = OfficeCommand.environment(temp, false);
        assertEquals(Map.of("TMPDIR", temp.toAbsolutePath().toString(), "SAL_USE_VCLPLUGIN", "gen"), linux);
    }

    @Test
    void pipeNamesAreRandomAndSafeForTheAcceptOption() {
        Set<String> names = new HashSet<>();
        Pattern safe = Pattern.compile("iped-office-[0-9a-f]{32}");
        for (int i = 0; i < 200; i++) {
            String name = OfficeCommand.newPipeName();
            assertTrue(safe.matcher(name).matches(), name);
            names.add(name);
        }
        assertEquals(200, names.size());
    }

    // ------------------------------------------------------------------
    // profile

    @Test
    void theProfileTurnsOffLocksMacrosLinksUpdatesAndTheNetwork(@TempDir Path dir) throws Exception {
        Path profile = dir.resolve("profile");
        Path temp = Files.createDirectories(dir.resolve("tmp & temp é"));
        Path file = OfficeProfile.write(profile, temp);
        assertEquals(profile.resolve("user").resolve("registrymodifications.xcu"), file);
        Map<String, Element> props = readProps(file);

        assertValue(props, "/org.openoffice.Office.Common/Misc", "UseLocking", "false");
        assertValue(props, "/org.openoffice.Office.Common/Misc", "FirstRun", "false");
        assertValue(props, "/org.openoffice.Office.Common/Save/Document", "AutoSave", "false");
        assertValue(props, "/org.openoffice.Office.Common/Save/Document", "CreateBackup", "false");
        assertValue(props, "/org.openoffice.Office.Writer/Filter/Import/VBA", "Load", "false");
        assertValue(props, "/org.openoffice.Office.Calc/Filter/Import/VBA", "Load", "false");
        assertValue(props, "/org.openoffice.Office.Impress/Filter/Import/VBA", "Load", "false");
        assertValue(props, "/org.openoffice.Office.Paths/Paths/org.openoffice.Office.Paths:NamedPath['Temp']",
                "WritePath", OfficeProfile.folderUrl(temp));
        assertEquals(temp.toAbsolutePath(), Path.of(URI.create(OfficeProfile.folderUrl(temp))));
        assertEquals("true", props.get("/org.openoffice.Office.Common/Path/Current#Temp")
                .getElementsByTagName("value").item(0).getAttributes().getNamedItemNS(
                        "http://www.w3.org/2001/XMLSchema-instance", "nil").getNodeValue());
        assertValue(props, "/org.openoffice.Office.Recovery/AutoSave", "Enabled", "false");
        assertValue(props, "/org.openoffice.Office.Common/Security/Scripting", "MacroSecurityLevel", "3");
        assertValue(props, "/org.openoffice.Office.Common/Security/Scripting", "DisableMacrosExecution", "true");
        assertValue(props, "/org.openoffice.Office.Common/Security/Scripting", "BlockUntrustedRefererLinks", "true");
        assertValue(props, "/org.openoffice.Office.Java/VirtualMachine", "Enable", "false");
        assertValue(props, "/org.openoffice.Office.Common/Misc", "PerformFileExtCheck", "false");
        // the dead proxy (S3: without it the office fetched the http-linked image of a DOCX)
        assertValue(props, "/org.openoffice.Inet/Settings", "ooInetProxyType", "2");
        for (String scheme : List.of("HTTP", "HTTPS", "FTP")) {
            assertValue(props, "/org.openoffice.Inet/Settings", "ooInet" + scheme + "ProxyName", "127.0.0.1");
            assertValue(props, "/org.openoffice.Inet/Settings", "ooInet" + scheme + "ProxyPort", "0");
        }
        assertValue(props, "/org.openoffice.Inet/Settings", "ooInetNoProxy", "");
        // S3: an item of an extensible group without its type made the office stop reading the file
        String updateCheck = "/org.openoffice.Office.Jobs/Jobs/org.openoffice.Office.Jobs:Job['UpdateCheck']/Arguments";
        assertValue(props, updateCheck, "AutoCheckEnabled", "false");
        assertEquals("xs:boolean", props.get(updateCheck + "#AutoCheckEnabled").getAttributeNS(XCU_NS, "type"));
        for (Map.Entry<String, Element> prop : props.entrySet()) {
            if (prop.getKey().contains(":Job[")) {
                assertFalse(prop.getValue().getAttributeNS(XCU_NS, "type").isEmpty(),
                        "an item of an extensible group needs its type: " + prop.getKey());
            }
            assertEquals("fuse", prop.getValue().getAttributeNS(XCU_NS, "op"), prop.getKey());
        }
        assertEquals(OfficeProfile.items(temp).size(), props.size(), "one prop per item, none lost");
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"), text);
    }

    private static Map<String, Element> readProps(Path file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document document = factory.newDocumentBuilder().parse(file.toFile());
        assertEquals("items", document.getDocumentElement().getLocalName());
        Map<String, Element> props = new HashMap<>();
        NodeList items = document.getElementsByTagName("item");
        for (int i = 0; i < items.getLength(); i++) {
            Element item = (Element) items.item(i);
            String path = item.getAttributeNS(XCU_NS, "path");
            NodeList inner = item.getElementsByTagName("prop");
            assertEquals(1, inner.getLength(), path);
            Element prop = (Element) inner.item(0);
            String key = path + "#" + prop.getAttributeNS(XCU_NS, "name");
            assertTrue(props.put(key, prop) == null, "duplicate " + key);
        }
        return props;
    }

    private static void assertValue(Map<String, Element> props, String path, String name, String value) {
        Element prop = props.get(path + "#" + name);
        assertNotNull(prop, "missing " + path + "#" + name);
        NodeList values = prop.getElementsByTagName("value");
        assertEquals(1, values.getLength(), path + "#" + name);
        assertEquals(value, values.item(0).getTextContent(), path + "#" + name);
    }

    // ------------------------------------------------------------------
    // process tree

    /**
     * A fake tree (a JVM that starts a JVM, both waiting) is stopped whole, by
     * the handles of the processes, the descendant before the root; the
     * descendant seen before its parent ended is stopped too.
     */
    @Test
    void theTreeKillStopsTheRootAndEveryDescendant(@TempDir Path dir) throws Exception {
        Path sleeper = dir.resolve("FakeTree.java");
        Files.writeString(sleeper, String.join("\n", //
                "import java.nio.file.*;", //
                "public class FakeTree {", //
                "  public static void main(String[] args) throws Exception {", //
                "    if (args.length > 0) {", //
                "      String java = ProcessHandle.current().info().command().orElseThrow();", //
                "      new ProcessBuilder(java, \"" + escapeJava(sleeper.toString()) + "\")", //
                "          .redirectOutput(ProcessBuilder.Redirect.DISCARD)", //
                "          .redirectError(ProcessBuilder.Redirect.DISCARD).start();", //
                "    }", //
                "    Files.writeString(Path.of(\"" + escapeJava(dir.toString()) + "\", \"up-\" + ProcessHandle.current().pid()), \"\");", //
                "    Thread.sleep(600_000);", //
                "  }", //
                "}"), StandardCharsets.UTF_8);
        String java = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java").toString();
        Process root = new ProcessBuilder(java, sleeper.toString(), "parent").redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        List<ProcessHandle> seen = new ArrayList<>();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
            while (countUp(dir) < 2) {
                assertTrue(System.nanoTime() - deadline < 0, "the fake tree did not start");
                Thread.sleep(100);
            }
            // on Windows each console JVM also has a conhost child
            root.descendants().forEach(seen::add);
            ProcessHandle grandchild = seen.stream()
                    .filter(h -> h.info().command().map(c -> Path.of(c).getFileName().toString()
                            .toLowerCase(Locale.ROOT).startsWith("java")).orElse(false))
                    .findFirst().orElseThrow(() -> new AssertionError("no grandchild JVM in " + seen));
            List<ProcessHandle> snapshot = ProcessTree.snapshot(root.toHandle());
            assertEquals(root.toHandle(), snapshot.get(snapshot.size() - 1), "root last: " + snapshot);
            assertTrue(snapshot.containsAll(seen), "every descendant: " + snapshot);
            assertTrue(snapshot.indexOf(grandchild) < snapshot.size() - 1);

            assertTrue(ProcessTree.kill(root.toHandle(), seen, Duration.ofSeconds(30)));
            assertFalse(root.isAlive());
            assertFalse(grandchild.isAlive());
            assertTrue(seen.stream().noneMatch(ProcessHandle::isAlive), "no descendant left: " + seen);
        } finally {
            root.descendants().forEach(ProcessHandle::destroyForcibly);
            seen.forEach(ProcessHandle::destroyForcibly);
            root.destroyForcibly();
        }
    }

    /** A known descendant that left the tree (its parent ended) is still stopped. */
    @Test
    void aKnownDescendantOutsideTheTreeIsStoppedToo(@TempDir Path dir) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java").toString();
        Path sleeper = dir.resolve("Sleep.java");
        Files.writeString(sleeper, "public class Sleep { public static void main(String[] a) throws Exception {"
                + " Thread.sleep(600_000); } }", StandardCharsets.UTF_8);
        Process root = new ProcessBuilder(java, sleeper.toString()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        Process other = new ProcessBuilder(java, sleeper.toString()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            assertTrue(ProcessTree.kill(root.toHandle(), List.of(other.toHandle()), Duration.ofSeconds(30)));
            assertFalse(root.isAlive());
            assertFalse(other.isAlive());
        } finally {
            root.destroyForcibly();
            other.destroyForcibly();
        }
    }

    private static int countUp(Path dir) throws Exception {
        try (var files = Files.list(dir)) {
            return (int) files.filter(p -> p.getFileName().toString().startsWith("up-")).count();
        }
    }

    private static String escapeJava(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // ------------------------------------------------------------------
    // installation

    @Test
    void anInstallationNeedsTheOfficeProgram(@TempDir Path dir) throws Exception {
        assertTrue(OfficeInstallation.at(dir, true).isEmpty());
        Path program = Files.createDirectories(dir.resolve("program"));
        Files.writeString(program.resolve("soffice.bin"), "");
        Optional<OfficeInstallation> found = OfficeInstallation.at(dir, true);
        assertTrue(found.isPresent());
        assertEquals(program.resolve("soffice.exe"), found.get().launcher());
        assertEquals(program.resolve("soffice.bin"), found.get().binary());
        Optional<OfficeInstallation> linux = OfficeInstallation.at(dir, false);
        assertEquals(program.resolve("soffice"), linux.get().launcher());
        assertEquals(program.resolve("soffice.bin"), linux.get().binary());
    }

    /**
     * Without {@code unoinfo} (here: a folder that only looks like an office)
     * the UNO entries are the {@code program} folder, where {@code jpipe} is;
     * the officebean that {@code UNOLibFinder.addUNOJars} adds is dropped.
     */
    @Test
    void theUnoEntriesNeverHaveTheOfficebean(@TempDir Path dir) throws Exception {
        Path program = Files.createDirectories(dir.resolve("program"));
        Files.writeString(program.resolve("soffice.bin"), "");
        OfficeInstallation installation = OfficeInstallation.at(dir, isWindows()).orElseThrow();
        List<URL> entries = installation.unoEntries();
        assertTrue(entries.stream().noneMatch(u -> u.getPath().toLowerCase(Locale.ROOT).endsWith("/officebean.jar")),
                entries::toString);
        assertTrue(entries.stream().anyMatch(u -> u.getPath().endsWith("/program/")), entries::toString);
    }

    @Test
    void theInstallRootIsTheInstallAreaOrItsParent(@TempDir Path dir) throws Exception {
        Path root = Files.createDirectories(dir.resolve("iped"));
        Path ui = Files.createDirectories(root.resolve("ui"));
        String saved = System.getProperty("osgi.install.area");
        try {
            System.setProperty("osgi.install.area", "file:/" + ui.toString().replace('\\', '/') + "/");
            assertEquals(root.toFile().getCanonicalFile(), OfficeInstallation.installRoot().getCanonicalFile());
            Files.createDirectories(ui.resolve("tools"));
            Files.writeString(ui.resolve(OfficeInstallation.OFFICE_ZIP), "");
            assertEquals(ui.toFile().getCanonicalFile(), OfficeInstallation.installRoot().getCanonicalFile());
            System.clearProperty("osgi.install.area");
            assertEquals(new File(System.getProperty("user.dir")).getAbsoluteFile(), OfficeInstallation.installRoot());
        } finally {
            if (saved == null) {
                System.clearProperty("osgi.install.area");
            } else {
                System.setProperty("osgi.install.area", saved);
            }
        }
    }

    @Test
    void anExplicitPathIsUsedWithoutTheFinder(@TempDir Path dir) throws Exception {
        Path program = Files.createDirectories(dir.resolve("program"));
        Files.writeString(program.resolve("soffice.bin"), "");
        String saved = System.getProperty(OfficeInstallation.PATH_PROP);
        try {
            System.setProperty(OfficeInstallation.PATH_PROP, dir.toString());
            assertEquals(dir.toAbsolutePath().normalize(), OfficeInstallation.find().orElseThrow().home());
            System.setProperty(OfficeInstallation.PATH_PROP, dir.resolve("missing").toString());
            assertTrue(OfficeInstallation.find().isEmpty());
        } finally {
            if (saved == null) {
                System.clearProperty(OfficeInstallation.PATH_PROP);
            } else {
                System.setProperty(OfficeInstallation.PATH_PROP, saved);
            }
        }
    }

    // ------------------------------------------------------------------
    // the class loader of the UNO side

    /**
     * The child loader defines the UNO classes from its own entries (never from
     * the parent, which here has its own copy on the flat class path, as the
     * wrapper has in the product), defines the UNO side of the port from the
     * class files of the parent, so its UNO references resolve in the child,
     * and leaves everything else to the parent; it finds {@code jpipe} in the
     * {@code program} folder of its entries, as the {@code pipe} connector
     * does.
     */
    @Test
    void theChildLoaderResolvesUnoAndTheBridgeItself(@TempDir Path dir) throws Exception {
        URL unoJar = OfficeRuntime.unoRuntimeJar();
        assertTrue(unoJar.getPath().endsWith(".jar"), unoJar::toString);
        assertEquals(Path.of(UnoRuntime.class.getProtectionDomain().getCodeSource().getLocation().toURI()),
                Path.of(unoJar.toURI()), "the jar of the UNO runtime on the class path");
        Path program = Files.createDirectories(dir.resolve("program"));
        String jpipe = System.mapLibraryName("jpipe");
        Files.writeString(program.resolve(jpipe), "");
        ClassLoader parent = OfficeRuntimeUnitsTest.class.getClassLoader();
        try (UnoClassLoader child = new UnoClassLoader(new URL[] { unoJar, program.toUri().toURL() }, parent)) {
            Class<?> runtime = child.loadClass("com.sun.star.uno.UnoRuntime");
            assertSame(child, runtime.getClassLoader());
            assertNotEquals(UnoRuntime.class, runtime, "a copy of its own, not the parent's");

            Class<?> bridge = Class.forName(OfficeRuntime.BRIDGE_CLASS, true, child);
            assertSame(child, bridge.getClassLoader());
            assertTrue(OfficeBridge.class.isAssignableFrom(bridge), "the interface comes from the parent");
            Class<?> frame = child.loadClass("iped.rcp.viewers.office.uno.UnoOfficeFrame");
            assertSame(child, frame.getClassLoader());
            Class<?> listener = child.loadClass("iped.rcp.viewers.office.uno.UnoOfficeBridge$BridgeListener");
            assertSame(child, listener.getClassLoader());
            Class<?> unoListener = listener.getInterfaces()[0];
            assertEquals("com.sun.star.lang.XEventListener", unoListener.getName());
            assertSame(child, unoListener.getClassLoader(), "UNO types of the bridge resolve in the child");

            OfficeBridge instance = (OfficeBridge) bridge.getConstructor().newInstance();
            assertFalse(instance.isConnected());

            assertSame(parent.loadClass("org.slf4j.Logger"), child.loadClass("org.slf4j.Logger"));
            assertSame(OfficeDocumentState.class, child.loadClass(OfficeDocumentState.class.getName()));
            assertSame(String.class, child.loadClass("java.lang.String"));

            URL resource = child.getResource("com/sun/star/uno/UnoRuntime.class");
            assertTrue(resource.toString().startsWith("jar:" + unoJar), resource::toString);

            Class<?> loader = child.loadClass("com.sun.star.lib.util.NativeLibraryLoader");
            assertSame(child, loader.getClassLoader());
            Method getResource = loader.getMethod("getResource", ClassLoader.class, String.class);
            File found = (File) getResource.invoke(null, child, jpipe);
            assertEquals(program.resolve(jpipe).toFile().getCanonicalFile(), found.getCanonicalFile());

            assertThrows(ClassNotFoundException.class, () -> child.loadClass("com.sun.star.NoSuchUnoType"));
            assertThrows(ClassNotFoundException.class,
                    () -> child.loadClass(UnoClassLoader.BRIDGE_PACKAGE_PREFIX + "NoSuchClass"));
        }
    }

    /**
     * The jar of the UNO runtime is found whatever the folder of the
     * installation or of the case is called (release audit of wave 6): in the
     * URL as Equinox gives it for a nested jar, the path as it is (nothing
     * escaped), and in the escaped one of a flat class path; a class of the jar
     * loads from the URL the class loader of the UNO side gets (classes are all
     * it takes from that jar: the JDK gives no stream of a resource of a jar in
     * a folder whose name ends with an exclamation mark). An URI made of the
     * first form throws on a space or a bracket and points at another folder
     * for a name with {@code %20} in it. A folder with {@code #} in its name is
     * left out: no such URL can be made (the rest of the path would be its
     * fragment), by Equinox neither.
     */
    @SuppressWarnings("deprecation") // the two URL forms are the subject
    @Test
    void theJarOfTheUnoRuntimeIsFoundInAnyFolder(@TempDir Path dir) throws Exception {
        String entry = InTheJar.class.getName().replace('.', '/') + ".class";
        byte[] code;
        try (InputStream in = InTheJar.class.getClassLoader().getResourceAsStream(entry)) {
            code = in.readAllBytes();
        }
        for (String name : List.of("plain", "with space", "case [1]", "a%20b", "50% done", "a+b", "caso!", "{x} ^1",
                "evid\u00eancia \u00e7\u00e3o")) {
            File jar = Files.createDirectories(dir.resolve(name).resolve("lib")).resolve("runtime.jar").toFile();
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
                out.putNextEntry(new JarEntry(entry));
                out.write(code);
                out.closeEntry();
            }
            URL asIs = new URL("jar:" + jar.toURL() + "!/" + entry);
            URL escaped = new URL("jar:" + jar.toURI().toURL() + "!/" + entry);
            for (URL url : List.of(asIs, escaped)) {
                File found = OfficeRuntime.jarFileOf(url);
                assertEquals(jar.getCanonicalFile(), found.getCanonicalFile(), url::toString);
                try (URLClassLoader loader = new URLClassLoader(new URL[] { found.toURI().toURL() }, null)) {
                    assertSame(loader, loader.loadClass(InTheJar.class.getName()).getClassLoader(), url::toString);
                }
            }
        }
        URL missing = new URL("jar:" + dir.resolve("with space").resolve("no.jar").toFile().toURL() + "!/" + entry);
        assertThrows(IOException.class, () -> OfficeRuntime.jarFileOf(missing));
        URL folder = dir.toUri().toURL();
        assertThrows(IOException.class, () -> OfficeRuntime.jarFileOf(folder), "a class folder is no jar");
    }

    /** The class in the jars of {@link #theJarOfTheUnoRuntimeIsFoundInAnyFolder}. */
    static final class InTheJar {
    }

    @Test
    void theChildFirstRules() {
        assertTrue(UnoClassLoader.isChildFirstClass("com.sun.star.frame.XFrame"));
        assertTrue(UnoClassLoader.isChildFirstClass("iped.rcp.viewers.office.uno.UnoOfficeBridge"));
        assertFalse(UnoClassLoader.isChildFirstClass("iped.rcp.viewers.office.OfficeBridge"));
        assertFalse(UnoClassLoader.isChildFirstClass("com.sun.net.httpserver.HttpServer"));
        assertFalse(UnoClassLoader.isChildFirstClass("org.slf4j.Logger"));
        assertTrue(UnoClassLoader.isChildFirstResource("com/sun/star/uno/UnoRuntime.class"));
        assertTrue(UnoClassLoader.isChildFirstResource("jpipe.dll"));
        assertTrue(UnoClassLoader.isChildFirstResource("libjpipe.so"));
        assertFalse(UnoClassLoader.isChildFirstResource("META-INF/MANIFEST.MF"));
        assertFalse(UnoClassLoader.isChildFirstResource("lib/jpipe.dll"));
    }

    @Test
    void theUiThreadGuardLetsOtherThreadsThrough() {
        assertFalse(OfficeUiThread.isUiThread());
        OfficeUiThread.requireNotUiThread("test");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }
}

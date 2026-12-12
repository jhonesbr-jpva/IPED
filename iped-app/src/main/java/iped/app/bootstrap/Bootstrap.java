package iped.app.bootstrap;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map.Entry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.tika.utils.SystemUtils;

import ag.ion.bion.officelayer.application.IOfficeApplication;
import iped.app.config.LogConfiguration;
import iped.app.processing.Main;
import iped.app.ui.splash.SplashScreenManager;
import iped.app.ui.splash.StartUpControl;
import iped.engine.config.Configuration;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.LocalConfig;
import iped.engine.config.LocalConfig.RunTempFolder;
import iped.engine.config.PluginConfig;
import iped.engine.util.Util;
import iped.utils.IOUtil;
import iped.viewers.util.LibreOfficeFinder;
import iped.viewers.util.UNOLibFinder;

/**
 * Bootstrap class to start the main application process with a custom classpath
 * with plugin jars.
 * 
 * @author Luís Nassif
 *
 */
public class Bootstrap {

    public static final String UI_REPORT_SYS_PROP = "iped.ui.report";
    public static final String SUB_PROCESS_TEMP_FOLDER = "IpedSubProcessTempFolder: ";

    private static final String TMPDIR = "java.io.tmpdir";

    /**
     * System properties of this JVM that the options of the run folder replace
     * on the command line of the processing JVM (T213).
     */
    private static final List<String> TEMP_FOLDER_PROPERTIES = Arrays.asList(TMPDIR,
            LocalConfig.SYS_PROP_BASE_TMPDIR, LocalConfig.SYS_PROP_RUN_TEMP_DIR);

    private static String separator = SystemUtils.IS_OS_WINDOWS ? ";" : ":";

    /** Temporary folder the child JVM reported ({@link #SUB_PROCESS_TEMP_FOLDER}). */
    private static volatile File subProcessTempFolder;

    /** Temporary folder of the processing run, created here before the launch (T213). */
    private static volatile File runTempFolder;

    public static void main(String args[]) {
        new Bootstrap().run(args);
    }

    protected boolean isToDecodeArgs() {
        return true;
    }

    protected String getDefaultClassPath(Main iped) {
        if (System.getProperty(UI_REPORT_SYS_PROP) == null)
            return iped.getRootPath() + "/iped.jar";
        else
            return iped.getRootPath() + "/lib/iped-search-app.jar";
    }

    protected String getMainClassName() {
        return Main.class.getCanonicalName();
    }

    protected float getRAMToHeapFactor() {
        return 0.25f;
    }

    /**
     * @return whether the child JVM runs the processing ({@link Main}), which
     *         gets the temporary folder of its run on the command line (T213);
     *         the analysis UI of {@link BootstrapUI} does not
     */
    protected boolean isProcessingRun() {
        return Main.class.getCanonicalName().equals(getMainClassName());
    }

    protected void run(String args[]) {

        List<String> heapArgs = new ArrayList<>();
        List<String> finalArgs = new ArrayList<>();
        boolean XmxDefined = false;
        long physicalMemory = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalPhysicalMemorySize();
        for (String arg : args) {
            if (arg.startsWith("-Xms") || arg.startsWith("-Xmx")) {
                if (arg.charAt(3) == 'x') {
                    XmxDefined = true;
                }
                StringBuffer argStr = new StringBuffer();
                int i = 4;
                for (; i < arg.length(); i++) {
                    if (Character.isDigit(arg.charAt(i))) {
                        argStr.append(arg.charAt(i));
                    } else {
                        break;
                    }
                }
                long parmSize = Integer.parseInt(argStr.toString());
                switch (Character.toUpperCase(arg.charAt(i))) {
                    case 'T':
                        parmSize *= 1024;
                    case 'G':
                        parmSize *= 1024;
                    case 'M':
                        parmSize *= 1024;
                    case 'K':
                        parmSize *= 1024;
                        break;
                    default:
                        break;
                }
                long memSize = parmSize;
                if (memSize > physicalMemory) {
                    memSize = physicalMemory;
                    System.out.println("-Xms/-Xmx parameter value greater than physical memory. It was adjusted to the physical memory: " + memSize / (1024 * 1024) + "M");
                }
                heapArgs.add(arg.substring(0, 4) + memSize / (1024 * 1024) + "M");
            } else {
                finalArgs.add(arg);
            }
        }

        if (!XmxDefined) {
            // if -Xmx is not specified, set it, up to 32500MB
            long memSize = Math.min((long) (physicalMemory * getRAMToHeapFactor()), 32500L * 1024 * 1024);
            heapArgs.add("-Xmx" + (memSize / (1024 * 1024)) + "M");
        }

        Main iped = new Main(finalArgs.toArray(new String[0]), isToDecodeArgs());
        int exit = -1;
        try {
            iped.setConfigPath();
            LogConfiguration logConfig = new LogConfiguration(iped, null);
            logConfig.configureLogParameters(true);
            iped.setLogConfiguration(logConfig);

            Configuration.getInstance().loadConfigurables(iped.getConfigPath(), false);
            
            configLoaded();
            
            String classpath = getDefaultClassPath(iped);
            
            PluginConfig pluginConfig = ConfigurationManager.get().findObject(PluginConfig.class);
            
            if (pluginConfig.getTskJarFile() != null) {
                classpath += separator + pluginConfig.getTskJarFile().getAbsolutePath();
            }
            if (pluginConfig.getPluginFolder() != null) {
                classpath += separator + pluginConfig.getPluginFolder().getAbsolutePath() + "/*";
            }

            classpath = fillClassPathWithLibreOfficeJars(iped, classpath, iped.getCmdLineArgs().isNogui());

            String javaBin = "java";
            if (SystemUtils.IS_OS_WINDOWS) {
                File javaHome = new File(System.getProperty("java.home"));
                File embeddedJRE = new File(iped.getRootPath() + "/jre");
                if (!javaHome.equals(embeddedJRE)) {
                    String warn = Util.getJavaVersionWarn();
                    if (warn != null) {
                        System.err.println(warn);
                    }
                }
                javaBin = javaHome.getPath() + "/bin/java.exe";
            }

            // T213: the processing JVM gets the temporary folder of its run on the command line
            File baseTempDir = LocalConfig.getBaseTempDir();
            RunTempFolder runTemp = null;
            if (isProcessingRun()) {
                runTemp = createRunTempFolder(
                        ConfigurationManager.get().getConfigurationDirectory().lookUpResource(new LocalConfig()),
                        baseTempDir);
                if (runTemp != null) {
                    runTempFolder = runTemp.folder();
                }
            }

            List<String> cmd = buildCommand(javaBin, classpath, heapArgs, getCurrentJVMArgs(), getSystemProperties(),
                    runTemp, baseTempDir, getMainClassName(), finalArgs);

            ProcessBuilder pb = new ProcessBuilder();
            // pb.directory(directory)
            pb.command(cmd);

            Process process = pb.start();
            System.setProperty(StartUpControl.ipedChildProcessPID, String.valueOf(process.pid()));

            redirectStream(process.getInputStream(), System.out);
            redirectStream(process.getErrorStream(), System.err);
            redirectStream(System.in, process.getOutputStream());

            Runtime.getRuntime().addShutdownHook(new Thread() {
                @Override
                public void run() {
                    // should we destroy the forked process, possibly forcibly?
                    // currently it closes itself if this process dies
                    // process.destroy();
                }
            });

            exit = process.waitFor();

        } catch (IllegalArgumentException e) {
            System.err.println(e.toString());

        } catch (Throwable t) {
            t.printStackTrace();
        }

        cleanTempFolder();

        System.exit(exit);
    }
    
    /**
     * Command line of the child JVM: the java executable, the classpath, the heap
     * options, the arguments and system properties of this JVM, the fixed
     * options, the main class and its arguments. For a processing run with its
     * temporary folder (T213), the {@code java.io.tmpdir} and
     * {@code java.io.basetmpdir} of this JVM give way to
     * {@link #tempFolderOptions}. Package-private for the tests.
     *
     * @param jvmArgs          the arguments of this JVM
     *                         ({@link #getCurrentJVMArgs()})
     * @param systemProperties the system properties of this JVM as options
     *                         ({@link #getSystemProperties()})
     * @param runTemp          the run folder, or null to forward the temporary
     *                         folder of this JVM as before: the analysis UI of
     *                         {@link BootstrapUI}, or no folder could be created
     * @param baseTempDir      the base temporary folder, used with
     *                         {@code runTemp}
     */
    static List<String> buildCommand(String javaBin, String classpath, List<String> heapArgs, List<String> jvmArgs,
            List<String> systemProperties, RunTempFolder runTemp, File baseTempDir, String mainClass,
            List<String> args) {
        List<String> cmd = new ArrayList<>();
        cmd.addAll(Arrays.asList(javaBin, "-cp", classpath));
        cmd.addAll(heapArgs);
        cmd.addAll(runTemp != null ? withoutTempFolderOptions(jvmArgs) : jvmArgs);
        cmd.addAll(getCustomJVMArgs());
        cmd.addAll(runTemp != null ? withoutTempFolderOptions(systemProperties) : systemProperties);
        if (runTemp != null) {
            cmd.addAll(tempFolderOptions(runTemp, baseTempDir));
        }
        if (SystemUtils.IS_OS_WINDOWS) {
            cmd.add("-Djavax.net.ssl.trustStoreType=WINDOWS-ROOT"); // fix for #1719
        }
        cmd.add("-Djava.net.useSystemProxies=true"); // fix for #1446
        // Keeps the CORS headers of WebView requests, needed by Google Maps (#3041).
        // Only needed with Java 11, where the JavaFX WebView uses the legacy HTTP
        // loader (HttpURLConnection), which drops those headers.
        // TODO remove after the upgrade to Java 25 (#1522), where the WebView uses
        // the HTTP/2 loader and Google Maps works without this option.
        cmd.add("-Dsun.net.http.allowRestrictedHeaders=true");
        cmd.add(mainClass);
        cmd.addAll(args);
        return cmd;
    }

    /**
     * Creates the temporary folder of the processing run before the processing
     * JVM starts (T213), as {@code LocalConfig} creates it: {@code iped-temp<n>}
     * under the indexTemp of the first {@code LocalConfig.txt} that JVM reads,
     * or under the base temporary folder. Only the indexTemp key is read: an
     * invalid value in another key still fails in the processing JVM. Since JDK
     * 17, {@code File.createTempFile} and {@code Files.createTempFile} use the
     * {@code java.io.tmpdir} the JVM started with, so the temporary files of the
     * JDK and of the libraries (Tika, POI, Java 2D, ImageIO) only go to the run
     * folder when it is on the command line of the processing JVM.
     *
     * @param localConfigs the {@code LocalConfig.txt} resources of the
     *                     configuration directory, in lookup order
     * @param baseTempDir  the base temporary folder
     * @return the folder, or null when it could not be created under either
     *         parent (the processing JVM then creates its folder as before)
     */
    static RunTempFolder createRunTempFolder(List<Path> localConfigs, File baseTempDir) throws IOException {
        RunTempFolder runTemp = LocalConfig.createRunTempFolder(LocalConfig.readIndexTemp(localConfigs), baseTempDir,
                null);
        return runTemp.folder().isDirectory() ? runTemp : null;
    }

    /**
     * @return the options that give the processing JVM its run folder (T213):
     *         {@code java.io.tmpdir}, the base temporary folder in
     *         {@code java.io.basetmpdir} and {@link LocalConfig#SYS_PROP_RUN_TEMP_DIR},
     *         which makes its {@code LocalConfig} adopt the folder
     */
    static List<String> tempFolderOptions(RunTempFolder runTemp, File baseTempDir) {
        return Arrays.asList("-D" + TMPDIR + "=" + runTemp.folder().getAbsolutePath(),
                "-D" + LocalConfig.SYS_PROP_BASE_TMPDIR + "=" + baseTempDir.getAbsolutePath(),
                "-D" + LocalConfig.SYS_PROP_RUN_TEMP_DIR + "=" + runTemp.runTempDirValue());
    }

    /** @return {@code options} without the ones {@link #tempFolderOptions} replaces */
    static List<String> withoutTempFolderOptions(List<String> options) {
        List<String> result = new ArrayList<>();
        for (String option : options) {
            if (!isTempFolderOption(option)) {
                result.add(option);
            }
        }
        return result;
    }

    private static boolean isTempFolderOption(String option) {
        for (String property : TEMP_FOLDER_PROPERTIES) {
            String prefix = "-D" + property;
            if (option.equals(prefix) || option.startsWith(prefix + "=")) {
                return true;
            }
        }
        return false;
    }

    private static void cleanTempFolder() {
        cleanTempFolders(runTempFolder, subProcessTempFolder);
    }

    /**
     * Cleans the temporary folder of the run on exit, keeping its {@code index}
     * subfolder (the index on SSD of an interrupted run, for
     * {@code --continue}): the folder created here (T213), also when the child
     * JVM failed before reporting it, and the folder the child reported, when it
     * is another one.
     *
     * @param created  the folder created before the launch, or null
     * @param reported the folder the child reported, or null
     */
    static void cleanTempFolders(File created, File reported) {
        cleanTempFolder(created);
        if (reported != null && !reported.equals(created)) {
            cleanTempFolder(reported);
        }
    }

    private static void cleanTempFolder(File folder) {
        if (folder != null && folder.isDirectory()) {
            File[] files = folder.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (!file.getName().equals("index")) {
                        IOUtil.deleteDirectory(file);
                    }
                }
            }
            if (!new File(folder, "index").exists()) {
                folder.delete();
            }
        }
    }

    /**
     * Called when loadConfigurables is done, inside run. Allow subclasses do custom
     * actions at this execution point.
     */
    protected void configLoaded() {
        new SplashScreenManager().start();
    }
    
    private static List<String> getCustomJVMArgs(){
        return Arrays.asList("-XX:+IgnoreUnrecognizedVMOptions",
                "-XX:+HeapDumpOnOutOfMemoryError",
                // Java 18+ disables System.setSecurityManager() by default. IPED still installs a
                // SecurityManager (see Configuration.loadConfigurables) to block network access from
                // the HTML viewers, so re-enable it. (SecurityManager is only removed in Java 24+.)
                "-Djava.security.manager=allow",
                // The bundled patched PNG reader (png-reader-*.jar, package
                // com.sun.imageio.plugins.png2) reaches into JDK-internal java.desktop packages
                // (com.sun.imageio.plugins.common.{SubImageInputStream,InputStreamAdapter,ReaderUtil}
                // and sun.awt.image.ByteInterleavedRaster -- full list via `jdeps -jdkinternals`).
                // Under Java 11's default --illegal-access=permit this only warned; Java 17+ strongly
                // encapsulates JDK internals (JEP 396), turning it into an IllegalAccessError. Export
                // the packages to the classpath so PNG decoding (IconUtil, ImageThumbTask) keeps working.
                "--add-exports=java.desktop/com.sun.imageio.plugins.common=ALL-UNNAMED",
                "--add-exports=java.desktop/sun.awt.image=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.math=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.nio=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED");
    }

    private static List<String> getCurrentJVMArgs() {
        RuntimeMXBean bean = ManagementFactory.getRuntimeMXBean();
        List<String> args = new ArrayList<>();
        for (String arg : bean.getInputArguments()) {
            if (arg.startsWith("-Xms") || arg.startsWith("-Xmx")) {
                throw new IllegalArgumentException(
                        "Please use -Xms/-Xmx arguments after iped.jar not after java command, since processing will occur in a forked process using those params.");
            }
            if ((arg.startsWith("-Xrunjdwp") || arg.startsWith("-agentlib:jdwp")) && arg.contains("server=y")) {
                // workaround as discussed in PR #1119
                Matcher matcher = Pattern.compile("address=(\\d+)").matcher(arg);
                if (matcher.find()) {
                    String match = matcher.group(0);
                    Integer port = Integer.valueOf(matcher.group(1));
                    arg = arg.replace(match, "address=" + (++port));
                }
            }
            args.add(arg);
        }
        return args;
    }

    /** @return the system properties of this JVM as options; package-private for the tests */
    static List<String> getSystemProperties() {
        List<String> props = new ArrayList<>();
        for (Entry<Object, Object> e : System.getProperties().entrySet()) {
            String key = e.getKey().toString();
            if (!key.equals("java.class.path") && !key.equals("sun.boot.library.path")) {
                props.add("-D" + key + "=" + e.getValue().toString().replace("\"", "\\\""));
            }
        }
        return props;
    }

    private static String fillClassPathWithLibreOfficeJars(Main iped, String classpath, boolean isNogui)
            throws URISyntaxException, IOException {
        System.setProperty(IOfficeApplication.NOA_NATIVE_LIB_PATH,
                new File(iped.getRootPath(), "lib/nativeview").getAbsolutePath());
        LibreOfficeFinder loFinder = new LibreOfficeFinder(new File(iped.getRootPath()));
        if (loFinder.getLOPath(isNogui) != null) {
            List<File> jars = new ArrayList<>();
            UNOLibFinder.addUNOJars(loFinder.getLOPath(isNogui), jars);
            for (File jar : jars) {
                classpath += separator + jar.getCanonicalPath();
            }
        }
        return classpath;
    }

    private static void redirectStream(InputStream is, OutputStream os) {
        Thread t = new Thread() {
            public void run() {
                try {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(is));
                    // Write through the PrintStream itself (e.g. System.out), so its encoding is used
                    // (the console encoding on Windows), instead of wrapping it with the default charset.
                    PrintStream writer = os instanceof PrintStream ? (PrintStream) os : new PrintStream(os, true);
                    String line = null;
                    while ((line = reader.readLine()) != null) {
                        if (subProcessTempFolder == null && line.startsWith(SUB_PROCESS_TEMP_FOLDER)) {
                            subProcessTempFolder = new File(line.substring(SUB_PROCESS_TEMP_FOLDER.length()));
                        } else {
                            writer.println(line);
                        }
                    }
                } catch (Exception e) {
                    // ignore
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

}

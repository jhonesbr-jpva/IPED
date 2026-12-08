package iped.rcp.app.startup;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;

import iped.rcp.app.settings.UiScaleSettings;

/**
 * Early bundle activator (task T045, FR-019). Started eagerly at a low start
 * level (see the {@code .product} configurations) so it runs BEFORE the
 * application — and therefore before any SWT class loads: the
 * {@code swt.autoScale} system property is read once, in the static
 * initializer of SWT's DPI utility.
 *
 * <p>
 * Maps the existing user setting {@code ~/.iped/UiScale.txt} (key
 * {@code uiScale}: {@code auto} or a float factor — same file the legacy UI
 * and the processing JVM read) onto the SWT autoscale: {@code auto} keeps the
 * SWT default (native per-monitor scaling, FR-025), a factor becomes a fixed
 * percentage. An explicit {@code -Dswt.autoScale} always wins. The file is
 * read by {@link UiScaleSettings} (task T124), the port of the legacy Swing
 * reader.
 *
 * <p>
 * A setting that cannot be read or parsed never breaks the boot: native
 * scaling is used, and the failure is kept for the {@code LifeCycle}, which
 * logs it with SLF4J once the logging is set up ({@link #takeStartupProblem()},
 * task T148). Nothing is printed on the console (Principle IV).
 *
 * <p>
 * It also registers {@link UnsignedFolderBundles} (task T204), before anything
 * asks the framework whether the folder bundles of the product are signed.
 *
 * <p>
 * MUST NOT reference SWT/JFace/engine classes nor the logging: it runs before
 * everything, and loading SWT here would freeze the autoscale before the
 * property is set.
 */
public class EarlyStartup implements BundleActivator {

    static final String SWT_AUTOSCALE_PROP = "swt.autoScale";

    /** The failure met at startup, until the LifeCycle takes it (task T148). */
    private static final AtomicReference<Exception> STARTUP_PROBLEM = new AtomicReference<>();

    @Override
    public void start(BundleContext context) {
        applyUserScale(UiScaleSettings::defaultFile);
        UnsignedFolderBundles.register(context);
    }

    @Override
    public void stop(BundleContext context) {
        // nothing to undo: system properties die with the JVM
    }

    /**
     * Sets {@code swt.autoScale} from the setting of the file {@code file}
     * names, unless it was given on the command line, and keeps the failure
     * met, if any, for {@link #takeStartupProblem()} (native scaling then).
     * Never throws, not even when the file cannot be named (a
     * {@code user.home} that is no path): the activation must not fail.
     */
    static void applyUserScale(Supplier<Path> file) {
        Exception problem = null;
        try {
            if (System.getProperty(SWT_AUTOSCALE_PROP) == null) { // an explicit -D wins
                UiScaleSettings.Reading reading = UiScaleSettings.read(file.get());
                reading.swtAutoScale().ifPresent(value -> System.setProperty(SWT_AUTOSCALE_PROP, value));
                problem = reading.problem();
            }
        } catch (RuntimeException e) {
            problem = e;
        }
        STARTUP_PROBLEM.set(problem);
    }

    /**
     * The failure met while applying the UI scale setting at startup, handed
     * over once (task T148): this activator runs before the logging is set up,
     * so the {@code LifeCycle} logs it. Empty when the setting was applied or
     * the failure was already taken.
     */
    public static Optional<Exception> takeStartupProblem() {
        return Optional.ofNullable(STARTUP_PROBLEM.getAndSet(null));
    }
}

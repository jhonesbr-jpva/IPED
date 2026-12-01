package iped.rcp.app.startup;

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
 * MUST NOT reference SWT/JFace/engine classes: it runs before everything and
 * loading SWT here would freeze the autoscale before the property is set.
 */
public class EarlyStartup implements BundleActivator {

    private static final String SWT_AUTOSCALE_PROP = "swt.autoScale";

    @Override
    public void start(BundleContext context) {
        try {
            if (System.getProperty(SWT_AUTOSCALE_PROP) != null) {
                return; // explicit -D wins
            }
            UiScaleSettings.Reading reading = UiScaleSettings.read(UiScaleSettings.defaultFile());
            if (reading.problem() != null) {
                // never break the boot over a scale preference: native scaling;
                // SLF4J may not be resolved this early, report on stderr like
                // the legacy UiScale
                reading.problem().printStackTrace();
            }
            reading.swtAutoScale().ifPresent(value -> System.setProperty(SWT_AUTOSCALE_PROP, value));
        } catch (Exception e) {
            // never break the boot over a scale preference; SLF4J may not be
            // resolved this early, report on stderr like the legacy UiScale
            e.printStackTrace();
        }
    }

    @Override
    public void stop(BundleContext context) {
        // nothing to undo: system properties die with the JVM
    }
}

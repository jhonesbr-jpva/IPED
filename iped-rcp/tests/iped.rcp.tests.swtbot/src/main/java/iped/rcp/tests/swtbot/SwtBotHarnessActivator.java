package iped.rcp.tests.swtbot;

import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.framework.hooks.weaving.WeavingHook;

/**
 * Task T145: the activator of the SWTBot test bundle. The harness starts the
 * bundle before it loads the test classes, so the weaving hook of
 * {@link SwtBotLayoutDetectorWeaver} is in place before any test touches
 * SWTBot (whose preferences detect the keyboard layout in their static
 * initializer).
 */
public final class SwtBotHarnessActivator implements BundleActivator {

    private ServiceRegistration<WeavingHook> weaver;

    @Override
    public void start(BundleContext context) {
        weaver = context.registerService(WeavingHook.class, new SwtBotLayoutDetectorWeaver(), null);
    }

    @Override
    public void stop(BundleContext context) {
        if (weaver != null) {
            weaver.unregister();
            weaver = null;
        }
    }
}

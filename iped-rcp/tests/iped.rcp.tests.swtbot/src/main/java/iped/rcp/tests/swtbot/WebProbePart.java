package iped.rcp.tests.swtbot;

import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.swt.browser.ProgressAdapter;
import org.eclipse.swt.browser.ProgressEvent;
import org.eclipse.swt.widgets.Composite;

import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.WebSurface;

import jakarta.annotation.PostConstruct;

/**
 * A part of the workbench with a web viewer, made by the VW-14 leg of
 * {@code WebContentSafetyTest} (task T128): a {@link WebSurface} of the
 * {@link BrowserFactory}, whose page has the background color given in the
 * persisted state {@value #COLOR_KEY} of the part (CSS, such as
 * {@code rgb(0,180,0)}), so a capture of the window tells that the part
 * renders. Never in the application model: the test adds it to a part stack
 * and removes it.
 */
public class WebProbePart {

    /** Persisted state key of the part with the background color of its page. */
    public static final String COLOR_KEY = "iped.rcp.tests.webprobe.color"; //$NON-NLS-1$

    /** Contribution URI of this part. */
    public static final String CONTRIBUTION_URI = "bundleclass://iped.rcp.tests.swtbot/iped.rcp.tests.swtbot.WebProbePart"; //$NON-NLS-1$

    WebSurface surface;
    volatile int loads;

    @PostConstruct
    public void create(Composite parent, MPart part) {
        String color = part.getPersistedState().getOrDefault(COLOR_KEY, "rgb(0,180,0)"); //$NON-NLS-1$
        surface = BrowserFactory.create(parent);
        if (surface.browser() != null) {
            surface.browser().addProgressListener(new ProgressAdapter() {
                @Override
                public void completed(ProgressEvent event) {
                    loads++;
                }
            });
            surface.setText("<!DOCTYPE html><html><head><title>" + part.getElementId() + "</title></head>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<body style=\"margin:0;height:100vh;background:" + color + "\"></body></html>"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }
}

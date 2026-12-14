package iped.rcp.core.items;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.localization.LocaleResolver;
import iped.rcp.core.session.CaseSession;

/**
 * The help page of an open case (task T127, inventory VW-21): the legacy UI
 * showed {@code <case>/iped/help/Help_<locale>.htm}, else
 * {@code <case>/iped/help/Help.htm}, in the preview when the case opened and
 * from its Help button, as an item of type {@code text/html} named
 * {@value #NAME} ({@code FileProcessor.java:97-114},
 * {@code UICaseDataLoader.java:127-128}, {@code AppListener.java:157-160}).
 * In a multicase the help is the one of the first case (source id 0), as in
 * the legacy UI. The processing copies the help folder of the release into
 * every case.
 *
 * <p>
 * Toolkit-free. {@link #of} checks whether the localized page exists: a stat of
 * the case folder.
 */
public final class CaseHelp {

    /** Display name of the help page (the legacy {@code IndexItem.NAME} of the help item). */
    public static final String NAME = "Help"; //$NON-NLS-1$

    /** Media type of the help page (legacy {@code MediaType.TEXT_HTML}). */
    public static final String MEDIA_TYPE = "text/html"; //$NON-NLS-1$

    /** Folder of the help pages under the case folder ({@code IPEDSource.MODULE_DIR + "/help"}). */
    static final String HELP_FOLDER = IPEDSource.MODULE_DIR + "/help"; //$NON-NLS-1$

    private CaseHelp() {
    }

    /**
     * The help page of {@code session}, in the locale of the user interface
     * ({@link LocaleResolver#getLocaleString()}), or {@code null} when no case
     * is open or the case has no help page.
     */
    public static File of(CaseSession session) {
        File caseDir = caseDir(session);
        return caseDir == null ? null : of(caseDir, LocaleResolver.getLocaleString());
    }

    /**
     * The help page of the case in {@code caseDir} for {@code locale}: the
     * localized page when it exists, else the default one (legacy order); or
     * {@code null} when neither exists.
     */
    public static File of(File caseDir, String locale) {
        if (caseDir == null) {
            return null;
        }
        if (locale != null && !locale.isBlank()) {
            File localized = new File(caseDir, HELP_FOLDER + "/Help_" + locale + ".htm"); //$NON-NLS-1$ //$NON-NLS-2$
            if (localized.isFile()) {
                return localized;
            }
        }
        File fallback = new File(caseDir, HELP_FOLDER + "/Help.htm"); //$NON-NLS-1$
        return fallback.isFile() ? fallback : null;
    }

    /**
     * The folder of the first case of {@code session} (legacy
     * {@code getAtomicSourceBySourceId(0).getCaseDir()}), or {@code null}.
     */
    static File caseDir(CaseSession session) {
        if (session == null) {
            return null;
        }
        IPEDMultiSource source = session.getSource();
        if (source != null) {
            try {
                IPEDSource first = source.getAtomicSourceBySourceId(0);
                if (first != null && first.getCaseDir() != null) {
                    return first.getCaseDir();
                }
            } catch (RuntimeException e) {
                // a source without atomic sources: the case folders of the session below
            }
        }
        List<Path> casePaths = session.getCasePaths();
        return casePaths.isEmpty() ? null : casePaths.get(0).toFile();
    }
}

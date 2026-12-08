package iped.rcp.tests.parity;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import iped.data.IIPEDSource;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.rcp.core.session.EngineTempFolder;

/**
 * Opens cases on the plain engine, as the Swing UI and the report generator
 * open them ({@code IPEDSource} over each case folder, without the case
 * session), for the child JVMs of this module that compare with the engine
 * read directly: {@link BookmarkStateDump}, the child of
 * {@link BookmarkKeyRoundTripTest}, {@link LegacyColumnGroupsDump} and
 * {@link ExportTimingChild}.
 *
 * <p>
 * Task T201: the first case a JVM opens loads the engine configuration, whose
 * {@code LocalConfig} creates the engine temporary folder of that JVM
 * ({@code iped-temp<n>}, in the {@code indexTemp} of the case or in the
 * temporary folder of the system), and nothing in the engine deletes it. The
 * case session hands that folder over to the helper process of task T156 when
 * it opens a case ({@link EngineTempFolder#deleteAfterExit()}); a JVM that
 * opens the case without the session has to do it itself, or each run leaves
 * a folder behind with the native libraries of the sleuthkit and sqlite-jdbc
 * bindings. {@link #open(List)} hands it over as soon as the cases are open,
 * also when the open fails after the configuration was loaded: the helper
 * deletes that folder once this JVM ended, and no other one (other JVMs,
 * sessions or worktrees may own the other {@code iped-temp*} folders).
 */
final class PlainEngineCase {

    private PlainEngineCase() {
    }

    /**
     * Opens the cases as one multicase source on the plain engine and hands the
     * engine temporary folder of this JVM over to the helper process that
     * deletes it once this JVM ended.
     *
     * @param caseDirs the case folders (the folders holding {@code iped/})
     * @return the source over the cases; the caller closes it
     */
    static IPEDMultiSource open(List<String> caseDirs) {
        try {
            List<IIPEDSource> sources = new ArrayList<>();
            for (String dir : caseDirs) {
                sources.add(new IPEDSource(new File(dir), null, false));
            }
            return new IPEDMultiSource(sources);
        } finally {
            // once per JVM, and a no-op when no case loaded the engine configuration
            EngineTempFolder.deleteAfterExit();
        }
    }
}

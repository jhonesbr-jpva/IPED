package iped.rcp.app;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import iped.engine.Version;

/**
 * Title of the workbench window: the product name, followed by the folder
 * names of the open case or cases. The lifecycle keeps it in step with the
 * case session, which can change at runtime (File ▸ Open Case, Recent Cases,
 * the near-live open after New Case).
 */
public final class WindowTitle {

    private WindowTitle() {
    }

    /**
     * @param casePaths the case folders of the open session; empty when no
     *                  case is open
     * @return the product name alone when {@code casePaths} is empty,
     *         otherwise the product name and the case folder names
     */
    public static String of(List<Path> casePaths) {
        if (casePaths == null || casePaths.isEmpty()) {
            return Version.APP_NAME;
        }
        return Version.APP_NAME + " - "
                + casePaths.stream().map(WindowTitle::caseName).collect(Collectors.joining(", "));
    }

    /** The folder name; a drive root has none, so the whole path is shown instead. */
    private static String caseName(Path casePath) {
        Path name = casePath.getFileName();
        return name != null ? name.toString() : casePath.toString();
    }
}

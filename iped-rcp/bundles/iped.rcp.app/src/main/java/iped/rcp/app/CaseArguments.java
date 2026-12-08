package iped.rcp.app;

import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The cases given on the command line of the analysis UI (T177, inventory
 * CI-05), parsed from the application arguments the e4 lifecycle receives.
 * Free of the workbench and of any toolkit, so the parity harness checks it
 * headlessly.
 *
 * <p>
 * The legacy Swing UI takes no case path on its command line: {@code AppMain}
 * opens the case its jar is in and refuses any argument but
 * {@code -multicases} and {@code --nologfile} ("Unknown option"). This UI is
 * started with the case as an argument instead: the {@code IPED-SearchApp}
 * shim of a case passes the case folder, and the standalone launcher takes
 * case paths or {@code -multicases} like {@code AppMain}. The rules:
 * <ul>
 * <li>{@code -multicases <folder or case list>}: the value is a case,
 * always;</li>
 * <li>an argument that is not an option is a case when it is an existing
 * folder (a case or a folder of cases), a {@code .txt} case list, or a path
 * that does not exist on disk: the open then fails with the localized "not
 * available" dialog, instead of the UI booting without a case and without a
 * word;</li>
 * <li>an existing file that is neither a folder nor a {@code .txt} list is
 * ignored: an artifact of the launcher or of a test harness, such as the
 * {@code surefire.properties} that tycho-surefire passes;</li>
 * <li>any other option ({@code -xxx}) is ignored. The native and Equinox
 * launchers, the framework and the application container consume their own
 * options before the application arguments (Equinox 4.32: {@code Main},
 * {@code EclipseStarter} and {@code CommandLineArgs}), but the e4 workbench
 * and the UI test harness read theirs from the application arguments and
 * leave them there: the values of those options ({@link #VALUE_OPTIONS}) are
 * ignored with them. Any other option is taken as a flag, so the argument
 * after it is still a case: a value of an option unknown here fails loudly,
 * as a case that is not there, rather than hiding a case.</li>
 * </ul>
 * A case argument that is not even a valid path on this system (a reserved
 * character on Windows) cannot be opened either: it is kept apart
 * ({@link #invalidCasePath()}), and the boot fails with the same "not
 * available" dialog.
 */
public final class CaseArguments {

    private static final Logger LOGGER = LoggerFactory.getLogger(CaseArguments.class);

    /** The multicase option of {@code AppMain}, whose value is a case folder, a folder of cases or a case list. */
    static final String MULTICASES_ARG = "-multicases";

    /** Extension of a multicase list file (one case folder per line). */
    private static final String CASE_LIST_SUFFIX = ".txt";

    /**
     * Options read from the application arguments with a value after them,
     * in lower case (matched ignoring case, like Equinox): the e4 workbench
     * ones ({@code E4Application}/{@code IWorkbench} 4.32:
     * {@code -applicationXMI}, {@code -applicationCSS},
     * {@code -applicationCSSResources}, {@code -cssTheme},
     * {@code -lifeCycleURI}, {@code -presentationURI},
     * {@code -rendererFactoryUri}, {@code -modelResourceHandler},
     * {@code -persistState}, {@code -perspective}) and the tycho-surefire UI
     * harness ones ({@code -testproperties}, {@code -testApplication},
     * {@code -timeout}). As in Equinox, the next argument is the value only
     * when it does not start with {@code -}.
     */
    static final Set<String> VALUE_OPTIONS = Set.of("-applicationxmi", "-applicationcss", "-applicationcssresources",
            "-csstheme", "-lifecycleuri", "-presentationuri", "-rendererfactoryuri", "-modelresourcehandler",
            "-persiststate", "-perspective", "-testproperties", "-testapplication", "-timeout");

    /**
     * The e4 option whose value is optional: {@code E4Application} takes the
     * next argument as the location shown in the window title only when it
     * has no {@code -} at all, and so does this parser.
     */
    static final String SHOW_LOCATION_ARG = "-showlocation";

    private final List<Path> casePaths;

    private final String invalidCasePath;

    private CaseArguments(List<Path> casePaths, String invalidCasePath) {
        this.casePaths = List.copyOf(casePaths);
        this.invalidCasePath = invalidCasePath;
    }

    /**
     * Parses the application arguments.
     *
     * @param args the application arguments, or null when there are none
     * @return the cases they give, in their order
     */
    public static CaseArguments parse(String[] args) {
        List<Path> casePaths = new ArrayList<>();
        List<String> invalid = new ArrayList<>();
        int count = args == null ? 0 : args.length;
        for (int i = 0; i < count; i++) {
            String arg = args[i];
            if (arg == null) {
                continue;
            }
            if (MULTICASES_ARG.equals(arg) && i + 1 < count && args[i + 1] != null) {
                addCase(args[++i], casePaths, invalid);
            } else if (arg.startsWith("-")) {
                if (hasValue(arg, args, i)) {
                    LOGGER.debug("Ignoring launcher argument {} {}", arg, args[i + 1]);
                    i++;
                } else {
                    LOGGER.debug("Ignoring launcher argument {}", arg);
                }
            } else if (isCaseArgument(arg)) {
                addCase(arg, casePaths, invalid);
            } else {
                LOGGER.debug("Ignoring program argument {}: an existing file that is neither a folder nor a case list",
                        arg);
            }
        }
        return new CaseArguments(casePaths, invalid.isEmpty() ? null : invalid.get(0));
    }

    /** @return the paths of the cases to open, absolute; empty when the command line gives none */
    public List<Path> casePaths() {
        return casePaths;
    }

    /**
     * @return the first case argument that is not a valid path on this system
     *         (it cannot exist, so no session can try it), as given
     */
    public Optional<String> invalidCasePath() {
        return Optional.ofNullable(invalidCasePath);
    }

    /**
     * The first case of the command line, in the order given, whose path does
     * not exist on disk (review of the wave 3 integration for one case; task
     * T197 for several): the session would fail it as {@code PATH_NOT_FOUND}
     * ("this case is not available", naming the path), so the boot fails it
     * the same way before the workspace area is validated, or the per-case
     * area made, for cases that are not there. The session checks several
     * cases in order and would first name one that exists but is not a case
     * folder, when it comes before the missing one; the boot names the
     * missing one, and the other fails once it is fixed. A missing case named
     * inside a case list is left to the session, which reads the list and
     * names it the same way.
     *
     * @return the missing case path, absolute, or empty
     */
    public Optional<Path> missingCasePath() {
        for (Path path : casePaths) {
            if (!path.toFile().getAbsoluteFile().exists()) {
                return Optional.of(path);
            }
        }
        return Optional.empty();
    }

    /** Whether the option at {@code index} takes the next argument as its value. */
    private static boolean hasValue(String option, String[] args, int index) {
        if (index + 1 >= args.length || args[index + 1] == null) {
            return false;
        }
        String next = args[index + 1];
        String name = option.toLowerCase(Locale.ROOT);
        if (SHOW_LOCATION_ARG.equals(name)) {
            return next.indexOf('-') < 0;
        }
        return VALUE_OPTIONS.contains(name) && !next.startsWith("-");
    }

    /**
     * Whether a bare argument names a case: an existing folder, a case list
     * (which fails to open with its own message when it is not there) or a
     * path that does not exist. The rest exists and is not a case.
     */
    private static boolean isCaseArgument(String arg) {
        File file = new File(arg).getAbsoluteFile();
        return file.isDirectory() || arg.toLowerCase(Locale.ROOT).endsWith(CASE_LIST_SUFFIX) || !file.exists();
    }

    /** Adds the case {@code arg} names, absolute, or keeps it apart when it is not a valid path here. */
    private static void addCase(String arg, List<Path> casePaths, List<String> invalid) {
        try {
            casePaths.add(new File(arg).getAbsoluteFile().toPath());
        } catch (InvalidPathException e) {
            LOGGER.debug("Case argument {} is not a valid path", arg, e);
            invalid.add(arg);
        }
    }
}

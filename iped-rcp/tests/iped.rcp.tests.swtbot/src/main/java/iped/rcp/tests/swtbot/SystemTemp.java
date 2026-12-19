package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import iped.rcp.core.session.SessionTempFiles;

/**
 * The temporary folder of the system during the external open legs of the
 * SWTBot classes (task T229, inventory CI-12): the copies the RCP writes to
 * open an item in the program of the system go to the session folder
 * ({@link SessionTempFiles}), never to the temporary folder of the system,
 * which the JVM of the harness started with. Before T229 each run of the suite
 * left three read-only {@code iped<n>.h} copies there.
 */
final class SystemTemp {

    /** The name prefixes of the copies of an external open: an item, an attachment, a preview. */
    private static final List<String> COPY_PREFIXES = List.of("iped", "attach", "preview-"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    private SystemTemp() {
    }

    /** The names in the temporary folder of the system ({@code TEMP}, else the startup {@code java.io.tmpdir}). */
    static Set<String> names() throws IOException {
        try (Stream<Path> names = Files.list(folder())) {
            return names.map(p -> p.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new));
        }
    }

    /**
     * Fails when {@code opened}, the file handed to the program of the system,
     * is not in the session folder, or when a copy of an external open stayed
     * in the temporary folder of the system since {@code before}
     * ({@link #names()}): a new file there with a name of
     * {@link #COPY_PREFIXES} that is read-only, as the legacy preparation of
     * the file left the copy of an item it did not take for a temporary file
     * of its own. The engine itself, in a viewer that runs meanwhile, writes
     * short-lived copies of items there ({@code Item.getTempFile}, the folder
     * the JVM started with), which it deletes with the item: the names alone
     * would not tell those from a copy of the open.
     */
    static void assertCopyInTheSessionFolder(Path opened, Set<String> before) throws IOException {
        assertEquals("the copy is in the session folder (T229): " + opened,
                SessionTempFiles.folder().toRealPath(), opened.toRealPath().getParent());
        Path temp = folder();
        Set<String> added = new TreeSet<>(names());
        added.removeAll(before);
        Set<String> left = new TreeSet<>(added);
        left.removeIf(name -> COPY_PREFIXES.stream().noneMatch(name::startsWith)
                || Files.isWritable(temp.resolve(name)) || !Files.isRegularFile(temp.resolve(name)));
        assertEquals("no read-only copy of an external open in the temporary folder of the system (T229); new there: "
                + added, Set.of(), left);
    }

    private static Path folder() {
        String system = System.getenv("TEMP"); //$NON-NLS-1$
        return Path.of(system != null && !system.isBlank() ? system : System.getProperty("java.io.tmpdir")); //$NON-NLS-1$
    }
}

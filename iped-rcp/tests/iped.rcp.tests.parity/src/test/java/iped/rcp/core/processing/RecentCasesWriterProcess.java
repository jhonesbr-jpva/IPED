package iped.rcp.core.processing;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import iped.rcp.core.processing.RecentCasesStore.Status;

/**
 * Second IPED UI process of {@link RecentCasesStoreTest} (feature 005, T023):
 * records entries into a shared recent-cases file from its own JVM. Inside one
 * JVM the store's update lock serializes every writer, so only a second process
 * exercises the guarantees the store gives across processes: a unique temporary
 * file per write and an atomic replace, so a reader never sees a torn or mixed
 * file.
 *
 * <p>
 * Usage: {@code <file> <folder> <prefix> <count>}. Protocol on standard output
 * (other lines, such as logging, may appear and are ignored by the test):
 * <ul>
 * <li>{@code READY} once the store is loaded;</li>
 * <li>then it waits for {@code GO} on standard input and records
 * {@code <folder>/<prefix>0} ... {@code <folder>/<prefix><count-1>}, reading
 * the file back after each update and printing {@code BAD <status>} for every
 * read that found a torn, foreign or invalid file;</li>
 * <li>{@code DONE <bad reads>} at the end.</li>
 * </ul>
 * Exit code 0 when no read was bad, 2 otherwise, 3 without the start signal.
 */
public final class RecentCasesWriterProcess {

    /** First line printed, once the store classes are loaded. */
    static final String READY = "READY";

    /** Start signal expected on standard input. */
    static final String GO = "GO";

    /** Prefix of the last line printed. */
    static final String DONE = "DONE ";

    /** Prefix of the line printed for each bad read. */
    static final String BAD = "BAD ";

    private RecentCasesWriterProcess() {
    }

    public static void main(String[] args) throws IOException {
        Path file = Path.of(args[0]);
        Path folder = Path.of(args[1]);
        String prefix = args[2];
        int count = Integer.parseInt(args[3]);

        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        RecentCasesStore store = new RecentCasesStore(file);
        store.read(); // load the store, JSON and logging classes before the start signal
        out.println(READY);

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        if (!GO.equals(in.readLine())) {
            System.exit(3);
        }
        int bad = 0;
        for (int i = 0; i < count; i++) {
            store.record(folder.resolve(prefix + i), i % 2 == 0);
            Status status = store.read().status();
            if (isBad(status)) {
                bad++;
                out.println(BAD + status);
            }
        }
        out.println(DONE + bad);
        System.exit(bad == 0 ? 0 : 2);
    }

    /**
     * A read that a concurrent writer must never cause: a torn or mixed file
     * reads as {@link Status#CORRUPT} (or, when the version number itself is
     * damaged, as another version). A file briefly held open by the other
     * process may read as {@link Status#UNREADABLE}, which is not corruption.
     */
    static boolean isBad(Status status) {
        return status == Status.CORRUPT || status == Status.FOREIGN_VERSION || status == Status.NEWER_VERSION;
    }
}

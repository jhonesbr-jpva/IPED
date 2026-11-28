package iped.rcp.core.processing;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;

/**
 * One entry of the Recent Cases list (feature 005, US2, data-model §5). It
 * records what the user opened, exactly as chosen: a single case folder, or the
 * multicase folder / {@code .txt} case list. It does not record the sub-cases
 * that choice resolved to, so reopening an entry goes through the same
 * resolution as the first open.
 *
 * @param path
 *            absolute, normalized path as chosen by the user
 * @param lastOpened
 *            instant of the last successful open
 * @param multicase
 *            true when {@code path} opened a multicase session (a folder of
 *            cases or a case list file) instead of being a case folder itself.
 *            Informational (menu label): reopening always hands {@code path}
 *            back to the session service, which re-derives the shape
 */
public record RecentCase(Path path, Instant lastOpened, boolean multicase) {

    public RecentCase {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(lastOpened, "lastOpened");
    }
}

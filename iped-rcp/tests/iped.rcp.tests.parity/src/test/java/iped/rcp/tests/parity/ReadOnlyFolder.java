package iped.rcp.tests.parity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import iped.utils.IOUtil;

/**
 * A folder that refuses new files while the test holds it, the shape of a case
 * folder on read-only media for the moved data source tests (task T125): on
 * Windows a deny entry for the owner of the folder at the head of its access
 * control list (adding files and folders, writing, appending), elsewhere the
 * POSIX permissions without the write bits. {@link #close()} puts the previous
 * list or permissions back, so the folder can be deleted. Files that already
 * exist in the folder keep their own access (the deny entry is not inherited):
 * only new files are refused, as the mapping file of a case that has none.
 */
public final class ReadOnlyFolder implements AutoCloseable {

    private final Path folder;
    private final List<AclEntry> previousAcl;
    private final Set<PosixFilePermission> previousPermissions;

    private ReadOnlyFolder(Path folder, List<AclEntry> previousAcl, Set<PosixFilePermission> previousPermissions) {
        this.folder = folder;
        this.previousAcl = previousAcl;
        this.previousPermissions = previousPermissions;
    }

    /**
     * Makes {@code folder} refuse new files.
     *
     * @return the handle that gives the access back
     */
    public static ReadOnlyFolder deny(Path folder) throws IOException {
        AclFileAttributeView acl = Files.getFileAttributeView(folder, AclFileAttributeView.class);
        if (acl != null) {
            List<AclEntry> previous = acl.getAcl();
            AclEntry deny = AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(Files.getOwner(folder))
                    .setPermissions(EnumSet.of(AclEntryPermission.ADD_FILE, AclEntryPermission.WRITE_DATA,
                            AclEntryPermission.ADD_SUBDIRECTORY, AclEntryPermission.APPEND_DATA))
                    .build();
            List<AclEntry> denied = new ArrayList<>();
            denied.add(deny);
            denied.addAll(previous);
            acl.setAcl(denied);
            return new ReadOnlyFolder(folder, previous, null);
        }
        Set<PosixFilePermission> previous = Files.getPosixFilePermissions(folder);
        Set<PosixFilePermission> readOnly = EnumSet.noneOf(PosixFilePermission.class);
        readOnly.addAll(previous);
        readOnly.removeAll(EnumSet.of(PosixFilePermission.OWNER_WRITE, PosixFilePermission.GROUP_WRITE,
                PosixFilePermission.OTHERS_WRITE));
        Files.setPosixFilePermissions(folder, readOnly);
        return new ReadOnlyFolder(folder, null, previous);
    }

    /** @return true when the folder really refuses a new file (false as root, for one) */
    public boolean refusesNewFiles() {
        return !IOUtil.canCreateFile(folder.toFile());
    }

    @Override
    public void close() throws IOException {
        if (previousAcl != null) {
            Files.getFileAttributeView(folder, AclFileAttributeView.class).setAcl(previousAcl);
        } else {
            Files.setPosixFilePermissions(folder, previousPermissions);
        }
    }
}

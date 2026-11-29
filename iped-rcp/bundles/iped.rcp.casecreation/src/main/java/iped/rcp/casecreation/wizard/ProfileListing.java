package iped.rcp.casecreation.wizard;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;

import iped.rcp.casecreation.profiles.ProfileErrors;
import iped.rcp.core.profiles.ProfileDescriptor;
import iped.rcp.core.profiles.ProfileService;

/**
 * The processing profiles of an installation's {@code profiles/} folder, or
 * why they could not be listed (feature 005, T032). Listed off the UI thread:
 * the installation may be on a network share, so the New Case command lists
 * them while it looks the installation up, and the wizard's profile page
 * re-lists them in a forked runnable.
 *
 * @param profiles the profiles found (empty when there are none or on error)
 * @param error    the user-facing cause of a listing failure, or {@code null}
 */
public record ProfileListing(List<ProfileDescriptor> profiles, String error) {

    public ProfileListing {
        profiles = List.copyOf(profiles);
    }

    /**
     * Lists {@code profilesDir}. Reads the file system: never call it on the
     * UI thread.
     */
    public static ProfileListing of(ProfileService service, Path profilesDir) {
        try {
            return new ProfileListing(service.listProfiles(profilesDir), null);
        } catch (UncheckedIOException e) {
            return new ProfileListing(List.of(), ProfileErrors.describe(e));
        }
    }

    /** @return a listing that failed with {@code error} */
    static ProfileListing failed(String error) {
        return new ProfileListing(List.of(), error);
    }
}

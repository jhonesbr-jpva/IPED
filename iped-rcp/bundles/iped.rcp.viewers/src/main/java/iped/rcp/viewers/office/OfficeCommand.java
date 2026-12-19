package iped.rcp.viewers.office;

import java.net.URI;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The command line and the environment of the {@code soffice} process of the
 * Office viewer (task T095; spike S3, research R15.11). No widget, no UNO:
 * the parity harness checks it in a plain JVM.
 *
 * <p>
 * The options are those of the legacy viewer
 * ({@code LibreOfficeViewer.java:199-210}: {@code --invisible},
 * {@code --nologo}, {@code --nodefault}, {@code --norestore},
 * {@code --nocrashreport} and {@code --nolockcheck}, with the double dash the
 * legacy viewer gave every installation whose path has "libre", which is
 * every installation the finder returns), plus the pipe that NOA opened for
 * it ({@code --accept=pipe,name=<random>;urp;}) and a profile of the process
 * ({@code -env:UserInstallation}) instead of the per-user profile of the
 * legacy viewer ({@code $SYSUSERCONFIG/.iped/libreoffice6/profile-<user>}):
 * the office has a single instance per profile, and a second {@code soffice}
 * on the same profile hands its arguments to the first one and ends.
 */
final class OfficeCommand {

    /** The prefix of the accept option; the legacy viewer killed the office by it. */
    static final String ACCEPT_PREFIX = "--accept=pipe,name="; //$NON-NLS-1$

    /** The protocol suffix of the accept option. */
    static final String ACCEPT_SUFFIX = ";urp;"; //$NON-NLS-1$

    /** The prefix of the profile option, followed by the URL of the profile folder. */
    static final String PROFILE_PREFIX = "-env:UserInstallation="; //$NON-NLS-1$

    /** The prefix of the pipe names of the viewer. */
    static final String PIPE_PREFIX = "iped-office-"; //$NON-NLS-1$

    /** The options of the legacy viewer, in its order. */
    static final List<String> LEGACY_OPTIONS = List.of("--invisible", "--nologo", "--nodefault", "--norestore", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "--nocrashreport", "--nolockcheck"); //$NON-NLS-1$ //$NON-NLS-2$

    /**
     * The visual plug-in the legacy viewer asked for outside Windows
     * ({@code LibreOfficeViewer.java:240-242}): only the {@code gen} plug-in of
     * VCL can be embedded by XEmbed.
     */
    static final String VCL_PLUGIN_VARIABLE = "SAL_USE_VCLPLUGIN"; //$NON-NLS-1$

    private static final SecureRandom RANDOM = new SecureRandom();

    private OfficeCommand() {
    }

    /**
     * @param executable the {@code soffice} program to run
     * @param pipeName   the name of the pipe the office accepts
     * @param profile    the URL of the profile folder of the process
     * @return the command line: the program, the profile, the legacy options
     *         and the pipe
     */
    static List<String> command(Path executable, String pipeName, URI profile) {
        List<String> command = new ArrayList<>();
        command.add(executable.toString());
        command.add(PROFILE_PREFIX + profileUrl(profile));
        command.addAll(LEGACY_OPTIONS);
        command.add(ACCEPT_PREFIX + pipeName + ACCEPT_SUFFIX);
        return command;
    }

    /**
     * The URL of a profile folder as the office reads it: a {@code file:} URL
     * in ASCII, without the trailing slash {@link Path#toUri()} gives to an
     * existing folder.
     */
    static String profileUrl(URI profile) {
        String url = profile.toASCIIString();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url; //$NON-NLS-1$
    }

    /**
     * The variables the office gets on top of the environment of the UI: its
     * temporary folder ({@code TMP} and {@code TEMP} on Windows, where the
     * office creates its {@code lu*.tmp} folders, {@code TMPDIR} elsewhere),
     * which the runtime deletes with the process; outside Windows also the
     * {@code gen} plug-in of VCL.
     *
     * @param temp    the temporary folder of the office
     * @param windows whether the system is Windows
     */
    static Map<String, String> environment(Path temp, boolean windows) {
        Map<String, String> variables = new LinkedHashMap<>();
        String folder = temp.toAbsolutePath().toString();
        if (windows) {
            variables.put("TMP", folder); //$NON-NLS-1$
            variables.put("TEMP", folder); //$NON-NLS-1$
        } else {
            variables.put("TMPDIR", folder); //$NON-NLS-1$
            variables.put(VCL_PLUGIN_VARIABLE, "gen"); //$NON-NLS-1$
        }
        return variables;
    }

    /** A new pipe name, unique to this process: {@value #PIPE_PREFIX} and 128 random bits. */
    static String newPipeName() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return PIPE_PREFIX + HexFormat.of().formatHex(bytes);
    }
}

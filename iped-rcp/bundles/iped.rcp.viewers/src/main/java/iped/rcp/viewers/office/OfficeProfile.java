package iped.rcp.viewers.office;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The profile ({@code -env:UserInstallation}) of the {@code soffice} process of
 * the Office viewer (task T095; spike S3, research R15.11): a new folder per
 * process, in the folder of the runtime, seeded before the first start with a
 * {@code user/registrymodifications.xcu} that the office merges into its
 * configuration. No widget, no UNO: the parity harness checks it in a plain
 * JVM.
 *
 * <p>
 * The items follow the profile the engine gives its own {@code soffice}
 * ({@code DocThumbTask.setLOTemp}, {@code DocThumbTask.java:499-544}): no
 * first-run handling, no lock files ({@code UseLocking}: the legacy viewer left
 * a {@code .~lock.<name>#} beside documents it did not open read-only, and
 * beside its blank document), no autosave, backups or printer loading, no VBA
 * code loaded, and the temporary folder of the office in the folder of the
 * runtime. On top of them: no automatic update check (the release office
 * would contact {@code update.libreoffice.org}), macros disabled at the
 * highest security level, links of documents outside trusted locations
 * blocked, no Java virtual machine in the office and no check of the file
 * associations of Windows. Items the office version does not know are
 * ignored by it.
 */
public final class OfficeProfile {

    /** The configuration file of the profile, relative to the profile folder. */
    public static final String MODIFICATIONS = "user/registrymodifications.xcu"; //$NON-NLS-1$

    private static final String HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" //$NON-NLS-1$
            + "<oor:items xmlns:oor=\"http://openoffice.org/2001/registry\"" //$NON-NLS-1$
            + " xmlns:xs=\"http://www.w3.org/2001/XMLSchema\"" //$NON-NLS-1$
            + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n"; //$NON-NLS-1$

    private static final String FOOTER = "</oor:items>\n"; //$NON-NLS-1$

    /** The manual proxy type of {@code ooInetProxyType} (0: none, 1: the system's, 2: manual). */
    static final String PROXY_TYPE_MANUAL = "2"; //$NON-NLS-1$

    /** The host of the dead proxy: the loopback, where nothing listens on {@link #DEAD_PROXY_PORT}. */
    static final String DEAD_PROXY_HOST = "127.0.0.1"; //$NON-NLS-1$

    /** The port of the dead proxy: 0, where no connection can be made. */
    static final String DEAD_PROXY_PORT = "0"; //$NON-NLS-1$

    private OfficeProfile() {
    }

    /**
     * A configuration item: the path of the group, the property, its value
     * ({@code null}: nil) and, for a property of an extensible group (as the
     * arguments of a job), its type ({@code null}: none). The office stops
     * reading the file at an item of an extensible group without a type, and
     * every later item is lost.
     */
    record Item(String path, String property, String value, String type) {

        Item(String path, String property, String value) {
            this(path, property, value, null);
        }
    }

    /**
     * Writes the configuration of a new profile.
     *
     * @param profile the profile folder (created when missing)
     * @param temp    the temporary folder of the office
     * @return the configuration file written
     */
    public static Path write(Path profile, Path temp) throws IOException {
        Path file = profile.resolve(MODIFICATIONS);
        Files.createDirectories(file.getParent());
        Files.writeString(file, xml(items(temp)), StandardCharsets.UTF_8);
        return file;
    }

    /** The items of the profile, with the temporary folder {@code temp}. */
    static List<Item> items(Path temp) {
        String common = "/org.openoffice.Office.Common/"; //$NON-NLS-1$
        String scripting = common + "Security/Scripting"; //$NON-NLS-1$
        List<Item> items = new ArrayList<>();
        // as the engine's DocThumbTask
        items.add(new Item(common + "Misc", "FirstRun", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(common + "Misc", "UseLocking", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(common + "Save/Document", "AutoSave", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(common + "Save/Document", "LoadPrinter", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(common + "Save/Document", "CreateBackup", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item("/org.openoffice.Office.Impress/Filter/Import/VBA", "Load", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item("/org.openoffice.Office.Writer/Filter/Import/VBA", "Load", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item("/org.openoffice.Office.Calc/Filter/Import/VBA", "Load", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(common + "Path/Current", "Temp", null)); //$NON-NLS-1$ //$NON-NLS-2$
        items.add(new Item(common + "Path/Info", "WorkPathChanged", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item("/org.openoffice.Office.Paths/Paths/org.openoffice.Office.Paths:NamedPath['Temp']", //$NON-NLS-1$
                "WritePath", folderUrl(temp))); //$NON-NLS-1$
        // the viewer only
        items.add(new Item("/org.openoffice.Office.Recovery/AutoSave", "Enabled", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item("/org.openoffice.Office.Recovery/RecoveryInfo", "Enabled", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item("/org.openoffice.Office.Jobs/Jobs/org.openoffice.Office.Jobs:Job['UpdateCheck']/Arguments", //$NON-NLS-1$
                "AutoCheckEnabled", "false", "xs:boolean")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(scripting, "MacroSecurityLevel", "3")); //$NON-NLS-1$ //$NON-NLS-2$
        items.add(new Item(scripting, "DisableMacrosExecution", "true")); //$NON-NLS-1$ //$NON-NLS-2$
        items.add(new Item(scripting, "BlockUntrustedRefererLinks", "true")); //$NON-NLS-1$ //$NON-NLS-2$
        items.add(new Item("/org.openoffice.Office.Java/VirtualMachine", "Enable", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(common + "Misc", "PerformFileExtCheck", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(common + "Misc", "CrashReport", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        items.add(new Item(common + "Misc", "ShowTipOfTheDay", "false")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        // a dead proxy: the HTTP, HTTPS and FTP fetches of the office (the linked images of a
        // document, which it fetches on display whatever the UpdateDocMode) never leave the machine
        String inet = "/org.openoffice.Inet/Settings"; //$NON-NLS-1$
        items.add(new Item(inet, "ooInetProxyType", PROXY_TYPE_MANUAL)); //$NON-NLS-1$
        for (String scheme : List.of("HTTP", "HTTPS", "FTP")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            items.add(new Item(inet, "ooInet" + scheme + "ProxyName", DEAD_PROXY_HOST)); //$NON-NLS-1$ //$NON-NLS-2$
            items.add(new Item(inet, "ooInet" + scheme + "ProxyPort", DEAD_PROXY_PORT)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        items.add(new Item(inet, "ooInetNoProxy", "")); //$NON-NLS-1$ //$NON-NLS-2$
        return items;
    }

    /** The {@code registrymodifications.xcu} text of {@code items}. */
    static String xml(List<Item> items) {
        StringBuilder xml = new StringBuilder(HEADER);
        for (Item item : items) {
            xml.append("<item oor:path=\"").append(escape(item.path())).append("\"><prop oor:name=\"") //$NON-NLS-1$ //$NON-NLS-2$
                    .append(escape(item.property())).append("\" oor:op=\"fuse\""); //$NON-NLS-1$
            if (item.type() != null) {
                xml.append(" oor:type=\"").append(escape(item.type())).append('"'); //$NON-NLS-1$
            }
            xml.append('>');
            if (item.value() == null) {
                xml.append("<value xsi:nil=\"true\"/>"); //$NON-NLS-1$
            } else {
                xml.append("<value>").append(escape(item.value())).append("</value>"); //$NON-NLS-1$ //$NON-NLS-2$
            }
            xml.append("</prop></item>\n"); //$NON-NLS-1$
        }
        return xml.append(FOOTER).toString();
    }

    /** The {@code file:} URL of a folder in ASCII, without a trailing slash. */
    static String folderUrl(Path folder) {
        return OfficeCommand.profileUrl(folder.toAbsolutePath().toUri());
    }

    private static String escape(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&':
                    escaped.append("&amp;"); //$NON-NLS-1$
                    break;
                case '<':
                    escaped.append("&lt;"); //$NON-NLS-1$
                    break;
                case '>':
                    escaped.append("&gt;"); //$NON-NLS-1$
                    break;
                case '"':
                    escaped.append("&quot;"); //$NON-NLS-1$
                    break;
                default:
                    escaped.append(c);
            }
        }
        return escaped.toString();
    }
}

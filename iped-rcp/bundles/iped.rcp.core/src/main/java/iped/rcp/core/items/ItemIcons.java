package iped.rcp.core.items;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import org.apache.lucene.document.Document;
import org.osgi.framework.BundleReference;
import org.osgi.framework.wiring.BundleWiring;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.Version;
import iped.properties.BasicProps;

/**
 * The legacy icon an item shows beside its name in the results table and in
 * the auxiliary tables (task T110, inventory TB-05), chosen as the legacy
 * {@code TableCellRenderer} chooses it through {@code IconManager}: a folder
 * shows the closed folder; any other item the icon of its media type, else the
 * icon of its type (the extension field), else the generic file icon, or the
 * drive icon for the root of an evidence ({@code IconManager.getFileIcon},
 * {@code getFolderIcon} and {@code getDiskIcon}; since the upstream
 * #2424/#3076 the eMule icon also covers the new media type of
 * {@code known.met}).
 *
 * <p>
 * The art is the legacy PNG set of iped-app, in the folders {@code file/}
 * (one icon per type), {@code mime/} (icons of media types) and {@code tree/}
 * (folder and drive) under {@code /iped/app/ui/}. As in
 * {@code IconManager.loadIconsFromJar}, each folder is listed and its icons are
 * keyed by the file name without {@code .png}, in lower case, so the type
 * {@code wbmp} finds {@code wbmP.png}. The files live in the iped-app jar that
 * the {@code iped.rcp.libs} wrapper embeds, so under OSGi the wrapper's wiring
 * lists them and they are read through a wrapper class ({@link Version}); on a
 * flat class path (the parity harness) the jar or directory that holds them is
 * listed. Toolkit free: the SWT side decodes {@link Icon#resource()}.
 */
public final class ItemIcons {

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemIcons.class);

    /** Folder of the icons per type (extension). */
    public static final String FILE_FOLDER = "file";

    /** Folder of the icons per media type. */
    public static final String MIME_FOLDER = "mime";

    /** Folder of the folder and drive icons. */
    public static final String TREE_FOLDER = "tree";

    /** Index fields the choice reads; load them with the row's stored fields. */
    public static final Set<String> FIELDS = Set.of(BasicProps.ISDIR, BasicProps.ISROOT, BasicProps.CONTENTTYPE,
            BasicProps.TYPE);

    private static final String ROOT = "/iped/app/ui/";
    private static final String PNG = ".png";

    private static final String FILE_KEY = "file";
    private static final String DRIVE_KEY = "drive";
    private static final String FOLDER_CLOSED_KEY = "folder-closed";

    /**
     * The icons of media types (legacy {@code IconManager.initMimeToIconMap},
     * {@code IconManager.java:190-733}): the icon key, then its media types. A
     * media type only gets the icon when the icon exists in {@code mime/}, as
     * in the legacy.
     */
    private static final String[][] MIME_ICONS = {
            { "emule", "application/x-emule-known-met", "application/x-emule", "application/x-emule-part-met",
                    "application/x-emule-searches", "application/x-emule-preferences-ini",
                    "application/x-emule-preferences-dat" },
            { "emule-entry", "application/x-emule-known-met-entry", "application/x-emule-part-met-entry" },
            { "ares", "application/x-ares-galaxy" },
            { "ares-entry", "application/x-ares-galaxy-entry" },
            { "shareaza", "application/x-shareaza-searches-dat", "application/x-shareaza-library-dat",
                    "application/x-shareaza-download" },
            { "shareaza-entry", "application/x-shareaza-library-dat-entry" },
            { "torrent", "application/x-bittorrent-resume-dat", "application/x-bittorrent-resume-dat-entry",
                    "application/x-bittorrent-settings-dat", "application/x-bittorrent" },
            { "transmission", "application/x-transmission-resume" },
            { "auto-dest", "application/x-automaticdestinations" },
            { "auto-dest-entry", "application/x-automaticdestinations-entry" },
            { "custom-dest", "application/x-customdestinations" },
            { "custom-dest-entry", "application/x-customdestinations-entry" },
            { "registry", "application/x-windows-registry", "application/x-windows-registry-main",
                    "application/x-windows-registry-sam", "application/x-windows-registry-software",
                    "application/x-windows-registry-system", "application/x-windows-registry-security",
                    "application/x-windows-registry-ntuser", "application/x-windows-registry-usrclass",
                    "application/x-windows-registry-amcache" },
            { "reg-report", "application/x-windows-registry-report" },
            { "whatsapp", "application/x-whatsapp-db", "application/x-whatsapp-db-f",
                    "application/x-whatsapp-chatstorage", "application/x-whatsapp-chat",
                    "application/x-ufed-chat-preview-whatsapp" },
            { "threema", "application/x-threema-chat", "application/x-threema-user-plist",
                    "application/x-threema-chatstorage", "application/x-ufed-chat-preview-threema" },
            { "facebook", "application/x-ufed-chat-preview-facebook" },
            { "signal", "application/x-ufed-chat-preview-signal" },
            { "snapchat", "application/x-ufed-chat-preview-snapchat" },
            { "tiktok", "application/x-ufed-chat-preview-tiktok" },
            { "viber", "application/x-ufed-chat-preview-viber" },
            { "instagram", "application/x-ufed-chat-preview-instagram" },
            { "skype", "application/sqlite-skype", "application/skype", "application/x-skype-conversation",
                    "application/x-ufed-chat-preview-skype" },
            { "telegram", "application/x-telegram-chat", "application/x-telegram-db",
                    "application/x-ufed-chat-preview-telegram" },
            { "apple-config", "application/x-plist-itunes", "application/x-bplist-itunes",
                    "application/x-bplist-memgraph", "application/x-bplist", "application/x-apple-nskeyedarchiver",
                    "application/x-plist", "application/x-bplist-webarchive", "application/x-plist-webarchive",
                    "application/x-plist-memgraph" },
            { "deviceinfo", "application/x-ufed-deviceinfo", "application/x-ufed-deviceinfoentry",
                    "application/x-ufed-simdata", "application/x-ufed-html-simdata",
                    "application/x-ufed-html-summary" },
            { "location", "application/x-ufed-location", "application/x-ios-locations-db",
                    "application/x-ufed-html-locations", "application/x-apple-location" },
            { "password", "application/x-ufed-password", "application/x-ufed-html-passwords" },
            { "user", "application/x-ufed-useraccount", "application/x-ufed-user",
                    "application/x-gdrive-account-info", "application/x-ufed-contact",
                    "application/x-ios-addressbook-db", "application/windows-adress-book",
                    "application/outlook-contact", "contact/x-skype-account", "contact/x-skype-contact" },
            { "user-telegram", "application/x-telegram-account", "application/x-telegram-user-conf",
                    "contact/x-telegram-contact" },
            { "user-whatsapp", "application/x-whatsapp-account", "application/x-whatsapp-wadb",
                    "application/x-whatsapp-user-xml", "contact/x-whatsapp-contact",
                    "application/x-whatsapp-contactsv2" },
            { "calendar", "application/x-ufed-calendarentry", "application/x-ios-calendar-db",
                    "application/x-ufed-html-calendar", "application/x-win10-mail-appointment" },
            { "call", "application/x-ufed-call", "call/x-whatsapp-call", "call/x-telegram-call",
                    "call/x-threema-call", "application/x-ios-calllog-db", "application/x-ios8-calllog-db",
                    "call/x-discord-call" },
            { "web", "application/x-ufed-webbookmark", "application/x-ufed-visitedpage",
                    "application/x-safari-history-registry", "application/x-safari-history" },
            { "safari-sqlite", "application/x-safari-sqlite" },
            { "chrome", "application/x-chrome-history-registry", "application/x-chrome-downloads-registry",
                    "application/x-chrome-downloads", "application/x-chrome-history", "application/x-chrome-searches" },
            { "chrome-sqlite", "application/x-chrome-sqlite" },
            { "edge", "application/x-edge-history", "application/x-edge-history-registry",
                    "application/x-edge-web-cache" },
            { "package", "application/vnd.android.package-archive", "application/x-ufed-installedapplication" },
            { "network", "application/x-ufed-networkusage" },
            { "app-usage", "application/x-ufed-appsusagelog", "application/x-ufed-applicationusage",
                    "application/x-ufed-deviceevent" },
            { "attachment", "application/x-ufed-attachment" },
            { "message", "application/x-ufed-instantmessage", "application/x-ufed-chat-preview",
                    "message/x-chat-message", "message/x-discord-message" },
            { "message-whatsapp", "message/x-whatsapp-message", "message/x-whatsapp-attachment" },
            { "message-threema", "message/x-threema-message", "message/x-threema-attachment" },
            { "message-telegram", "message/x-telegram-message", "message/x-telegram-attachment" },
            { "message-skype", "message/x-skype-message", "message/x-skype-filetransfer" },
            { "database", "application/x-database-table" },
            { "search", "application/x-ufed-searcheditem", "application/x-ufed-html-searches" },
            { "note", "application/x-ufed-html-notes", "application/x-ufed-note", "application/x-ios-notes-db",
                    "application/x-ios-oldnotes-db" },
            { "activity-sensor", "application/x-ufed-activitysensordata",
                    "application/x-ufed-activitysensordatameasurement", "application/x-ufed-activitysensordatasample" },
            { "autofill", "application/x-ufed-autofill", "application/x-ufed-html-autofill" },
            { "email", "application/x-ufed-html-mails", "application/x-ufed-email", "multipart/related",
                    "message/outlook-pst", "message/x-emlx", "message/rfc822-partial", "message/x-emlx-partial",
                    "message/x-rfc822-mac" },
            { "chat-activity", "application/x-ufed-chatactivity" },
            { "cookie", "application/x-ufed-cookie", "application/x-ufed-html-cookies" },
            { "creditcard", "application/x-ufed-creditcard" },
            { "device-connectivity", "application/x-ufed-deviceconnectivity", "application/x-ufed-recognizeddevice" },
            { "download", "application/x-ufed-filedownload" },
            { "upload", "application/x-ufed-fileupload" },
            { "log", "application/x-ufed-logentry", "application/x-ufed-html-logs" },
            { "sms", "application/x-ufed-html-sms", "application/x-ufed-sms", "application/x-ios-sms-db" },
            { "wireless", "application/x-ufed-wirelessnetwork", "application/x-ufed-html-wifi" },
            { "social", "application/x-ufed-socialmediaactivity" },
            { "tower", "application/x-ufed-html-celltowers", "application/x-ufed-celltower" },
            { "bluetooth", "application/x-ufed-html-bluetooth", "application/x-ufed-bluetoothdevice" },
            { "journey", "application/x-ufed-journey" },
            { "power", "application/x-ufed-poweringevent" },
            { "dictionary", "application/x-ufed-dictionaryword" },
            { "financial-account", "application/x-ufed-financialaccount" },
            { "transfer-funds", "application/x-ufed-transferoffunds" },
            { "fuzzy-object", "application/x-ufed-fuzzyentitymodel" },
            { "fuzzy-event", "application/x-ufed-fuzzytimelinemodel" },
            { "discord", "application/x-discord-index", "application/x-discord-chat",
                    "application/x-ufed-chat-preview-discord" },
            { "discord-attachment", "message/x-discord-attachment" },
            { "edb-table", "application/x-edb-table" },
            { "live", "application/x-livecontacts-table" },
            { "elf", "application/x-elf-record" },
            { "drive", "application/x-e01-image", "application/x-ewf-image", "application/x-ewf2-image",
                    "application/x-ex01-image", "application/x-disk-image", "application/x-raw-image" },
            { "rfb", "application/irpf" },
            { "usnjournal", "application/x-usnjournal-$j" },
            { "vlc-ini", "application/x-vlc-ini" },
            { "markdown", "text/x-web-markdown" },
            { "notification", "application/x-ufed-notification" },
            { "mobilecard", "application/x-ufed-mobilecard" },
    };

    /** Media type to icon key, from {@link #MIME_ICONS}. */
    private static final Map<String, String> MIME_TO_ICON = mimeToIcon();

    /** Per folder: icon key to resource path, listed once. */
    private static final Map<String, Map<String, String>> INDEXES = new ConcurrentHashMap<>();

    /**
     * One icon: its folder, its key in the folder (the file name without
     * {@code .png}, in lower case) and the resource path of the PNG, to be read
     * through a wrapper class such as {@link Version}.
     */
    public record Icon(String folder, String key, String resource) {
    }

    private ItemIcons() {
    }

    /**
     * The icon of an item, in the order of the legacy table renderer.
     *
     * @param isDir
     *            the item is a folder
     * @param isRoot
     *            the item is the root of an evidence
     * @param contentType
     *            the media type of the item, may be {@code null}
     * @param type
     *            the type (extension) of the item, may be {@code null}
     * @return the icon, or {@code null} when not even the default icon exists
     */
    public static Icon forItem(boolean isDir, boolean isRoot, String contentType, String type) {
        if (isDir) {
            return folder();
        }
        if (contentType != null && !contentType.isBlank()) {
            String key = MIME_TO_ICON.get(contentType.strip());
            Icon icon = key == null ? null : icon(MIME_FOLDER, key);
            if (icon != null) {
                return icon;
            }
        }
        if (type != null && !type.isBlank()) {
            Icon icon = icon(FILE_FOLDER, type.strip());
            if (icon != null) {
                return icon;
            }
        }
        return isRoot ? disk() : file();
    }

    /**
     * The icon of the item of a stored document that has the {@link #FIELDS}
     * loaded (the legacy renderer reads them from the stored document too).
     */
    public static Icon forDocument(Document doc) {
        return forItem(Boolean.parseBoolean(doc.get(BasicProps.ISDIR)), Boolean.parseBoolean(doc.get(BasicProps.ISROOT)),
                doc.get(BasicProps.CONTENTTYPE), doc.get(BasicProps.TYPE));
    }

    /** The closed folder (legacy {@code IconManager.getFolderIcon()}). */
    public static Icon folder() {
        return icon(TREE_FOLDER, FOLDER_CLOSED_KEY);
    }

    /** The drive icon of the evidence roots (legacy {@code IconManager.getDiskIcon()}). */
    public static Icon disk() {
        return icon(TREE_FOLDER, DRIVE_KEY);
    }

    /** The generic file icon, the default of the other items. */
    public static Icon file() {
        return icon(FILE_FOLDER, FILE_KEY);
    }

    /**
     * An icon of a folder by key, as the legacy maps look it up: the key as
     * given, matched against the lower-case keys of the listing.
     *
     * @return the icon, or {@code null} when the folder has no such icon
     */
    public static Icon icon(String folder, String key) {
        if (key == null) {
            return null;
        }
        Map<String, String> index = index(folder);
        String resource;
        if (!index.isEmpty()) {
            resource = index.get(key);
        } else {
            resource = probe(folder, key);
        }
        return resource == null ? null : new Icon(folder, key, resource);
    }

    /** The keys of the icons of a folder (parity harness). */
    public static Set<String> keys(String folder) {
        return index(folder).keySet();
    }

    /**
     * The media types that have an icon key, whether or not the icon exists
     * (parity harness).
     */
    public static Map<String, String> mimeIcons() {
        return MIME_TO_ICON;
    }

    private static Map<String, String> index(String folder) {
        return INDEXES.computeIfAbsent(folder, ItemIcons::list);
    }

    /** The legacy {@code IconManager.loadIconsFromJar} listing of a folder: key to resource path. */
    private static Map<String, String> list(String folder) {
        Map<String, String> index = new HashMap<>();
        try {
            for (String fileName : fileNames(folder)) {
                if (fileName.toLowerCase(Locale.ROOT).endsWith(PNG)) {
                    index.put(fileName.replace(PNG, "").toLowerCase(Locale.ROOT), ROOT + folder + "/" + fileName);
                }
            }
        } catch (IOException | URISyntaxException | RuntimeException e) {
            LOGGER.warn("Could not list the icons of {}{}", ROOT, folder, e);
        }
        if (index.isEmpty()) {
            LOGGER.warn("No icon listed in {}{}: icons are looked up by file name", ROOT, folder);
        }
        return Collections.unmodifiableMap(index);
    }

    /** The file names directly under a folder of the icons. */
    private static Collection<String> fileNames(String folder) throws IOException, URISyntaxException {
        String path = ROOT + folder;
        if (Version.class.getClassLoader() instanceof BundleReference reference) {
            // OSGi: the wrapper bundle lists its own resources, the jars of
            // its Bundle-ClassPath included
            BundleWiring wiring = reference.getBundle().adapt(BundleWiring.class);
            if (wiring != null) {
                List<String> names = new ArrayList<>();
                for (String resource : wiring.listResources(path, "*", BundleWiring.LISTRESOURCES_LOCAL)) {
                    names.add(resource.substring(resource.lastIndexOf('/') + 1));
                }
                return names;
            }
        }
        // flat class path: the jar or the directory of a known icon holds the
        // three folders
        URL known = Version.class.getResource(ROOT + TREE_FOLDER + "/" + DRIVE_KEY + PNG);
        if (known == null) {
            return List.of();
        }
        if ("jar".equals(known.getProtocol())) {
            String spec = known.toString();
            int separator = spec.indexOf("!/");
            File jarFile = new File(new URI(spec.substring("jar:".length(), separator)));
            String prefix = path.substring(1) + "/";
            List<String> names = new ArrayList<>();
            try (JarFile jar = new JarFile(jarFile)) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (name.startsWith(prefix) && name.length() > prefix.length()
                            && name.indexOf('/', prefix.length()) < 0) {
                        names.add(name.substring(prefix.length()));
                    }
                }
            }
            return names;
        }
        if ("file".equals(known.getProtocol())) {
            Path directory = Path.of(known.toURI()).getParent().getParent().resolve(folder);
            List<String> names = new ArrayList<>();
            if (Files.isDirectory(directory)) {
                try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
                    for (Path file : files) {
                        if (Files.isRegularFile(file)) {
                            names.add(file.getFileName().toString());
                        }
                    }
                }
            }
            return names;
        }
        return List.of();
    }

    /** Last resort when a folder could not be listed: the resource named after the key. */
    private static String probe(String folder, String key) {
        if (key.isEmpty() || key.indexOf('/') >= 0 || key.indexOf('\\') >= 0 || key.equals(".")
                || key.equals("..")) {
            return null;
        }
        String resource = ROOT + folder + "/" + key + PNG;
        return Version.class.getResource(resource) != null ? resource : null;
    }

    private static Map<String, String> mimeToIcon() {
        Map<String, String> map = new HashMap<>();
        for (String[] entry : MIME_ICONS) {
            for (int i = 1; i < entry.length; i++) {
                map.put(entry[i], entry[0]);
            }
        }
        return Collections.unmodifiableMap(map);
    }
}

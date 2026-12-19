package iped.rcp.core.items;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.AnalysisConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDMultiSource;
import iped.engine.preview.PreviewRepository;
import iped.engine.preview.PreviewRepositoryManager;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.parsers.mail.win10.Win10MailParser;
import iped.properties.ExtraProperties;
import iped.properties.MediaTypes;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.SessionTempFiles;
import iped.utils.IOUtil;
import iped.utils.IOUtil.ExternalOpenEnum;
import iped.utils.UTF8Properties;

/**
 * Policy of the external opening of an item (task T127, inventory VW-24 and
 * VW-37), without toolkit: the legacy UI opened an item with the program the
 * operating system associates with it on a double click in the results table
 * and in the related-items tables ({@code ExternalFileOpen}), asking first as
 * the {@code openWithDoubleClick} key of {@code AnalysisConfig.txt} says
 * ({@code AnalysisConfig.java:96}). The engine keeps the parsed policy in a
 * private static of {@code IOUtil} with no getter, and its
 * {@code isToOpenExternally}/{@code confirmOpenDialog} show a Swing dialog
 * (denied by the toolkit guard of task T121), so this class reads the key
 * again from the loaded configuration and decides with the public
 * {@link IOUtil#isDangerousExtension}; the SWT side asks and launches
 * ({@code iped.rcp.views.common.ExternalOpenUi}).
 */
public final class ExternalOpenPolicy {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalOpenPolicy.class);

    /** Key of {@code AnalysisConfig.txt} with the policy. */
    public static final String CONFIG_KEY = "openWithDoubleClick"; //$NON-NLS-1$

    /** Policy when the key is missing, empty or unknown (legacy static initial value). */
    public static final ExternalOpenEnum DEFAULT = ExternalOpenEnum.ASK_IF_EXE;

    /** Catalog of the legacy confirmation text ({@code IOUtil.ConfirmOpening}). */
    public static final String UTILS_BUNDLE = "iped-utils-messages"; //$NON-NLS-1$

    /** Name prefix of the file of a preview ({@code PreviewInputStreamFactory}). */
    static final String PREVIEW_PREFIX = "preview-"; //$NON-NLS-1$

    /** What a double click does with an item. */
    public enum Decision {
        /** Open without asking. */
        OPEN,
        /** Ask the user first ({@link #confirmationMessage}). */
        CONFIRM,
        /** Do nothing. */
        REFUSE
    }

    private ExternalOpenPolicy() {
    }

    /**
     * The policy of the open case: the {@value #CONFIG_KEY} key of the loaded
     * {@code AnalysisConfig}, read on every call; {@link #DEFAULT} without a
     * case or a valid value.
     */
    public static ExternalOpenEnum configured() {
        try {
            ConfigurationManager manager = ConfigurationManager.get();
            AnalysisConfig config = manager == null ? null : manager.findObject(AnalysisConfig.class);
            UTF8Properties properties = config == null ? null : config.getConfiguration();
            return parse(properties == null ? null : properties.getProperty(CONFIG_KEY));
        } catch (RuntimeException e) {
            LOGGER.debug("Could not read {}: {}", CONFIG_KEY, e.toString()); //$NON-NLS-1$
            return DEFAULT;
        }
    }

    /**
     * Parses a value of the key as {@code AnalysisConfig} does: trimmed, the
     * policy names without case; anything else is {@link #DEFAULT}.
     */
    public static ExternalOpenEnum parse(String value) {
        if (value == null || value.trim().isEmpty()) {
            return DEFAULT;
        }
        String trimmed = value.trim();
        for (ExternalOpenEnum policy : ExternalOpenEnum.values()) {
            if (policy.toString().equalsIgnoreCase(trimmed)) {
                return policy;
            }
        }
        return DEFAULT;
    }

    /**
     * The decision for an item of extension {@code trueExtension} (the type
     * the signature analysis found, {@link IItem#getType()}), with the rules
     * of the legacy {@code IOUtil.isToOpenExternally}: {@code ALWAYS} opens,
     * {@code ASK_ALWAYS} asks, {@code ASK_IF_EXE} asks only for a dangerous
     * extension and {@code NEVER} does nothing.
     */
    public static Decision decide(ExternalOpenEnum policy, String trueExtension) {
        if (policy == null) {
            policy = DEFAULT;
        }
        switch (policy) {
            case ALWAYS:
                return Decision.OPEN;
            case ASK_ALWAYS:
                return Decision.CONFIRM;
            case ASK_IF_EXE:
                return IOUtil.isDangerousExtension(trueExtension) ? Decision.CONFIRM : Decision.OPEN;
            case NEVER:
            default:
                return Decision.REFUSE;
        }
    }

    /**
     * The question of the legacy confirmation ({@code IOUtil.confirmOpenDialog}):
     * the catalog text, the quoted file name and the extension in parentheses
     * (or the "unknown" label).
     */
    public static String confirmationMessage(String fileName, String trueExtension) {
        String extension = trueExtension == null ? "" : trueExtension; //$NON-NLS-1$
        String fileType = !extension.isEmpty() ? "(." + extension + ")" //$NON-NLS-1$ //$NON-NLS-2$
                : "(" + Messages.getString(UTILS_BUNDLE, "IOUtil.ConfirmOpening.Unknown") + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        return Messages.getString(UTILS_BUNDLE, "IOUtil.ConfirmOpening") + " \"" + fileName + "\" " + fileType //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + " ?"; //$NON-NLS-1$
    }

    /**
     * The item a double click opens: {@code item} itself, or, for a metadata
     * entry or a Windows 10 mail attachment that points to its content with
     * {@link ExtraProperties#LINKED_ITEMS}, the first item of that query (the
     * redirect of the legacy {@code ExternalFileOpen}); {@code null} when the
     * query finds nothing. Reads the index: off the UI thread.
     */
    public static IItem openTarget(IItem item, IPEDMultiSource source) {
        String query = item.getMetadata() == null ? null : item.getMetadata().get(ExtraProperties.LINKED_ITEMS);
        if (query == null || !(MediaTypes.isInstanceOf(item.getMediaType(), MediaTypes.METADATA_ENTRY)
                || MediaTypes.isInstanceOf(item.getMediaType(), Win10MailParser.WIN10_MAIL_ATTACH))) {
            return item;
        }
        try {
            MultiSearchResult result = new IPEDSearcher(source, query).multiSearch();
            for (IItemId linkedId : result.getIterator()) {
                IItem linked = source.getItemByItemId(linkedId);
                if (linked != null) {
                    return linked;
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Linked item query failed: {}", query, e); //$NON-NLS-1$
        }
        return null;
    }

    /**
     * The file handed to the operating system, as the legacy
     * {@code Util.getFileWithRightExt} prepares it: the file of an item that is
     * a file of its own (a file of a folder source, an exported file), marked
     * read-only, when its name has the extension of the item type
     * ({@link IItem#getType()}); otherwise a copy of the content with that
     * extension. Reads the item: off the UI thread.
     *
     * <p>
     * Task T229 (inventory CI-12): the copy is written here, in the session
     * folder ({@link SessionTempFiles}), and goes with it (and at the exit of
     * the JVM, as the legacy temporary file). The legacy method copies through
     * {@code IItem.getTempFile} into the {@code java.io.tmpdir} the JVM started
     * with (the temporary folder of the system when the UI was not started by
     * a launcher of the fork) and tells its temporary files by the
     * {@code java.io.tmpdir} of its first call, the session folder: a copy of
     * the right extension was then taken for a file of the item, marked
     * read-only and left in the temporary folder of the system after the exit.
     */
    public static File prepareFile(IItem item) throws IOException {
        String extension = item.getType() == null ? "" : item.getType(); //$NON-NLS-1$
        File own = IOUtil.getFile(item);
        if (own != null && (extension.isEmpty() || own.getName().endsWith("." + extension))) { //$NON-NLS-1$
            // the legacy method hands over the file itself, read-only, so the
            // program cannot change it
            own.setReadOnly();
            return own;
        }
        String suffix = extension.isEmpty() ? ".tmp" : IOUtil.getValidFilename("." + extension); //$NON-NLS-1$ //$NON-NLS-2$
        Path copy = SessionTempFiles.createFile("iped", suffix); //$NON-NLS-1$
        try (InputStream in = own != null ? Files.newInputStream(own.toPath()) : item.getSeekableInputStream()) {
            Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(copy);
            throw e;
        }
        copy.toFile().deleteOnExit();
        return copy.toFile();
    }

    /**
     * Whether the item has a view file or a preview of the processing, which
     * enables "open view file" (legacy {@code MenuClass.java:324-327}).
     */
    public static boolean hasViewFile(IItem item) {
        return item != null && (item.getViewFile() != null || item.hasPreview());
    }

    /**
     * The view file of the item, or its preview read from the preview
     * repository of its case into a temporary file (legacy
     * {@code MenuListener} "open view file"); {@code null} without either.
     * Off the UI thread.
     *
     * <p>
     * Task T229: the preview is copied here into a file of the session folder
     * ({@link SessionTempFiles}), with the name and the extension the engine
     * gives the file of {@code readPreview(item, true)}, which it writes into
     * the {@code java.io.tmpdir} the JVM started with; it goes with the
     * session folder (and at the exit of the JVM, as the legacy file).
     */
    public static File viewFile(IItem item, IItemId itemId, IPEDMultiSource source)
            throws IOException, SQLException {
        if (item.getViewFile() != null) {
            return item.getViewFile();
        }
        if (!item.hasPreview()) {
            return null;
        }
        File baseFolder = source.getAtomicSourceBySourceId(itemId.getSourceId()).getModuleDir();
        PreviewRepository repository = PreviewRepositoryManager.get(baseFolder);
        Path copy = SessionTempFiles.createFile(PREVIEW_PREFIX, "." + item.getPreviewExt()); //$NON-NLS-1$
        boolean found;
        try {
            found = repository.consumePreview(item,
                    in -> Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING));
        } catch (IOException | SQLException | RuntimeException e) {
            Files.deleteIfExists(copy);
            throw e;
        }
        if (!found) {
            Files.deleteIfExists(copy);
            return null;
        }
        copy.toFile().deleteOnExit();
        return copy.toFile();
    }
}

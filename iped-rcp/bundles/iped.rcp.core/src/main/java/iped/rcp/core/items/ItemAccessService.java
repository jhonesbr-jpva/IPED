package iped.rcp.core.items;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.lucene.document.Document;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.content.TikaManager;
import iped.data.IItem;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.task.index.IndexItem;
import iped.rcp.api.IItemAccessService;
import iped.rcp.api.ItemId;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Lazy item access over the open session (T008/T020 supporting service,
 * contract ui-extension-api): resolves {@link ItemId} to the engine item and
 * exposes name/metadata/content without leaking engine types through the
 * provisional API. I/O stays the caller's responsibility to keep off the UI
 * thread.
 */
@Component(service = { IItemAccessService.class, ItemAccessService.class })
public class ItemAccessService implements IItemAccessService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemAccessService.class);

    /**
     * An item and the item the preview renders (task T094; legacy
     * {@code FileProcessor.java:150-171}).
     *
     * @param item     the item itself, as {@link #resolve} gives it: what Text,
     *                 Hex and Metadata render
     * @param viewItem a second item over the view file ({@link IItem#getViewFile()})
     *                 or the preview ({@link IItem#hasPreview()}) the processing
     *                 made for {@code item}, with the same metadata; {@code item}
     *                 itself when there is neither
     */
    public record ViewerItems(IItem item, IItem viewItem) {

        /** Whether the preview renders a view or preview file instead of the item. */
        public boolean hasView() {
            return viewItem != item;
        }
    }

    @Reference
    private ICaseSessionManager sessionManager;

    /** DS constructor. */
    public ItemAccessService() {
    }

    /** Headless harness constructor (no OSGi injection). */
    public ItemAccessService(ICaseSessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    @Override
    public Optional<String> getName(ItemId item) {
        IItem resolved = resolve(item);
        return resolved == null ? Optional.empty() : Optional.ofNullable(resolved.getName());
    }

    @Override
    public Map<String, Object> getMetadata(ItemId item) {
        IItem resolved = resolve(item);
        if (resolved == null) {
            return Map.of();
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        org.apache.tika.metadata.Metadata tikaMetadata = resolved.getMetadata();
        if (tikaMetadata != null) {
            for (String name : tikaMetadata.names()) {
                String[] values = tikaMetadata.getValues(name);
                metadata.put(name, values.length == 1 ? values[0] : List.of(values));
            }
        }
        for (Map.Entry<String, Object> extra : resolved.getExtraAttributeMap().entrySet()) {
            metadata.putIfAbsent(extra.getKey(), normalize(extra.getValue()));
        }
        return metadata;
    }

    @Override
    public InputStream openContent(ItemId item) throws IOException {
        IItem resolved = resolve(item);
        if (resolved == null) {
            throw new IOException("Unknown item: " + item);
        }
        return resolved.getBufferedInputStream();
    }

    @Override
    public long getSize(ItemId item) {
        IItem resolved = resolve(item);
        Long size = resolved == null ? null : resolved.getLength();
        return size == null ? -1 : size;
    }

    /**
     * Engine item of {@code item}, or {@code null} when no case is open: for
     * the methods of this service and the test harnesses, NOT part of the
     * extension API surface. The viewers take the item and its view from
     * {@link #resolveForViewers}.
     */
    public IItem resolve(ItemId item) {
        CaseSession session = sessionManager != null ? sessionManager.getSession() : null;
        if (session == null) {
            return null;
        }
        IPEDMultiSource source = session.getSource();
        return source.getItemByItemId(new iped.engine.data.ItemId(item.sourceId(), item.id()));
    }

    /**
     * Status-line text of the item of {@code item} (task T127, see
     * {@link ItemStatusText}), or an empty text when the open case has no
     * such item. Reads the index, and the file system in a multicase: off the
     * UI thread.
     */
    public String statusText(ItemId item) {
        CaseSession session = sessionManager != null ? sessionManager.getSession() : null;
        if (session == null || item == null) {
            return ""; //$NON-NLS-1$
        }
        IPEDMultiSource source = session.getSource();
        iped.engine.data.ItemId engineId = new iped.engine.data.ItemId(item.sourceId(), item.id());
        IItem resolved = source.getItemByItemId(engineId);
        return resolved == null ? "" : ItemStatusText.of(resolved, engineId, source); //$NON-NLS-1$
    }

    /**
     * The item of {@code id} and the item the preview renders, both read from
     * one stored document of the open session (task T094). Like the legacy
     * {@code FileProcessor} ({@code FileProcessor.java:150-171}): the item is
     * {@code IndexItem.getItem(doc, case, false)} — what {@link #resolve}
     * gives — and, when it has a view file or a preview, the preview renders
     * {@code IndexItem.getItem(doc, case, true)}, whose content is that file.
     * Reads the index: never on the UI thread.
     *
     * @return the items, or {@code null} when no case is open or the item
     *         cannot be read
     */
    public ViewerItems resolveForViewers(ItemId id) {
        CaseSession session = sessionManager != null ? sessionManager.getSession() : null;
        if (session == null) {
            return null;
        }
        IPEDSource atomic = session.getSource().getAtomicSourceBySourceId(id.sourceId());
        Document doc;
        try {
            doc = atomic.getSearcher().doc(atomic.getLuceneId(id.id()));
        } catch (IOException e) {
            LOGGER.warn("Could not read the document of item {}: {}", id, e.toString());
            return null;
        }
        IItem item = IndexItem.getItem(doc, atomic, false);
        if (item == null) {
            return null;
        }
        IItem viewItem = item;
        if (item.getViewFile() != null || item.hasPreview()) {
            IItem view = IndexItem.getItem(doc, atomic, true);
            if (view != null) {
                viewItem = view;
            } else {
                LOGGER.warn("Could not read the view of item {}, the preview shows the item", id);
            }
        }
        return new ViewerItems(item, viewItem);
    }

    /**
     * Media type of what the preview renders (legacy
     * {@code ViewerController.updateViewType}, {@code ViewerController.java:360-375}):
     * the media type of {@code item} when the preview renders the item itself,
     * else the type Tika detects in the view or preview content — with the
     * case's Tika configuration (custom signatures), the one the legacy
     * {@code new Tika()} loaded — falling back to the media type of
     * {@code item} when it cannot be read. Reads content: never on the UI
     * thread.
     */
    public static String viewType(ViewerItems items) {
        IItem item = items.item();
        String mediaType = item.getMediaType() == null ? null : item.getMediaType().toString();
        if (!items.hasView()) {
            return mediaType;
        }
        try (TikaInputStream stream = TikaInputStream.get(items.viewItem().getSeekableInputStream())) {
            return TikaManager.getTikaConfig().getDetector().detect(stream, new Metadata()).toString();
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not detect the type of the view of item {}: {}", item.getId(), e.toString());
            return mediaType;
        }
    }

    private static Object normalize(Object value) {
        if (value != null && value.getClass().isArray()) {
            return Arrays.asList((Object[]) value);
        }
        return value;
    }
}

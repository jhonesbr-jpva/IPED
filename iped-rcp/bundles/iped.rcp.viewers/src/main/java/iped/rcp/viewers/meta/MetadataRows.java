package iped.rcp.viewers.meta;

import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.TimeZone;
import java.util.function.Predicate;

import org.apache.tika.metadata.Metadata;

import iped.data.IItemReader;
import iped.engine.task.index.IndexItem;
import iped.localization.LocalizedProperties;
import iped.parsers.util.MetadataUtil;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.utils.DateUtil;
import iped.utils.LocalizedFormat;

/**
 * The rows of the three tabs of the item metadata viewer (task T131, inventory
 * VW-32 and MD-04; decision DS-10 (b) of the user, 2026-12-08), without any
 * widget: the port of the legacy {@code MetadataViewer.generatePreview} and of
 * its {@code fill*} methods ({@code MetadataViewer.java:193-394}), which wrote
 * one HTML table per tab, as rows of a JFace table.
 *
 * <ul>
 * <li><b>Basic properties</b>: name, size, extension, type, deleted,
 * categories, the four dates, hash and path, in this fixed order;</li>
 * <li><b>Advanced properties</b>: media type, ids, evidence, the subitem,
 * carved, folder, children, root and timeout flags, then the extra attributes
 * of the item sorted by their localized names (case ignored, the ported
 * {@link FieldComparator}), and the parser used last;</li>
 * <li><b>Metadata</b>: the metadata of the item sorted the same way, without
 * {@code MetadataUtil.ignorePreviewMetas}; no table at all when the item has
 * no metadata.</li>
 * </ul>
 * The rules of the legacy viewer are kept: a property without value (null or
 * empty text) has no row, while a metadata value is shown even when empty;
 * numbers in the localized {@code #,###.############} format; dates in UTC in
 * the {@code MetadataViewer.DateFormat} of the viewer catalog; a multi-valued
 * metadata as {@code [a, b]}, with dates only when every value is a date;
 * {@code byte[]} in lower-case hexadecimal; collections formatted item by
 * item. A field is a number as the legacy UI decided it,
 * {@link IndexItem#isNumeric} ({@code ViewerController.java:97-100}).
 *
 * <p>
 * A value of 128 characters or more was collapsed by the legacy page in a
 * {@code <details>} element whose summary showed the length in bold
 * ({@code [N chars]}), the first 32 characters and a bold ellipsis
 * ({@code :368-381}): the row keeps the whole value and that summary. The legacy
 * page went through a UTF-8 encoding of the whole document
 * ({@code EmojiUtil.replaceByImages(String)}), which turned a lone surrogate into
 * {@code ?} (a summary that cut a surrogate pair at its 32nd character showed
 * one): the texts of the rows went through it too.
 *
 * <p>
 * The multi-valued metadata are formatted in a copy of their values: the legacy
 * loop wrote the formatted values over the array Tika keeps
 * ({@code Metadata.getValues} gives it, {@code MetadataViewer.java:271-295}), so
 * the next page of the same item read formatted numbers (divergence DV-128).
 *
 * <p>
 * Like the legacy page, a numeric metadata value that is not a number fails the
 * metadata tab (the legacy {@code generatePreview} threw out of the JavaFX
 * task, leaving the page of that tab and of the tabs after it empty, and the
 * automatic choice of the metadata tab undone): {@link #page} reports it as a
 * page that is not {@linkplain Page#complete() complete}.
 *
 * <p>
 * Not thread-safe (the number and date formats): one instance per load. No
 * widget, no display: the parity harness runs it in a plain JVM against the
 * legacy {@code generatePreview} ({@code MetadataRowsParityTest}).
 */
public final class MetadataRows {

    /** Catalog of the legacy viewer labels. */
    public static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    /** Index of the basic properties tab. */
    public static final int BASIC = 0;
    /** Index of the advanced properties tab. */
    public static final int ADVANCED = 1;
    /** Index of the metadata tab. */
    public static final int METADATA = 2;
    /** Number of tabs. */
    public static final int TAB_COUNT = 3;

    /** Catalog keys of the tab titles, in tab order ({@code MetadataViewer.java:91-101}). */
    public static final List<String> TITLE_KEYS = List.of("MetadataViewer.BasicProps", //$NON-NLS-1$
            "MetadataViewer.AdvancedProps", "MetadataViewer.Metadata"); //$NON-NLS-1$ //$NON-NLS-2$

    /** Catalog key of the date pattern. */
    public static final String DATE_FORMAT_KEY = "MetadataViewer.DateFormat"; //$NON-NLS-1$

    /** Values from this length on are collapsed ({@code minLenToCollapse}). */
    public static final int MIN_LEN_TO_COLLAPSE = 128;

    /** Characters of a collapsed value in its summary ({@code collapsedSubstringLen}). */
    public static final int COLLAPSED_SUBSTRING_LEN = 32;

    /** Pattern of the number format ({@code MetadataViewer.java:53}). */
    public static final String NUMBER_PATTERN = "#,###.############"; //$NON-NLS-1$

    private final DecimalFormat df = LocalizedFormat.getDecimalInstance(NUMBER_PATTERN);
    private final DateFormat dateFormat;
    private final Comparator<String> comparator = new FieldComparator();
    private final Predicate<String> numeric;

    /**
     * A row: the localized name of the field, its formatted value and, for a
     * collapsed value, the summary the legacy page showed.
     *
     * @param field       the field, not localized (the extra attribute or
     *                    metadata name, a {@link BasicProps} constant)
     * @param name        the localized name of the field
     * @param value       the whole formatted value
     * @param summary     the first {@value MetadataRows#COLLAPSED_SUBSTRING_LEN}
     *                    characters of a collapsed value, else {@code null}
     * @param lengthLabel the bold {@code [N chars]} of a collapsed value, else
     *                    {@code null}
     */
    public record Row(String field, String name, String value, String summary, String lengthLabel) {

        /** Whether the legacy page collapsed the value. */
        public boolean collapsed() {
            return summary != null;
        }
    }

    /**
     * The rows of one tab.
     *
     * @param index    the tab index ({@link #BASIC}, {@link #ADVANCED},
     *                 {@link #METADATA})
     * @param title    the title of the tab and of its table
     * @param hasTable whether the legacy page had a table (not for an item
     *                 without metadata, nor for a tab that failed)
     * @param rows     the rows of the table
     */
    public record Tab(int index, String title, boolean hasTable, List<Row> rows) {

        public Tab {
            rows = List.copyOf(rows);
        }
    }

    /**
     * The three tabs of an item.
     *
     * @param tabs    the tabs, in tab order
     * @param failure what failed the first tab that failed (that tab and the
     *                ones after it are empty), or {@code null}
     */
    public record Page(List<Tab> tabs, RuntimeException failure) {

        public Page {
            tabs = List.copyOf(tabs);
        }

        /** Whether every tab was made (the legacy page then chose the metadata tab for a metadata entry). */
        public boolean complete() {
            return failure == null;
        }

        /** The tab of {@code index}. */
        public Tab tab(int index) {
            return tabs.get(index);
        }
    }

    /**
     * The legacy {@code MetadataViewer.FieldComparator}, ported (a nested class
     * of a legacy viewer, which the toolkit guard of task T121 denies): fields
     * in the order of their localized names, case ignored.
     */
    public static final class FieldComparator implements Comparator<String> {
        @Override
        public int compare(String a, String b) {
            String localizedA = LocalizedProperties.getLocalizedField(a);
            String localizedB = LocalizedProperties.getLocalizedField(b);
            return localizedA.compareToIgnoreCase(localizedB);
        }
    }

    /** Rows with the numeric fields of the case ({@link IndexItem#isNumeric}). */
    public MetadataRows() {
        this(IndexItem::isNumeric);
    }

    /**
     * Rows with the given test of numeric fields.
     *
     * @param numeric whether a metadata field holds numbers
     */
    public MetadataRows(Predicate<String> numeric) {
        this.numeric = numeric;
        dateFormat = new SimpleDateFormat(text(DATE_FORMAT_KEY));
        dateFormat.setTimeZone(TimeZone.getTimeZone("UTC")); //$NON-NLS-1$
    }

    /** A label of the viewer catalog. */
    public static String text(String key) {
        return Messages.getString(VIEWER_BUNDLE, key);
    }

    /**
     * The three tabs of {@code item}, made in tab order, as the legacy viewer
     * made its three pages: the first tab that fails leaves itself and the tabs
     * after it empty.
     */
    public Page page(IItemReader item) {
        List<Tab> tabs = new ArrayList<>(TAB_COUNT);
        RuntimeException failure = null;
        for (int index = 0; index < TAB_COUNT; index++) {
            if (failure == null) {
                try {
                    tabs.add(tab(item, index));
                    continue;
                } catch (RuntimeException e) {
                    failure = e;
                }
            }
            tabs.add(new Tab(index, text(TITLE_KEYS.get(index)), false, List.of()));
        }
        return new Page(tabs, failure);
    }

    /**
     * The rows of tab {@code index} of {@code item}.
     *
     * @throws RuntimeException where the legacy page generation threw (a
     *                          numeric metadata value that is no number)
     */
    public Tab tab(IItemReader item, int index) {
        String title = text(TITLE_KEYS.get(index));
        List<Row> rows = new ArrayList<>();
        switch (index) {
            case BASIC -> fillBasicProps(rows, item);
            case ADVANCED -> fillAdvancedProps(rows, item);
            case METADATA -> {
                if (!fillMetadata(rows, item.getMetadata())) {
                    return new Tab(index, title, false, List.of());
                }
            }
            default -> throw new IllegalArgumentException("tab " + index); //$NON-NLS-1$
        }
        return new Tab(index, title, true, rows);
    }

    // ------------------------------------------------------------------
    // the legacy fill* methods

    /** {@code fillMetadata}: {@code false} when there is no table (no metadata). */
    private boolean fillMetadata(List<Row> rows, Metadata metadata) {
        String[] metas = metadata.names();
        if (metas.length == 0) {
            return false;
        }
        Arrays.sort(metas, comparator);
        for (String meta : metas) {
            if (MetadataUtil.ignorePreviewMetas.contains(meta)) {
                continue;
            }
            String val;
            if (!metadata.isMultiValued(meta)) {
                val = metadata.get(meta);
                if (numeric.test(meta)) {
                    val = df.format(Double.valueOf(val));
                } else {
                    try {
                        Date date = DateUtil.stringToDate(val);
                        val = dateFormat.format(date);
                    } catch (Exception e) {
                        // not a date: the value as it is
                    }
                }
            } else {
                // a copy: Tika gives its own array, which the legacy loop
                // overwrote with the formatted values (a later page of the same
                // item, as the re-render of a theme change, then failed on the
                // formatted numbers; divergence DV-128)
                String[] vals = metadata.getValues(meta).clone();
                if (numeric.test(meta)) {
                    for (int i = 0; i < vals.length; i++) {
                        vals[i] = df.format(Double.valueOf(vals[i]));
                    }
                } else {
                    boolean isDate = true;
                    for (String value : vals) {
                        try {
                            DateUtil.stringToDate(value);
                        } catch (Exception e) {
                            isDate = false;
                            break;
                        }
                    }
                    if (isDate) {
                        for (int i = 0; i < vals.length; i++) {
                            try {
                                vals[i] = dateFormat.format(DateUtil.stringToDate(vals[i]));
                            } catch (Exception e) {
                                // as the legacy loop: the value as it is
                            }
                        }
                    }
                }
                val = Arrays.asList(vals).toString();
            }
            rows.add(row(meta, val));
        }
        return true;
    }

    private void fillBasicProps(List<Row> rows, IItemReader item) {
        fillProp(rows, BasicProps.NAME, item.getName());
        fillProp(rows, BasicProps.LENGTH, item.getLength());
        fillProp(rows, BasicProps.EXT, item.getExt());
        fillProp(rows, BasicProps.TYPE, item.getType());
        fillProp(rows, BasicProps.DELETED, item.isDeleted());
        fillProp(rows, BasicProps.CATEGORY, item.getCategorySet());
        fillProp(rows, BasicProps.CREATED, formatDate(item.getCreationDate()));
        fillProp(rows, BasicProps.MODIFIED, formatDate(item.getModDate()));
        fillProp(rows, BasicProps.ACCESSED, formatDate(item.getAccessDate()));
        fillProp(rows, BasicProps.CHANGED, formatDate(item.getChangeDate()));
        fillProp(rows, BasicProps.HASH, item.getHash());
        fillProp(rows, BasicProps.PATH, item.getPath());
    }

    private void fillAdvancedProps(List<Row> rows, IItemReader item) {
        fillProp(rows, BasicProps.CONTENTTYPE, item.getMediaType());
        fillProp(rows, BasicProps.ID, item.getId());
        fillProp(rows, BasicProps.PARENTID, item.getParentId());
        fillProp(rows, BasicProps.EVIDENCE_UUID, item.getDataSource());
        fillProp(rows, BasicProps.SUBITEM, item.isSubItem());
        fillProp(rows, BasicProps.SUBITEMID, item.getSubitemId());
        fillProp(rows, BasicProps.CARVED, item.isCarved());
        fillProp(rows, BasicProps.ISDIR, item.isDir());
        fillProp(rows, BasicProps.HASCHILD, item.hasChildren());
        fillProp(rows, BasicProps.ISROOT, item.isRoot());
        fillProp(rows, BasicProps.TIMEOUT, item.isTimedOut());
        String[] keys = item.getExtraAttributeMap().keySet().toArray(new String[0]);
        Arrays.sort(keys, comparator);
        for (String key : keys) {
            fillProp(rows, key, item.getExtraAttributeMap().get(key));
        }
        fillProp(rows, ExtraProperties.TIKA_PARSER_USED, item.getMetadata().get(ExtraProperties.TIKA_PARSER_USED));
    }

    private void fillProp(List<Row> rows, String key, Object value) {
        if (value == null || value.toString().isEmpty()) {
            return;
        }
        String val;
        if (value instanceof Collection<?> collection) {
            List<Object> formattedVals = new ArrayList<>();
            for (Object v : collection) {
                formattedVals.add(format(v));
            }
            val = formattedVals.toString();
        } else {
            val = format(value);
        }
        rows.add(row(key, val));
    }

    private String formatDate(Date date) {
        return date == null ? null : dateFormat.format(date);
    }

    /** {@code format}: numbers localized, {@code byte[]} in lower-case hexadecimal, else {@code toString()}. */
    private String format(Object value) {
        if (value instanceof Number number) {
            return df.format(Double.valueOf(number.doubleValue()));
        } else if (value instanceof byte[] bytes) {
            // the legacy commons-codec Hex.encodeHex: lower case, no separator
            return HexFormat.of().formatHex(bytes);
        }
        return value.toString();
    }

    /** {@code appendCollapsibleString}, as a row. */
    private Row row(String field, String value) {
        String name = pageText(LocalizedProperties.getLocalizedField(field));
        if (value.length() >= MIN_LEN_TO_COLLAPSE) {
            String lengthLabel = "[" + df.format(value.length()) + " chars]"; //$NON-NLS-1$ //$NON-NLS-2$
            return new Row(field, name, pageText(value), pageText(value.substring(0, COLLAPSED_SUBSTRING_LEN)),
                    lengthLabel);
        }
        return new Row(field, name, pageText(value), null, null);
    }

    /**
     * {@code text} as the legacy page showed it: the document went through a
     * UTF-8 encoding, where a lone surrogate becomes {@code ?}.
     */
    static String pageText(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isSurrogate(text.charAt(i))) {
                return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
            }
        }
        return text;
    }
}

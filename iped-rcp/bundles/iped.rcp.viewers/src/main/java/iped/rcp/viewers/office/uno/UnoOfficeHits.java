package iped.rcp.viewers.office.uno;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sun.star.awt.FontUnderline;
import com.sun.star.awt.FontWeight;
import com.sun.star.beans.XPropertySet;
import com.sun.star.container.XIndexAccess;
import com.sun.star.container.XNamed;
import com.sun.star.drawing.XDrawPage;
import com.sun.star.drawing.XDrawPages;
import com.sun.star.drawing.XDrawPagesSupplier;
import com.sun.star.drawing.XDrawView;
import com.sun.star.frame.XController;
import com.sun.star.frame.XFrame;
import com.sun.star.frame.XModel;
import com.sun.star.sheet.XCellAddressable;
import com.sun.star.sheet.XCellRangeAddressable;
import com.sun.star.sheet.XSpreadsheet;
import com.sun.star.sheet.XSpreadsheetDocument;
import com.sun.star.sheet.XSpreadsheetView;
import com.sun.star.sheet.XSpreadsheets;
import com.sun.star.table.CellAddress;
import com.sun.star.table.CellRangeAddress;
import com.sun.star.table.XCell;
import com.sun.star.table.XCellRange;
import com.sun.star.text.XParagraphCursor;
import com.sun.star.text.XText;
import com.sun.star.text.XTextCursor;
import com.sun.star.text.XTextRange;
import com.sun.star.text.XTextViewCursor;
import com.sun.star.text.XTextViewCursorSupplier;
import com.sun.star.uno.AnyConverter;
import com.sun.star.uno.UnoRuntime;
import com.sun.star.util.XModifiable;
import com.sun.star.util.XProtectable;
import com.sun.star.util.XSearchDescriptor;
import com.sun.star.util.XSearchable;
import com.sun.star.view.XSelectionSupplier;

import iped.rcp.viewers.office.OfficeDocumentState.Kind;
import iped.rcp.viewers.office.OfficeHighlightRules;
import iped.rcp.viewers.office.OfficeHit;
import iped.rcp.viewers.office.OfficePlace;
import iped.rcp.viewers.office.OfficeView;

/**
 * The highlight of the query terms in the document of an office frame and the
 * navigation of its hits (task T095, step 3/4), ported over UNO from the legacy
 * {@code LibreOfficeViewer.highlightText} and {@code scrollToNextHit}
 * ({@code LibreOfficeViewer.java:636-919}) without NOA: in a text, the search of
 * the document ({@code XSearchable.findAll}, in place of NOA's
 * {@code SearchDescriptor} and {@code ISearchService.findAll}, which created the
 * same descriptor); in a spreadsheet and a presentation, the same calls as the
 * legacy viewer. Defined by the child-first {@code UnoClassLoader}, as the frame.
 * Not thread-safe: every method runs on the worker of the viewer, never on the UI
 * thread.
 */
final class UnoOfficeHits {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnoOfficeHits.class);

    private static final String CHAR_BACK_COLOR = "CharBackColor"; //$NON-NLS-1$
    private static final String CHAR_COLOR = "CharColor"; //$NON-NLS-1$
    private static final String CHAR_WEIGHT = "CharWeight"; //$NON-NLS-1$
    private static final String CHAR_UNDERLINE = "CharUnderline"; //$NON-NLS-1$
    private static final String CELL_BACK_COLOR = "CellBackColor"; //$NON-NLS-1$

    /** A hit of a text: the range the search of the document found. */
    private record TextHit(String term, XTextRange range) {
    }

    /** A hit of a spreadsheet: a cell of a range the search of a sheet found. */
    private record CellHit(String term, XSpreadsheet sheet, int sheetIndex, String sheetName, XCell cell) {
    }

    /** A hit of a presentation: a slide with the term, once per term. */
    private record SlideHit(String term, XDrawPage page, int slide) {
    }

    private final XFrame frame;
    /** The hits of the last highlight, in order: {@link TextHit}, {@link CellHit} or {@link SlideHit}. */
    private final List<Object> hits = new ArrayList<>();

    UnoOfficeHits(XFrame frame) {
        this.frame = frame;
    }

    /** Forgets the hits: another document replaces the one they belong to. */
    void clear() {
        hits.clear();
    }

    /**
     * Highlights {@code terms} in {@code model} (see
     * {@link iped.rcp.viewers.office.OfficeFrame#highlight}) and shows the first
     * hit.
     *
     * @return the number of hits
     */
    int highlight(XModel model, Kind kind, List<String> terms, BooleanSupplier cancelled) {
        hits.clear();
        if (model == null || terms == null || terms.isEmpty()) {
            return 0;
        }
        try {
            switch (kind) {
                case TEXT:
                    highlightText(model, terms, cancelled);
                    break;
                case SPREADSHEET:
                    highlightSheets(model, terms, cancelled);
                    break;
                case PRESENTATION:
                    highlightSlides(model, terms, cancelled);
                    break;
                default:
                    // the legacy viewer highlighted no other document (a drawing of Draw included)
                    break;
            }
        } catch (Exception e) {
            // as the legacy viewer ("Error/Highlight interrupted"): the hits found so far stay
            LOGGER.info("The highlight of the office document stopped after {} hits: {}", hits.size(), e.toString()); //$NON-NLS-1$
        } finally {
            unmodified(model);
        }
        return hits.size();
    }

    /** Writer: each range the search of the document finds, yellow, and the view cursor on the first one. */
    private void highlightText(XModel model, List<String> terms, BooleanSupplier cancelled) throws Exception {
        XSearchable searchable = UnoRuntime.queryInterface(XSearchable.class, model);
        if (searchable == null) {
            return;
        }
        for (String term : terms) {
            if (term.isEmpty()) {
                continue;
            }
            XIndexAccess found = searchable.findAll(descriptor(searchable, term, false));
            if (found == null) {
                continue;
            }
            for (int i = 0; i < found.getCount(); i++) {
                if (cancelled.getAsBoolean()) {
                    return;
                }
                XTextRange range = UnoRuntime.queryInterface(XTextRange.class, found.getByIndex(i));
                if (range == null) {
                    continue;
                }
                XPropertySet properties = UnoRuntime.queryInterface(XPropertySet.class, range);
                if (properties != null) {
                    properties.setPropertyValue(CHAR_BACK_COLOR, Integer.valueOf(OfficeHighlightRules.HIGHLIGHT_BACK_COLOR));
                    properties.setPropertyValue(CHAR_COLOR, Integer.valueOf(OfficeHighlightRules.TEXT_HIT_COLOR));
                }
                hits.add(new TextHit(term, range));
                if (hits.size() == 1) {
                    show(0);
                }
            }
        }
    }

    /**
     * Calc: each cell of each range the search of each sheet finds, column by
     * column as the legacy loops walked a range, yellow, with the term in red,
     * bold and underlined, and the first cell selected on its sheet. A
     * read-only document (a CSV, a dBase file, a spreadsheet of 20 MB or more)
     * is not changed by Calc, which refuses changes through the API to a
     * read-only document, as in the legacy viewer: its hits are navigated
     * without the highlight.
     */
    private void highlightSheets(XModel model, List<String> terms, BooleanSupplier cancelled) throws Exception {
        XSpreadsheetDocument document = UnoRuntime.queryInterface(XSpreadsheetDocument.class, model);
        if (document == null) {
            return;
        }
        XSpreadsheets sheets = document.getSheets();
        for (String term : terms) {
            if (term.isEmpty()) {
                continue;
            }
            String[] names = sheets.getElementNames();
            for (int sheetIndex = 0; sheetIndex < names.length; sheetIndex++) {
                String name = names[sheetIndex];
                XSpreadsheet sheet = UnoRuntime.queryInterface(XSpreadsheet.class, sheets.getByName(name));
                XProtectable protectable = UnoRuntime.queryInterface(XProtectable.class, sheet);
                if (protectable != null && protectable.isProtected()) {
                    // as the legacy viewer: logged, not unprotected
                    LOGGER.info("Protected sheet: {}", name); //$NON-NLS-1$
                }
                XSearchable searchable = UnoRuntime.queryInterface(XSearchable.class, sheet);
                if (searchable == null) {
                    continue;
                }
                XIndexAccess found = searchable.findAll(descriptor(searchable, term, false));
                if (found == null) {
                    continue;
                }
                for (int i = 0; i < found.getCount(); i++) {
                    XCellRange range = UnoRuntime.queryInterface(XCellRange.class, found.getByIndex(i));
                    if (range == null) {
                        continue;
                    }
                    XPropertySet rangeProperties = UnoRuntime.queryInterface(XPropertySet.class, range);
                    if (rangeProperties != null) {
                        rangeProperties.setPropertyValue(CELL_BACK_COLOR,
                                Integer.valueOf(OfficeHighlightRules.HIGHLIGHT_BACK_COLOR));
                    }
                    if (!highlightCells(range, term, sheet, sheetIndex, name, cancelled)) {
                        return;
                    }
                }
            }
        }
    }

    /**
     * Every cell of {@code range}, column by column, as the legacy loops
     * ({@code getCellByPosition(column, row)} until out of bounds).
     *
     * @return {@code false} when the highlight was cancelled
     */
    private boolean highlightCells(XCellRange range, String term, XSpreadsheet sheet, int sheetIndex, String name,
            BooleanSupplier cancelled) throws Exception {
        for (int column = 0;; column++) {
            boolean columnOutside = false;
            for (int row = 0;; row++) {
                if (cancelled.getAsBoolean()) {
                    return false;
                }
                XCell cell;
                try {
                    cell = range.getCellByPosition(column, row);
                } catch (com.sun.star.lang.IndexOutOfBoundsException e) {
                    if (row == 0) {
                        columnOutside = true;
                    }
                    break;
                }
                XTextRange cellText = UnoRuntime.queryInterface(XTextRange.class, cell);
                highlightTerm(cellText == null ? null : cellText.getText(), term);
                hits.add(new CellHit(term, sheet, sheetIndex, name, cell));
                if (hits.size() == 1) {
                    show(0);
                }
            }
            if (columnOutside) {
                return true;
            }
        }
    }

    /**
     * Impress: the term in red, bold and underlined in each shape the search of
     * each slide finds (a shape whose text equals the one just highlighted is
     * skipped, as in the legacy viewer), one hit per slide and term, and the
     * first slide shown.
     */
    private void highlightSlides(XModel model, List<String> terms, BooleanSupplier cancelled) throws Exception {
        XDrawPagesSupplier supplier = UnoRuntime.queryInterface(XDrawPagesSupplier.class, model);
        if (supplier == null) {
            return;
        }
        XDrawPages pages = supplier.getDrawPages();
        for (String term : terms) {
            if (term.isEmpty()) {
                continue;
            }
            int count = pages.getCount();
            for (int slide = 0; slide < count; slide++) {
                XDrawPage page = UnoRuntime.queryInterface(XDrawPage.class, pages.getByIndex(slide));
                XSearchable searchable = UnoRuntime.queryInterface(XSearchable.class, page);
                if (searchable == null) {
                    continue;
                }
                XIndexAccess found = searchable.findAll(descriptor(searchable, term, true));
                if (found == null) {
                    continue;
                }
                boolean added = false;
                String previous = ""; //$NON-NLS-1$
                for (int i = 0; i < found.getCount(); i++) {
                    if (cancelled.getAsBoolean()) {
                        return;
                    }
                    XTextRange range = UnoRuntime.queryInterface(XTextRange.class, found.getByIndex(i));
                    if (range == null) {
                        continue;
                    }
                    XText text = range.getText();
                    String folded = OfficeHighlightRules.fold(text.getString());
                    if (folded.equals(previous)) {
                        continue;
                    }
                    highlightTerm(text, term);
                    if (!added) {
                        hits.add(new SlideHit(term, page, slide));
                        added = true;
                        if (hits.size() == 1) {
                            show(0);
                        }
                    }
                    previous = folded;
                }
            }
        }
    }

    /** The term in red, bold and underlined at each of its offsets in {@code text} (legacy loops). */
    private static void highlightTerm(XText text, String term) throws Exception {
        if (text == null) {
            return;
        }
        List<Integer> offsets = OfficeHighlightRules.occurrences(text.getString(), term);
        if (offsets.isEmpty()) {
            return;
        }
        XTextCursor cursor = text.createTextCursor();
        for (int offset : offsets) {
            select(cursor, text, offset, term.length());
            XPropertySet properties = UnoRuntime.queryInterface(XPropertySet.class, cursor);
            if (properties != null) {
                properties.setPropertyValue(CHAR_COLOR, Integer.valueOf(OfficeHighlightRules.TERM_COLOR));
                properties.setPropertyValue(CHAR_WEIGHT, Float.valueOf(FontWeight.ULTRABOLD));
                properties.setPropertyValue(CHAR_UNDERLINE, Short.valueOf(FontUnderline.BOLD));
            }
        }
    }

    /** Selects {@code length} characters of {@code text} from {@code offset} with {@code cursor}. */
    private static void select(XTextCursor cursor, XText text, int offset, int length) {
        cursor.gotoRange(text.getStart(), false);
        for (short step : OfficeHighlightRules.cursorSteps(offset)) {
            cursor.goRight(step, false);
        }
        for (short step : OfficeHighlightRules.cursorSteps(length)) {
            cursor.goRight(step, true);
        }
    }

    /** A search for {@code term}, case-insensitive and not as a whole word, forwards for the slides. */
    private static XSearchDescriptor descriptor(XSearchable searchable, String term, boolean forwards)
            throws Exception {
        XSearchDescriptor descriptor = searchable.createSearchDescriptor();
        descriptor.setSearchString(term);
        descriptor.setPropertyValue("SearchCaseSensitive", Boolean.FALSE); //$NON-NLS-1$
        descriptor.setPropertyValue("SearchWords", Boolean.FALSE); //$NON-NLS-1$
        if (forwards) {
            descriptor.setPropertyValue("SearchBackwards", Boolean.FALSE); //$NON-NLS-1$
        }
        return descriptor;
    }

    // ------------------------------------------------------------------
    // navigation

    /**
     * Shows hit {@code index}: the view cursor on its range, its cell selected
     * on its sheet, its slide.
     *
     * @return whether it is shown
     */
    boolean show(int index) {
        if (index < 0 || index >= hits.size()) {
            return false;
        }
        Object hit = hits.get(index);
        try {
            XController controller = frame.getController();
            if (hit instanceof TextHit text) {
                XTextViewCursorSupplier supplier = UnoRuntime.queryInterface(XTextViewCursorSupplier.class,
                        controller);
                supplier.getViewCursor().gotoRange(text.range(), false);
            } else if (hit instanceof CellHit cell) {
                XSpreadsheetView view = UnoRuntime.queryInterface(XSpreadsheetView.class, controller);
                view.setActiveSheet(cell.sheet());
                XSelectionSupplier selection = UnoRuntime.queryInterface(XSelectionSupplier.class, view);
                selection.select(cell.cell());
            } else if (hit instanceof SlideHit slide) {
                XDrawView view = UnoRuntime.queryInterface(XDrawView.class, controller);
                view.setCurrentPage(slide.page());
            }
            return true;
        } catch (Exception e) {
            // as the legacy viewer ("Error scrolling to hit")
            LOGGER.info("The office could not show hit {} of {}: {}", index + 1, hits.size(), e.toString()); //$NON-NLS-1$
            return false;
        }
    }

    // ------------------------------------------------------------------
    // probes

    /** What the view of {@code model} shows now (see {@link iped.rcp.viewers.office.OfficeFrame#view()}). */
    OfficeView view(XModel model, Kind kind) {
        try {
            XController controller = frame.getController();
            if (controller == null || model == null) {
                return new OfficeView(null, ""); //$NON-NLS-1$
            }
            switch (kind) {
                case TEXT: {
                    XTextViewCursorSupplier supplier = UnoRuntime.queryInterface(XTextViewCursorSupplier.class,
                            controller);
                    XTextViewCursor cursor = supplier.getViewCursor();
                    return new OfficeView(textPlace(cursor), cursor.getString());
                }
                case SPREADSHEET:
                    return sheetView(controller);
                case PRESENTATION: {
                    XDrawView view = UnoRuntime.queryInterface(XDrawView.class, controller);
                    return new OfficeView(OfficePlace.slide(slideIndex(model, view.getCurrentPage())), ""); //$NON-NLS-1$
                }
                default:
                    return new OfficeView(null, ""); //$NON-NLS-1$
            }
        } catch (Exception e) {
            LOGGER.debug("The view of the office document could not be read: {}", e.toString()); //$NON-NLS-1$
            return new OfficeView(null, ""); //$NON-NLS-1$
        }
    }

    private static OfficeView sheetView(XController controller) {
        XSpreadsheetView view = UnoRuntime.queryInterface(XSpreadsheetView.class, controller);
        XSpreadsheet sheet = view.getActiveSheet();
        XNamed named = UnoRuntime.queryInterface(XNamed.class, sheet);
        XCellRangeAddressable sheetAddress = UnoRuntime.queryInterface(XCellRangeAddressable.class, sheet);
        int sheetIndex = sheetAddress == null ? -1 : sheetAddress.getRangeAddress().Sheet;
        Object selection = UnoRuntime.queryInterface(XSelectionSupplier.class, view).getSelection();
        int row = -1;
        int column = -1;
        String text = ""; //$NON-NLS-1$
        XCellAddressable cell = UnoRuntime.queryInterface(XCellAddressable.class, selection);
        if (cell != null) {
            CellAddress address = cell.getCellAddress();
            row = address.Row;
            column = address.Column;
            XTextRange cellText = UnoRuntime.queryInterface(XTextRange.class, selection);
            text = cellText == null ? "" : cellText.getString(); //$NON-NLS-1$
        } else {
            XCellRangeAddressable range = UnoRuntime.queryInterface(XCellRangeAddressable.class, selection);
            if (range != null) {
                CellRangeAddress address = range.getRangeAddress();
                row = address.StartRow;
                column = address.StartColumn;
            }
        }
        return new OfficeView(OfficePlace.cell(sheetIndex, named == null ? null : named.getName(), row, column), text);
    }

    /** The index of {@code page} among the slides of {@code model}, -1 when it is not one of them. */
    private static int slideIndex(XModel model, XDrawPage page) throws Exception {
        XDrawPagesSupplier supplier = UnoRuntime.queryInterface(XDrawPagesSupplier.class, model);
        if (supplier == null || page == null) {
            return -1;
        }
        XDrawPages pages = supplier.getDrawPages();
        for (int slide = 0; slide < pages.getCount(); slide++) {
            if (UnoRuntime.areSame(UnoRuntime.queryInterface(XDrawPage.class, pages.getByIndex(slide)), page)) {
                return slide;
            }
        }
        return -1;
    }

    /** The paragraph of the start of {@code range} and the offset of that start in it. */
    private static OfficePlace textPlace(XTextRange range) {
        XText text = range.getText();
        XParagraphCursor paragraph = UnoRuntime.queryInterface(XParagraphCursor.class,
                text.createTextCursorByRange(range.getStart()));
        XParagraphCursor before = UnoRuntime.queryInterface(XParagraphCursor.class,
                text.createTextCursorByRange(range.getStart()));
        if (paragraph == null || before == null) {
            return OfficePlace.text(null, -1);
        }
        paragraph.gotoStartOfParagraph(false);
        paragraph.gotoEndOfParagraph(true);
        before.gotoStartOfParagraph(true);
        return OfficePlace.text(paragraph.getString(), before.getString().length());
    }

    /** The hits of the last highlight with their highlight read back (see {@link iped.rcp.viewers.office.OfficeFrame#describeHits()}). */
    List<OfficeHit> describe() {
        List<OfficeHit> described = new ArrayList<>();
        for (Object hit : hits) {
            try {
                described.add(describe(hit));
            } catch (Exception e) {
                LOGGER.debug("A hit of the office document could not be read: {}", e.toString()); //$NON-NLS-1$
                described.add(new OfficeHit(termOf(hit), null, "", -1, -1, Float.NaN, -1)); //$NON-NLS-1$
            }
        }
        return described;
    }

    private static OfficeHit describe(Object hit) throws Exception {
        if (hit instanceof TextHit text) {
            XPropertySet properties = UnoRuntime.queryInterface(XPropertySet.class, text.range());
            return new OfficeHit(text.term(), textPlace(text.range()), text.range().getString(),
                    intOf(properties, CHAR_BACK_COLOR), intOf(properties, CHAR_COLOR), floatOf(properties, CHAR_WEIGHT),
                    intOf(properties, CHAR_UNDERLINE));
        }
        if (hit instanceof CellHit cell) {
            CellAddress address = UnoRuntime.queryInterface(XCellAddressable.class, cell.cell()).getCellAddress();
            XTextRange cellText = UnoRuntime.queryInterface(XTextRange.class, cell.cell());
            XText text = cellText.getText();
            String string = cellText.getString();
            int back = intOf(UnoRuntime.queryInterface(XPropertySet.class, cell.cell()), CELL_BACK_COLOR);
            XPropertySet term = termProperties(text, string, cell.term());
            return new OfficeHit(cell.term(), OfficePlace.cell(cell.sheetIndex(), cell.sheetName(), address.Row,
                    address.Column), string, back, intOf(term, CHAR_COLOR), floatOf(term, CHAR_WEIGHT),
                    intOf(term, CHAR_UNDERLINE));
        }
        SlideHit slide = (SlideHit) hit;
        XSearchable searchable = UnoRuntime.queryInterface(XSearchable.class, slide.page());
        XIndexAccess found = searchable.findAll(descriptor(searchable, slide.term(), true));
        XTextRange first = found == null || found.getCount() == 0 ? null
                : UnoRuntime.queryInterface(XTextRange.class, found.getByIndex(0));
        XPropertySet properties = first == null ? null : UnoRuntime.queryInterface(XPropertySet.class, first);
        return new OfficeHit(slide.term(), OfficePlace.slide(slide.slide()), first == null ? "" : first.getString(), //$NON-NLS-1$
                -1, intOf(properties, CHAR_COLOR), floatOf(properties, CHAR_WEIGHT), intOf(properties, CHAR_UNDERLINE));
    }

    /** The properties of the first occurrence of {@code term} in {@code text}, or {@code null}. */
    private static XPropertySet termProperties(XText text, String string, String term) {
        List<Integer> offsets = OfficeHighlightRules.occurrences(string, term);
        if (text == null || offsets.isEmpty()) {
            return null;
        }
        XTextCursor cursor = text.createTextCursor();
        select(cursor, text, offsets.get(0), term.length());
        return UnoRuntime.queryInterface(XPropertySet.class, cursor);
    }

    private static String termOf(Object hit) {
        if (hit instanceof TextHit text) {
            return text.term();
        }
        if (hit instanceof CellHit cell) {
            return cell.term();
        }
        return hit instanceof SlideHit slide ? slide.term() : null;
    }

    private static int intOf(XPropertySet properties, String name) {
        if (properties == null) {
            return -1;
        }
        try {
            Object value = properties.getPropertyValue(name);
            return AnyConverter.isVoid(value) ? -1 : AnyConverter.toInt(value);
        } catch (Exception e) {
            return -1;
        }
    }

    private static float floatOf(XPropertySet properties, String name) {
        if (properties == null) {
            return Float.NaN;
        }
        try {
            Object value = properties.getPropertyValue(name);
            return AnyConverter.isVoid(value) ? Float.NaN : AnyConverter.toFloat(value);
        } catch (Exception e) {
            return Float.NaN;
        }
    }

    // ------------------------------------------------------------------

    /**
     * Leaves {@code model} unmodified: the highlight changes a writable copy,
     * and a modified document asks to be saved when the next one replaces it
     * in the frame (the suspension of its controller).
     */
    static void unmodified(XModel model) {
        if (model == null) {
            return;
        }
        try {
            XModifiable modifiable = UnoRuntime.queryInterface(XModifiable.class, model);
            if (modifiable != null && modifiable.isModified()) {
                modifiable.setModified(false);
            }
        } catch (Exception e) {
            LOGGER.debug("The office document could not be marked unmodified: {}", e.toString()); //$NON-NLS-1$
        }
    }
}

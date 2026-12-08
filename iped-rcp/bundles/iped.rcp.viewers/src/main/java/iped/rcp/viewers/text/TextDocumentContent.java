package iped.rcp.viewers.text;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.swt.custom.StyledTextContent;
import org.eclipse.swt.custom.TextChangeListener;
import org.eclipse.swt.custom.TextChangedEvent;
import org.eclipse.swt.custom.TextChangingEvent;

/**
 * Read-only {@link StyledTextContent} over a {@link TextDocument} (task T129):
 * the SWT text widget reads the lines it draws from the temporary file of the
 * document instead of holding the whole text in memory, so a text of hundreds
 * of megabytes scrolls without the 2,000,000-character cut of the bridged
 * viewer (research R17, spike S4).
 *
 * <p>
 * The content shows one {@link TextDocument.State} of a document that may
 * still be growing: {@link #update} moves it to a newer state on the UI
 * thread, telling the widget that the characters appended since were inserted
 * at the end, as the legacy viewer inserted the rows of each block while the
 * parse went on ({@code TextParser.java:344-372}). Nothing else ever changes:
 * edits are ignored.
 *
 * <p>
 * The line delimiters are the {@code '\n'} of the text (with a {@code '\r'}
 * before it) and the breaks the document adds; {@link #getLine} gives the text
 * as the viewers show it ({@link TextDocument#line}).
 */
public final class TextDocumentContent implements StyledTextContent {

    private final TextDocument document;
    /** UI thread: the state the widget was told about. */
    private TextDocument.State state;
    /** UI thread. */
    private final List<TextChangeListener> listeners = new ArrayList<>();

    /** A content showing the latest state of {@code document}. */
    public TextDocumentContent(TextDocument document) {
        this.document = document;
        this.state = document.state();
    }

    /** The document this content shows. */
    public TextDocument document() {
        return document;
    }

    /** The state of the document this content shows. UI thread. */
    public TextDocument.State state() {
        return state;
    }

    /**
     * Shows {@code newer}, a later state of the document: the text appended
     * since the state shown is announced to the widget as inserted at the end
     * (no change for a state that is not newer). UI thread.
     *
     * @return whether the text grew
     */
    public boolean update(TextDocument.State newer) {
        TextDocument.State older = state;
        if (newer.version() <= older.version()) {
            return false;
        }
        int start = older.charCount();
        int added = newer.charCount() - start;
        if (added <= 0) {
            // only the end of the parse: no character more
            state = newer;
            return false;
        }
        TextChangingEvent changing = new TextChangingEvent(this);
        changing.start = start;
        // the inserted characters stay in the file: the widget reads them by line
        changing.newText = ""; //$NON-NLS-1$
        changing.newCharCount = added;
        changing.newLineCount = newer.lineCount() - older.lineCount();
        changing.replaceCharCount = 0;
        changing.replaceLineCount = 0;
        List<TextChangeListener> notified = List.copyOf(listeners);
        for (TextChangeListener listener : notified) {
            listener.textChanging(changing);
        }
        state = newer;
        TextChangedEvent changed = new TextChangedEvent(this);
        for (TextChangeListener listener : notified) {
            listener.textChanged(changed);
        }
        return true;
    }

    @Override
    public void addTextChangeListener(TextChangeListener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("no listener"); //$NON-NLS-1$
        }
        listeners.add(listener);
    }

    @Override
    public void removeTextChangeListener(TextChangeListener listener) {
        listeners.remove(listener);
    }

    @Override
    public int getCharCount() {
        return state.charCount();
    }

    @Override
    public String getLine(int lineIndex) {
        return document.line(state, lineIndex);
    }

    @Override
    public int getLineAtOffset(int offset) {
        return state.lineAtOffset(offset);
    }

    @Override
    public int getLineCount() {
        return state.lineCount();
    }

    @Override
    public String getLineDelimiter() {
        return "\n"; //$NON-NLS-1$
    }

    @Override
    public int getOffsetAtLine(int lineIndex) {
        return state.lineStart(lineIndex);
    }

    @Override
    public String getTextRange(int start, int length) {
        if (start < 0 || length < 0 || start + length > state.charCount()) {
            throw new IndexOutOfBoundsException(start + "+" + length + " of " + state.charCount()); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return document.text(start, length);
    }

    @Override
    public void replaceTextRange(int start, int replaceLength, String text) {
        // read-only content
    }

    @Override
    public void setText(String text) {
        // read-only content
    }
}

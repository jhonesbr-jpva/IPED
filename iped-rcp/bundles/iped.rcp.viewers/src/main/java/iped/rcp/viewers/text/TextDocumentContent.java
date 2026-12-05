package iped.rcp.viewers.text;

import org.eclipse.swt.custom.StyledTextContent;
import org.eclipse.swt.custom.TextChangeListener;

/**
 * Read-only {@link StyledTextContent} over a {@link TextDocument} (task T129):
 * the SWT text widget reads the lines it draws from the temporary file of the
 * document instead of holding the whole text in memory, so a text of hundreds
 * of megabytes scrolls without the 2,000,000-character cut of the bridged
 * viewer (research R17, spike S4). The content never changes: edits are
 * ignored and no change event is ever sent.
 *
 * <p>
 * The line delimiters are the {@code '\n'} of the text (with a {@code '\r'}
 * before it) and the breaks the document adds; {@link #getLine} gives the text
 * as the viewers show it ({@link TextDocument#line}).
 */
public final class TextDocumentContent implements StyledTextContent {

    private final TextDocument document;

    public TextDocumentContent(TextDocument document) {
        this.document = document;
    }

    /** The document this content shows. */
    public TextDocument document() {
        return document;
    }

    @Override
    public void addTextChangeListener(TextChangeListener listener) {
        // the content never changes
    }

    @Override
    public void removeTextChangeListener(TextChangeListener listener) {
        // the content never changes
    }

    @Override
    public int getCharCount() {
        return document.charCount();
    }

    @Override
    public String getLine(int lineIndex) {
        return document.line(lineIndex);
    }

    @Override
    public int getLineAtOffset(int offset) {
        return document.lineAtOffset(offset);
    }

    @Override
    public int getLineCount() {
        return document.lineCount();
    }

    @Override
    public String getLineDelimiter() {
        return "\n"; //$NON-NLS-1$
    }

    @Override
    public int getOffsetAtLine(int lineIndex) {
        return document.lineStart(lineIndex);
    }

    @Override
    public String getTextRange(int start, int length) {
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

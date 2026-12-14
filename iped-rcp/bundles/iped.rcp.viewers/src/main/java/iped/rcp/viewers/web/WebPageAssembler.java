package iped.rcp.viewers.web;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

import iped.io.IStreamSource;
import iped.io.SeekableInputStream;
import iped.rcp.viewers.web.ContentServer.Content;

/**
 * Puts the head injection of the application ({@link BrowserShims}) into an
 * HTML document of the evidence, as it streams to the web engine (task T128;
 * research R15.5): the document is never parsed, rewritten or copied, only
 * split at one byte offset, and the injection goes in between.
 *
 * <p>
 * The offset, in the first bytes of the document:
 * <ul>
 * <li>never before a byte order mark, the leading comments, an XML declaration
 * or the {@code <!DOCTYPE>} (a script before the doctype would put the page in
 * quirks mode);</li>
 * <li>right after the {@code <meta charset>} (or
 * {@code <meta http-equiv="Content-Type" content="...charset=...">}) that the
 * HTML prescan finds in the first 1024 bytes, which then stays in them;</li>
 * <li>else right after the {@code <head>} start tag, else right after the
 * {@code <html>} start tag (both looked for in the first 64 KiB), else right
 * after the doctype or at the start: the parser makes the head of the
 * injected elements.</li>
 * </ul>
 *
 * <p>
 * The page goes with an explicit charset in its media type (research R15.2):
 * the one of a byte order mark; else the one of the {@code <meta>} the prescan
 * finds (a {@code utf-16} label there means UTF-8, as for the HTML
 * prescan); else, for a document that declares none, UTF-8 when its first MiB
 * is valid UTF-8 and {@code windows-1252} otherwise (divergence DV-123 of the
 * inventory: the JavaFX engine of the legacy viewer decoded an undeclared
 * document as Latin-1). A UTF-16 document (byte order mark, or a first
 * {@code <} in UTF-16) is decoded and re-encoded in UTF-8 in memory before the
 * injection; every other document keeps its bytes and is read from its source
 * on each request, by ranges ({@link Content#open()} seeks into a stream of
 * the engine), with the injection, which is ASCII, in between: the bytes of
 * an ASCII-compatible charset around a {@code >} or a byte order mark never
 * split a character.
 *
 * <p>
 * Stateless; any thread (the viewers assemble in their load jobs, never on the
 * UI thread).
 */
public final class WebPageAssembler {

    /** Bytes the HTML prescan looks at for the {@code <meta>} of the charset. */
    static final int META_SCAN = 1024;

    /** Bytes searched for the doctype, the {@code <head>} and the {@code <html>} start tags. */
    static final int STRUCTURE_SCAN = 64 * 1024;

    /** Bytes of an undeclared document checked as UTF-8. */
    static final int UTF8_SAMPLE = 1024 * 1024;

    /** Charset of an undeclared document that is not valid UTF-8. */
    static final Charset WINDOWS_1252 = Charset.forName("windows-1252"); //$NON-NLS-1$

    private static final String TEXT_HTML = "text/html; charset="; //$NON-NLS-1$

    private WebPageAssembler() {
    }

    /**
     * The page of {@code source}, an HTML document of the evidence, with
     * {@code injection} in its head: a body for
     * {@link ContentServer#publishDocument}, whose media type names the
     * charset. Reads the first bytes of the source to place the injection (the
     * whole document when it is UTF-16); the rest is read on each request.
     *
     * @param injection ASCII text (the head injection of {@link BrowserShims})
     * @throws IOException when the source cannot be read
     */
    public static Content assemble(IStreamSource source, String injection) throws IOException {
        byte[] bytes = ascii(injection);
        long size;
        byte[] head;
        try (SeekableInputStream in = source.getSeekableInputStream()) {
            size = in.size();
            head = readUpTo(in, (int) Math.min(size, UTF8_SAMPLE));
        }
        boolean complete = head.length >= size;
        Encoding encoding = detect(head, complete);
        if (encoding.utf16() != null) {
            byte[] all;
            try (SeekableInputStream in = source.getSeekableInputStream()) {
                all = in.readAllBytes();
            }
            return Content.ofBytes(splice(recodeToUtf8(all, encoding.utf16()), bytes), TEXT_HTML + "UTF-8"); //$NON-NLS-1$
        }
        int offset = insertionOffset(head, head.length);
        return new SplicedContent(source, offset, bytes, TEXT_HTML + encoding.label());
    }

    /**
     * The page of {@code html}, an HTML document held in memory (a page the
     * application generates, such as an e-mail), with {@code injection} in its
     * head, under the rules of {@link #assemble(IStreamSource, String)}.
     */
    public static Content assemble(byte[] html, String injection) {
        byte[] bytes = ascii(injection);
        Encoding encoding = detect(html.length <= UTF8_SAMPLE ? html : Arrays.copyOf(html, UTF8_SAMPLE),
                html.length <= UTF8_SAMPLE);
        if (encoding.utf16() != null) {
            return Content.ofBytes(splice(recodeToUtf8(html, encoding.utf16()), bytes), TEXT_HTML + "UTF-8"); //$NON-NLS-1$
        }
        return Content.ofBytes(splice(html, bytes), TEXT_HTML + encoding.label());
    }

    /**
     * {@code html} with {@code injection} in its head, at the offset of the
     * rules above: for a page the application shows with
     * {@code Browser.setText} (no charset to declare: the engine gets text).
     */
    public static String inject(String html, String injection) {
        byte[] utf8 = html.getBytes(StandardCharsets.UTF_8);
        int offset = insertionOffset(utf8, utf8.length);
        String before = new String(utf8, 0, offset, StandardCharsets.UTF_8);
        return before + injection + html.substring(before.length());
    }

    // ------------------------------------------------------------------
    // charset

    /** The charset of a page: a label for the media type, or a UTF-16 charset to recode from. */
    record Encoding(String label, Charset utf16) {
    }

    /**
     * The charset of the document whose first bytes are {@code head}
     * ({@code complete} when they are the whole document).
     */
    static Encoding detect(byte[] head, boolean complete) {
        int n = head.length;
        if (n >= 3 && (head[0] & 0xff) == 0xEF && (head[1] & 0xff) == 0xBB && (head[2] & 0xff) == 0xBF) {
            return new Encoding("UTF-8", null); //$NON-NLS-1$
        }
        if (n >= 2 && (head[0] & 0xff) == 0xFE && (head[1] & 0xff) == 0xFF) {
            return new Encoding("UTF-8", StandardCharsets.UTF_16BE); //$NON-NLS-1$
        }
        if (n >= 2 && (head[0] & 0xff) == 0xFF && (head[1] & 0xff) == 0xFE) {
            return new Encoding("UTF-8", StandardCharsets.UTF_16LE); //$NON-NLS-1$
        }
        if (n >= 4 && head[0] == '<' && head[1] == 0 && head[2] != 0 && head[3] == 0) {
            return new Encoding("UTF-8", StandardCharsets.UTF_16LE); //$NON-NLS-1$
        }
        if (n >= 4 && head[0] == 0 && head[1] == '<' && head[2] == 0 && head[3] != 0) {
            return new Encoding("UTF-8", StandardCharsets.UTF_16BE); //$NON-NLS-1$
        }
        Meta meta = prescan(head, Math.min(n, META_SCAN));
        if (meta != null) {
            String label = supportedLabel(meta.label());
            if (label != null) {
                return new Encoding(label, null);
            }
        }
        return new Encoding(isUtf8(head, complete) ? "UTF-8" : WINDOWS_1252.name(), null); //$NON-NLS-1$
    }

    /**
     * The label of a {@code <meta>} as the media type gives it: {@code UTF-8}
     * for a UTF-16 label (HTML prescan), {@code windows-1252} for
     * {@code x-user-defined} (no Java charset), the label itself when it is a
     * plain token whose charset Java knows, else {@code null} (undeclared).
     */
    static String supportedLabel(String label) {
        if (label == null) {
            return null;
        }
        String trimmed = label.trim();
        if (trimmed.isEmpty() || !trimmed.matches("[A-Za-z0-9._:\\-]{1,40}")) { //$NON-NLS-1$
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("utf-16") || lower.equals("utf16")) { //$NON-NLS-1$ //$NON-NLS-2$
            return "UTF-8"; //$NON-NLS-1$
        }
        if (lower.equals("x-user-defined")) { //$NON-NLS-1$
            return WINDOWS_1252.name();
        }
        try {
            return Charset.isSupported(trimmed) ? trimmed : null;
        } catch (IllegalCharsetNameException e) {
            return null;
        }
    }

    /**
     * Whether {@code bytes} are valid UTF-8; a multi-byte sequence cut by the
     * end of a sample that is not the whole document does not count against.
     */
    static boolean isUtf8(byte[] bytes, boolean complete) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        int length = bytes.length;
        if (!complete) {
            // drop a sequence the sample end may have cut (at most 3 bytes of a 4-byte one)
            int back = 0;
            while (back < 3 && length - back - 1 >= 0 && (bytes[length - back - 1] & 0xC0) == 0x80) {
                back++;
            }
            if (length - back - 1 >= 0 && (bytes[length - back - 1] & 0xC0) == 0xC0) {
                length = length - back - 1;
            }
        }
        try {
            decoder.decode(ByteBuffer.wrap(bytes, 0, length));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    /** A UTF-16 document (with or without its byte order mark) in UTF-8, without a byte order mark. */
    static byte[] recodeToUtf8(byte[] document, Charset utf16) {
        int skip = 0;
        if (document.length >= 2) {
            int b0 = document[0] & 0xff;
            int b1 = document[1] & 0xff;
            if ((b0 == 0xFE && b1 == 0xFF) || (b0 == 0xFF && b1 == 0xFE)) {
                skip = 2;
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(document.length);
        try (Reader in = new InputStreamReader(new ByteArrayInputStream(document, skip, document.length - skip),
                utf16); Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            in.transferTo(writer);
        } catch (IOException e) {
            // in-memory streams: cannot happen
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // offset

    /** A {@code <meta>} of the charset: the offset after its {@code >} and its label. */
    record Meta(int end, String label) {
    }

    /**
     * The offset of the injection in a document whose first {@code n} bytes
     * are {@code b}: see the class comment.
     */
    static int insertionOffset(byte[] b, int n) {
        int limit = Math.min(n, STRUCTURE_SCAN);
        int start = 0;
        if (limit >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF) {
            start = 3;
        }
        // leading whitespace, comments, XML declaration and doctype: the injection never goes before them
        int pos = start;
        int afterPrologue = start;
        for (;;) {
            while (pos < limit && isSpace(b[pos])) {
                pos++;
            }
            if (startsWith(b, pos, limit, "<!--")) { //$NON-NLS-1$
                int close = indexOf(b, pos + 4, limit, "-->"); //$NON-NLS-1$
                if (close < 0) {
                    break;
                }
                pos = close + 3;
            } else if (startsWith(b, pos, limit, "<?") || startsWithIgnoreCase(b, pos, limit, "<!doctype")) { //$NON-NLS-1$ //$NON-NLS-2$
                int close = tagEnd(b, pos + 2, limit);
                if (close < 0) {
                    break;
                }
                pos = close;
            } else {
                break;
            }
            afterPrologue = pos;
        }
        Meta meta = prescan(b, Math.min(n, META_SCAN));
        if (meta != null && supportedLabel(meta.label()) != null) {
            return Math.max(meta.end(), afterPrologue);
        }
        int head = startTagEnd(b, afterPrologue, limit, "head"); //$NON-NLS-1$
        if (head >= 0) {
            return head;
        }
        int html = startTagEnd(b, afterPrologue, limit, "html"); //$NON-NLS-1$
        if (html >= 0) {
            return html;
        }
        return afterPrologue;
    }

    /**
     * The {@code <meta>} of the charset among the first {@code limit} bytes of
     * {@code b}, as the HTML prescan finds it (comments and other tags
     * skipped), or {@code null}. A tag that starts in those bytes may end after
     * them.
     */
    static Meta prescan(byte[] b, int limit) {
        int i = 0;
        while (i < limit) {
            if (b[i] != '<') {
                i++;
                continue;
            }
            if (startsWith(b, i, b.length, "<!--")) { //$NON-NLS-1$
                int close = indexOf(b, i + 4, b.length, "-->"); //$NON-NLS-1$
                if (close < 0) {
                    return null;
                }
                i = close + 3;
                continue;
            }
            if (startsWithIgnoreCase(b, i, b.length, "<meta") && i + 5 < b.length //$NON-NLS-1$
                    && (isSpace(b[i + 5]) || b[i + 5] == '/')) {
                Meta meta = meta(b, i + 5);
                if (meta == null) {
                    return null;
                }
                if (meta.label() != null) {
                    return meta;
                }
                i = meta.end();
                continue;
            }
            int close = tagEnd(b, i + 1, b.length);
            if (close < 0) {
                return null;
            }
            i = close;
        }
        return null;
    }

    /**
     * The attributes of a {@code <meta>} from {@code from} (after the tag
     * name): the offset after its {@code >} and the charset it declares
     * ({@code null} label when it declares none), or {@code null} when the tag
     * does not end.
     */
    private static Meta meta(byte[] b, int from) {
        String charset = null;
        String content = null;
        boolean contentType = false;
        int i = from;
        while (i < b.length) {
            while (i < b.length && (isSpace(b[i]) || b[i] == '/')) {
                i++;
            }
            if (i >= b.length) {
                return null;
            }
            if (b[i] == '>') {
                i++;
                break;
            }
            int nameStart = i;
            while (i < b.length && b[i] != '=' && b[i] != '>' && !isSpace(b[i]) && b[i] != '/') {
                i++;
            }
            String name = new String(b, nameStart, i - nameStart, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
            while (i < b.length && isSpace(b[i])) {
                i++;
            }
            String value = ""; //$NON-NLS-1$
            if (i < b.length && b[i] == '=') {
                i++;
                while (i < b.length && isSpace(b[i])) {
                    i++;
                }
                if (i >= b.length) {
                    return null;
                }
                if (b[i] == '"' || b[i] == '\'') {
                    byte quote = b[i];
                    int valueStart = ++i;
                    while (i < b.length && b[i] != quote) {
                        i++;
                    }
                    if (i >= b.length) {
                        return null;
                    }
                    value = new String(b, valueStart, i - valueStart, StandardCharsets.ISO_8859_1);
                    i++;
                } else {
                    int valueStart = i;
                    while (i < b.length && b[i] != '>' && !isSpace(b[i])) {
                        i++;
                    }
                    value = new String(b, valueStart, i - valueStart, StandardCharsets.ISO_8859_1);
                }
            }
            switch (name) {
                case "charset": //$NON-NLS-1$
                    if (charset == null) {
                        charset = value.trim();
                    }
                    break;
                case "http-equiv": //$NON-NLS-1$
                    contentType |= value.trim().equalsIgnoreCase("content-type"); //$NON-NLS-1$
                    break;
                case "content": //$NON-NLS-1$
                    if (content == null) {
                        content = value;
                    }
                    break;
                default:
                    break;
            }
        }
        String label = charset;
        if (label == null && contentType && content != null) {
            label = charsetOfContent(content);
        }
        return new Meta(i, label == null || label.isEmpty() ? null : label);
    }

    /** The charset of a {@code content} attribute ({@code text/html; charset=...}), or {@code null}. */
    static String charsetOfContent(String content) {
        String lower = content.toLowerCase(Locale.ROOT);
        int at = lower.indexOf("charset"); //$NON-NLS-1$
        while (at >= 0) {
            int i = at + 7;
            while (i < content.length() && Character.isWhitespace(content.charAt(i))) {
                i++;
            }
            if (i < content.length() && content.charAt(i) == '=') {
                i++;
                while (i < content.length() && Character.isWhitespace(content.charAt(i))) {
                    i++;
                }
                if (i >= content.length()) {
                    return null;
                }
                char first = content.charAt(i);
                if (first == '"' || first == '\'') {
                    int close = content.indexOf(first, i + 1);
                    return close < 0 ? null : content.substring(i + 1, close);
                }
                int end = i;
                while (end < content.length() && !Character.isWhitespace(content.charAt(end))
                        && content.charAt(end) != ';') {
                    end++;
                }
                return end > i ? content.substring(i, end) : null;
            }
            at = lower.indexOf("charset", at + 7); //$NON-NLS-1$
        }
        return null;
    }

    /**
     * The offset after the {@code >} of the first start tag {@code name}
     * (ASCII letters, any case) at or after {@code from} and before
     * {@code limit}, comments skipped, or -1.
     */
    static int startTagEnd(byte[] b, int from, int limit, String name) {
        int i = from;
        while (i < limit) {
            if (b[i] != '<') {
                i++;
                continue;
            }
            if (startsWith(b, i, limit, "<!--")) { //$NON-NLS-1$
                int close = indexOf(b, i + 4, limit, "-->"); //$NON-NLS-1$
                if (close < 0) {
                    return -1;
                }
                i = close + 3;
                continue;
            }
            int after = i + 1 + name.length();
            if (startsWithIgnoreCase(b, i + 1, limit, name) && after < limit
                    && (isSpace(b[after]) || b[after] == '>' || b[after] == '/')) {
                return tagEnd(b, after, limit);
            }
            i++;
        }
        return -1;
    }

    /**
     * The offset after the {@code >} that ends the tag whose attributes start
     * at {@code from}, skipping quoted values, or -1 before {@code limit}.
     */
    static int tagEnd(byte[] b, int from, int limit) {
        byte quote = 0;
        for (int i = from; i < limit; i++) {
            byte c = b[i];
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return i + 1;
            }
        }
        return -1;
    }

    private static boolean isSpace(byte c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private static boolean startsWith(byte[] b, int at, int limit, String ascii) {
        if (at < 0 || at + ascii.length() > limit) {
            return false;
        }
        for (int k = 0; k < ascii.length(); k++) {
            if (b[at + k] != ascii.charAt(k)) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsWithIgnoreCase(byte[] b, int at, int limit, String ascii) {
        if (at < 0 || at + ascii.length() > limit) {
            return false;
        }
        for (int k = 0; k < ascii.length(); k++) {
            int c = b[at + k];
            if (c >= 'A' && c <= 'Z') {
                c += 'a' - 'A';
            }
            if (c != Character.toLowerCase(ascii.charAt(k))) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(byte[] b, int from, int limit, String ascii) {
        for (int i = Math.max(0, from); i + ascii.length() <= limit; i++) {
            if (startsWith(b, i, limit, ascii)) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------
    // bytes

    private static byte[] ascii(String injection) {
        for (int i = 0; i < injection.length(); i++) {
            if (injection.charAt(i) > 0x7f) {
                throw new IllegalArgumentException("The head injection must be ASCII (index " + i + ')'); //$NON-NLS-1$
            }
        }
        return injection.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] splice(byte[] document, byte[] injection) {
        int offset = insertionOffset(document, document.length);
        byte[] page = new byte[document.length + injection.length];
        System.arraycopy(document, 0, page, 0, offset);
        System.arraycopy(injection, 0, page, offset, injection.length);
        System.arraycopy(document, offset, page, offset + injection.length, document.length - offset);
        return page;
    }

    private static byte[] readUpTo(InputStream in, int max) throws IOException {
        byte[] buffer = new byte[max];
        int filled = 0;
        while (filled < max) {
            int read = in.read(buffer, filled, max - filled);
            if (read < 0) {
                break;
            }
            filled += read;
        }
        return filled == max ? buffer : Arrays.copyOf(buffer, filled);
    }

    /**
     * A page read from its source on each request: the bytes before the
     * offset, the injection, then the rest of the source.
     */
    private static final class SplicedContent implements Content {

        private final IStreamSource source;
        private final long offset;
        private final byte[] injection;
        private final String mediaType;

        SplicedContent(IStreamSource source, long offset, byte[] injection, String mediaType) {
            this.source = source;
            this.offset = offset;
            this.injection = injection;
            this.mediaType = mediaType;
        }

        @Override
        public String mediaType() {
            return mediaType;
        }

        @Override
        public SeekableInputStream open() throws IOException {
            return new SplicedStream(source.getSeekableInputStream(), offset, injection);
        }
    }

    /** The bytes of a source with an injection at one offset, seekable. */
    static final class SplicedStream extends SeekableInputStream {

        private final SeekableInputStream base;
        private final long offset;
        private final byte[] injection;
        private final long size;
        private long position;
        private long basePosition = -1;

        SplicedStream(SeekableInputStream base, long offset, byte[] injection) throws IOException {
            this.base = base;
            this.injection = injection;
            long baseSize = base.size();
            this.offset = Math.min(offset, baseSize);
            this.size = baseSize + injection.length;
        }

        @Override
        public void seek(long pos) throws IOException {
            if (pos < 0 || pos > size) {
                throw new IOException("Position out of the page: " + pos); //$NON-NLS-1$
            }
            position = pos;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int read = read(one, 0, 1);
            return read < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (position >= size) {
                return -1;
            }
            int done = 0;
            while (done < len && position < size) {
                int read;
                if (position < offset) {
                    read = readBase(position, buffer, off + done, (int) Math.min(len - done, offset - position));
                } else if (position < offset + injection.length) {
                    int at = (int) (position - offset);
                    read = Math.min(len - done, injection.length - at);
                    System.arraycopy(injection, at, buffer, off + done, read);
                } else {
                    long baseAt = position - injection.length;
                    read = readBase(baseAt, buffer, off + done, (int) Math.min(len - done, size - position));
                }
                if (read <= 0) {
                    break;
                }
                done += read;
                position += read;
            }
            return done == 0 ? -1 : done;
        }

        private int readBase(long at, byte[] buffer, int off, int len) throws IOException {
            if (basePosition != at) {
                base.seek(at);
                basePosition = at;
            }
            int read = base.read(buffer, off, len);
            if (read > 0) {
                basePosition += read;
            } else {
                basePosition = -1;
            }
            return read;
        }

        @Override
        public int available() throws IOException {
            return (int) Math.min(Integer.MAX_VALUE, size - position);
        }

        @Override
        public void close() throws IOException {
            base.close();
        }
    }
}

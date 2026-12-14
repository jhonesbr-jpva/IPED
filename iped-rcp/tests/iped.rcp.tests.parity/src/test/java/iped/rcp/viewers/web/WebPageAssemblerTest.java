package iped.rcp.viewers.web;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import iped.io.IStreamSource;
import iped.io.SeekableInputStream;
import iped.rcp.viewers.web.ContentServer.Content;

/**
 * T128 (2/2; research R15.5) — the head injection of the web viewers goes into
 * an HTML document as it streams, headless:
 * <ul>
 * <li>right after the {@code <meta charset>} (or the {@code http-equiv}
 * form) that the HTML prescan finds in the first 1024 bytes, which stays in
 * them; else after {@code <head>}, else after {@code <html>}; never before a
 * byte order mark, the leading comments, an XML declaration or the
 * doctype;</li>
 * <li>the page names its charset: the byte order mark, the meta, else UTF-8
 * for a valid UTF-8 document and windows-1252 for any other (DV-123);</li>
 * <li>a UTF-16 document (with or without a byte order mark) is re-encoded in
 * UTF-8;</li>
 * <li>a document read from a source keeps its bytes: every request opens its
 * own stream of the source, reads it by ranges with the injection in between,
 * and closes it;</li>
 * <li>a page shown by {@code setText} gets the injection at the same
 * place.</li>
 * </ul>
 */
class WebPageAssemblerTest {

    private static final String INJECTION = "<script nonce=\"abcdefgh\">window.__x=1;</script>";

    @Test
    void theInjectionGoesRightAfterTheMetaCharset() {
        String doc = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>t</title></head><body>b</body></html>";
        assertEquals("<!DOCTYPE html><html><head><meta charset=\"utf-8\">" + INJECTION + "<title>t</title></head>"
                + "<body>b</body></html>", page(doc));
        String httpEquiv = "<html><head><title>t</title><META HTTP-EQUIV='Content-Type' CONTENT='text/html; charset=ISO-8859-1'>"
                + "</head><body>b</body></html>";
        assertEquals("<html><head><title>t</title><META HTTP-EQUIV='Content-Type' CONTENT='text/html; charset=ISO-8859-1'>"
                + INJECTION + "</head><body>b</body></html>", page(httpEquiv));
        assertEquals("text/html; charset=ISO-8859-1", WebPageAssembler.assemble(bytes(httpEquiv, StandardCharsets.ISO_8859_1),
                INJECTION).mediaType());
    }

    @Test
    void aMetaBeyondTheFirst1024BytesIsNotTheAnchor() {
        String padding = "<!--" + "x".repeat(1100) + "-->";
        String doc = "<!DOCTYPE html><html><head>" + padding + "<meta charset=\"utf-8\"></head><body>b</body></html>";
        assertEquals("<!DOCTYPE html><html><head>" + INJECTION + padding + "<meta charset=\"utf-8\"></head><body>b</body></html>",
                page(doc), "after <head>: the meta stays where the engine finds it");
        String commented = "<html><head><!-- <meta charset=\"koi8-r\"> --><title>t</title></head></html>";
        assertEquals("<html><head>" + INJECTION + "<!-- <meta charset=\"koi8-r\"> --><title>t</title></head></html>",
                page(commented), "a meta inside a comment is no meta");
    }

    @Test
    void neverBeforeTheDoctypeTheByteOrderMarkOrTheLeadingComments() {
        String doc = "  <!-- a comment -->\n<?xml version=\"1.0\"?>\n<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0//EN\" "
                + "\"http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd\"><p>text</p>";
        assertEquals(doc.substring(0, doc.indexOf("<p>")) + INJECTION + "<p>text</p>", page(doc),
                "no head and no html: right after the doctype");
        byte[] bom = { (byte) 0xEF, (byte) 0xBB, (byte) 0xBF };
        byte[] withBom = concat(bom, "<p>text</p>".getBytes(StandardCharsets.US_ASCII));
        byte[] spliced = read(WebPageAssembler.assemble(withBom, INJECTION));
        assertArrayEquals(concat(bom, (INJECTION + "<p>text</p>").getBytes(StandardCharsets.US_ASCII)), spliced);
        assertEquals(INJECTION + "<p>text</p>", page("<p>text</p>"), "a fragment: at the start");
    }

    @Test
    void afterTheHeadOrTheHtmlStartTag() {
        assertEquals("<html lang=\"pt\"><HEAD data-x='a>b'>" + INJECTION + "<title>t</title></HEAD></html>",
                page("<html lang=\"pt\"><HEAD data-x='a>b'><title>t</title></HEAD></html>"),
                "the quoted > of an attribute does not end the tag");
        assertEquals("<html>" + INJECTION + "<header>h</header><body>b</body></html>",
                page("<html><header>h</header><body>b</body></html>"), "<header> is not <head>");
        assertEquals("<!doctype html>" + INJECTION + "<body>b</body>", page("<!doctype html><body>b</body>"));
    }

    @Test
    void thePageNamesItsCharset() {
        assertEquals("utf-8", WebPageAssembler.detect(bytes("<meta charset=utf-8>x", StandardCharsets.UTF_8), true).label(),
                "the label of the document");
        assertEquals("windows-1251",
                WebPageAssembler.detect(bytes("<meta charset=\"windows-1251\">x", StandardCharsets.UTF_8), true).label());
        assertEquals("UTF-8", WebPageAssembler.detect(bytes("<meta charset=\"utf-16\">x", StandardCharsets.UTF_8), true)
                .label(), "a UTF-16 label in an ASCII-compatible document means UTF-8, as for the HTML prescan");
        assertEquals("UTF-8", WebPageAssembler.detect(bytes("<p>ação</p>", StandardCharsets.UTF_8), true).label(),
                "undeclared, valid UTF-8");
        assertEquals("windows-1252", WebPageAssembler
                .detect(bytes("<p>ação</p>", StandardCharsets.ISO_8859_1), true).label(),
                "undeclared, not UTF-8");
        assertEquals("windows-1252", WebPageAssembler
                .detect(bytes("<meta charset=\"no-such-charset\"><p>é</p>", StandardCharsets.ISO_8859_1), true).label(),
                "an unknown label is no declaration");
        assertEquals("utf-8", WebPageAssembler
                .detect(bytes("<meta http-equiv=\"Content-Type\" content=\"text/html;charset='utf-8'\">", StandardCharsets.UTF_8),
                        true)
                .label());

        // a sample cut inside a multi-byte sequence is still UTF-8
        byte[] utf8 = bytes("ç".repeat(10), StandardCharsets.UTF_8);
        assertTrue(WebPageAssembler.isUtf8(Arrays.copyOf(utf8, utf8.length - 1), false));
        assertFalse(WebPageAssembler.isUtf8(Arrays.copyOf(utf8, utf8.length - 1), true));
    }

    @Test
    void aUtf16DocumentIsReencodedInUtf8() {
        String doc = "<html><head><meta charset=\"utf-16\"><title>ação 中</title></head><body>é</body></html>";
        for (Charset charset : new Charset[] { StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE }) {
            byte[] bom = charset == StandardCharsets.UTF_16LE ? new byte[] { (byte) 0xFF, (byte) 0xFE }
                    : new byte[] { (byte) 0xFE, (byte) 0xFF };
            for (byte[] input : new byte[][] { concat(bom, doc.getBytes(charset)), doc.getBytes(charset) }) {
                Content content = WebPageAssembler.assemble(input, INJECTION);
                assertEquals("text/html; charset=UTF-8", content.mediaType(), charset.name());
                String page = new String(read(content), StandardCharsets.UTF_8);
                assertEquals("<html><head><meta charset=\"utf-16\">" + INJECTION
                        + "<title>ação 中</title></head><body>é</body></html>", page, charset.name());
            }
        }
    }

    @Test
    void aDocumentOfASourceStreamsWithItsOwnBytes() throws IOException {
        // 3 MiB of text in windows-1252 after a head with the meta
        StringBuilder text = new StringBuilder("<!DOCTYPE html><html><head><meta charset=\"windows-1252\"></head><body>");
        Random random = new Random(128);
        while (text.length() < 3 * 1024 * 1024) {
            text.append((char) ('a' + random.nextInt(26))).append(random.nextInt(10) == 0 ? "é " : "");
        }
        text.append("</body></html>");
        byte[] doc = text.toString().getBytes(StandardCharsets.ISO_8859_1);
        CountingSource source = new CountingSource(doc);
        Content content = WebPageAssembler.assemble(source, INJECTION);
        assertEquals("text/html; charset=windows-1252", content.mediaType());
        int opensBefore = source.opened.get();

        byte[] expected = read(WebPageAssembler.assemble(doc, INJECTION));
        int offset = text.indexOf("<body>") - "</head>".length();
        assertEquals(INJECTION, new String(expected, offset, INJECTION.length(), StandardCharsets.US_ASCII));
        assertArrayEquals(expected, read(content), "the whole page");
        try (SeekableInputStream in = content.open()) {
            assertEquals(doc.length + INJECTION.length(), in.size());
            for (int i = 0; i < 200; i++) {
                long at = random.nextInt(expected.length);
                int length = Math.min(random.nextInt(70_000), (int) (expected.length - at));
                in.seek(at);
                byte[] range = in.readNBytes(length);
                assertArrayEquals(Arrays.copyOfRange(expected, (int) at, (int) at + length), range, "range at " + at);
            }
            in.seek(expected.length);
            assertEquals(-1, in.read());
        }
        assertEquals(opensBefore + 2, source.opened.get(), "every request opens its own stream of the source");
        assertEquals(0, source.open.get(), "and closes it");
    }

    @Test
    void aPageShownByTextGetsTheInjectionAtTheSamePlace() {
        assertEquals("<html><head><meta charset=\"utf-8\">" + INJECTION + "<title>ç</title></head></html>",
                WebPageAssembler.inject("<html><head><meta charset=\"utf-8\"><title>ç</title></head></html>", INJECTION));
        assertEquals("﻿" + INJECTION + "<p>é</p>", WebPageAssembler.inject("﻿<p>é</p>", INJECTION));
    }

    @Test
    void theInjectionMustBeAscii() {
        assertThrows(IllegalArgumentException.class, () -> WebPageAssembler.assemble(new byte[0], "<p>é</p>"));
        assertEquals(INJECTION, new String(read(WebPageAssembler.assemble(new byte[0], INJECTION)), StandardCharsets.US_ASCII),
                "an empty document gets the injection alone");
    }

    @Test
    void theContentOfAMetaNamesItsCharset() {
        assertEquals("utf-8", WebPageAssembler.charsetOfContent("text/html; charset=utf-8"));
        assertEquals("ISO-8859-1", WebPageAssembler.charsetOfContent("text/html;charset = \"ISO-8859-1\""));
        assertNull(WebPageAssembler.charsetOfContent("text/html"));
        assertNull(WebPageAssembler.charsetOfContent("text/html; charset="));
    }

    // ------------------------------------------------------------------

    private static String page(String ascii) {
        return new String(read(WebPageAssembler.assemble(bytes(ascii, StandardCharsets.ISO_8859_1), INJECTION)),
                StandardCharsets.ISO_8859_1);
    }

    private static byte[] bytes(String text, Charset charset) {
        return text.getBytes(charset);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] result = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, result, a.length, b.length);
        return result;
    }

    private static byte[] read(Content content) {
        try (SeekableInputStream in = content.open()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** A source over bytes that counts the streams it opened and the ones still open. */
    private static final class CountingSource implements IStreamSource {

        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger open = new AtomicInteger();
        private final byte[] bytes;

        CountingSource(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public SeekableInputStream getSeekableInputStream() {
            opened.incrementAndGet();
            open.incrementAndGet();
            return new SeekableInputStream() {
                private int position;
                private boolean closed;

                @Override
                public void seek(long pos) {
                    position = (int) pos;
                }

                @Override
                public long position() {
                    return position;
                }

                @Override
                public long size() {
                    return bytes.length;
                }

                @Override
                public int read() {
                    return position < bytes.length ? bytes[position++] & 0xff : -1;
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    if (position >= bytes.length) {
                        return -1;
                    }
                    int n = Math.min(len, bytes.length - position);
                    System.arraycopy(bytes, position, b, off, n);
                    position += n;
                    return n;
                }

                @Override
                public void close() {
                    if (!closed) {
                        closed = true;
                        open.decrementAndGet();
                    }
                }
            };
        }

        @Override
        public SeekableByteChannel getSeekableByteChannel() {
            throw new UnsupportedOperationException();
        }

        @Override
        public File getTempFile() {
            throw new UnsupportedOperationException();
        }
    }
}

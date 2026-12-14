package iped.rcp.viewers.mail;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.SequenceInputStream;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.text.Collator;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

import org.apache.james.mime4j.MimeException;
import org.apache.james.mime4j.codec.DecodeMonitor;
import org.apache.james.mime4j.codec.DecoderUtil;
import org.apache.james.mime4j.dom.address.Address;
import org.apache.james.mime4j.dom.address.AddressList;
import org.apache.james.mime4j.dom.address.Mailbox;
import org.apache.james.mime4j.dom.address.MailboxList;
import org.apache.james.mime4j.dom.field.AddressListField;
import org.apache.james.mime4j.dom.field.ContentDispositionField;
import org.apache.james.mime4j.dom.field.ContentIdField;
import org.apache.james.mime4j.dom.field.ContentTypeField;
import org.apache.james.mime4j.dom.field.DateTimeField;
import org.apache.james.mime4j.dom.field.MailboxListField;
import org.apache.james.mime4j.dom.field.ParsedField;
import org.apache.james.mime4j.dom.field.UnstructuredField;
import org.apache.james.mime4j.field.LenientFieldParser;
import org.apache.james.mime4j.parser.ContentHandler;
import org.apache.james.mime4j.parser.MimeStreamParser;
import org.apache.james.mime4j.stream.BodyDescriptor;
import org.apache.james.mime4j.stream.Field;
import org.apache.james.mime4j.stream.MimeConfig;
import org.apache.james.mime4j.util.CharsetUtil;
import org.apache.poi.util.ReplacingInputStream;
import org.apache.tika.Tika;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Message;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemReader;
import iped.io.IStreamSource;
import iped.parsers.mail.RFC822Parser;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.utils.IOUtil;
import iped.utils.SimpleHTMLEncoder;
import iped.utils.StringUtil;
import iped.viewers.util.LuceneSimpleHTMLEncoder;

/**
 * The page of an e-mail ({@code message/rfc822}, {@code message/x-emlx}) for
 * the SWT e-mail viewer (task T135, inventory VW-18 and VW-33; FR-031): a port
 * of the generator of the legacy {@code iped.viewers.EmailViewer} — its
 * {@code loadFile} parse ({@code EmailViewer.java:116-157}) and its
 * {@code MailContentHandler} ({@code EmailViewer.java:211-803}) — without
 * changing its logic: the same mime4j configuration and parse, the header
 * block (subject, from, to, cc, bcc, date, the attachments; the partial
 * attachments of a {@code .emlx} found through {@code LINKED_ITEMS},
 * {@code :299-348}), the bodies of the alternative parts, the inline
 * {@code cid:} images, the image and text attachments appended at the end,
 * the UTF-8 look-ahead of the bodies labeled as single-byte western charsets
 * ({@code :392-418}, upstream #2908/#2916), the line endings of Outlook for
 * Mac ({@code :141-145}) and the page written in UTF-8. The legacy files are
 * in the ledger of research R4.
 *
 * <p>
 * What differs, and why:
 * <ul>
 * <li>the parts the page shows (the inline {@code cid:} images and the
 * appended images) point to the URL the {@link PartLinker} gives for their
 * index — the {@code att/} routes of the local delivery of task T128 (user
 * decision DS-04 (a)) — instead of the {@code file:} URI of a temporary file;
 * an inline part of a partial {@code .emlx} that was found in the case is
 * served from that item, where the legacy viewer asked the item for a
 * temporary file;</li>
 * <li>the temporary files go to {@code tempDir} (the temporary folder of the
 * engine, task T156) and are deleted by {@link GeneratedMail#release()},
 * where the legacy viewer deleted them on its next load;</li>
 * <li>the items of the {@code LINKED_ITEMS} query come from an
 * {@link ItemLookup} (the legacy {@code AttachmentSearcher.getItems});</li>
 * <li>failures go to the log instead of the standard error, and the parse
 * stops with a {@link CancellationException} when {@code canceled} says so;
 * content that is not a case item has no partial attachments (the legacy
 * viewer cast it to an item).</li>
 * </ul>
 * No widget, no Eclipse type: the parity harness runs it in a plain JVM, side
 * by side with the legacy generator (golden HTML).
 */
public final class EmailHtmlGenerator {

    private static final Logger LOGGER = LoggerFactory.getLogger(EmailHtmlGenerator.class);

    /** Catalog of the legacy texts of the viewers ({@code iped.viewers.localization.Messages}). */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    private static final String charsetWindows1252 = "windows-1252"; //$NON-NLS-1$
    private static final String charsetUSAscII = "us-ascii"; //$NON-NLS-1$
    private static final String charsetUTF8 = "UTF-8"; //$NON-NLS-1$
    private static final int UTF8_LOOKAHEAD = 1 << 20;

    private static final Collator collator = getCollator();

    /** The items of a Lucene query of the open case (legacy {@code AttachmentSearcher.getItems}). */
    @FunctionalInterface
    public interface ItemLookup {
        List<IItem> getItems(String luceneQuery);
    }

    /** The URL the page gives to the part (attachment) of index {@code index}. */
    @FunctionalInterface
    public interface PartLinker {
        String url(int index);
    }

    private final IStreamSource content;
    private final ItemLookup attachSearcher;
    private final PartLinker linker;
    private final File tempDir;
    private final BooleanSupplier canceled;

    private MailContentHandler mch;
    private MimeStreamParser parser;

    /** The item shown (legacy {@code lastItem}), or {@code null} for content that is not a case item. */
    private final IItem lastItem;

    private static Collator getCollator() {
        Collator c = Collator.getInstance();
        c.setStrength(Collator.SECONDARY);
        c.setDecomposition(Collator.FULL_DECOMPOSITION);
        return c;
    }

    private EmailHtmlGenerator(IStreamSource content, ItemLookup lookup, PartLinker linker, File tempDir,
            BooleanSupplier canceled) {
        this.content = content;
        this.attachSearcher = lookup;
        this.linker = linker;
        this.tempDir = tempDir;
        this.canceled = canceled == null ? () -> false : canceled;
        this.lastItem = content instanceof IItem ? (IItem) content : null;
    }

    /**
     * Generates the page of the e-mail {@code content}.
     *
     * @param content  the e-mail (the item shown, or content that is not a case
     *                 item)
     * @param lookup   the items of the {@code LINKED_ITEMS} query of a partial
     *                 {@code .emlx}
     * @param linker   the URL of each part the page shows
     * @param tempDir  the folder of the temporary files
     * @param canceled whether to stop (checked as the e-mail is read)
     * @return the page and its parts; the page is {@code null} when the parse
     *         failed before the end of the message (the legacy viewer then
     *         showed its empty page)
     * @throws CancellationException when {@code canceled} said so
     */
    public static GeneratedMail generate(IStreamSource content, ItemLookup lookup, PartLinker linker, File tempDir,
            BooleanSupplier canceled) {
        EmailHtmlGenerator generator = new EmailHtmlGenerator(content, lookup, linker, tempDir, canceled);
        try {
            return generator.load();
        } catch (RuntimeException | Error e) {
            if (generator.mch != null) {
                generator.mch.deleteFiles();
            }
            throw e;
        }
    }

    /** The legacy {@code loadFile} up to the hand-over of the page ({@code EmailViewer.java:116-157}). */
    private GeneratedMail load() {

        MimeConfig config = new MimeConfig.Builder().setMaxLineLen(100000).setMaxHeaderLen(100000)
                .setStrictParsing(false).build();

        parser = new MimeStreamParser(config);

        mch = new MailContentHandler(1, new Metadata(), config.isStrictParsing());
        parser.setContentHandler(mch);
        parser.setContentDecoding(true);

        TikaInputStream tagged = null;
        try {
            InputStream stream = content.getSeekableInputStream();
            if (content instanceof IItemReader
                    && RFC822Parser.RFC822_MAC_MIME.equals(((IItemReader) content).getMediaType())) {
                mch.isOutlookMacMail = true;
                stream = new ReplacingInputStream(new ReplacingInputStream(stream, "\r\n", "\n"), "\r", "\n"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            }
            tagged = TikaInputStream.get(new CancelableInputStream(stream, canceled));
            parser.parse(tagged);

        } catch (Exception e) {
            if (canceled.getAsBoolean()) {
                throw new CancellationException();
            }
            LOGGER.warn("Could not parse an e-mail: {}", e.toString()); //$NON-NLS-1$
            LOGGER.debug("Parse failure of an e-mail", e); //$NON-NLS-1$
        } finally {
            IOUtil.closeQuietly(tagged);
        }
        if (canceled.getAsBoolean()) {
            mch.deleteFiles();
            throw new CancellationException();
        }

        List<GeneratedMail.Part> parts = new ArrayList<>();
        for (AttachInfo info : mch.attachments.values()) {
            parts.add(new GeneratedMail.Part(info.name, info.mime, info.charset, info.tmpFile, info.item));
        }
        List<File> files = new ArrayList<>(mch.tmpFilesList);
        if (mch.previewFile != null) {
            files.add(mch.previewFile);
        }
        return new GeneratedMail(mch.previewFile, parts, files, mch.linkedItems);
    }

    private File createTempFile(String prefix, String suffix) throws IOException {
        File file = File.createTempFile(prefix, suffix, tempDir);
        file.deleteOnExit();
        return file;
    }

    private static final class AttachInfo {
        private String name, mime;
        // charset used to write tmpFile, when it is a text attachment
        private String charset = charsetWindows1252;
        private File tmpFile;
        private IItem item;

        private AttachInfo(File tmpFile, String mime, String name) {
            this.tmpFile = tmpFile;
            this.name = name;
            this.mime = mime;
        }
    }

    private static final class Body {
        File file;
        String charset = charsetWindows1252;
        BodyDescriptor multipartDesc;
        boolean isHtml;

        private Body(File bodyFile, String charset, BodyDescriptor multiPartDesc, boolean isHtml) {
            this.file = bodyFile;
            this.charset = charset;
            this.multipartDesc = multiPartDesc;
            this.isHtml = isHtml;
        }
    }

    /** The legacy {@code EmailViewer.MailContentHandler}, ported without changing its logic. */
    private final class MailContentHandler implements ContentHandler {

        private boolean strictParsing = false;

        private Metadata metadata;
        private boolean inPart = false;

        File previewFile;
        LinkedList<Body> bodyList = new LinkedList<>();
        LinkedList<BodyDescriptor> multiParts = new LinkedList<>();
        ArrayList<File> tmpFilesList = new ArrayList<File>();
        /** The items of the case the attachments of a partial {@code .emlx} were found in. */
        List<IItem> linkedItems = new ArrayList<>();

        private String attachName, contentID;
        private boolean isAttach = false;
        private Map<String, AttachInfo> attachments = new LinkedHashMap<>();

        private DateFormat dateFormat = new SimpleDateFormat(message("EmailViewer.DateFormat")); //$NON-NLS-1$

        private boolean isOutlookMacMail = false;

        MailContentHandler(int num, Metadata metadata, boolean strictParsing) {
            this.metadata = metadata;
            this.strictParsing = strictParsing;
        }

        public void deleteFiles() {
            for (File file : tmpFilesList) {
                file.delete();
            }
            if (previewFile != null) {
                previewFile.delete();
            }
        }

        private void createHeader(OutputStreamWriter writer) throws IOException {

            writer.write("<html>"); //$NON-NLS-1$
            writer.write("<head>"); //$NON-NLS-1$
            writer.write("<meta http-equiv=\"content-type\" content=\"text/html; charset=" + charsetUTF8 + "\" />"); //$NON-NLS-1$ //$NON-NLS-2$
            writer.write("</head>"); //$NON-NLS-1$
            writer.write(
                    "<body style=\"background-color:white;text-align:left;font-family:arial;color:black;font-size:14px;margin:0px;\">"); //$NON-NLS-1$
            writer.write("<div class=\"ipedtheme\">"); //$NON-NLS-1$

            String[][] names = {
                    { ExtraProperties.MESSAGE_SUBJECT, message("EmailViewer.Subject") }, //$NON-NLS-1$
                    { Message.MESSAGE_FROM, message("EmailViewer.From") }, //$NON-NLS-1$
                    { Message.MESSAGE_TO, message("EmailViewer.To") }, //$NON-NLS-1$
                    { Message.MESSAGE_CC, message("EmailViewer.Cc") }, //$NON-NLS-1$
                    { Message.MESSAGE_BCC, message("EmailViewer.Bcc") }, //$NON-NLS-1$
                    { TikaCoreProperties.CREATED.getName(), message("EmailViewer.Date") } }; //$NON-NLS-1$

            String text;
            for (String[] name : names) {

                if (metadata.getValues(name[0]).length > 0) {
                    text = "<b style=\"font-weight:bold\">" + name[1] + ": </b>"; //$NON-NLS-1$ //$NON-NLS-2$

                    if (name[0].equals(names[0][0])) {
                        text += "<b style=\"font-weight:bold\">"; //$NON-NLS-1$
                    }

                    if (!name[0].equals(TikaCoreProperties.CREATED.getName())) {
                        String[] values = metadata.getValues(name[0]);
                        for (int i = 0; i < values.length; i++) {
                            // values were already decoded when the header fields were parsed
                            text += LuceneSimpleHTMLEncoder.htmlEncode(values[i]);
                            if (i < values.length - 1) {
                                text += ", "; //$NON-NLS-1$
                            }
                        }
                    } else {
                        text += dateFormat.format((metadata.getDate(TikaCoreProperties.CREATED)));
                    }

                    if (name[0].equals(names[0][0])) {
                        text += "</b>"; //$NON-NLS-1$
                    }

                    text += "<br>"; //$NON-NLS-1$
                    writer.write(text);
                }
            }

            int i = 0, count = 0;
            text = ""; //$NON-NLS-1$
            List<IItem> items = Collections.emptyList();
            boolean isPartialEmlx = lastItem != null && lastItem.getName() != null
                    && lastItem.getName().matches("\\d+\\.partial\\.emlx(\\:DECOMP)?"); //$NON-NLS-1$
            if (isPartialEmlx) {
                String[] refs = lastItem.getMetadata().getValues(ExtraProperties.LINKED_ITEMS);
                if (refs.length > 0) {
                    // a list of its own: the loop below removes the items it matched
                    items = new ArrayList<>(attachSearcher.getItems("(" + String.join(") OR (", refs) + ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                }
            }
            for (AttachInfo attach : attachments.values()) {
                if (attach.name != null) {
                    if (!isPartialEmlx || (attach.tmpFile != null && attach.tmpFile.length() > 0)) {
                        text += "<a href=\"\" onclick=\"app.open(false," + i + ")\">" + SimpleHTMLEncoder.htmlEncode(attach.name) + "</a><br>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    } else {
                        String query = null;
                        // handle multiple attachments with same name
                        for (int k = 0; k <= 1; k++) {
                            for (IItem item : items.toArray(new IItem[0])) {
                                String name = item.getName().endsWith(":DECOMP") ? item.getName().substring(0, item.getName().length() - 7) : item.getName(); //$NON-NLS-1$
                                if (k == 1) {
                                    // try to find attachment ignoring extension
                                    int idx = name.lastIndexOf('.');
                                    if (idx != -1) {
                                        name = name.substring(0, idx);
                                    }
                                }
                                if (collator.compare(name, attach.name) == 0) {
                                    query = BasicProps.HASH + ":" + item.getHash(); //$NON-NLS-1$
                                    attach.item = item;
                                    linkedItems.add(item);
                                    items.remove(item);
                                    break;
                                }
                            }
                        }
                        if (query != null) {
                            text += "<a href=\"\" onclick=\"app.open(true,'" + SimpleHTMLEncoder.htmlEncode(query) + "')\">" + SimpleHTMLEncoder.htmlEncode(attach.name) + "</a><br>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        } else {
                            text += SimpleHTMLEncoder.htmlEncode(attach.name) + " <em>" + message("EmailViewer.NotFound") + "</em><br>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        }
                    }
                    count++;
                }
                i++;
            }
            if (count > 0) {
                text = "<b style=\"font-weight:bold\">" + message("EmailViewer.Attachments") + ": (" + count //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        + ")</b><br>" + text; //$NON-NLS-1$
                writer.write(text);
            }

            writer.write("<hr>"); //$NON-NLS-1$
            writer.write("</div>"); //$NON-NLS-1$
            writer.write("</body>"); //$NON-NLS-1$
            writer.write("</html>"); //$NON-NLS-1$
            writer.flush();
        }

        @Override
        public void body(BodyDescriptor body, InputStream is) throws MimeException, IOException {

            // back to the recursive mode
            parser.setRecurse();

            String charset = body.getCharset();
            String type = body.getMimeType();

            if (isOutlookMacMail) {
                is = TikaInputStream.get(is);
                type = new Tika().detect(is);
            }

            try {
                Charset.forName(charset);
            } catch (Exception e) {
                charset = charsetWindows1252;
            }
            if (charset.equalsIgnoreCase(charsetUSAscII)) {
                charset = charsetWindows1252;
            }

            File attach;
            String fileExt = ""; //$NON-NLS-1$
            if (attachName != null && attachName.lastIndexOf(".") > -1) { //$NON-NLS-1$
                fileExt = attachName.substring(attachName.lastIndexOf(".")); //$NON-NLS-1$
                fileExt = IOUtil.getValidFilename(fileExt);
            }

            attach = createTempFile("attach", fileExt); //$NON-NLS-1$
            // listed (for the deletion) before it is written, and closed whatever
            // happens: a canceled read leaves no file behind (the legacy viewer
            // listed it at the end of this method and closed it after the copy)
            tmpFilesList.add(attach);
            try (OutputStream outStream = new BufferedOutputStream(new FileOutputStream(attach))) {

                if (type.equalsIgnoreCase("text/plain") || type.equalsIgnoreCase("text/html")) { //$NON-NLS-1$ //$NON-NLS-2$
                    // Look ahead the beginning of the body to check if it is actually UTF-8,
                    // as it is often mislabeled (or not labeled) as windows-1252/ISO-8859-1.
                    // Only up to the first 1MB is validated (the remaining content, if any, is
                    // assumed to use the same encoding).
                    if (StringUtil.isSingleByteWesternCharset(charset)) {
                        byte[] head = is.readNBytes(UTF8_LOOKAHEAD);
                        if (StringUtil.isValidUtf8(head, 0, head.length, head.length == UTF8_LOOKAHEAD)) {
                            charset = charsetUTF8;
                        }
                        is = new SequenceInputStream(new ByteArrayInputStream(head), is);
                    }
                    // Reader/Writer keep the decoding state, so multi-byte chars split
                    // between reads are handled correctly.
                    Reader reader = new InputStreamReader(is, charset);
                    Writer writer = new OutputStreamWriter(outStream, charset);
                    char[] buf = new char[65536];
                    int len;
                    while ((len = reader.read(buf)) >= 0) {
                        String text = new String(buf, 0, len);
                        if (type.equalsIgnoreCase("text/plain")) { //$NON-NLS-1$
                            text = LuceneSimpleHTMLEncoder.htmlEncode(text);
                            text = text.replaceAll("\n", "<br>"); //$NON-NLS-1$ //$NON-NLS-2$
                        }
                        writer.write(text);
                    }
                    writer.flush();
                } else {
                    IOUtil.copyInputToOutputStream(is, outStream);
                }
            }

            AttachInfo attachInfo = new AttachInfo(attach, type,
                    (attachName == null ? message("EmailViewer.UnNamed") : attachName)); //$NON-NLS-1$
            attachInfo.charset = charset;

            if (attachName != null) {
                isAttach = true;
            }

            if (isAttach) {
                attachments.put(contentID, attachInfo);

            } else if ("text/plain".equalsIgnoreCase(type)) { //$NON-NLS-1$
                Body b = new Body(attach, charset, multiParts.peekLast(), false);
                if (bodyList.isEmpty() || multiParts.isEmpty() || !isAlternative() || b.multipartDesc != bodyList.getLast().multipartDesc) {
                    bodyList.addLast(b);
                }
            } else if ("text/html".equalsIgnoreCase(type)) { //$NON-NLS-1$
                Body b = new Body(attach, charset, multiParts.peekLast(), true);
                boolean alternative = false, mixedInAlternative = false;
                if (bodyList.isEmpty() || multiParts.isEmpty() || (!(alternative = isAlternative()) && !(mixedInAlternative = isMixedInAlternative()))) {
                    bodyList.addLast(b);
                } else {
                    if ((alternative && b.multipartDesc == bodyList.getLast().multipartDesc) || (mixedInAlternative && !bodyList.getLast().isHtml)) {
                        bodyList.removeLast();
                    }
                    bodyList.addLast(b);
                }
            } else {
                // images (inline or not) and other mimes as attachs
                attachments.put(contentID, attachInfo);
            }

        }

        private boolean isAlternative() {
            return !multiParts.isEmpty() && "alternative".equalsIgnoreCase(multiParts.getLast().getSubType()); //$NON-NLS-1$
        }

        private boolean isMixedInAlternative() {
            if (multiParts.size() < 2) return false;
            String lastPart = multiParts.getLast().getSubType();
            if (lastPart != null) lastPart = lastPart.toLowerCase();
            return ("mixed".equals(lastPart) || "related".equals(lastPart)) && "alternative".equalsIgnoreCase(multiParts.get(multiParts.size() - 2).getSubType()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }

        @Override
        public void endMessage() throws MimeException {

            try {
                previewFile = createTempFile("message", ".html"); //$NON-NLS-1$ //$NON-NLS-2$
            } catch (IOException e1) {
                throw new RuntimeException(e1);
            }

            try (OutputStream outStream = new BufferedOutputStream(new FileOutputStream(previewFile));
                    // The preview is always written as UTF-8, as bodies, headers and
                    // attachments may use different charsets.
                    OutputStreamWriter writer = new OutputStreamWriter(outStream, charsetUTF8)) {

                createHeader(writer);

                // the index of each attachment, the index of its part (legacy: its temporary file)
                Map<String, Integer> indexes = new LinkedHashMap<>();
                for (String key : attachments.keySet()) {
                    indexes.put(key, indexes.size());
                }

                Set<String> inlined = new HashSet<>();
                for (Body bodyObj : bodyList) {
                    String body = new String(Files.readAllBytes(bodyObj.file.toPath()), bodyObj.charset);
                    // handle inline images
                    for (Entry<String, AttachInfo> e : attachments.entrySet()) {
                        String cid = "cid:" + e.getKey(); //$NON-NLS-1$
                        if (body.contains(cid)) {
                            String newBody = body.replace(cid, linker.url(indexes.get(e.getKey())));
                            inlined.add(e.getKey());
                            body = newBody;
                        }
                    }
                    writer.write(body);
                    bodyObj.file.delete();
                }

                Map<String, AttachInfo> notInlined = new LinkedHashMap<>(attachments);
                inlined.stream().forEach(a -> notInlined.remove(a));
                for (Entry<String, AttachInfo> e : notInlined.entrySet()) {
                    AttachInfo attach = e.getValue();
                    if (attach.mime.startsWith("image")) { //$NON-NLS-1$
                        writer.write("<hr>"); //$NON-NLS-1$
                        if (attach.name != null) {
                            writer.write(attach.name + ":<br>"); //$NON-NLS-1$
                        }

                        writer.write("<img src=\"" + linker.url(indexes.get(e.getKey())) + "\" style=\"max-width:100%;\">"); //$NON-NLS-1$ //$NON-NLS-2$

                    } else if (attach.mime.equalsIgnoreCase("text/plain") //$NON-NLS-1$
                            || attach.mime.equalsIgnoreCase("text/html")) { //$NON-NLS-1$
                        writer.write("<hr>"); //$NON-NLS-1$
                        if (attach.name != null) {
                            writer.write(attach.name + ":<br>"); //$NON-NLS-1$
                        }

                        writer.write(new String(Files.readAllBytes(attach.tmpFile.toPath()), attach.charset));
                    }
                }

            } catch (IOException e) {
                LOGGER.warn("Could not write the page of an e-mail: {}", e.toString()); //$NON-NLS-1$
            }

        }

        /**
         * Header for the whole message or its parts
         */
        @Override
        public void field(Field field) throws MimeException {

            Metadata metadata;
            // inPart indicates whether these metadata correspond to the
            // whole message or its parts
            if (!inPart) {
                metadata = this.metadata;
            } else {
                metadata = new Metadata();
            }

            try {
                String fieldname = field.getName();
                ParsedField parsedField = LenientFieldParser.getParser().parse(field, DecodeMonitor.SILENT);

                if (fieldname.equalsIgnoreCase("From")) { //$NON-NLS-1$
                    MailboxListField fromField = (MailboxListField) parsedField;
                    MailboxList mailboxList = fromField.getMailboxList();
                    if (fromField.isValidField() && mailboxList != null) {
                        for (int i = 0; i < mailboxList.size(); i++) {
                            String from = StringUtil.decodeIfUtf8(getDisplayString(mailboxList.get(i)));
                            metadata.add(Message.MESSAGE_FROM, from);
                            metadata.add(TikaCoreProperties.CREATOR, from);
                        }
                    } else {
                        String from = stripOutFieldPrefix(field, "From:"); //$NON-NLS-1$
                        if (from.startsWith("<")) { //$NON-NLS-1$
                            from = from.substring(1);
                        }
                        if (from.endsWith(">")) { //$NON-NLS-1$
                            from = from.substring(0, from.length() - 1);
                        }
                        from = StringUtil.decodeIfUtf8(from);
                        metadata.add(Message.MESSAGE_FROM, from);
                        metadata.add(TikaCoreProperties.CREATOR, from);
                    }
                } else if (fieldname.equalsIgnoreCase("Subject")) { //$NON-NLS-1$
                    String subject = StringUtil.decodeIfUtf8(((UnstructuredField) parsedField).getValue());
                    metadata.add(ExtraProperties.MESSAGE_SUBJECT, subject);

                } else if (fieldname.equalsIgnoreCase("To")) { //$NON-NLS-1$
                    processAddressList(parsedField, "To:", Message.MESSAGE_TO); //$NON-NLS-1$

                } else if (fieldname.equalsIgnoreCase("CC")) { //$NON-NLS-1$
                    processAddressList(parsedField, "Cc:", Message.MESSAGE_CC); //$NON-NLS-1$

                } else if (fieldname.equalsIgnoreCase("BCC")) { //$NON-NLS-1$
                    processAddressList(parsedField, "Bcc:", Message.MESSAGE_BCC); //$NON-NLS-1$

                } else if (fieldname.equalsIgnoreCase("Date")) { //$NON-NLS-1$
                    DateTimeField dateField = (DateTimeField) parsedField;
                    if (metadata.get(TikaCoreProperties.CREATED) == null)
                        metadata.set(TikaCoreProperties.CREATED, dateField.getDate());

                }

                if (fieldname.equalsIgnoreCase("Content-Type")) { //$NON-NLS-1$
                    ContentTypeField ctField = (ContentTypeField) parsedField;
                    if (attachName == null) {
                        attachName = ctField.getParameter("name"); //$NON-NLS-1$
                    }

                    if (attachName == null) {
                        attachName = getRFC2231Value("name", ctField.getParameters()); //$NON-NLS-1$
                    }

                    if (ctField.isMimeType("message/rfc822")) { //$NON-NLS-1$
                        // do not parse the attached e-mails
                        parser.setFlat();
                        if (attachName == null) {
                            attachName = message("EmailViewer.AttachedEmail"); //$NON-NLS-1$
                        }

                    }

                } else if (fieldname.equalsIgnoreCase("Content-Disposition")) { //$NON-NLS-1$
                    ContentDispositionField ctField = (ContentDispositionField) parsedField;
                    isAttach = ctField.isAttachment();
                    if (isAttach || ctField.isInline()) {
                        String name = ctField.getFilename();
                        if (name == null) {
                            name = getRFC2231Value("filename", ctField.getParameters()); //$NON-NLS-1$
                        }
                        if (this.attachName == null) {
                            attachName = name;
                        }

                    }
                }

                if (fieldname.equalsIgnoreCase("Content-ID")) { //$NON-NLS-1$
                    ContentIdField cidField = (ContentIdField) parsedField;
                    contentID = cidField.getId();
                    contentID = contentID.substring(1, contentID.length() - 1);
                }

            } catch (RuntimeException me) {
                LOGGER.debug("Could not read a header field of an e-mail: {}", me.toString()); //$NON-NLS-1$
                if (strictParsing) {
                    throw me;
                }
            }
        }

        private String getRFC2231Value(String paramName, Map<String, String> params) {
            TreeMap<Integer, String> paramFrags = new TreeMap<Integer, String>();
            String charset = charsetWindows1252;
            String[] keys = params.keySet().toArray(new String[0]);
            Arrays.sort(keys);
            for (String key : keys) {
                if (key.startsWith(paramName + "*")) { //$NON-NLS-1$
                    String value = params.get(key);
                    if (key.indexOf("*") == key.length() - 1) { //$NON-NLS-1$
                        charset = value.substring(0, value.indexOf("'")); //$NON-NLS-1$
                        value = value.substring(value.lastIndexOf("'") + 1); //$NON-NLS-1$
                        paramFrags.put(0, decodeRFC2231Bytes(value, charset));
                        break;
                    } else {
                        int frag = Integer.valueOf(key.split("\\*")[1]); //$NON-NLS-1$
                        if (frag == 0 && key.endsWith("*")) { //$NON-NLS-1$
                            charset = value.substring(0, value.indexOf("'")); //$NON-NLS-1$
                            value = value.substring(value.lastIndexOf("'") + 1); //$NON-NLS-1$
                        }
                        if (key.endsWith("*")) { //$NON-NLS-1$
                            paramFrags.put(frag, decodeRFC2231Bytes(value, charset));
                        } else {
                            paramFrags.put(frag, value);
                        }
                    }

                }
            }
            if (paramFrags.size() == 0) {
                return null;
            }

            String value = ""; //$NON-NLS-1$
            for (String frag : paramFrags.values()) {
                value += frag;
            }

            return value;

        }

        private String decodeRFC2231Bytes(String value, final String charset) {
            byte[] b = new byte[value.length()];
            int i, bi;
            for (i = 0, bi = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == '%') {
                    String hex = value.substring(i + 1, i + 3);
                    c = (char) Integer.parseInt(hex, 16);
                    i += 2;
                }
                b[bi++] = (byte) c;
            }
            return new String(b, 0, bi, CharsetUtil.lookup(charset));
        }

        private void processAddressList(ParsedField field, String addressListType, String metadataField)
                throws MimeException {
            AddressListField toField = (AddressListField) field;
            if (toField.isValidField()) {
                AddressList addressList = toField.getAddressList();
                for (int i = 0; i < addressList.size(); ++i) {
                    metadata.add(metadataField, StringUtil.decodeIfUtf8(getDisplayString(addressList.get(i))));
                }
            } else {
                String to = stripOutFieldPrefix(field, addressListType);
                for (String eachTo : to.split(",")) { //$NON-NLS-1$
                    metadata.add(metadataField, StringUtil.decodeIfUtf8(eachTo.trim()));
                }
            }
        }

        private String getDisplayString(Address address) {
            if (address instanceof Mailbox) {
                Mailbox mailbox = (Mailbox) address;
                String name = mailbox.getName();
                if (name != null && name.length() > 0) {
                    name = DecoderUtil.decodeEncodedWords(name, DecodeMonitor.SILENT);
                    return name + " <" + mailbox.getAddress() + ">"; //$NON-NLS-1$ //$NON-NLS-2$
                } else {
                    return DecoderUtil.decodeEncodedWords(mailbox.getAddress(), DecodeMonitor.SILENT);
                }
            } else {
                return address.toString();
            }
        }

        @Override
        public void preamble(InputStream is) throws MimeException, IOException {

        }

        @Override
        public void raw(InputStream is) throws MimeException, IOException {

        }

        @Override
        public void startBodyPart() throws MimeException {

        }

        @Override
        public void startHeader() throws MimeException {
            attachName = null;
            isAttach = false;
            contentID = UUID.randomUUID().toString();
        }

        @Override
        public void startMultipart(BodyDescriptor descr) throws MimeException {
            multiParts.addLast(descr);
            inPart = true;
        }

        @Override
        public void endMultipart() throws MimeException {
            multiParts.removeLast();
            inPart = false;
        }

        @Override
        public void epilogue(InputStream is) throws MimeException, IOException {

        }

        @Override
        public void endBodyPart() throws MimeException {
        }

        @Override
        public void endHeader() throws MimeException {
            if (attachName != null) {
                attachName = StringUtil.decodeIfUtf8(DecoderUtil.decodeEncodedWords(attachName, DecodeMonitor.SILENT));
            }
        }

        @Override
        public void startMessage() throws MimeException {

        }

        private String stripOutFieldPrefix(Field field, String fieldname) {
            String temp = field.getRaw().toString();
            int loc = fieldname.length();
            while (temp.charAt(loc) == ' ') {
                loc++;
            }
            return temp.substring(loc);
        }

    }

    /** A legacy text of the viewer catalog. */
    static String message(String key) {
        return Messages.getString(VIEWER_BUNDLE, key);
    }

    /** The e-mail as it is read, stopping with a {@link CancellationException} once canceled. */
    static final class CancelableInputStream extends FilterInputStream {

        private final BooleanSupplier canceled;

        CancelableInputStream(InputStream in, BooleanSupplier canceled) {
            super(in);
            this.canceled = canceled;
        }

        private void check() {
            if (canceled.getAsBoolean()) {
                throw new CancellationException();
            }
        }

        @Override
        public int read() throws IOException {
            check();
            return super.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            check();
            return super.read(b, off, len);
        }

        @Override
        public long skip(long n) throws IOException {
            check();
            return super.skip(n);
        }
    }
}

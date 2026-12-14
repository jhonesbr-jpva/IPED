package iped.rcp.viewers.mail;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.poi.hmef.attribute.MAPIRtfAttribute;
import org.apache.poi.hsmf.MAPIMessage;
import org.apache.poi.hsmf.datatypes.AttachmentChunks;
import org.apache.poi.hsmf.datatypes.ByteChunk;
import org.apache.poi.hsmf.datatypes.MAPIProperty;
import org.apache.poi.hsmf.datatypes.StringChunk;
import org.apache.poi.hsmf.datatypes.Types;
import org.apache.poi.hsmf.exceptions.ChunkNotFoundException;
import org.apache.tika.Tika;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.html.HtmlEncodingDetector;
import org.apache.tika.parser.microsoft.rtf.RTFParser;
import org.bbottema.rtftohtml.RTF2HTMLConverter;
import org.bbottema.rtftohtml.impl.RTF2HTMLConverterRFCCompliant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.parsers.util.ToXMLContentHandler;
import iped.rcp.viewers.mail.EmailHtmlGenerator.PartLinker;
import iped.utils.IOUtil;
import iped.utils.SimpleHTMLEncoder;

/**
 * The page of an Outlook message ({@code application/vnd.ms-outlook}) for the
 * SWT MSG viewer (task T135, inventory VW-33; FR-031): a port of the generator
 * of the legacy {@code iped.viewers.MsgViewer} — {@code createEmailHtml},
 * {@code parseMsg} and their helpers ({@code MsgViewer.java:120-585}) —
 * without changing its logic: POI HSMF, the header block (subject, from, to,
 * cc, bcc, date, the attachments by index and the embedded messages by
 * fragment, {@code #embedded_msg_N}), the HTML body (with the fix of UTF-8
 * read as windows-1252), else the RTF body turned into HTML (Tika, then
 * rtf-to-html), else the text body, the inline {@code cid:} images, the image
 * attachments appended at the end, the embedded messages after them and the
 * message of a file that cannot be read ({@code MsgViewer.OpenError}). The
 * legacy file is in the ledger of research R4.
 *
 * <p>
 * What differs, and why: the images the page shows point to the URL the
 * {@link PartLinker} gives for the index of their attachment — the {@code att/}
 * routes of the local delivery of task T128 (user decision DS-04 (a)) —
 * instead of the {@code file:} URI of a temporary file; the temporary files go
 * to {@code tempDir} (the temporary folder of the engine, task T156) and are
 * deleted by {@link GeneratedMail#release()}; the message file is closed at
 * the end (the legacy viewer left it open); failures go to the log, and the
 * generation stops with a {@link CancellationException} between attachments
 * when {@code canceled} says so. No widget, no Eclipse type: the parity
 * harness runs it in a plain JVM, side by side with the legacy generator.
 */
public final class MsgHtmlGenerator {

    private static final Logger LOGGER = LoggerFactory.getLogger(MsgHtmlGenerator.class);

    private HtmlEncodingDetector detector = new HtmlEncodingDetector();
    private Charset win1252 = Charset.forName("windows-1252"); //$NON-NLS-1$
    private Pattern emaillPattern = Pattern.compile("<?([0-9a-zA-Z\\+\\.\\_\\%\\-\\#\\!]+\\@[a-zA-Z0-9.-]+)>?"); //$NON-NLS-1$
    private TreeSet<String> imageExts = new TreeSet<>(Arrays.asList(".jpg", ".jpeg", ".png", ".bmp", ".gif")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    private ArrayList<Pair<File, String>> attachs = new ArrayList<>();
    /** The index of each attachment (its position in {@link #attachs}). */
    private final Map<Pair<File, String>, Integer> indexes = new IdentityHashMap<>();
    private final DateFormat dateFormat = new SimpleDateFormat(EmailHtmlGenerator.message("EmailViewer.DateFormat")); //$NON-NLS-1$

    private final PartLinker linker;
    private final File tempDir;
    private final BooleanSupplier canceled;

    private MsgHtmlGenerator(PartLinker linker, File tempDir, BooleanSupplier canceled) {
        this.linker = linker;
        this.tempDir = tempDir;
        this.canceled = canceled == null ? () -> false : canceled;
    }

    /**
     * Generates the page of the Outlook message in {@code msgFile} (legacy
     * {@code loadFile} and {@code createEmailHtml}, {@code MsgViewer.java:86-161}).
     *
     * @param msgFile  the message (the temporary file of the item)
     * @param linker   the URL of each attachment the page shows
     * @param tempDir  the folder of the temporary files
     * @param canceled whether to stop (checked between attachments)
     * @return the page and its attachments by index (the page is empty when
     *         the legacy viewer would have written nothing)
     * @throws CancellationException when {@code canceled} said so
     */
    public static GeneratedMail generate(File msgFile, PartLinker linker, File tempDir, BooleanSupplier canceled) {
        MsgHtmlGenerator generator = new MsgHtmlGenerator(linker, tempDir, canceled);
        List<File> files = new ArrayList<>();
        File emailHtmlFile = null;
        try {
            emailHtmlFile = File.createTempFile("emailHtmlFile", ".html", tempDir); //$NON-NLS-1$ //$NON-NLS-2$
            emailHtmlFile.deleteOnExit();
            files.add(emailHtmlFile);
            generator.createEmailHtml(msgFile, emailHtmlFile);
        } catch (CancellationException e) {
            generator.deleteFiles(files);
            throw e;
        } catch (Exception e) {
            LOGGER.warn("Could not write the page of an Outlook message: {}", e.toString()); //$NON-NLS-1$
            LOGGER.debug("Failure of the page of an Outlook message", e); //$NON-NLS-1$
        }
        List<GeneratedMail.Part> parts = new ArrayList<>();
        for (Pair<File, String> pair : generator.attachs) {
            parts.add(new GeneratedMail.Part(pair.getRight(), null, null, pair.getLeft(), null));
            files.add(pair.getLeft());
        }
        return new GeneratedMail(emailHtmlFile, parts, files, List.of());
    }

    private void deleteFiles(List<File> files) {
        for (Pair<File, String> pair : attachs) {
            pair.getLeft().delete();
        }
        for (File file : files) {
            file.delete();
        }
    }

    private void createEmailHtml(File msgFile, File emailHtmlFile) throws IOException {

        attachs.clear();

        StringBuilder preview = new StringBuilder();

        Charset charset = StandardCharsets.UTF_8;

        preview.append("<html>"); //$NON-NLS-1$
        preview.append("<head>"); //$NON-NLS-1$
        preview.append("<meta http-equiv=\"content-type\" content=\"text/html; charset=" + charset + "\" />"); //$NON-NLS-1$ //$NON-NLS-2$
        preview.append("</head>"); //$NON-NLS-1$
        preview.append(
                "<body style=\"background-color:white;text-align:left;font-family:arial;color:black;font-size:14px;margin:0px;\">"); //$NON-NLS-1$

        Index index = new Index();
        boolean started = false;
        MAPIMessage msg = null;
        try {
            msg = new MAPIMessage(msgFile);
            started = true;
            parseMsg(msg, preview, attachs, index);

        } catch (CancellationException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.warn("Failed to parse msg e-mail file. Error:{}", e.toString()); //$NON-NLS-1$
            LOGGER.debug("Failure of an Outlook message", e); //$NON-NLS-1$
            if (!started) {
                String bodyStart = "<body "; //$NON-NLS-1$
                int pos = preview.indexOf(bodyStart);
                if (pos > 0)
                    preview.insert(pos + bodyStart.length(), "class=\"ipedtheme\" "); //$NON-NLS-1$
            }
            preview.append("<br><center>"); //$NON-NLS-1$
            preview.append(EmailHtmlGenerator.message("MsgViewer.OpenError")); //$NON-NLS-1$
            preview.append("</center>"); //$NON-NLS-1$
        } finally {
            IOUtil.closeQuietly(msg);
        }

        preview.append("</body>"); //$NON-NLS-1$
        preview.append("</html>"); //$NON-NLS-1$

        Files.write(emailHtmlFile.toPath(), preview.toString().getBytes(charset));

    }

    private void parseMsg(org.apache.poi.hsmf.MAPIMessage msg, StringBuilder preview,
            ArrayList<Pair<File, String>> attachs, Index index) throws IOException {

        Date date = null;
        String separator = ", "; //$NON-NLS-1$
        String value = ""; //$NON-NLS-1$

        int i = 0;
        String split[] = null;
        String from[] = new String[2];
        String to[] = null;
        String cc[] = null;
        String bcc[] = null;

        preview.append("<div class=\"ipedtheme\">"); //$NON-NLS-1$

        ArrayList<Object[]> RecipientList = new ArrayList<Object[]>();

        try {
            value = msg.getSubject();
        } catch (ChunkNotFoundException e) {
            value = null;
        }
        value = (value == null || value.isEmpty()) ? EmailHtmlGenerator.message("EmailViewer.UnNamed") : value; //$NON-NLS-1$
        preview.append("<b>" + EmailHtmlGenerator.message("EmailViewer.Subject") + ": " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + SimpleHTMLEncoder.htmlEncode(value.trim()) + "</b><br>"); //$NON-NLS-1$

        value = ""; //$NON-NLS-1$
        try {
            for (String header : msg.getHeaders()) {
                if (header.startsWith("From: ")) { //$NON-NLS-1$
                    value = header.replace("From: ", ""); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
        } catch (ChunkNotFoundException e) {
            // ignore
        }


        try {
            from[0] = (msg.getDisplayFrom() != null) ? msg.getDisplayFrom() : ""; //$NON-NLS-1$
        } catch (ChunkNotFoundException e) {
            from[0] = ""; //$NON-NLS-1$
        }
        from[1] = parserEmail(value, 1);

        if (!from[1].isEmpty() && from[1].compareTo(from[0]) != 0) {
            preview.append(
                    "<b>" + EmailHtmlGenerator.message("EmailViewer.From") + ":</b> " + SimpleHTMLEncoder.htmlEncode(from[0]) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                            + SimpleHTMLEncoder.htmlEncode(" <" + from[1] + ">") + "<br>"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

        } else if (!from[0].isEmpty() || !from[1].isEmpty()) {
            preview.append("<b>" + EmailHtmlGenerator.message("EmailViewer.From") + ":</b> " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + SimpleHTMLEncoder.htmlEncode(!from[0].isEmpty() ? from[0] : from[1]) + "<br>"); //$NON-NLS-1$
        }

        i = 0;
        try {
            value = msg.getDisplayTo();
        } catch (ChunkNotFoundException e) {
            value = null;
        }
        if (value != null && !value.isEmpty()) {
            split = value.split(";"); //$NON-NLS-1$
            if (split != null && split.length > 0) {
                to = new String[split.length];
                for (String chunck : split) {
                    to[i] = chunck;
                    i++;
                }
            }
        }

        i = 0;
        try {
            value = msg.getDisplayCC();
        } catch (ChunkNotFoundException e) {
            value = null;
        }
        if (value != null && !value.isEmpty()) {
            split = value.split(";"); //$NON-NLS-1$
            if (split != null && split.length > 0) {
                cc = new String[split.length];
                for (String chunck : split) {
                    cc[i] = chunck;
                    i++;
                }
            }
        }

        i = 0;
        try {
            value = msg.getDisplayBCC();
        } catch (ChunkNotFoundException e) {
            value = null;
        }
        if (value != null && !value.isEmpty()) {
            split = value.split(";"); //$NON-NLS-1$
            if (split != null && split.length > 0) {
                bcc = new String[split.length];
                for (String chunck : split) {
                    bcc[i] = chunck;
                    i++;
                }
            }
        }

        String values[];
        try {
            values = msg.getRecipientEmailAddressList();
        } catch (ChunkNotFoundException e) {
            values = null;
        }
        if (values != null && values.length > 0) {
            i = 0;
            for (int j = 0; to != null && j < to.length; j++) {
                Object[] obj = { to[j], values[i], 0 };
                RecipientList.add(obj);
                i++;
            }
            for (int j = 0; cc != null && j < cc.length; j++) {
                Object[] obj = { cc[j], values[i], 1 };
                RecipientList.add(obj);
                i++;
            }
            for (int j = 0; bcc != null && j < bcc.length; j++) {
                Object[] obj = { bcc[j], values[i], 2 };
                RecipientList.add(obj);
                i++;
            }
        }

        String toValue = ""; //$NON-NLS-1$
        String ccValue = ""; //$NON-NLS-1$
        String bccValue = ""; //$NON-NLS-1$

        for (int k = 0; k < RecipientList.size(); k++) {
            Object[] rec = RecipientList.get(k);
            String display = (String) rec[0];
            String address = (String) rec[1];
            int type = (int) rec[2];
            switch (type) {
                case 0:
                    if (toValue.isEmpty())
                        toValue += display + " <" + address + ">"; //$NON-NLS-1$ //$NON-NLS-2$
                    else
                        toValue += separator + display + " <" + address + ">"; //$NON-NLS-1$ //$NON-NLS-2$
                    break;
                case 1:
                    if (ccValue.isEmpty())
                        ccValue += display + " <" + address + ">"; //$NON-NLS-1$ //$NON-NLS-2$
                    else
                        ccValue += separator + display + " <" + address + ">"; //$NON-NLS-1$ //$NON-NLS-2$
                    break;
                case 2:
                    if (bccValue.isEmpty())
                        bccValue += display + " <" + address + ">"; //$NON-NLS-1$ //$NON-NLS-2$
                    else
                        bccValue += separator + display + " <" + address + ">"; //$NON-NLS-1$ //$NON-NLS-2$
                    break;

            }

        }

        if (!toValue.isEmpty())
            preview.append("<b>" + EmailHtmlGenerator.message("EmailViewer.To") + ":</b> " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + SimpleHTMLEncoder.htmlEncode(toValue) + "<br>"); //$NON-NLS-1$

        if (!ccValue.isEmpty())
            preview.append("<b>" + EmailHtmlGenerator.message("EmailViewer.Cc") + ":</b> " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + SimpleHTMLEncoder.htmlEncode(ccValue) + "<br>"); //$NON-NLS-1$

        if (!bccValue.isEmpty())
            preview.append("<b>" + EmailHtmlGenerator.message("EmailViewer.Bcc") + ":</b> " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + SimpleHTMLEncoder.htmlEncode(bccValue) + "<br>"); //$NON-NLS-1$

        date = null;
        try {
            if (msg.getMessageDate() != null)
                date = msg.getMessageDate().getTime();
        } catch (ChunkNotFoundException e) {
            // ignore
        }
        if (date != null)
            preview.append(
                    "<b>" + EmailHtmlGenerator.message("EmailViewer.Date") + ":</b> " + dateFormat.format(date) + "<br>"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

        StringBuilder attachmentList = new StringBuilder();

        AttachmentChunks[] atts = msg.getAttachmentFiles();
        Map<String, Pair<File, String>> cids = new HashMap<>();

        int count = 0;
        for (AttachmentChunks att : atts) {

            if (canceled.getAsBoolean()) {
                throw new CancellationException();
            }

            if (!att.isEmbeddedMessage()) {

                String attachName = getAttachName(att);

                if (attachmentList.length() > 0) {
                    attachmentList.append(separator);
                }
                attachmentList.append("<a href=\"\" onclick=\"app.open(" + index.index + ")\">" //$NON-NLS-1$ //$NON-NLS-2$
                        + SimpleHTMLEncoder.htmlEncode(attachName) + "</a>"); //$NON-NLS-1$

                ByteChunk byteChunk = att.getAttachData();
                if (byteChunk != null) {
                    String fileExt = ""; //$NON-NLS-1$
                    if (attachName != null && attachName.lastIndexOf(".") > -1) { //$NON-NLS-1$
                        fileExt = attachName.substring(attachName.lastIndexOf(".")); //$NON-NLS-1$
                        fileExt = IOUtil.getValidFilename(fileExt);
                    }
                    File file = File.createTempFile("attach", fileExt, tempDir); //$NON-NLS-1$
                    FileUtils.writeByteArrayToFile(file, byteChunk.getValue());
                    file.deleteOnExit();

                    Pair<File, String> pair = Pair.of(file, attachName);
                    indexes.put(pair, attachs.size());
                    attachs.add(pair);

                    index.index++;

                    if (isImageMimeType(att)) {
                        StringChunk cidChunk = att.getAttachContentId();
                        String cid = cidChunk != null && !cidChunk.getValue().isEmpty() ? cidChunk.getValue()
                                : UUID.randomUUID().toString();
                        cids.put(cid, pair);
                    }
                }
            } else {
                org.apache.poi.hsmf.MAPIMessage msgEmbedded = att.getEmbeddedMessage();
                if (msgEmbedded != null) {
                    String subject;
                    try {
                        subject = SimpleHTMLEncoder.htmlEncode(msgEmbedded.getSubject());
                    } catch (ChunkNotFoundException e) {
                        subject = EmailHtmlGenerator.message("EmailViewer.EmbeddedMessage"); //$NON-NLS-1$
                    }
                    if (attachmentList.length() > 0) {
                        attachmentList.append(separator);
                    }
                    attachmentList.append("<a href=\"#embedded_msg_" + count + "\">" + subject + ".msg" + "</a>"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                }
            }
            count++;
        }

        if (count > 0) {
            preview.append("<b>" + EmailHtmlGenerator.message("EmailViewer.Attachments") + "(" + (count) + "):</b> "); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            preview.append(attachmentList);
        }

        preview.append("<hr>"); //$NON-NLS-1$
        preview.append("</div>"); //$NON-NLS-1$

        Set<String> inlined = new HashSet<>();
        boolean noHtml = false;
        String corpo = ""; //$NON-NLS-1$
        try {
            corpo = msg.getHtmlBody().trim();
            corpo = fixUTF8AsWin1252(corpo);
            corpo = inlineImages(corpo, cids, inlined);
            preview.append(corpo);
        } catch (ChunkNotFoundException cnfe) {
            noHtml = true;
        }

        boolean noRtf = false;
        if (noHtml) {
            try {
                corpo = getTikaRTFToHTML(msg).trim();
                if (corpo.isEmpty() || hasOnlyBasicChars(corpo)) {
                    RTF2HTMLConverter converter = RTF2HTMLConverterRFCCompliant.INSTANCE;
                    String rtfString = msg.getRtfBody().trim();
                    corpo = converter.rtf2html(rtfString);
                }
                if (!corpo.matches(".*<(br|BR)/?>.*")) { //$NON-NLS-1$
                    corpo = "<pre>" + corpo + "</pre>"; //$NON-NLS-1$ //$NON-NLS-2$
                }
                corpo = inlineImages(corpo, cids, inlined);
                preview.append(corpo);
            } catch (ChunkNotFoundException cnfe) {
                noRtf = true;
            }
        }

        if (noRtf) {
            try {
                corpo = msg.getTextBody().trim();
                corpo = SimpleHTMLEncoder.htmlEncode(corpo);
                preview.append("<pre>"); //$NON-NLS-1$
                preview.append(corpo);
                preview.append("</pre>"); //$NON-NLS-1$
            } catch (ChunkNotFoundException cnfe) {
                // ignore
            }
        }

        // append image attachments not inlined at the end
        inlined.stream().forEach(image -> cids.remove(image));
        for (String cid : cids.keySet()) {
            Pair<File, String> pair = cids.get(cid);
            preview.append("<hr>" + pair.getRight() + ":<br><img src=\"" + linker.url(indexes.get(pair)) + "\">"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        cids.clear();

        count = 0;
        for (AttachmentChunks att : atts) {
            if (att.isEmbeddedMessage()) {
                org.apache.poi.hsmf.MAPIMessage msgEmbedded = att.getEmbeddedMessage();
                if (msgEmbedded != null) {
                    String subject;
                    try {
                        subject = SimpleHTMLEncoder.htmlEncode(msgEmbedded.getSubject());
                    } catch (ChunkNotFoundException e) {
                        subject = EmailHtmlGenerator.message("EmailViewer.EmbeddedMessage"); //$NON-NLS-1$
                    }
                    preview.append("<hr><B><a id=\"embedded_msg_" + count + "\"></a>--- " //$NON-NLS-1$ //$NON-NLS-2$
                            + EmailHtmlGenerator.message("EmailViewer.EmbeddedMessage") + ": '" + subject + ".msg" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                            + "' ---</B></BR>"); //$NON-NLS-1$

                    parseMsg(msgEmbedded, preview, attachs, index);
                }
            }
            count++;
        }

    }

    private String getAttachName(AttachmentChunks att) {
        StringChunk attachChunk = att.getAttachLongFileName();
        if (attachChunk == null || attachChunk.getValue().isEmpty()) {
            attachChunk = att.getAttachFileName();
        }
        return ((attachChunk == null || attachChunk.getValue().isEmpty()) ? EmailHtmlGenerator.message("EmailViewer.UnNamed") //$NON-NLS-1$
                : attachChunk.getValue());
    }

    private boolean isImageMimeType(AttachmentChunks att) {
        if (att.getAttachMimeTag() != null && att.getAttachMimeTag().getValue().startsWith("image")) { //$NON-NLS-1$
            return true;
        }
        String name = getAttachName(att);
        for (String imgExt : imageExts) {
            if (name.toLowerCase().endsWith(imgExt)) {
                return true;
            }
        }
        if (att.getAttachData() != null) {
            Tika tika = new Tika();
            return tika.detect(att.getAttachData().getValue()).startsWith("image"); //$NON-NLS-1$
        }
        return false;
    }

    private String inlineImages(String corpo, Map<String, Pair<File, String>> cids, Set<String> inlined) {
        for (String cid : cids.keySet()) {
            int prevLen = corpo.length();
            corpo = corpo.replace("cid:" + cid, linker.url(indexes.get(cids.get(cid)))); //$NON-NLS-1$
            if (corpo.length() != prevLen) {
                inlined.add(cid);
            }
        }
        return corpo;
    }

    private String fixUTF8AsWin1252(String body) throws IOException {
        byte[] win1252Bytes = body.getBytes(win1252);
        Charset charset = detector.detect(new ByteArrayInputStream(win1252Bytes), new Metadata());
        if (StandardCharsets.UTF_8.equals(charset)) {
            return new String(win1252Bytes, StandardCharsets.UTF_8);
        }
        return body;
    }

    private byte[] getRTFData(MAPIMessage msg) throws IOException, ChunkNotFoundException {
        ByteChunk chunk = msg.getMainChunks().getRtfBodyChunk();
        if (chunk == null) {
            throw new ChunkNotFoundException();
        }
        MAPIRtfAttribute rtf = new MAPIRtfAttribute(MAPIProperty.RTF_COMPRESSED, Types.BINARY.getId(),
                chunk.getValue());
        return rtf.getData();
    }

    private boolean hasOnlyBasicChars(String text) {
        for (char c : text.toCharArray()) {
            if (c > 255 && (c < 0x2000 || c > 0x202F)) {
                return false;
            }
        }
        return true;
    }

    private String getTikaRTFToHTML(MAPIMessage msg) {
        try {
            RTFParser parser = new RTFParser();
            ToXMLContentHandler handler = new ToXMLContentHandler();
            parser.parse(new ByteArrayInputStream(getRTFData(msg)), handler, new Metadata(),
                    new ParseContext());
            return handler.toString();

        } catch (Exception e) {
            // ignore
        }
        return ""; //$NON-NLS-1$
    }

    /** Legacy {@code MsgViewer.parserEmail}. */
    String parserEmail(String texto, int grupo) {

        Matcher matcher = emaillPattern.matcher(texto);
        String found = ""; //$NON-NLS-1$

        if (matcher.find() && grupo >= 0) {
            if (grupo <= matcher.groupCount())
                found = matcher.group(grupo);
        }
        if (grupo == -1)
            found = ""; //$NON-NLS-1$

        return found;

    }

    private static final class Index {

        public int index = 0;

        public Index() {
            index = 0;
        }

    }
}

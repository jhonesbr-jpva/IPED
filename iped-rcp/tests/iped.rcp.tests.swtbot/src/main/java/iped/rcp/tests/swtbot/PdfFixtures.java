package iped.rcp.tests.swtbot;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.filespecification.PDSimpleFileSpecification;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionLaunch;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * PDFs of the PDF viewer flows (task T136) and the oracle of option (b) of the
 * pending decision T205 for the Aceite of T136: the page count of the legacy
 * viewer (IcePDF, the {@code Document} of {@code icepdf-core}, which draws no
 * text on Java 21 but reads the page tree) and, for the highlight, the count
 * per page of each term as a whole word in any case
 * ({@code IcePDFViewer.java:269-325}) in the text PDFBox extracts from each
 * page. Test code: PDFBox is reached through the wrapper bundle.
 */
final class PdfFixtures {

    /** Size of a letter page, in PDF units. */
    static final float LETTER_WIDTH = 612;
    static final float LETTER_HEIGHT = 792;

    private PdfFixtures() {
    }

    /**
     * A letter PDF with one page per text (Helvetica 12, one line each 16
     * units from the top), the first page with a black square from (72, 72) to
     * (172, 172), filled in DeviceCMYK.
     */
    static Path textPdf(Path file, List<List<String>> pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            boolean first = true;
            for (List<String> lines : pages) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    if (first) {
                        // CMYK black: pdf.js converts DeviceCMYK with its ICC profile and the qcms decoder
                        // (WebAssembly), the content the policy of the page must let load
                        content.setNonStrokingColor(0f, 0f, 0f, 1f);
                        content.addRect(72, 72, 100, 100);
                        content.fill();
                    }
                    content.beginText();
                    content.setFont(PDType1Font.HELVETICA, 12);
                    content.newLineAtOffset(72, 720);
                    for (String line : lines) {
                        content.showText(line);
                        content.newLineAtOffset(0, -16);
                    }
                    content.endText();
                }
                first = false;
            }
            document.save(file.toFile());
        }
        return file;
    }

    /**
     * A PDF that would reach {@code trap} if its JavaScript ran or its actions
     * were followed: an open action of JavaScript, a link with a JavaScript
     * action, a link to the trap that nobody clicks and a launch action.
     */
    static Path scriptPdf(Path file, String trap) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(PDType1Font.HELVETICA, 12);
                content.newLineAtOffset(72, 720);
                content.showText("T136 script fixture"); //$NON-NLS-1$
                content.endText();
            }
            String script = "app.launchURL('" + trap + "/open-action', true); this.getURL('" + trap //$NON-NLS-1$ //$NON-NLS-2$
                    + "/get-url'); app.alert('T136');"; //$NON-NLS-1$
            document.getDocumentCatalog().setOpenAction(new PDActionJavaScript(script));
            PDAnnotationLink scripted = link(100, 600);
            scripted.setAction(new PDActionJavaScript("app.launchURL('" + trap + "/link-script', true);")); //$NON-NLS-1$ //$NON-NLS-2$
            page.getAnnotations().add(scripted);
            PDAnnotationLink uri = link(100, 560);
            PDActionURI action = new PDActionURI();
            action.setURI(trap + "/not-clicked"); //$NON-NLS-1$
            uri.setAction(action);
            page.getAnnotations().add(uri);
            PDAnnotationLink launch = link(100, 520);
            PDActionLaunch launchAction = new PDActionLaunch();
            PDSimpleFileSpecification launched = new PDSimpleFileSpecification();
            launched.setFile(trap + "/launch"); //$NON-NLS-1$
            launchAction.setFile(launched);
            launch.setAction(launchAction);
            page.getAnnotations().add(launch);
            document.save(file.toFile());
        }
        return file;
    }

    /**
     * A two-page PDF with links on the first page, one per URL of
     * {@code urls} (in order, 40 units apart from the top), and a last link
     * to the second page.
     */
    static Path linkPdf(Path file, List<String> urls) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage first = new PDPage(PDRectangle.LETTER);
            PDPage second = new PDPage(PDRectangle.LETTER);
            document.addPage(first);
            document.addPage(second);
            float y = 700;
            try (PDPageContentStream content = new PDPageContentStream(document, first)) {
                content.beginText();
                content.setFont(PDType1Font.HELVETICA, 12);
                content.newLineAtOffset(72, 740);
                content.showText("T136 links"); //$NON-NLS-1$
                content.endText();
            }
            for (String url : urls) {
                PDAnnotationLink link = link(72, y);
                PDActionURI action = new PDActionURI();
                action.setURI(url);
                link.setAction(action);
                first.getAnnotations().add(link);
                y -= 40;
            }
            PDAnnotationLink internal = link(72, y);
            PDActionGoTo goTo = new PDActionGoTo();
            PDPageFitDestination destination = new PDPageFitDestination();
            destination.setPage(second);
            goTo.setDestination(destination);
            internal.setAction(goTo);
            first.getAnnotations().add(internal);
            try (PDPageContentStream content = new PDPageContentStream(document, second)) {
                content.beginText();
                content.setFont(PDType1Font.HELVETICA, 12);
                content.newLineAtOffset(72, 720);
                content.showText("T136 second page"); //$NON-NLS-1$
                content.endText();
            }
            document.save(file.toFile());
        }
        return file;
    }

    private static PDAnnotationLink link(float x, float y) {
        PDAnnotationLink link = new PDAnnotationLink();
        link.setRectangle(new PDRectangle(x, y, 300, 24));
        return link;
    }

    /**
     * A PDF of about {@code fillerBytes} bytes with three small text pages:
     * the page objects and the cross-reference table come after a stream of
     * zeros that no object references, so a reader by byte ranges needs only
     * the start and the end of the file.
     */
    static Path bigPdf(Path file, long fillerBytes) throws IOException {
        List<Long> offsets = new ArrayList<>();
        try (CountingStream out = new CountingStream(
                new BufferedOutputStream(Files.newOutputStream(file), 1 << 20))) {
            out.text("%PDF-1.4\n%âãÏÓ\n"); //$NON-NLS-1$
            // 1: the filler, never referenced
            offsets.add(out.count);
            out.text("1 0 obj\n<< /Length " + fillerBytes + " >>\nstream\n"); //$NON-NLS-1$ //$NON-NLS-2$
            byte[] zeros = new byte[1 << 20];
            long left = fillerBytes;
            while (left > 0) {
                int chunk = (int) Math.min(zeros.length, left);
                out.write(zeros, 0, chunk);
                left -= chunk;
            }
            out.text("\nendstream\nendobj\n"); //$NON-NLS-1$
            // 2: catalog, 3: pages, 4: font, 5..10: three pages and their contents
            offsets.add(out.count);
            out.text("2 0 obj\n<< /Type /Catalog /Pages 3 0 R >>\nendobj\n"); //$NON-NLS-1$
            offsets.add(out.count);
            out.text("3 0 obj\n<< /Type /Pages /Kids [5 0 R 7 0 R 9 0 R] /Count 3 >>\nendobj\n"); //$NON-NLS-1$
            offsets.add(out.count);
            out.text("4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n"); //$NON-NLS-1$
            for (int i = 0; i < 3; i++) {
                int pageObject = 5 + 2 * i;
                String content = "BT /F1 24 Tf 72 700 Td (T136 big page " + (i + 1) + ") Tj ET\n"; //$NON-NLS-1$ //$NON-NLS-2$
                offsets.add(out.count);
                out.text(pageObject + " 0 obj\n<< /Type /Page /Parent 3 0 R /MediaBox [0 0 612 792] " //$NON-NLS-1$
                        + "/Resources << /Font << /F1 4 0 R >> >> /Contents " + (pageObject + 1) + " 0 R >>\nendobj\n"); //$NON-NLS-1$ //$NON-NLS-2$
                offsets.add(out.count);
                out.text((pageObject + 1) + " 0 obj\n<< /Length " + content.length() + " >>\nstream\n" + content //$NON-NLS-1$ //$NON-NLS-2$
                        + "endstream\nendobj\n"); //$NON-NLS-1$
            }
            long xref = out.count;
            out.text("xref\n0 " + (offsets.size() + 1) + "\n0000000000 65535 f \n"); //$NON-NLS-1$ //$NON-NLS-2$
            for (long offset : offsets) {
                out.text(String.format(Locale.ROOT, "%010d 00000 n \n", offset)); //$NON-NLS-1$
            }
            out.text("trailer\n<< /Size " + (offsets.size() + 1) + " /Root 2 0 R >>\nstartxref\n" + xref //$NON-NLS-1$ //$NON-NLS-2$
                    + "\n%%EOF\n"); //$NON-NLS-1$
        }
        return file;
    }

    /** An output stream that counts the bytes written. */
    private static final class CountingStream extends OutputStream {
        private final OutputStream out;
        long count;

        CountingStream(OutputStream out) {
            this.out = out;
        }

        void text(String text) throws IOException {
            write(text.getBytes(StandardCharsets.ISO_8859_1));
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            out.write(bytes, offset, length);
            count += length;
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }

    // ------------------------------------------------------------------
    // the oracle of the pending decision T205, option (b)

    /** The page count of the legacy viewer: the {@code Document} of IcePDF core, by reflection through the wrapper. */
    static int legacyPageCount(File pdf) throws ReflectiveOperationException {
        Class<?> type = Class.forName("org.icepdf.core.pobjects.Document", true, //$NON-NLS-1$
                PDDocument.class.getClassLoader());
        Object document = type.getConstructor().newInstance();
        try {
            type.getMethod("setFile", String.class).invoke(document, pdf.getAbsolutePath()); //$NON-NLS-1$
            return (Integer) type.getMethod("getNumberOfPages").invoke(document); //$NON-NLS-1$
        } finally {
            type.getMethod("dispose").invoke(document); //$NON-NLS-1$
        }
    }

    /** The text PDFBox extracts from each page of {@code pdf}, in page order. */
    static List<String> pageTexts(File pdf) throws IOException {
        List<String> texts = new ArrayList<>();
        try (PDDocument document = PDDocument.load(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                texts.add(stripper.getText(document));
            }
        }
        return texts;
    }

    /**
     * The count per page of {@code term} as a whole word, in any case
     * (letters, digits and the underscore are word characters; the words of a
     * phrase may be split by any white space).
     */
    static List<Integer> termCounts(List<String> pageTexts, String term) {
        StringBuilder regex = new StringBuilder("(?<![\\p{L}\\p{N}_])"); //$NON-NLS-1$
        String[] words = term.trim().split("\\s+"); //$NON-NLS-1$
        for (int i = 0; i < words.length; i++) {
            regex.append(i == 0 ? "" : "\\s+").append(Pattern.quote(words[i])); //$NON-NLS-1$ //$NON-NLS-2$
        }
        regex.append("(?![\\p{L}\\p{N}_])"); //$NON-NLS-1$
        Pattern pattern = Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        List<Integer> counts = new ArrayList<>();
        for (String text : pageTexts) {
            Matcher matcher = pattern.matcher(text);
            int count = 0;
            while (matcher.find()) {
                count++;
            }
            counts.add(count);
        }
        return counts;
    }

    /**
     * The texts with every word hyphenated at the end of a line joined
     * ({@code "exam-\nple"} becomes {@code "example"}), as the find of pdf.js
     * normalizes the text of a page (the legacy viewer and the oracle count
     * the two halves as words of their own).
     */
    static List<String> joinHyphenatedLines(List<String> pageTexts) {
        List<String> joined = new ArrayList<>();
        for (String text : pageTexts) {
            joined.add(text.replaceAll("(\\p{L})-\\r?\\n(\\p{L})", "$1$2")); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return joined;
    }

    /**
     * Up to {@code max} words of the text of a document that make good terms:
     * letters only, at least 6 of them, the most frequent first (ties in
     * alphabetical order), lower case.
     */
    static List<String> frequentWords(List<String> pageTexts, int max) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Matcher matcher = Pattern.compile("(?<![\\p{L}\\p{N}_])[A-Za-z]{6,}(?![\\p{L}\\p{N}_])") //$NON-NLS-1$
                .matcher(String.join("\n", pageTexts)); //$NON-NLS-1$
        while (matcher.find()) {
            counts.merge(matcher.group().toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(counts.entrySet());
        entries.sort((a, b) -> b.getValue() != a.getValue().intValue() ? b.getValue() - a.getValue()
                : a.getKey().compareTo(b.getKey()));
        List<String> words = new ArrayList<>();
        for (int i = 0; i < entries.size() && words.size() < max; i++) {
            words.add(entries.get(i).getKey());
        }
        return words;
    }
}

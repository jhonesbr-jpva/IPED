package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.eclipse.swt.custom.TextChangeListener;
import org.eclipse.swt.custom.TextChangedEvent;
import org.eclipse.swt.custom.TextChangingEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.viewers.text.LuceneHitCollector.Fragment;
import iped.rcp.viewers.text.TextDocument;
import iped.rcp.viewers.text.TextDocumentContent;

/**
 * T129 (inventory VW-01): the text document of the Text and Hits parts grows
 * block by block, as the legacy viewer inserted the rows and hits of every
 * block while the parse went on ({@code TextParser.java:257-374}), without a
 * case: synthetic blocks and fragments appended by the builder.
 *
 * <ul>
 * <li>every block is announced through the UI executor with a newer state
 * (text, lines, hits and highlighted terms so far); the first hit becomes the
 * current one with the announcement that brings it (legacy
 * {@code TextParserListener.java:57-62}); only the last state ends the parse;
 * a document built without a UI executor starts on its first hit;</li>
 * <li>text read while it was the last, partial page is read again once the
 * document grew past it;</li>
 * <li>the content of the text widget tells its listeners that the new text was
 * inserted at the end, still showing the former state while they hear that
 * the text is about to change, and nothing for a state that is not newer or
 * adds no character;</li>
 * <li>the copy of a line has the characters of its line break as spaces and
 * every other character as it is, followed by CRLF; a break the document added
 * copies nothing ({@code ATextViewer.java:235,256-275});</li>
 * <li>closing the document (its creator's reference) marks it abandoned, and
 * the file goes with the last reference.</li>
 * </ul>
 */
class TextDocumentGrowthTest {

    @Test
    void everyBlockIsAnnouncedWithItsHitsAndTheFirstHitBecomesCurrent(@TempDir Path tmp) throws Exception {
        List<Runnable> posted = new ArrayList<>();
        TextDocument.Builder builder = TextDocument.builder(tmp, posted::add);
        TextDocument document = builder.document();
        List<TextDocument.State> announced = new ArrayList<>();
        document.addGrowthListener(announced::add);
        List<Integer> currentHits = new ArrayList<>();
        document.addHitListener(currentHits::add);
        try {
            assertEquals(0, document.charCount(), "text before the first block");
            assertFalse(document.isComplete(), "a document being written is not complete");

            // block 1: two fragments, no hit
            String first = "alpha beta\ngamma delta ";
            builder.append(first, List.of(new Fragment(0, 11, 0f, new int[0]),
                    new Fragment(11, first.length(), 0f, new int[0])));
            assertEquals(1, posted.size(), "one announcement for the block");
            runAll(posted);
            assertEquals(1, announced.size());
            TextDocument.State one = announced.get(0);
            assertFalse(one.isComplete(), "the first block does not end the parse");
            assertEquals(first.length(), one.textLength());
            assertEquals(0, one.hitCount());
            assertEquals(-1, document.currentHit(), "no hit yet");

            // block 2: a hit with a highlighted term
            String second = "epsilon zeta eta";
            builder.append(second, List.of(new Fragment(0, second.length(), 1f, new int[] { 8, 12 })));
            // block 3 before the UI thread ran: one announcement for both
            String third = " theta";
            builder.append(third, List.of(new Fragment(0, third.length(), 0f, new int[0])));
            assertEquals(1, posted.size(), "announcements are not queued twice");
            runAll(posted);
            TextDocument.State three = announced.get(1);
            assertEquals(first.length() + second.length() + third.length(), three.textLength());
            assertEquals(1, three.hitCount(), "the hit of block 2");
            assertEquals(1, three.matchCount());
            assertEquals("zeta", document.parsedText(three.matchStart(0), three.matchEnd(0)));
            assertEquals(List.of(0), currentHits, "the first hit becomes current when it arrives");
            assertEquals(0, document.currentHit());
            assertTrue(three.version() > one.version());

            builder.build(false);
            runAll(posted);
            TextDocument.State end = announced.get(announced.size() - 1);
            assertTrue(end.isComplete() && !end.isCanceled(), "the end of the parse is announced");
            assertEquals(three.textLength(), end.textLength());
            assertEquals(List.of(0), currentHits, "the first hit is selected once");
            assertEquals(first + "\n" + second + "\n" + third, document.text(0, document.charCount()),
                    "a virtual break after each fragment without a line break of its own");
        } finally {
            document.close();
        }
        assertTrue(document.isReleased(), "the file goes with the last reference");
    }

    @Test
    void withoutAUiExecutorTheBuiltDocumentStartsOnItsFirstHit(@TempDir Path tmp) throws Exception {
        TextDocument.Builder builder = TextDocument.builder(tmp);
        String text = "one two three";
        builder.append(text, List.of(new Fragment(0, text.length(), 1f, new int[] { 4, 7 })));
        assertEquals(-1, builder.document().currentHit(), "no current hit while the parse goes on");
        try (TextDocument document = builder.build(false)) {
            assertEquals(0, document.currentHit());
            assertTrue(document.isComplete());
        }
    }

    @Test
    void aPartialPageIsReadAgainOnceTheDocumentGrew(@TempDir Path tmp) throws Exception {
        TextDocument.Builder builder = TextDocument.builder(tmp);
        TextDocument document = builder.document();
        try {
            // 10,000 characters in lines of 100: one fragment ended by its line break
            String first = ("x".repeat(99) + "\n").repeat(100);
            builder.append(first, List.of(new Fragment(0, first.length(), 0f, new int[0])));
            assertEquals("xx\n", document.text(first.length() - 3, 3));
            String second = "yyyyyyyy";
            builder.append(second, List.of(new Fragment(0, second.length(), 0f, new int[0])));
            // the page of the end of block 1 was cached with 10,000 characters
            assertEquals("x\nyyyyyy", document.text(first.length() - 2, 8));
            builder.build(false);
        } finally {
            document.close();
        }
    }

    @Test
    void theContentAnnouncesTheTextAppendedAtTheEnd(@TempDir Path tmp) throws Exception {
        TextDocument.Builder builder = TextDocument.builder(tmp);
        TextDocument document = builder.document();
        try {
            // the second fragment has no line break: a virtual one before the next block
            String first = "first line\nsecond";
            builder.append(first, List.of(new Fragment(0, 11, 0f, new int[0]),
                    new Fragment(11, first.length(), 0f, new int[0])));
            TextDocumentContent content = new TextDocumentContent(document);
            Recorder recorder = new Recorder(content);
            content.addTextChangeListener(recorder);
            assertEquals(first.length(), content.getCharCount());
            assertEquals(2, content.getLineCount());
            assertEquals("second", content.getLine(1));

            String second = " part\nthird line";
            builder.append(second, List.of(new Fragment(0, second.length(), 0f, new int[0])));
            TextDocument.State grown = document.state();
            assertTrue(content.update(grown), "the text grew");
            assertEquals(1, recorder.changing.size());
            TextChangingEvent changing = recorder.changing.get(0);
            assertEquals(first.length(), changing.start, "inserted at the end");
            assertEquals(0, changing.replaceCharCount);
            assertEquals(0, changing.replaceLineCount);
            // a virtual break before the fragment of block 2, and its line break
            assertEquals(second.length() + 1, changing.newCharCount);
            assertEquals(2, changing.newLineCount);
            assertEquals(List.of(first.length() + ":2"), recorder.whileChanging,
                    "the former state while the change is announced");
            assertEquals(1, recorder.changed);
            assertEquals(grown.charCount(), content.getCharCount());
            assertEquals(4, content.getLineCount());
            assertEquals("second", content.getLine(1));
            assertEquals(" part", content.getLine(2));
            assertEquals("third line", content.getLine(3));

            assertFalse(content.update(grown), "a state that is not newer changes nothing");
            builder.build(false);
            assertFalse(content.update(document.state()), "the end of the parse adds no character");
            assertTrue(content.state().isComplete());
            assertEquals(1, recorder.changing.size());
            assertEquals(1, recorder.changed);
        } finally {
            document.close();
        }
    }

    @Test
    void aLineIsCopiedWithItsLineBreakAsSpaces(@TempDir Path tmp) throws Exception {
        TextDocument.Builder builder = TextDocument.builder(tmp);
        // a CRLF line, an LF line, a fragment without a line break (a virtual
        // break after it), a line with control characters and a last line
        String text = "windows\r\nunix\nno break" + " tab\there\fform\u0000nul\n" + "last";
        int noBreakEnd = "windows\r\nunix\nno break".length();
        builder.append(text, List.of(new Fragment(0, 9, 0f, new int[0]), new Fragment(9, 14, 0f, new int[0]),
                new Fragment(14, noBreakEnd, 0f, new int[0]), new Fragment(noBreakEnd, text.length(), 0f, new int[0])));
        try (TextDocument document = builder.build(false)) {
            assertEquals("windows", document.line(0));
            assertEquals("windows  \r\n", document.copyLines(0, 0), "CRLF copied as two spaces");
            assertEquals("unix \r\n", document.copyLines(1, 1), "LF copied as a space");
            assertEquals("no break\r\n", document.copyLines(2, 2), "the added break copies nothing");
            assertEquals(" tab\there\fform\u0000nul \r\n", document.copyLines(3, 3),
                    "other characters copied as they are");
            assertEquals(" tab\there form nul", document.line(3), "and shown as spaces");
            assertEquals("last\r\n", document.copyLines(4, 4));
            assertEquals("windows  \r\nunix \r\nno break\r\n", document.copyLines(0, 2));
            TextDocument.State state = document.state();
            assertTrue(state.isAddedBreak(state.lineStart(3) - 1), "the break after 'no break' was added");
            assertFalse(state.isAddedBreak(state.lineStart(2) - 1), "the break after 'unix' is of the text");
        }
    }

    @Test
    void aLineLongerThanTheLimitIsBrokenAndCopiedWithoutTheBreak(@TempDir Path tmp) throws Exception {
        TextDocument.Builder builder = TextDocument.builder(tmp);
        String run = "z".repeat(TextDocument.MAX_LINE_LENGTH + 10);
        builder.append(run, List.of(new Fragment(0, run.length(), 0f, new int[0])));
        try (TextDocument document = builder.build(false)) {
            assertEquals(2, document.lineCount());
            assertEquals("z".repeat(TextDocument.MAX_LINE_LENGTH) + "\r\n", document.copyLines(0, 0));
            assertEquals("z".repeat(10) + "\r\n", document.copyLines(1, 1));
        }
    }

    @Test
    void closingTheDocumentAbandonsItAndTheLastReferenceDeletesTheFile(@TempDir Path tmp) throws Exception {
        TextDocument.Builder builder = TextDocument.builder(tmp);
        TextDocument document = builder.document();
        String text = "some text";
        builder.append(text, List.of(new Fragment(0, text.length(), 0f, new int[0])));
        assertTrue(document.retain(), "a viewer takes a reference");
        document.close();
        assertTrue(document.isAbandoned(), "nobody waits for more text");
        builder.build(true);
        assertFalse(document.isReleased(), "the viewer still shows the document");
        assertEquals(text, document.text(0, text.length()));
        document.release();
        assertTrue(document.isReleased());
        try (Stream<Path> files = Files.list(tmp)) {
            assertEquals(0, files.count(), "the temporary file is gone");
        }

        TextDocument.Builder aborted = TextDocument.builder(tmp);
        aborted.abort();
        assertTrue(aborted.document().isReleased(), "an aborted document deletes its file");
        try (Stream<Path> files = Files.list(tmp)) {
            assertEquals(0, files.count(), "the temporary file of the aborted document is gone");
        }
    }

    private static void runAll(List<Runnable> posted) {
        List<Runnable> now = new ArrayList<>(posted);
        posted.clear();
        now.forEach(Runnable::run);
    }

    /** Records the text change events of a content and what it showed during them. */
    private static final class Recorder implements TextChangeListener {

        private final TextDocumentContent content;
        final List<TextChangingEvent> changing = new ArrayList<>();
        final List<String> whileChanging = new ArrayList<>();
        int changed;

        Recorder(TextDocumentContent content) {
            this.content = content;
        }

        @Override
        public void textChanging(TextChangingEvent event) {
            changing.add(event);
            whileChanging.add(content.getCharCount() + ":" + content.getLineCount());
        }

        @Override
        public void textChanged(TextChangedEvent event) {
            changed++;
        }

        @Override
        public void textSet(TextChangedEvent event) {
            throw new AssertionError("the content is never replaced");
        }
    }
}

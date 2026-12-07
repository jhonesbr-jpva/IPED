package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.task.index.IndexItem;

/**
 * "Export indexed words" (task T152, parity inventory EX-09):
 * {@link IndexedTermsExporter} over an index in memory, against the legacy
 * {@code ExportIndexedTerms} output: the words of the name field, then the
 * ones of the content field, each in index order, followed by CRLF, in UTF-8
 * without a BOM; other fields are left out.
 */
class IndexedTermsExporterTest {

    @TempDir
    Path tmp;

    @Test
    void theNameWordsThenTheContentWordsInIndexOrder() throws IOException {
        try (Directory dir = new ByteBuffersDirectory()) {
            try (IndexWriter writer = new IndexWriter(dir, new IndexWriterConfig(new StandardAnalyzer()))) {
                Document first = new Document();
                first.add(new TextField(IndexItem.NAME, "Beta alpha", Field.Store.NO));
                first.add(new TextField(IndexItem.CONTENT, "zeta ação", Field.Store.NO));
                first.add(new TextField(IndexItem.PATH, "left out", Field.Store.NO));
                writer.addDocument(first);
                Document second = new Document();
                second.add(new TextField(IndexItem.NAME, "gamma beta", Field.Store.NO));
                writer.addDocument(second);
                writer.forceMerge(1);
            }
            try (DirectoryReader reader = DirectoryReader.open(dir)) {
                File words = tmp.resolve("words.txt").toFile();

                long count = IndexedTermsExporter.export(reader.leaves().get(0).reader(), words, ExportProgress.NONE);

                assertEquals(5, count);
                assertArrayEquals("alpha\r\nbeta\r\ngamma\r\nação\r\nzeta\r\n".getBytes(StandardCharsets.UTF_8),
                        Files.readAllBytes(words.toPath()));
            }
        }
    }

    @Test
    void anIndexWithoutThoseFieldsGivesAnEmptyFile() throws IOException {
        try (Directory dir = new ByteBuffersDirectory()) {
            try (IndexWriter writer = new IndexWriter(dir, new IndexWriterConfig(new StandardAnalyzer()))) {
                Document doc = new Document();
                doc.add(new TextField(IndexItem.PATH, "only a path", Field.Store.NO));
                writer.addDocument(doc);
            }
            try (DirectoryReader reader = DirectoryReader.open(dir)) {
                File words = tmp.resolve("empty.txt").toFile();

                assertEquals(0, IndexedTermsExporter.export(reader.leaves().get(0).reader(), words,
                        ExportProgress.NONE));
                assertEquals(0, Files.size(words.toPath()));
            }
        }
    }
}

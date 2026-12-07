package iped.rcp.tests.parity;

import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.search.MatchAllDocsQuery;

import iped.app.ui.App;
import iped.app.ui.CopyFiles;
import iped.data.IIPEDSource;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.carver.BaseCarveTask;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.export.ExportProgress;
import iped.rcp.core.export.ItemFileExporter;

/**
 * Plain-classpath child process of {@link ItemExportTimingTest} (task T115,
 * parity inventory EX-06): opens a case and exports its generated files (the
 * items that are neither folders nor fragments) once, in id order, through the
 * RCP export ({@link ItemFileExporter}, the code of the
 * export job of the results table) or through the Swing export (the
 * {@code doInBackground} of the legacy {@code CopyFiles} worker), and prints
 * the time the export alone took. Each run gets a JVM of its own, so both UIs
 * start equally cold and the AWT toolkit of the legacy run never starts in the
 * harness JVM (test code is outside FR-031, research R17).
 *
 * <p>
 * The legacy worker reads the case through the {@code App} singleton, a
 * {@code JFrame} that is created here and never shown. Its progress listener
 * is removed before the export, so no progress dialog opens; the Swing UI
 * updates that dialog on the event thread, outside the export loop.
 *
 * <p>
 * Arguments: {@code rcp|legacy <case folder> <output folder>}. Output, one
 * record per line: {@code HEADLESS} (legacy run without a display: nothing
 * exported), {@code ITEMS|n}, {@code ELAPSED_NANOS|n} and {@code EXPORT_OK}.
 */
public final class ExportTimingChild {

    private ExportTimingChild() {
    }

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        boolean legacy = "legacy".equals(args[0]);
        if (legacy && GraphicsEnvironment.isHeadless()) {
            // the legacy App singleton is a JFrame
            out.println("HEADLESS");
            out.println("EXPORT_OK");
            System.exit(0);
        }
        List<IIPEDSource> sources = new ArrayList<>();
        sources.add(new IPEDSource(new File(args[1]), null, false));
        IPEDMultiSource source = new IPEDMultiSource(sources);
        File target = new File(args[2]);
        try {
            List<IItemId> ids = fileItems(source);
            out.println("ITEMS|" + ids.size());
            long elapsed = legacy ? legacyExport(source, ids, target) : rcpExport(source, ids, target);
            out.println("ELAPSED_NANOS|" + elapsed);
            out.println("EXPORT_OK");
        } finally {
            source.close();
        }
        // the legacy run created the AWT toolkit
        System.exit(0);
    }

    /**
     * The generated files: every item of the case that is neither a folder
     * nor a fragment (the processing always splits files of 100 MiB or more
     * into fragment subitems, {@code FragmentLargeBinaryTask}), by id.
     */
    private static List<IItemId> fileItems(IPEDMultiSource source) throws Exception {
        MultiSearchResult all = new IPEDSearcher(source, new MatchAllDocsQuery()).multiSearch();
        IndexReader reader = source.getReader();
        Set<String> fields = Set.of(BasicProps.ISDIR, BaseCarveTask.FILE_FRAGMENT);
        List<IItemId> ids = new ArrayList<>();
        for (IItemId id : all.getIterator()) {
            Document doc = reader.document(source.getLuceneId(id), fields);
            if (!Boolean.parseBoolean(doc.get(BasicProps.ISDIR)) && doc.get(BaseCarveTask.FILE_FRAGMENT) == null) {
                ids.add(id);
            }
        }
        ids.sort(Comparator.comparingInt(IItemId::getSourceId).thenComparingInt(IItemId::getId));
        return ids;
    }

    private static long rcpExport(IPEDMultiSource source, List<IItemId> ids, File target) throws Exception {
        List<ItemId> apiIds = new ArrayList<>(ids.size());
        for (IItemId id : ids) {
            apiIds.add(new ItemId(id.getSourceId(), id.getId()));
        }
        long start = System.nanoTime();
        ItemFileExporter.Result result = ItemFileExporter.export(source, apiIds, target, ExportProgress.NONE);
        long elapsed = System.nanoTime() - start;
        if (result.exported() != ids.size() || result.failure() != null) {
            throw new IllegalStateException("RCP export copied " + result + " of " + ids.size() + " items");
        }
        return elapsed;
    }

    private static long legacyExport(IPEDMultiSource source, List<IItemId> ids, File target) throws Exception {
        App.get().appCase = source;
        CopyFiles worker = new CopyFiles(target, new ArrayList<>(ids));
        // no progress dialog: the listener only drives the Swing ProgressMonitor
        worker.removePropertyChangeListener(worker);
        Method export = CopyFiles.class.getDeclaredMethod("doInBackground");
        export.setAccessible(true);
        long start = System.nanoTime();
        export.invoke(worker);
        return System.nanoTime() - start;
    }
}

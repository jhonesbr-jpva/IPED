package iped.rcp.tests.swtbot;

import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.junit.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;

/**
 * TEMPORARY (task T263, removed before the task commit): measures the cost of
 * highlighting rows of the results table on the UI thread with the ways the
 * task line names, over the listing of the case copy.
 */
public class T263MeasureTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(T263MeasureTest.class);

    private static final long TIMEOUT_MS = 120_000;

    private static final int N = 20_000;

    private interface Variant {
        void apply(Table table, int[] rows);
    }

    @Test
    public void measure() {
        assumeTrue("set -Dcase.dir", System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP) != null);
        SWTBot bot = MainWindow.bot();
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        Table table = (Table) MainWindow.control(TriageFlowTest.RESULTS_TABLE_ID);
        int count = ui(table::getItemCount);
        LOGGER.info("T263 measure: {} rows; listeners EraseItem={} PaintItem={}", count,
                ui(() -> table.getListeners(SWT.EraseItem).length), ui(() -> table.getListeners(SWT.PaintItem).length));
        int[] scattered = new int[N];
        int[] contiguous = new int[N];
        for (int i = 0; i < N; i++) {
            scattered[i] = 1_000 + 2 * i;
            contiguous[i] = 1_000 + i;
        }
        List<String> names = List.of("A-plain", "B-redrawOff", "C-detached", "D-redrawOff+detached",
                "E-D+rangesOf256", "F-D+arraysOf256", "A-plain-again", "G-D-deselect");
        List<Variant> variants = new ArrayList<>();
        variants.add((t, rows) -> t.select(rows));
        variants.add((t, rows) -> {
            t.setRedraw(false);
            try {
                t.select(rows);
            } finally {
                t.setRedraw(true);
            }
        });
        variants.add((t, rows) -> detached(t, () -> t.select(rows)));
        variants.add((t, rows) -> {
            t.setRedraw(false);
            try {
                detached(t, () -> t.select(rows));
            } finally {
                t.setRedraw(true);
            }
        });
        variants.add((t, rows) -> {
            t.setRedraw(false);
            try {
                detached(t, () -> {
                    int i = 0;
                    while (i < rows.length) {
                        int start = i;
                        int end = i;
                        while (end + 1 < rows.length && end + 1 - start < 256 && rows[end + 1] == rows[end] + 1) {
                            end++;
                        }
                        t.select(rows[start], rows[end]);
                        i = end + 1;
                    }
                });
            } finally {
                t.setRedraw(true);
            }
        });
        variants.add((t, rows) -> {
            t.setRedraw(false);
            try {
                detached(t, () -> {
                    for (int i = 0; i < rows.length; i += 256) {
                        t.select(java.util.Arrays.copyOfRange(rows, i, Math.min(rows.length, i + 256)));
                    }
                });
            } finally {
                t.setRedraw(true);
            }
        });
        variants.add((t, rows) -> t.select(rows));
        for (String state : List.of("visible", "hidden")) {
            if ("visible".equals(state)) {
                bot.cTabItem(Messages.getString("App.Table")).activate();
            } else {
                bot.cTabItem(Messages.getString("App.Gallery")).activate();
            }
            for (int[] rows : List.of(scattered, contiguous)) {
                String shape = rows == scattered ? "scattered" : "contiguous";
                for (int v = 0; v < names.size(); v++) {
                    String name = names.get(v);
                    long[] times = ui(() -> {
                        table.deselectAll();
                        long t0 = System.nanoTime();
                        if (name.startsWith("G")) {
                            table.selectAll();
                            long t1 = System.nanoTime();
                            table.setRedraw(false);
                            try {
                                detached(table, () -> table.deselect(rows));
                            } finally {
                                table.setRedraw(true);
                            }
                            long t2 = System.nanoTime();
                            int selected = table.getSelectionCount();
                            long t3 = System.nanoTime();
                            table.deselectAll();
                            long t4 = System.nanoTime();
                            return new long[] { t2 - t1, selected, t3 - t2, t4 - t3, t1 - t0 };
                        }
                        Variant variant = variants.get(name.startsWith("A-plain-again") ? 6 : namesIndex(name));
                        variant.apply(table, rows);
                        long t1 = System.nanoTime();
                        int selected = table.getSelectionCount();
                        long t2 = System.nanoTime();
                        table.deselectAll();
                        long t3 = System.nanoTime();
                        return new long[] { t1 - t0, selected, t2 - t1, t3 - t2, 0 };
                    });
                    LOGGER.info(String.format(
                            "T263 measure %s %s %s: %d rows in %.1f ms = %.2f us/row; selected %d; count %.3f ms;"
                                    + " deselectAll %.3f ms; selectAll %.3f ms",
                            state, shape, name, rows.length, times[0] / 1e6, times[0] / 1e3 / rows.length, times[1],
                            times[2] / 1e6, times[3] / 1e6, times[4] / 1e6));
                }
            }
        }
        bot.cTabItem(Messages.getString("App.Table")).activate();
    }

    private static int namesIndex(String name) {
        return switch (name.charAt(0)) {
            case 'A' -> 0;
            case 'B' -> 1;
            case 'C' -> 2;
            case 'D' -> 3;
            case 'E' -> 4;
            case 'F' -> 5;
            default -> throw new IllegalArgumentException(name);
        };
    }

    /** Runs {@code work} with the EraseItem and PaintItem listeners of {@code table} taken away. */
    private static void detached(Table table, Runnable work) {
        Listener[] erase = table.getListeners(SWT.EraseItem);
        Listener[] paint = table.getListeners(SWT.PaintItem);
        for (Listener listener : erase) {
            table.removeListener(SWT.EraseItem, listener);
        }
        for (Listener listener : paint) {
            table.removeListener(SWT.PaintItem, listener);
        }
        try {
            work.run();
        } finally {
            for (Listener listener : erase) {
                table.addListener(SWT.EraseItem, listener);
            }
            for (Listener listener : paint) {
                table.addListener(SWT.PaintItem, listener);
            }
        }
    }

    private static <T> T ui(Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }
}

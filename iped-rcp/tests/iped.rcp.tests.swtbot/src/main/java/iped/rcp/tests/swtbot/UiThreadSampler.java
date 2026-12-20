package iped.rcp.tests.swtbot;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * TEMPORARY (task T263 diagnosis, removed before the task commit): samples the
 * stack of the UI thread every few milliseconds and logs the most frequent
 * tops of stack when closed.
 */
final class UiThreadSampler implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(UiThreadSampler.class);

    private final Map<String, Integer> counts = new HashMap<>();
    private final Thread sampler;
    private final String label;
    private volatile boolean stopped;
    private int samples;

    UiThreadSampler(Thread ui, String label) {
        this.label = label;
        sampler = new Thread(() -> {
            while (!stopped) {
                StackTraceElement[] stack = ui.getStackTrace();
                StringBuilder key = new StringBuilder();
                for (int i = 0; i < Math.min(14, stack.length); i++) {
                    key.append("\n    at ").append(stack[i]);
                }
                synchronized (counts) {
                    counts.merge(key.toString(), 1, Integer::sum);
                    samples++;
                }
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "UI thread sampler");
        sampler.setDaemon(true);
        sampler.start();
    }

    @Override
    public void close() throws InterruptedException {
        stopped = true;
        sampler.join(10_000);
        synchronized (counts) {
            List<Map.Entry<String, Integer>> top = counts.entrySet().stream()
                    .sorted((a, b) -> b.getValue() - a.getValue()).limit(12).collect(Collectors.toList());
            StringBuilder out = new StringBuilder();
            for (Map.Entry<String, Integer> entry : top) {
                out.append("\n  ").append(entry.getValue()).append(" samples:").append(entry.getKey());
            }
            LOGGER.info("T263 sampler {}: {} samples of the UI thread; most frequent stacks:{}", label, samples, out);
        }
    }
}

package iped.rcp.tests.parity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import iped.rcp.viewers.bridge.FxSceneGraphInit;

/**
 * Child JVM of {@link FxSceneGraphInitTest}: stages, in a JVM where JavaFX is
 * still cold, the race on the class initialization of the JavaFX scene graph
 * that locked the EDT of the bridged map (checkpoint s2 of wave 5 lane C), and
 * prints how it ended in a line that starts with {@value #RESULT}.
 *
 * <p>
 * Two threads play the two sides of the race: {@code fx-like} initializes
 * {@code javafx.scene.Node}, as the JavaFX thread does when it builds the
 * first scene of a legacy component, and {@code edt-like} takes the other
 * side. The first thing the static initializer of {@code Node} does is
 * {@code PerformanceTracker.logEvent}, which calls the static synchronized
 * {@code Toolkit.getToolkit()}: holding the monitor of the {@code Toolkit}
 * class, this thread keeps {@code fx-like} inside the initialization of
 * {@code Node} until {@code edt-like} is waiting for it, so the race always
 * takes the same turn. The mode (first argument) chooses the other side:
 * <ul>
 * <li>{@code legacy}: {@code edt-like} initializes
 * {@code com.sun.javafx.scene.NodeHelper}, what {@code JFXPanel.addNotify}
 * reaches through its subclass {@code SwingNodeHelper};</li>
 * <li>{@code helper-concurrent}: {@code edt-like} calls
 * {@link FxSceneGraphInit#initialize(Class)} while {@code fx-like} is inside
 * the initialization of {@code Node} (another legacy component started
 * JavaFX first);</li>
 * <li>{@code helper-first}: this thread calls
 * {@link FxSceneGraphInit#initialize(Class)} before the race, as the bridged
 * parts do before they build the legacy component, and {@code edt-like}
 * initializes {@code NodeHelper} as in {@code legacy}.</li>
 * </ul>
 * The result is {@code DEADLOCK} when both threads are still waiting
 * {@value #JOIN_MILLIS} ms after the race is released (a class initialization
 * deadlock never ends), {@code COMPLETED} when both ended. The JVM halts at
 * the end: deadlocked threads cannot end.
 */
public final class FxSceneGraphInitProbe {

    /** Prefix of the result line. */
    static final String RESULT = "FX-SCENE-GRAPH-INIT "; //$NON-NLS-1$

    /** How long the two threads are given to end once the race is released. */
    static final long JOIN_MILLIS = 10_000;

    private static final long STAGE_MILLIS = 20_000;

    private FxSceneGraphInitProbe() {
    }

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        // the class initialization of Node creates the toolkit instance: the
        // software pipeline needs no graphics device
        System.setProperty("prism.order", "sw"); //$NON-NLS-1$
        ClassLoader loader = FxSceneGraphInitProbe.class.getClassLoader();
        if ("helper-first".equals(mode) && !FxSceneGraphInit.initialize(FxSceneGraphInitProbe.class)) { //$NON-NLS-1$
            finish("HELPER_FAILED", false, List.of()); //$NON-NLS-1$
            return;
        }
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        Class<?> toolkit = Class.forName("com.sun.javafx.tk.Toolkit", false, loader); //$NON-NLS-1$
        Thread fx;
        Thread edt;
        boolean staged;
        synchronized (toolkit) {
            fx = start("fx-like", () -> Class.forName("javafx.scene.Node", true, loader), errors); //$NON-NLS-1$ //$NON-NLS-2$
            staged = await(() -> !fx.isAlive()
                    || fx.getState() == Thread.State.BLOCKED && inFrame(fx, "javafx.scene.Node", "<clinit>")); //$NON-NLS-1$ //$NON-NLS-2$
            staged &= fx.isAlive();
            if ("helper-concurrent".equals(mode)) { //$NON-NLS-1$
                edt = start("edt-like", () -> FxSceneGraphInit.initialize(FxSceneGraphInitProbe.class), errors); //$NON-NLS-1$
                await(() -> !edt.isAlive() || waitsForInit(edt, FxSceneGraphInit.class.getName(), "initialize")); //$NON-NLS-1$
            } else {
                edt = start("edt-like", () -> Class.forName("com.sun.javafx.scene.NodeHelper", true, loader), errors); //$NON-NLS-1$ //$NON-NLS-2$
                await(() -> !edt.isAlive() || waitsForInit(edt, "com.sun.javafx.scene.NodeHelper", "<clinit>")); //$NON-NLS-1$ //$NON-NLS-2$
            }
            // the edt-like thread is waiting for the initialization of Node
            // (or ended): let it settle before the fx-like thread goes on
            Thread.sleep(200);
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(JOIN_MILLIS);
        fx.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
        edt.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
        String result;
        if (fx.isAlive() && edt.isAlive()) {
            result = "DEADLOCK"; //$NON-NLS-1$
        } else if (!fx.isAlive() && !edt.isAlive()) {
            result = "COMPLETED"; //$NON-NLS-1$
        } else {
            result = "ONE_THREAD_LEFT"; //$NON-NLS-1$
        }
        System.out.println("fx-like " + describe(fx)); //$NON-NLS-1$
        System.out.println("edt-like " + describe(edt)); //$NON-NLS-1$
        finish(result, staged, errors);
    }

    private interface Work {
        void run() throws Exception;
    }

    private static Thread start(String name, Work work, List<String> errors) {
        Thread thread = new Thread(() -> {
            try {
                work.run();
            } catch (Throwable e) {
                errors.add(name + ": " + e); //$NON-NLS-1$
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    /** Polls {@code condition} for up to {@value #STAGE_MILLIS} ms. */
    private static boolean await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(STAGE_MILLIS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                return false;
            }
            Thread.sleep(10);
        }
        return true;
    }

    private static boolean inFrame(Thread thread, String className, String method) {
        return Arrays.stream(thread.getStackTrace())
                .anyMatch(frame -> frame.getClassName().equals(className) && frame.getMethodName().equals(method));
    }

    /**
     * Whether {@code thread} waits for a class initialization (its top frame is
     * {@code Class.forName0}) called from {@code className.method}.
     */
    private static boolean waitsForInit(Thread thread, String className, String method) {
        StackTraceElement[] stack = thread.getStackTrace();
        return stack.length > 0 && stack[0].getClassName().equals("java.lang.Class") //$NON-NLS-1$
                && stack[0].getMethodName().equals("forName0") && inFrame(thread, className, method); //$NON-NLS-1$
    }

    private static String describe(Thread thread) {
        if (!thread.isAlive()) {
            return "ended"; //$NON-NLS-1$
        }
        return "waiting at " + Arrays.stream(thread.getStackTrace()).limit(12).map(String::valueOf) //$NON-NLS-1$
                .collect(Collectors.joining(" <- ")); //$NON-NLS-1$
    }

    private static void finish(String result, boolean staged, List<String> errors) {
        System.out.println(RESULT + result + " staged=" + staged + " errors=" + errors); //$NON-NLS-1$ //$NON-NLS-2$
        System.out.flush();
        // a thread deadlocked in a class initialization never ends
        Runtime.getRuntime().halt(0);
    }
}

package iped.rcp.core.session;

import java.util.concurrent.atomic.AtomicBoolean;

import iped.engine.data.IPEDMultiSource;

/**
 * A loan of the engine source of the case session to a long read (task T196,
 * inventory EX-11, FR-029): an export of the context menus reads one source
 * from its start to its end, by lucene ids and documents that hold only for
 * that source. In near-live mode a reload replaces the source of the session
 * and closes the replaced source one reload later; a source on loan is closed
 * only once every loan of it is returned, so a read that lasts across two
 * reloads ends on the source it started on, while the reloads go on as usual.
 * Closing the session closes its sources whatever their loans: a read of a
 * session that is gone ends with it.
 *
 * <p>
 * Return the loan when the read ends ({@link #close}, in a {@code finally} or
 * a try-with-resources): until then a source that two reloads replaced stays
 * open, with its files. Returning it more than once is harmless. Thread safe.
 *
 * @see ICaseSessionManager#borrowSource
 */
public final class SourceLoan implements AutoCloseable {

    private final IPEDMultiSource source;
    private final Runnable giveBack;
    private final AtomicBoolean returned = new AtomicBoolean();

    /**
     * @param source   the source lent
     * @param giveBack what returns the loan to the session, run once
     */
    SourceLoan(IPEDMultiSource source, Runnable giveBack) {
        this.source = source;
        this.giveBack = giveBack;
    }

    /**
     * A loan of {@code source} that holds nothing back: for the sessions whose
     * source is never replaced (the test sessions).
     */
    public static SourceLoan unmanaged(IPEDMultiSource source) {
        return new SourceLoan(source, () -> {
        });
    }

    /** The source lent: the one a reader of this loan reads, from the start to the end. */
    public IPEDMultiSource source() {
        return source;
    }

    /** Whether the loan was returned. */
    public boolean isReturned() {
        return returned.get();
    }

    /**
     * Returns the loan: a source that near-live reloads replaced meanwhile
     * closes now, unless another loan still holds it. Only the first call
     * returns it.
     */
    @Override
    public void close() {
        if (returned.compareAndSet(false, true)) {
            giveBack.run();
        }
    }
}

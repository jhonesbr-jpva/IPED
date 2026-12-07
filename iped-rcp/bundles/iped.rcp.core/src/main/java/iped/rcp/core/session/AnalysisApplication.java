package iped.rcp.core.session;

/**
 * Marks the process as the analysis application, as the legacy UI does (task
 * T119, inventory VW-20): its {@code AppMain} sets the system property
 * {@value #MARKER_PROPERTY} once it checked the Java version
 * ({@code AppMain.java:84}), and the parsers that miss an optional plugin
 * read it as "are we in the analysis application?" to log that at a lower
 * level than the processing does: the DBX parser at INFO instead of ERROR
 * ({@code OutlookDBXParser.java:50}), the JPEG 2000 check of the PDF parser at
 * INFO instead of WARN ({@code PDFTextParser.java:120}) and the RegRipper
 * check at WARN instead of ERROR ({@code RegRipperParser.java:102}). Nothing
 * else reads it.
 *
 * <p>
 * The UI marks the process when it starts ({@code LifeCycle}), and so does
 * the case session when it opens a case, the parsers being created then: the
 * session only runs in the analysis application (the processing runs in its
 * own process, {@code java -jar iped.jar}).
 */
public final class AnalysisApplication {

    /** The system property of the legacy {@code AppMain}. */
    public static final String MARKER_PROPERTY = "iped.javaVersionChecked"; //$NON-NLS-1$

    private AnalysisApplication() {
    }

    /** Sets {@value #MARKER_PROPERTY} to {@code true}, unless it is already set. */
    public static void mark() {
        if (System.getProperty(MARKER_PROPERTY) == null) {
            System.setProperty(MARKER_PROPERTY, Boolean.TRUE.toString());
        }
    }
}

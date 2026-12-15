package iped.rcp.specialized.timeline;

/**
 * The colors of the series of the time chart (task T141, inventory TL-05): the
 * default paint sequence of JFreeChart ({@code ChartColor.createDefaultPaintArray},
 * which the {@code DefaultDrawingSupplier} of the legacy legend cycles through,
 * {@code IpedLegendItemCollection.java:22-23,80-107}), as RGB integers. The
 * legacy takes the next color for each series the first time a parallel
 * population meets it, in a static map of the JVM; the RCP gives the colors in
 * the order the events appear in the counts of the session, by name
 * (inventory divergence DV-18, to approve in T058; {@link TimelineSession#colorOf}).
 *
 * <p>
 * No toolkit: the parity harness compares it with the JFreeChart sequence.
 */
public final class SeriesPalette {

    /** {@code ChartColor.createDefaultPaintArray()} of JFreeChart 1.5.3, in its order. */
    private static final int[] DEFAULT = { 0xFF5555, 0x5555FF, 0x55FF55, 0xFFFF55, 0xFF55FF, 0x55FFFF, 0xFFAFAF,
            0x808080, 0xC00000, 0x0000C0, 0x00C000, 0xC0C000, 0xC000C0, 0x00C0C0, 0x404040, 0xFF4040, 0x4040FF,
            0x40FF40, 0xFFFF40, 0xFF40FF, 0x40FFFF, 0xC0C0C0, 0x800000, 0x000080, 0x008000, 0x808000, 0x800080,
            0x008080, 0xFF8080, 0x8080FF, 0x80FF80, 0xFFFF80, 0xFF80FF, 0x80FFFF };

    private SeriesPalette() {
    }

    /** The number of colors before the sequence starts again. */
    public static int size() {
        return DEFAULT.length;
    }

    /** The {@code 0xRRGGBB} color of the series of index {@code index}, cycling as the drawing supplier does. */
    public static int rgb(int index) {
        return DEFAULT[Math.floorMod(index, DEFAULT.length)];
    }
}

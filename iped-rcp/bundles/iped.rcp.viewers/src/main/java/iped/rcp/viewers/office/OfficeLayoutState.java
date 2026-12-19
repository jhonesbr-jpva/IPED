package iped.rcp.viewers.office;

import java.util.List;

/**
 * The layout of the frame after {@link OfficeFrame#adjustLayout()} (task T095),
 * read back over UNO: what the tests and the probes check.
 *
 * @param visibleBars the bars of the legacy list ({@code ILayoutManager.ALL_BARS_URLS}
 *                    of NOA) that the layout manager of the frame still shows;
 *                    empty when every one is hidden
 * @param zoomType    the {@code ZoomType} of the view settings of a text
 *                    document ({@code DocumentZoomType}), -1 for any other
 *                    document or when it cannot be read
 */
public record OfficeLayoutState(List<String> visibleBars, int zoomType) {

    public OfficeLayoutState {
        visibleBars = visibleBars == null ? List.of() : List.copyOf(visibleBars);
    }
}

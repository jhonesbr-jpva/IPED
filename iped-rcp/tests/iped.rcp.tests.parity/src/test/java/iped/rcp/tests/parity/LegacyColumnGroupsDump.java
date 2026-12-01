package iped.rcp.tests.parity;

import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

import iped.app.ui.App;
import iped.app.ui.ResultTableModel;
import iped.app.ui.columns.ColumnsManager;
import iped.data.IIPEDSource;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.search.LoadIndexFields;
import iped.localization.LocalizedProperties;
import iped.properties.ExtraProperties;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
import iped.utils.StringUtil;

/**
 * Plain-classpath child process of {@link ColumnGroupsParityTest} (task T097,
 * parity inventory TB-07). Opens a case and prints, from the same JVM state
 * (extra attribute names, collator, locale), the column groups of the legacy
 * Swing {@code ColumnsManager} — the oracle: its own
 * {@code updateDinamicFields()} over the case — and those of the RCP
 * {@link FieldGroups}.
 *
 * <p>
 * The legacy class reads the case through the {@code App} singleton, a
 * {@code JFrame} that is created here and never shown, so it runs in its own
 * JVM: the AWT toolkit never starts in the harness JVM. Test code is outside
 * FR-031 (research R17). The {@code ColumnsManager} is created before the case
 * is handed to the {@code App}, so it does not read any saved column layout.
 *
 * <p>
 * Output, one record per line ({@code |}-separated; group indexes from 0):
 * {@code HEADLESS} (no display: nothing else is computed),
 * {@code LOCALE|tag}, {@code PSEUDO|score|header}, {@code PSEUDO|bookmark|header},
 * {@code LEGACY_GROUP|i|name}, {@code LEGACY_FIELD|i|field},
 * {@code LEGACY_DISPLAY|i|label}, {@code RCP_GROUP|i|key|label},
 * {@code RCP_FIELD|i|field}, {@code RCP_DISPLAY|i|label},
 * {@code CASE_YARA|field} and {@code DUMP_OK}.
 */
public final class LegacyColumnGroupsDump {

    private LegacyColumnGroupsDump() {
    }

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        if (GraphicsEnvironment.isHeadless()) {
            // the legacy App singleton is a JFrame
            out.println("HEADLESS");
            out.println("DUMP_OK");
            System.exit(0);
        }
        List<IIPEDSource> sources = new ArrayList<>();
        for (String dir : args) {
            sources.add(new IPEDSource(new File(dir), null, false));
        }
        IPEDMultiSource source = new IPEDMultiSource(sources);
        try {
            String[][] legacy = legacyFieldGroups(source);
            List<Group> rcp = FieldGroups.of(source);

            out.println("LOCALE|" + Locale.getDefault().toLanguageTag());
            out.println("PSEUDO|score|" + ResultTableModel.SCORE_COL);
            out.println("PSEUDO|bookmark|" + ResultTableModel.BOOKMARK_COL);
            for (int i = 0; i < legacy.length; i++) {
                out.println("LEGACY_GROUP|" + i + "|" + ColumnsManager.groupNames[i]);
                for (String field : legacy[i]) {
                    out.println("LEGACY_FIELD|" + i + "|" + field);
                }
                for (String label : legacyDisplayOrder(legacy[i])) {
                    out.println("LEGACY_DISPLAY|" + i + "|" + label);
                }
            }
            for (int i = 0; i < rcp.size(); i++) {
                Group group = rcp.get(i);
                out.println("RCP_GROUP|" + i + "|" + group.key() + "|" + group.label());
                for (String field : group.fields()) {
                    out.println("RCP_FIELD|" + i + "|" + field);
                }
                for (String field : group.displayOrder()) {
                    out.println("RCP_DISPLAY|" + i + "|" + FieldGroups.labelOf(field));
                }
            }
            TreeSet<String> caseYara = new TreeSet<>();
            for (String field : LoadIndexFields.getFields(source.getAtomicSources())) {
                if (field.startsWith(ExtraProperties.YARA_PREFIX)) {
                    caseYara.add(field);
                }
            }
            for (String field : caseYara) {
                out.println("CASE_YARA|" + field);
            }
            out.println("DUMP_OK");
        } finally {
            source.close();
        }
        // the legacy App created the AWT toolkit
        System.exit(0);
    }

    /** The legacy {@code ColumnsManager.fieldGroups} of the case. */
    private static String[][] legacyFieldGroups(IPEDMultiSource source) throws Exception {
        // App.appCase is still null here: the constructor skips the case
        ColumnsManager manager = ColumnsManager.getInstance();
        App.get().appCase = source;
        Method update = ColumnsManager.class.getDeclaredMethod("updateDinamicFields");
        update.setAccessible(true);
        update.invoke(manager);
        return manager.fieldGroups;
    }

    /**
     * Labels of a legacy group as the legacy dialogs list them
     * ({@code ColumnsManagerUI.updatePanelList}, {@code MetadataPanel.updateProps}).
     */
    private static List<String> legacyDisplayOrder(String[] fields) {
        List<String> labels = new ArrayList<>();
        for (String field : Arrays.asList(fields)) {
            labels.add(LocalizedProperties.getLocalizedField(field));
        }
        Collections.sort(labels, StringUtil.getIgnoreCaseComparator());
        return labels;
    }
}

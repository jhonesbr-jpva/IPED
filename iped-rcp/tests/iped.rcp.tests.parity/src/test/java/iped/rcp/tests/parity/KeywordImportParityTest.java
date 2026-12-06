package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.GraphicsEnvironment;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.app.ui.App;
import iped.app.ui.KeywordListImporter;
import iped.data.IItem;
import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.localization.LocaleResolver;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.KeywordImport;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.search.IMultiSearchResult;
import iped.viewers.util.ProgressDialog;

/**
 * Task T153 (inventory BU-06): "Import keywords" of the RCP
 * ({@link KeywordImport}) against the legacy {@code KeywordListImporter} over
 * the same case and the same list file. The oracle is the legacy loop itself
 * ({@code doInBackground}, run directly: its {@code done} only shows the
 * messages, saves and fills the legacy history). Compared, for the four
 * combinations of the two options and for a cancel before the first keyword:
 * the keywords read from the file (blank lines left out, lines trimmed, UTF-8),
 * the keywords with hits, the keywords the search refused, and the bookmarks
 * made (names, item counts, comments and members). The list has keywords with
 * hits taken from the case (its file types), a keyword without hits, keywords
 * the query parser refuses, a repeated keyword, accents and blank lines.
 *
 * <p>
 * Both loops change the bookmarks in memory only, and the bookmarks they make
 * are deleted after each run; the bookmark files of the case are put back
 * anyway ({@link CaseBookmarkFiles}). The legacy importer opens its progress
 * dialog on the {@code App} singleton, a {@code JFrame} created here and never
 * shown, so the comparison needs a display (skipped without one) and runs in a
 * child JVM whose only case is the copy ({@link ChildJvm}, iped-rcp/CLAUDE.md
 * §4.3). Test code is outside FR-031 (research R17). Needs {@code -Dcase.dir}
 * (a disposable copy of the reference case); skipped without it.
 */
class KeywordImportParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(KeywordImportParityTest.class);

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);

    static final String RESULT_LINE = "T153-KEYWORDS ";
    static final String SKIP_LINE = "T153-KEYWORDS-SKIP ";
    static final String FAILED_LINE = "T153-KEYWORDS-FAILED ";

    /** The name of the list file, with spaces and accents (the name of the list bookmark). */
    static final String LIST_FILE = "T153 palavras-chave ação.txt";

    @Test
    void keywordListImportsAsTheLegacyImporter(@TempDir Path temp) throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the keyword import parity");
        CaseBookmarkFiles caseBookmarks = CaseBookmarkFiles.snapshot(List.of(Path.of(caseDir)));
        List<String> lines;
        try {
            lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, caseDir, temp.toString());
        } finally {
            caseBookmarks.restore();
        }
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, RESULT_LINE).map(line -> line.substring(RESULT_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T153 keyword import: " + result);
    }

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    /**
     * Entry point of the child JVM: {@code <case> <folder of the list>}.
     * Prints the result line, or the reason to skip; on a failure it prints the
     * failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            if (GraphicsEnvironment.isHeadless()) {
                out.println(SKIP_LINE + "no display: the legacy importer opens its progress dialog on the App JFrame");
                System.exit(0);
            }
            // both UIs read the bookmark prefix from the same catalog, in the same language
            System.setProperty(LocaleResolver.LOCALE_SYS_PROP, "pt-BR");
            Locale.setDefault(Locale.forLanguageTag("pt-BR"));
            int status = 0;
            ICaseSessionManager manager = new CaseSessionService();
            try {
                CaseSession session = manager.open(List.of(Path.of(args[0])));
                out.println(new Comparison(session.getSource(), Path.of(args[1])).run());
            } catch (Skip e) {
                out.println(SKIP_LINE + e.getMessage());
            } catch (Throwable e) {
                LOGGER.error("T153 keyword import comparison failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                manager.close();
            }
            // the legacy App started the AWT toolkit, and threads of the engine
            // would keep the JVM alive after the session closed
            System.exit(status);
        }
    }

    /** A reason to skip the comparison. */
    private static final class Skip extends Exception {

        private static final long serialVersionUID = 1L;

        Skip(String message) {
            super(message);
        }
    }

    /** The legacy importer and the RCP import over the same case and list. */
    private static final class Comparison {

        private final IPEDMultiSource source;
        private final Path folder;
        private final List<String> report = new ArrayList<>();
        private MultiSearchResult all;

        Comparison(IPEDMultiSource source, Path folder) {
            this.source = source;
            this.folder = folder;
        }

        String run() throws Exception {
            all = new IPEDSearcher(source, "*").multiSearch();
            List<String> typeKeywords = typeKeywords();
            check(!typeKeywords.isEmpty(), "no file type of the case makes a keyword");
            List<String> lines = new ArrayList<>();
            lines.add("  " + typeKeywords.get(0) + "  ");
            lines.add("");
            lines.add("   ");
            lines.addAll(typeKeywords.subList(1, typeKeywords.size()));
            lines.add("t153zzqqxxkk");
            lines.add("name:(");
            lines.add("content:\"unbalanced");
            lines.add(FacetHighlightParityTest.CONTENT_QUERY);
            lines.add(typeKeywords.get(0));
            lines.add("\tação t153zzqq\t");
            Path list = folder.resolve(LIST_FILE);
            Files.write(list, lines, StandardCharsets.UTF_8);

            App.get().appCase = source;
            String prefix = legacyPrefix();
            String rcpPrefix = Messages.getString("KeywordListImporter.BookmarkPrefix", new Object[0]);
            check(prefix.equals(rcpPrefix), "bookmark prefix: legacy '" + prefix + "', RCP '" + rcpPrefix + "'");

            List<String> keywords = KeywordImport.readKeywords(list);
            Set<String> names = new LinkedHashSet<>();
            names.add(prefix + " " + list.getFileName().toString().trim());
            for (String keyword : keywords) {
                names.add(prefix + " " + keyword);
            }
            for (String name : names) {
                if (source.getMultiBookmarks().getBookmarkSet().contains(name)) {
                    throw new Skip("the case already has the bookmark " + name);
                }
            }

            int withHits = -1;
            for (boolean[] options : new boolean[][] { { true, true }, { true, false }, { false, true },
                    { false, false } }) {
                withHits = compare(list, prefix, options[0], options[1], false);
            }
            compare(list, prefix, true, true, true);
            check(withHits > 0, "no keyword of the list has hits: " + keywords);
            return RESULT_LINE + keywords.size() + " keywords, " + withHits + " with hits; "
                    + String.join("; ", report);
        }

        /** Up to three file types of the case, as {@code type:<type>} keywords. */
        private List<String> typeKeywords() {
            Set<String> types = new LinkedHashSet<>();
            int seen = 0;
            for (IItemId id : all.getIterator()) {
                if (types.size() >= 3 || seen++ > 5000) {
                    break;
                }
                IItem item = source.getItemByItemId(id);
                String type = item == null ? null : item.getType();
                if (type != null && type.matches("[a-z0-9]{2,8}")) {
                    types.add("type:" + type);
                }
            }
            return new ArrayList<>(types);
        }

        /**
         * One run of each importer with the same options; returns the number
         * of keywords with hits.
         */
        private int compare(Path list, String prefix, boolean listBookmark, boolean keywordBookmarks,
                boolean canceled) throws Exception {
            String what = "list " + listBookmark + ", each " + keywordBookmarks + (canceled ? ", canceled" : "");

            KeywordListImporter legacy = new KeywordListImporter(list.toFile(), listBookmark, keywordBookmarks);
            ((ProgressDialog) field(legacy, "progress")).close();
            if (canceled) {
                legacy.cancel(true);
            }
            Method loop = KeywordListImporter.class.getDeclaredMethod("doInBackground");
            loop.setAccessible(true);
            loop.invoke(legacy);
            List<String> legacyKeywords = strings(field(legacy, "keywords"));
            List<String> legacyHits = strings(field(legacy, "result"));
            List<String> legacyErrors = strings(field(legacy, "errors"));
            List<String> legacyBookmarks = dump(prefix);
            deleteBookmarks(prefix);

            KeywordImport.Outcome outcome = KeywordImport.run(source, KeywordImport.readKeywords(list), prefix,
                    list.getFileName().toString().trim(), listBookmark, keywordBookmarks, new KeywordImport.Progress() {
                        @Override
                        public boolean isCanceled() {
                            return canceled;
                        }

                        @Override
                        public void setMaximum(long max) {
                        }

                        @Override
                        public void setProgress(long done) {
                        }
                    });
            List<String> rcpBookmarks = dump(prefix);
            deleteBookmarks(prefix);

            check(legacyKeywords.equals(outcome.keywords()),
                    what + ": keywords read, legacy " + legacyKeywords + ", RCP " + outcome.keywords());
            check(legacyHits.equals(outcome.withHits()),
                    what + ": keywords with hits, legacy " + legacyHits + ", RCP " + outcome.withHits());
            check(legacyErrors.equals(outcome.errors()),
                    what + ": keywords refused, legacy " + legacyErrors + ", RCP " + outcome.errors());
            check(legacyBookmarks.equals(rcpBookmarks),
                    what + ": bookmarks, legacy " + legacyBookmarks + ", RCP " + rcpBookmarks);
            report.add(what + ": " + outcome.withHits().size() + " with hits, " + outcome.errors().size()
                    + " refused, " + rcpBookmarks.size() + " bookmarks");
            return outcome.withHits().size();
        }

        /** The bookmarks of the import: name, item count, comment and a checksum of the members. */
        private List<String> dump(String prefix) {
            IMultiBookmarks bookmarks = source.getMultiBookmarks();
            List<String> lines = new ArrayList<>();
            for (String name : new TreeSet<>(bookmarks.getBookmarkSet())) {
                if (!name.startsWith(prefix + " ")) {
                    continue;
                }
                IMultiSearchResult members = bookmarks.filterBookmarks(all, Set.of(name));
                lines.add(name + "|" + bookmarks.getBookmarkCount(name) + "|" + bookmarks.getBookmarkComment(name)
                        + "|" + BookmarkStateDump.membershipCrc(members));
            }
            return lines;
        }

        private void deleteBookmarks(String prefix) {
            IMultiBookmarks bookmarks = source.getMultiBookmarks();
            for (String name : new ArrayList<>(bookmarks.getBookmarkSet())) {
                if (name.startsWith(prefix + " ")) {
                    bookmarks.delBookmark(name);
                }
            }
        }

        private static String legacyPrefix() throws ReflectiveOperationException {
            Field prefix = KeywordListImporter.class.getDeclaredField("PREFIX");
            prefix.setAccessible(true);
            return (String) prefix.get(null);
        }

        private static Object field(Object target, String name) throws ReflectiveOperationException {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        }

        @SuppressWarnings("unchecked")
        private static List<String> strings(Object list) {
            return list == null ? List.of() : List.copyOf((List<String>) list);
        }

        private static void check(boolean condition, String message) {
            if (!condition) {
                throw new AssertionError(message);
            }
        }
    }
}

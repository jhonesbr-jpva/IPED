package iped.rcp.core.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import iped.engine.task.NamedEntityTask;
import iped.engine.task.regex.RegexTask;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.filters.FilterStateService;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * T096 (inventory MD-05): which facets add highlight terms and which terms,
 * against the legacy {@code MetadataPanel.getHighlightTerms} and
 * {@code removeIllegalChars} ported in this test, and how the facet filter of
 * {@link FilterStateService} carries them. No case is needed: building the
 * highlight query needs a case source, and the parity harness
 * {@code FacetHighlightParityTest} checks it over the case copy.
 *
 * <p>
 * The case copy of the harness has regex and YARA matches but no named
 * entities, so the prefix of the named-entity fields is checked here only.
 */
class FacetHighlightTest {

    /** {@code MetadataPanel.MAX_TERMS_TO_HIGHLIGHT}. */
    private static final int LEGACY_MAX_TERMS = 1024;

    @Test
    void onlyTheFieldsOfLiteralValuesHighlight() {
        for (String field : List.of(RegexTask.REGEX_PREFIX + "EMAIL", RegexTask.REGEX_PREFIX + "CREDIT_CARD",
                NamedEntityTask.NER_PREFIX + "PERSON", NamedEntityTask.NER_PREFIX + "LOCATION",
                ExtraProperties.YARA_MATCH_PREFIX + "suspicious_strings/Browsers")) {
            assertTrue(FacetHighlight.isLiteralValueField(field), field);
            FacetHighlight highlight = FacetHighlight.of(field, List.of("a value"));
            assertEquals(Set.of("a value"), highlight.terms(), field);
            assertFalse(highlight.isEmpty(), field);
            assertEquals(field, highlight.field());
        }
        // the legacy check is a case-sensitive prefix: other facets add nothing,
        // the YARA tags and rule names included
        for (String field : List.of(BasicProps.CATEGORY, BasicProps.CONTENTTYPE, BasicProps.LENGTH,
                ExtraProperties.YARA_TAGS, "yara:rule", "regex:EMAIL", "Regex", "NER", "yara:match",
                " " + RegexTask.REGEX_PREFIX + "EMAIL")) {
            assertFalse(FacetHighlight.isLiteralValueField(field), field);
            FacetHighlight highlight = FacetHighlight.of(field, List.of("a value"));
            assertTrue(highlight.isEmpty(), field);
            // no terms: no query, the source is not even looked at
            assertNull(highlight.query(null), field);
        }
        assertTrue(FacetHighlight.of(null, List.of("a value")).isEmpty());
        assertTrue(FacetHighlight.of(RegexTask.REGEX_PREFIX + "EMAIL", null).isEmpty());
        assertTrue(FacetHighlight.of(RegexTask.REGEX_PREFIX + "EMAIL", List.of()).isEmpty());
    }

    @Test
    void theNamedEntityPrefixIsTheOneOfTheParser() {
        // NamedEntityTask.NER_PREFIX is NamedEntityParser.MD_KEY_PREFIX, the
        // prefix of the metadata keys the named entities are stored under
        assertEquals("NER", NamedEntityTask.NER_PREFIX.substring(0, 3));
        assertTrue(FacetHighlight.isLiteralValueField(NamedEntityTask.NER_PREFIX + "ORGANIZATION"));
    }

    @Test
    void theTermsAreTheSelectedValuesInListOrderUpToTheLegacyCap() {
        String field = RegexTask.REGEX_PREFIX + "URL";
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) {
            values.add("value-" + i);
            if (i % 7 == 0) {
                values.add("value-" + (i / 2)); // a repeated value does not count twice
            }
        }
        FacetHighlight highlight = FacetHighlight.of(field, values);
        assertEquals(FacetHighlight.MAX_TERMS_TO_HIGHLIGHT, highlight.terms().size());
        assertEquals(LEGACY_MAX_TERMS, FacetHighlight.MAX_TERMS_TO_HIGHLIGHT);
        assertEquals(legacyTerms(field, values), new HashSet<>(highlight.terms()), "the legacy terms");
        assertEquals(values.stream().distinct().limit(LEGACY_MAX_TERMS).toList(), List.copyOf(highlight.terms()),
                "the terms in the order the panel lists the values");

        // below the cap every selected value is a term
        List<String> few = List.of("b@example.com", "a@example.com", "b@example.com");
        assertEquals(List.of("b@example.com", "a@example.com"),
                List.copyOf(FacetHighlight.of(field, few).terms()));
        assertEquals(legacyTerms(field, few), FacetHighlight.of(field, few).terms());

        // null values are skipped; the terms cannot be changed
        FacetHighlight withNull = FacetHighlight.of(field, Arrays.asList("x", null, "y"));
        assertEquals(List.of("x", "y"), List.copyOf(withNull.terms()));
        assertThrows(UnsupportedOperationException.class, () -> withNull.terms().add("z"));
    }

    @Test
    void theValuesAreReadOnlyUpToTheCapAndOnlyForLiteralFields() {
        AtomicInteger read = new AtomicInteger();
        Iterable<String> endless = () -> new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public String next() {
                return "v" + read.incrementAndGet();
            }
        };
        assertEquals(LEGACY_MAX_TERMS, FacetHighlight.of(RegexTask.REGEX_PREFIX + "IP", endless).terms().size());
        assertEquals(LEGACY_MAX_TERMS, read.get(), "values read after the cap");

        read.set(0);
        assertTrue(FacetHighlight.of(BasicProps.CATEGORY, endless).isEmpty());
        assertEquals(0, read.get(), "the values of a field that does not highlight were read");
    }

    @Test
    void illegalCharactersBecomeSpacesAsInTheLegacyPanel() {
        for (String value : List.of("john.doe@example.com", "R$ 1.234,56", "http://www.gnu.org/licenses/",
                "192.168.0.1", "plain", "", "   ", "José da Silva", "x𝐀y", "a😀b",
                "tab\tand\nnewline", "00:1A:2B:3C:4D:5E")) {
            assertEquals(legacyRemoveIllegalChars(value), FacetHighlight.removeIllegalChars(value), value);
        }
        assertEquals("john doe example com", FacetHighlight.removeIllegalChars("john.doe@example.com"));
        // a supplementary letter is kept, and its low surrogate also becomes a
        // space, as the legacy loop walks the UTF-16 units
        assertEquals("x𝐀 y", FacetHighlight.removeIllegalChars("x𝐀y"));
    }

    @Test
    void theFacetFilterCarriesTheHighlight() {
        FilterStateService filters = new FilterStateService(null);
        assertNull(filters.facetHighlight(), "no facet filter");

        FacetHighlight highlight = FacetHighlight.of(RegexTask.REGEX_PREFIX + "EMAIL", List.of("a@example.com"));
        ValueCountFilter facet = new ValueCountFilter(null, RegexTask.REGEX_PREFIX + "EMAIL", Set.of(3), highlight);
        assertSame(highlight, facet.highlight());
        assertNull(new ValueCountFilter(null, BasicProps.CATEGORY, Set.of(1)).highlight(),
                "the former constructor adds no highlight");

        filters.setResultSetFilter(FilterStateService.METADATA, facet, "Regex:EMAIL: a@example.com");
        assertSame(highlight, filters.facetHighlight());

        // a facet filter in another slot, or another filter in the facet slot,
        // highlights nothing
        filters.clear(FilterStateService.METADATA);
        assertNull(filters.facetHighlight(), "cleared facet filter");
        filters.setResultSetFilter("another", facet, "another");
        assertNull(filters.facetHighlight(), "facet filter outside the metadata slot");
        filters.setResultSetFilter(FilterStateService.METADATA, new PassThrough(), "pass");
        assertNull(filters.facetHighlight(), "a filter that is not a facet filter");

        filters.setResultSetFilter(FilterStateService.METADATA, facet, "Regex:EMAIL: a@example.com");
        filters.clearAll();
        assertNull(filters.facetHighlight(), "all filters cleared");
    }

    /** {@code MetadataPanel.getHighlightTerms} ({@code MetadataPanel.java:419-445}) over the selected values. */
    private static Set<String> legacyTerms(String field, List<String> selectedValues) {
        boolean isLiteralValueFacet = field.startsWith(RegexTask.REGEX_PREFIX)
                || field.startsWith(NamedEntityTask.NER_PREFIX)
                || field.startsWith(ExtraProperties.YARA_MATCH_PREFIX);
        if (!isLiteralValueFacet) {
            return Set.of();
        }
        Set<String> highlightTerms = new HashSet<>();
        for (String value : selectedValues) {
            highlightTerms.add(value);
            if (highlightTerms.size() >= LEGACY_MAX_TERMS) {
                break;
            }
        }
        return highlightTerms;
    }

    /** {@code MetadataPanel.removeIllegalChars} ({@code MetadataPanel.java:481-492}). */
    private static String legacyRemoveIllegalChars(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            int c = s.codePointAt(i);
            if (!Character.isLetterOrDigit(c)) {
                sb.append(' ');
            } else {
                sb.appendCodePoint(c);
            }
        }
        return sb.toString();
    }

    /** A result-set filter that is not a facet filter. */
    private static final class PassThrough implements IResultSetFilter {
        @Override
        public IMultiSearchResult filterResult(IMultiSearchResult src) {
            return src;
        }
    }
}

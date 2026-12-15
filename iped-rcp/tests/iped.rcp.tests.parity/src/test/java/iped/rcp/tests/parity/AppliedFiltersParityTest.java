package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import iped.rcp.core.filters.AppliedFilters;
import iped.rcp.core.filters.AppliedFilters.Filterer;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.specialized.parts.TimelinePart;
import iped.viewers.api.IFilterer;

/**
 * Task T235 (inventory FI-14): the names of the list of the applied filters
 * against the legacy filterers. Each filterer of the list is a legacy class
 * that is an {@code IFilterer} with the default {@code getFilterName} (the key
 * {@code <class>.filtererName}, the nested classes with a dot, read from the
 * desktop catalog of the legacy {@code iped.viewers.api.Messages} without
 * {@code MessageFormat}), and the RCP shows the very text the legacy shows, in
 * the six languages of the catalogs; the name is a translation in each of them
 * (not the English text) where the catalog has one. The slot of the time chart
 * is the one its part sets ({@code TimelinePart.TIMELINE_FILTER_SLOT}).
 */
class AppliedFiltersParityTest {

    private static final List<Locale> LOCALES = List.of(Locale.ENGLISH, Locale.forLanguageTag("pt-BR"),
            Locale.forLanguageTag("de-DE"), Locale.forLanguageTag("es-AR"), Locale.forLanguageTag("fr-FR"),
            Locale.forLanguageTag("it-IT"));

    @Test
    void theNamesAreThoseOfTheLegacyFilterersInEachLanguage() throws Throwable {
        List<Filterer> list = AppliedFilters.of(new FilterStateService(), null, false);
        assertEquals(AppliedFilters.LEGACY_IDS, list.stream().map(Filterer::id).toList());
        for (String id : AppliedFilters.LEGACY_IDS) {
            Class<?> legacy = Class.forName(id, false, getClass().getClassLoader());
            assertTrue(IFilterer.class.isAssignableFrom(legacy), id + " is a legacy filterer");
            // no legacy class of its hierarchy declares getFilterName: the default of IFilterer names it
            // (read from the class files: reflecting the methods would load the chart library of the
            // time chart, which the class path of the harness has not)
            for (Class<?> type = legacy; type != null && type.getName().startsWith("iped."); type = type
                    .getSuperclass()) {
                assertFalse(mentionsGetFilterName(type), type.getName() + " declares getFilterName");
            }
        }
        List<String> english = new ArrayList<>();
        for (Locale locale : LOCALES) {
            UiLocale.run(locale, () -> {
                iped.viewers.api.Messages.resetLocale();
                try {
                    List<String> names = new ArrayList<>();
                    for (String id : AppliedFilters.LEGACY_IDS) {
                        // the legacy IFilterer.getFilterName, as its default method computes it
                        String legacyName = iped.viewers.api.Messages.get(id.replace("$", ".") + ".filtererName");
                        String name = AppliedFilters.name(id);
                        assertEquals(legacyName, name, locale + ": the name of " + id);
                        assertFalse(name.isBlank(), locale + ": " + id);
                        names.add(name);
                    }
                    if (locale == Locale.ENGLISH) {
                        english.addAll(names);
                    } else {
                        // most names are translated; the legacy catalogs keep a few English ones
                        long translated = 0;
                        for (int i = 0; i < names.size(); i++) {
                            translated += names.get(i).equals(english.get(i)) ? 0 : 1;
                        }
                        assertTrue(translated > names.size() / 2,
                                locale + ": the names are those of the catalog of the language: " + names);
                    }
                    System.out.println("T235 filterer names " + locale + ": " + names);
                } finally {
                    iped.viewers.api.Messages.resetLocale();
                }
            });
        }
        assertNotEquals(List.of(), english);
    }

    /** Whether the class file of {@code type} has the name {@code getFilterName} in its constant pool. */
    private static boolean mentionsGetFilterName(Class<?> type) throws IOException {
        String file = type.getName().substring(type.getName().lastIndexOf('.') + 1) + ".class";
        try (InputStream in = type.getResourceAsStream(file)) {
            assertTrue(in != null, "the class file of " + type.getName());
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1).contains("getFilterName");
        }
    }

    @Test
    void theSlotOfTheTimeChartIsTheOneOfItsPart() {
        assertEquals(TimelinePart.TIMELINE_FILTER_SLOT, AppliedFilters.TIME_CHART_SLOT);
    }
}

package org.schabi.newpipe.settings.preferencesearch;

import org.apache.commons.text.similarity.FuzzyScore;

import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class PreferenceFuzzySearchFunction
        implements PreferenceSearchConfiguration.PreferenceSearchFunction {
    private static final FuzzyScore FUZZY_SCORE = new FuzzyScore(Locale.ROOT);
    private static final Pattern ACCENTS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACES = Pattern.compile("[\\p{Z}\\s]+");
    private static final int MAX_RESULTS = 20;

    @Override
    public Stream<PreferenceSearchItem> search(
            final Stream<PreferenceSearchItem> allAvailable,
            final String keyword
    ) {
        final String query = normalize(keyword);
        if (query.isEmpty()) {
            return Stream.empty();
        }

        final List<ScoredItem> directMatches = allAvailable.map(item -> new ScoredItem(
                        item, directScore(item, query), fuzzyScore(item, query)))
                .collect(Collectors.toList());
        final boolean hasDirectMatch = directMatches.stream().anyMatch(item -> item.direct() > 0);
        return directMatches.stream()
                .filter(item -> hasDirectMatch ? item.direct() > 0 : item.fuzzy() >= 0.6)
                .sorted(Comparator.comparingInt(ScoredItem::direct).reversed()
                        .thenComparing(Comparator.comparingDouble(ScoredItem::fuzzy).reversed())
                        .thenComparing(match -> normalize(match.item().getTitle()))
                        .thenComparing(match -> match.item().getBreadcrumbs())
                        .thenComparing(match -> match.item().getKey())
                        .thenComparingInt(match -> match.item().getSearchIndexItemResId()))
                .limit(MAX_RESULTS)
                .map(ScoredItem::item);
    }

    private static int directScore(final PreferenceSearchItem item, final String query) {
        final String title = normalize(item.getTitle());
        final String keywords = normalize(item.getKeywords());
        if (title.equals(query)) {
            return 6;
        }
        if (Stream.of(keywords.split("\\|")).map(String::trim).anyMatch(query::equals)) {
            return 5;
        }
        if (title.startsWith(query)) {
            return 4;
        }
        if (title.contains(query) || keywords.contains(query)) {
            return 3;
        }
        if (normalize(item.getBreadcrumbs()).contains(query)) {
            return 2;
        }
        if (item.getAllRelevantSearchFields().stream().map(PreferenceFuzzySearchFunction::normalize)
                .anyMatch(field -> field.contains(query))) {
            return 1;
        }
        return 0;
    }

    private static double fuzzyScore(final PreferenceSearchItem item, final String query) {
        if (query.length() < 4) {
            return 0;
        }
        final int maxScore = query.length() * 3 - 2;
        return item.getAllRelevantSearchFields().stream()
                .mapToInt(field -> FUZZY_SCORE.fuzzyScore(normalize(field), query))
                .max()
                .orElse(0) / (double) maxScore;
    }

    private static String normalize(final String input) {
        final String folded = Normalizer.normalize(input.toLowerCase(Locale.ROOT),
                Normalizer.Form.NFKD);
        return SPACES.matcher(ACCENTS.matcher(folded).replaceAll("")).replaceAll(" ").trim();
    }

    private record ScoredItem(PreferenceSearchItem item, int direct, double fuzzy) {
    }
}

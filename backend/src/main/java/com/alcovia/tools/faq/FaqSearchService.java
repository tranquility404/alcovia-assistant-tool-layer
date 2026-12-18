package com.alcovia.tools.faq;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.FaqRecord;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Searches program FAQs with audience enforcement BEFORE ranking, deduplication to the newest
 * {@code updated_at} version per normalized question (F017 supersedes F002, F018 supersedes F003),
 * and a strict relevance threshold so unrelated queries return an empty list instead of a guess.
 */
@Service
public class FaqSearchService {

    private static final Set<String> STOP_WORDS = Set.of(
        "a", "an", "the", "is", "are", "was", "were", "be", "to", "of", "in", "on", "at",
        "for", "with", "about", "how", "what", "when", "where", "who", "why", "do", "does",
        "did", "can", "could", "i", "my", "me", "we", "our", "you", "your", "it", "this",
        "that", "there", "if", "or", "and", "up", "from", "into", "get", "have", "has", "any"
    );

    private static final Map<String, Set<String>> SYNONYMS = Map.ofEntries(
        Map.entry("refund", Set.of("refund", "refunds", "money", "cancel", "cancellation")),
        Map.entry("reschedule", Set.of("reschedule", "rescheduling", "move", "postpone", "shift")),
        Map.entry("break", Set.of("break", "holiday", "holidays", "vacation", "closed", "christmas", "winter")),
        Map.entry("pause", Set.of("pause", "paused", "freeze", "hold")),
        Map.entry("long", Set.of("long", "duration", "minutes", "length")),
        Map.entry("miss", Set.of("miss", "missed", "skip", "skipped", "absent")),
        Map.entry("pay", Set.of("pay", "payment", "payments", "upi", "card", "instalment", "instalments", "installment")),
        Map.entry("sibling", Set.of("sibling", "brother", "sister", "second")),
        Map.entry("college", Set.of("college", "university", "applications", "application")),
        Map.entry("contact", Set.of("contact", "reach", "message", "whatsapp", "support", "hours")),
        Map.entry("download", Set.of("download", "install", "app")),
        Map.entry("sla", Set.of("sla", "escalation", "escalations", "acknowledge")),
        Map.entry("retention", Set.of("retention", "renewal"))
    );

    private static final double MIN_SCORE_THRESHOLD = 1.0;

    private final DataStore dataStore;
    private final AuthorizationService authz;

    public FaqSearchService(DataStore dataStore, AuthorizationService authz) {
        this.dataStore = dataStore;
        this.authz = authz;
    }

    public List<FaqRecord> search(Caller caller, String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }

        // 1. Audience filter FIRST so restricted FAQs never affect ranking or leak
        // 2. Deduplicate by normalized question keeping only the latest updated_at record
        Map<String, FaqRecord> latestByQuestion = new LinkedHashMap<>();
        for (FaqRecord faq : dataStore.getAllFaqs()) {
            if (!authz.canViewFaq(caller, faq)) {
                continue;
            }
            String qKey = normalizeQuestion(faq.question());
            FaqRecord existing = latestByQuestion.get(qKey);
            if (existing == null || faq.updatedAt().isAfter(existing.updatedAt())) {
                latestByQuestion.put(qKey, faq);
            }
        }

        Set<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) {
            return List.of();
        }
        Set<String> expandedQuery = expandSynonyms(queryTokens);
        String queryLower = query.trim().toLowerCase(Locale.ROOT);

        record ScoredFaq(FaqRecord faq, double score) {}
        List<ScoredFaq> matches = new ArrayList<>();

        for (FaqRecord faq : latestByQuestion.values()) {
            String questionLower = faq.question().toLowerCase(Locale.ROOT);
            Set<String> questionTokens = tokenize(faq.question());
            Set<String> answerTokens = tokenize(faq.answer());

            double score = 0.0;
            if (questionLower.contains(queryLower) || queryLower.contains(questionLower.replace("?", ""))) {
                score += 6.0;
            }

            long exactQuestionHits = queryTokens.stream().filter(questionTokens::contains).count();
            long exactAnswerHits = queryTokens.stream().filter(answerTokens::contains).count();
            score += exactQuestionHits * 2.5 + exactAnswerHits * 0.8;

            // Bonus for synonym overlap when exact words differ (e.g. "money back" -> refund)
            Set<String> questionExpanded = expandSynonyms(questionTokens);
            long synonymHits = expandedQuery.stream()
                .filter(t -> !queryTokens.contains(t))
                .filter(t -> questionExpanded.contains(t) || questionTokens.contains(t))
                .count();
            score += synonymHits * 1.4;

            // Coverage check: prevent single generic words (like "discount" in "retention discount"
            // or "session" in "how long is a mentor session") from returning unrelated entries
            long distinctQueryMatched = queryTokens.stream()
                .filter(t -> questionExpanded.contains(t) || answerTokens.contains(t))
                .count();
            double coverage = (double) distinctQueryMatched / queryTokens.size();

            boolean hasQuestionSignal = exactQuestionHits >= 1 || synonymHits >= 1 || questionLower.contains(queryLower);
            boolean enoughCoverage = queryTokens.size() == 1 || coverage >= 0.6 || questionLower.contains(queryLower);
            if (score >= MIN_SCORE_THRESHOLD && hasQuestionSignal && enoughCoverage) {
                matches.add(new ScoredFaq(faq, score));
            }
        }

        matches.sort(Comparator.comparingDouble(ScoredFaq::score).reversed()
            .thenComparing(sf -> sf.faq().updatedAt(), Comparator.reverseOrder())
            .thenComparing(sf -> sf.faq().faqId()));

        if (matches.isEmpty()) {
            return List.of();
        }
        double topScore = matches.get(0).score();
        double relativeFloor = Math.max(MIN_SCORE_THRESHOLD, topScore * 0.5);
        return matches.stream()
            .filter(sf -> sf.score() >= relativeFloor)
            .map(ScoredFaq::faq)
            .toList();
    }

    private static String normalizeQuestion(String q) {
        return q.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").replaceAll("\\s+", " ");
    }

    private static Set<String> tokenize(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\s-]", " ")
                .split("\\s+"))
            .map(String::trim)
            .filter(t -> t.length() > 1 && !STOP_WORDS.contains(t))
            .map(FaqSearchService::stem)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> expandSynonyms(Set<String> tokens) {
        Set<String> out = new LinkedHashSet<>(tokens);
        for (String token : tokens) {
            for (var entry : SYNONYMS.entrySet()) {
                Set<String> groupStemmed = entry.getValue().stream()
                    .map(FaqSearchService::stem)
                    .collect(Collectors.toSet());
                if (groupStemmed.contains(token)) {
                    out.addAll(groupStemmed);
                }
            }
        }
        return out;
    }

    private static String stem(String word) {
        if (word.endsWith("ing") && word.length() > 5) {
            return word.substring(0, word.length() - 3);
        }
        if (word.endsWith("ed") && word.length() > 4) {
            return word.substring(0, word.length() - 2);
        }
        if (word.endsWith("s") && !word.endsWith("ss") && word.length() > 3) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }
}

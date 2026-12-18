package com.alcovia.tools.tools.internal;

import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.FaqRecord;
import com.alcovia.tools.faq.FaqSearchService;
import com.alcovia.tools.tools.ToolHandler;
import com.alcovia.tools.tools.ToolSpec;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class SearchFaqsTool implements ToolHandler {

    private static final Set<String> ALLOWED_ARGS = Set.of("query");

    private static final ToolSpec SPEC = new ToolSpec(
        "search_faqs",
        "Search Alcovia program FAQs and policies (e.g., rescheduling, refunds, winter break, workshops, payments). "
            + "Only the newest version of each policy is returned, and internal-only FAQs are hidden from teens and "
            + "parents. If no relevant FAQ exists (or the topic is internal-only), 'results' is empty — tell the user "
            + "honestly instead of guessing." + ToolSupport.COMMON_ERRORS_DOC,
        ToolSupport.schema(
            Map.of("query", ToolSupport.stringProp("Natural-language search query, e.g. 'how long is a mentor session'.")),
            List.of("query")
        )
    );

    private final FaqSearchService faqSearchService;

    public SearchFaqsTool(FaqSearchService faqSearchService) {
        this.faqSearchService = faqSearchService;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public Object execute(Caller caller, Map<String, Object> args) {
        ToolSupport.rejectUnknownArgs(args, ALLOWED_ARGS);
        String query = ToolSupport.requireString(args, "query");

        List<Map<String, Object>> results = new ArrayList<>();
        for (FaqRecord faq : faqSearchService.search(caller, query)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("faq_id", faq.faqId());
            m.put("question", faq.question());
            m.put("answer", faq.answer());
            m.put("updated_at", DataStore.formatDate(faq.updatedAt()));
            results.add(m);
        }
        return Map.of("results", results);
    }
}

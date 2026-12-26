package io.nevis.search.inference;

public final class QueryPrompt {
    private static final String PROMPT = "Instruct: Given a financial advisor’s search, retrieve records that would substantiate "
            + "the requested fact or provide the information sought. Prefer the actual record over correspondence requesting it.\nQuery: ";

    private QueryPrompt() {}

    public static String format(String query) {
        return PROMPT + query;
    }
}

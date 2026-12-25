package io.nevis.search.inference;

public interface Generator {
    String purpose(String heading);
    String summarize(String content);
}

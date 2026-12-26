package io.nevis.search.persistence;

public record SearchCandidate(String id, String clientId, String title, int seq, String source,
                              boolean record, String hint, double similarity, double purposeSimilarity,
                              String status, String summary) {}

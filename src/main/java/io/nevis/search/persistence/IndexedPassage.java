package io.nevis.search.persistence;

public record IndexedPassage(String source, float[] vector, boolean record, String hint, float[] purposeVector) {}

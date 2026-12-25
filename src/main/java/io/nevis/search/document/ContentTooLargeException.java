package io.nevis.search.document;

public final class ContentTooLargeException extends RuntimeException {
    public ContentTooLargeException(String reason) { super(reason); }
}

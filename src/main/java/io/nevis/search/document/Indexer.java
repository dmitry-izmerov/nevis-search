package io.nevis.search.document;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.nevis.search.inference.Embeddings;
import io.nevis.search.inference.Generator;
import io.nevis.search.inference.QueryPrompt;
import io.nevis.search.persistence.IndexedPassage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import static io.nevis.search.text.TextTokens.WHITESPACE;

@Service
class Indexer implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Indexer.class);

    private static final String ROLE = "Instruct: Retrieve passages of this kind.\nQuery: ";
    private static final String CONTEXT = "A client submits the following record to their financial adviser as supporting evidence.\n";
    private static final int MAX_AUGMENTED_WORDS = 32;
    private final int maxHints;
    private final Embeddings embeddings;
    private final Generator generator;
    private final PassageSplitter splitter;
    private final ExecutorService pool;
    private final Cache<Key, String> cache;
    private final float[][] roles;

    record Key(String client, String heading) {}
    record Index(List<IndexedPassage> passages, Map<Key, String> staged) {}

    Indexer(Embeddings embeddings, Generator generator, PassageSplitter splitter, IndexingProperties settings) {
        this.maxHints = settings.maxHints();
        this.cache = Caffeine.newBuilder()
                .maximumSize(settings.cacheSize())
                .expireAfterWrite(settings.cacheTtl())
                .build();
        this.pool = Executors.newFixedThreadPool(settings.workers());
        this.embeddings = embeddings;
        this.generator = generator;
        this.splitter = splitter;
        this.roles = new float[][]{
            embeddings.embed(ROLE + "An actual record or document identifying a client, substantiating a fact or describing a financial transaction."),
            embeddings.embed(ROLE + "A reminder, checklist or instructions asking the recipient for missing documents or information."),
            embeddings.embed(ROLE + "A generic section heading, introductory text or administrative contact information without any supporting record.")
        };
    }

    Index prepare(String client, List<PassageSplitter.Part> parts) {
        Map<String, float[]> vectors = new HashMap<>();
        embed(parts.stream().map(PassageSplitter.Part::text).map(Indexer::modelText).toList(), vectors);
        Map<String, float[]> candidates = new LinkedHashMap<>();
        Map<String, String> titles = new HashMap<>();
        for (var part : parts) {
            var vector = vectors.get(modelText(part.text()));
            // The classifier can confuse a standalone document name with a generic heading.
            if (!part.opening() || (!isRecord(part.text(), vector) && !PassageSplitter.shortLabel(part.text()))) continue;
            String title = splitter.heading(part.text());
            if (title.isBlank()) continue;
            candidates.putIfAbsent(title, vector);
            titles.put(part.text(), title);
        }

        Map<Key, String> staged = new HashMap<>();
        Map<String, String> hints = new HashMap<>();
        int cacheHits = 0;
        for (String title : diverse(candidates, maxHints)) {
            var key = new Key(client, title);
            String hint = cache.getIfPresent(key);
            if (hint == null) {
                hint = generator.purpose(title);
                staged.put(key, hint);
            } else {
                cacheHits++;
            }
            hints.put(title, hint);
        }

        Map<String, String> augmented = new HashMap<>();
        List<String> extra = new ArrayList<>();
        hints.values().stream().filter(hint -> !hint.isBlank()).map(Indexer::purposeInput).forEach(extra::add);
        titles.forEach((source, title) -> {
            String hint = hints.get(title);
            if (hint != null && isRecord(source, vectors.get(modelText(source)))
                    && WHITESPACE.split(source).length <= MAX_AUGMENTED_WORDS) {
                String label = modelText(source);
                String text = hint.isEmpty() ? label : label + " Purpose: " + hint;
                augmented.put(source, text);
                extra.add(text);
                extra.add(CONTEXT + label);
            }
        });
        embed(extra, vectors);

        List<IndexedPassage> result = new ArrayList<>();
        for (var part : parts) {
            String text = part.text();
            float[] original = vectors.get(modelText(text));
            String hint = part.opening() ? hints.getOrDefault(titles.get(text), "") : "";
            var vector = part.opening() && augmented.containsKey(text)
                    ? average(vectors.get(augmented.get(text)), vectors.get(CONTEXT + modelText(text))) : original;
            float[] purpose = hint.isBlank() ? null : vectors.get(purposeInput(hint));
            result.add(new IndexedPassage(text, vector, isRecord(text, original), hint, purpose));
        }
        log.debug("Index prepared passages={} vectors={} cacheHits={} modelCalls={}",
                result.size(), vectors.size(), cacheHits, hints.size() - cacheHits);
        return new Index(result, staged);
    }

    private static String purposeInput(String hint) {
        return QueryPrompt.format(hint.toLowerCase(Locale.ROOT).replaceFirst("[.!?]+$", ""));
    }

    void publish(Index index) { cache.putAll(index.staged()); }

    // Whitespace in a wrapped label should not change its vector or its record classification.
    private static String modelText(String text) {
        return text.contains("\n") && PassageSplitter.shortLabel(text)
                ? WHITESPACE.matcher(text).replaceAll(" ") : text;
    }

    private boolean isRecord(String text, float[] v) {
        double support = Embeddings.dot(v, roles[0]);
        if (support < Embeddings.dot(v, roles[1])) return false;
        // A standalone label can itself be the entire submitted document.
        return support >= Embeddings.dot(v, roles[2]) || (PassageSplitter.shortLabel(text) && WHITESPACE.matcher(text).find());
    }

    private void embed(List<String> texts, Map<String, float[]> vectors) {
        Map<String, CompletableFuture<float[]>> tasks = new LinkedHashMap<>();
        texts.stream().distinct().filter(s -> !vectors.containsKey(s))
                .sorted(Comparator.comparingInt(String::length).reversed())
                .forEach(s -> tasks.put(s, CompletableFuture.supplyAsync(() -> embeddings.embed(s), pool)));
        CompletableFuture.allOf(tasks.values().toArray(CompletableFuture[]::new)).join();
        tasks.forEach((s, f) -> vectors.put(s, f.join()));
    }

    private static float[] average(float[] a, float[] b) {
        float[] result = new float[a.length];
        for (int i = 0; i < a.length; i++) result[i] = (a[i] + b[i]) / 2;
        return result;
    }

    // Keep the first opening, then prefer the least similar remaining opening.
    static List<String> diverse(Map<String, float[]> candidates, int maxHints) {
        if (candidates.size() <= maxHints) return List.copyOf(candidates.keySet());
        var remaining = new LinkedHashMap<String, Double>();
        candidates.keySet().forEach(k -> remaining.put(k, -Double.MAX_VALUE));
        List<String> selected = new ArrayList<>();
        while (selected.size() < maxHints) {
            String next = Collections.min(remaining.entrySet(), Map.Entry.comparingByValue()).getKey();
            selected.add(next);
            remaining.remove(next);
            remaining.replaceAll((k, d) -> Math.max(d, Embeddings.dot(candidates.get(k), candidates.get(next))));
        }
        return selected;
    }

    @Override
    public void close() {
        pool.close();
    }
}

package io.nevis.search.document;

import java.util.LinkedHashMap;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IndexerTest {
    private static final String DISTINCT_HEADING = "other";

    @Test
    void stableSelectionBoundsGeneration() {
        int limit = 12;
        var candidates = new LinkedHashMap<String, float[]>();
        for (int i=0; i<20; i++) candidates.put("key"+i, new float[]{1, 0});
        candidates.put(DISTINCT_HEADING, new float[]{0, 1});
        assertThat(Indexer.diverse(candidates, limit)).hasSize(limit).startsWith("key0", DISTINCT_HEADING);
    }
}

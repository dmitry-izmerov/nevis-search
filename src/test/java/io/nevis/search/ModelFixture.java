package io.nevis.search;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

public final class ModelFixture {
    public static final String MODEL_DIR = "MODEL_DIR";

    private ModelFixture() {}

    public static Path directory() {
        return Path.of(System.getenv(MODEL_DIR));
    }

    public static HuggingFaceTokenizer tokenizer() throws IOException {
        String disabled = Boolean.FALSE.toString();
        return HuggingFaceTokenizer.newInstance(directory().resolve("tokenizer.json"),
                Map.of("truncation", disabled, "padding", disabled));
    }
}

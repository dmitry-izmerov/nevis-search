package io.nevis.search.inference;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OrtException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class InferenceConfiguration {
    private final Path modelDir;
    private final String ollamaUrl;

    InferenceConfiguration(
            @Value("${nevis.model-dir}")
            Path modelDir,
            @Value("${nevis.ollama-url}")
            String ollamaUrl) {
        this.modelDir = modelDir;
        this.ollamaUrl = ollamaUrl;
    }

    @Bean
    HuggingFaceTokenizer tokenizer() throws IOException {
        return load(modelDir.resolve("tokenizer.json"));
    }

    @Bean
    OnnxEmbeddings embeddings(HuggingFaceTokenizer tokenizer, EmbeddingProperties settings) throws OrtException {
        return new OnnxEmbeddings(modelDir.resolve("model.onnx"), tokenizer, settings);
    }

    @Bean
    OllamaGenerator generator(GenerationProperties settings, SummaryProperties preview) throws IOException {
        return new OllamaGenerator(ollamaUrl, load(modelDir.resolve("generator.json")), settings, preview);
    }

    private static HuggingFaceTokenizer load(Path file) throws IOException {
        String disabled = Boolean.FALSE.toString();
        return HuggingFaceTokenizer.newInstance(file, Map.of("truncation", disabled, "padding", disabled));
    }
}

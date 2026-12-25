package io.nevis.search.inference;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.LongStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class OnnxEmbeddings implements Embeddings, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(OnnxEmbeddings.class);

    // The exported model and pgvector schema fix the vector dimension.
    private static final int DIMENSIONS = 1024;
    private final int maxTokens;
    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final HuggingFaceTokenizer tokenizer;
    private final Set<String> outputs;

    OnnxEmbeddings(Path model, HuggingFaceTokenizer tokenizer, EmbeddingProperties settings) throws OrtException {
        this.maxTokens = settings.maxTokens();
        this.tokenizer = tokenizer;
        try (var options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(settings.intraOpThreads());
            options.setInterOpNumThreads(settings.interOpThreads());
            options.addConfigEntry("session.intra_op.allow_spinning", "0");
            session = environment.createSession(model.toString(), options);
            outputs = Set.of(session.getOutputNames().iterator().next());
        }
        log.info("ONNX model loaded dimensions={} maxTokens={}", DIMENSIONS, maxTokens);
    }

    @Override
    public float[] embed(String text) {
        long[] ids = tokenizer.encode(text, true, false).getIds();
        if (ids.length > maxTokens) {
            log.debug("Embedding input truncated tokens={} limit={}", ids.length, maxTokens);
            ids = Arrays.copyOf(ids, maxTokens);
        }
        long[] mask = new long[ids.length];
        Arrays.fill(mask, 1);
        long[] positions = LongStream.range(0, ids.length).toArray();
        // One independent sequence per call, with an empty KV cache for each layer.
        try (var tokens = tensor(ids);
             var attention = tensor(mask);
             var indices = tensor(positions);
             var empty = OnnxTensor.createTensor(environment, FloatBuffer.allocate(0), new long[]{1, 8, 0, 128})) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            for (String name : session.getInputNames()) {
                inputs.put(name, switch (name) {
                    case "input_ids" -> tokens;
                    case "attention_mask" -> attention;
                    case "position_ids" -> indices;
                    default -> empty;
                });
            }
            try (var result = session.run(inputs, outputs)) {
                var buffer = ((OnnxTensor) result.get(0)).getFloatBuffer();
                float[] last = new float[DIMENSIONS];
                buffer.get(buffer.limit() - last.length, last);
                double norm = Math.sqrt(Embeddings.dot(last, last));
                if (!Double.isFinite(norm) || norm == 0) throw new IllegalStateException("Invalid embedding");
                for (int i = 0; i < last.length; i++) last[i] /= norm;
                return last;
            }
        } catch (OrtException e) {
            throw new IllegalStateException("Embedding failed", e);
        }
    }

    private OnnxTensor tensor(long[] values) throws OrtException {
        return OnnxTensor.createTensor(environment, new long[][]{values});
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}

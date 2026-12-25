package io.nevis.search.inference;

import io.nevis.search.ModelFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static io.nevis.search.TestDocuments.UTILITY_BILL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@EnabledIfEnvironmentVariable(named = ModelFixture.MODEL_DIR, matches = ".+")
class InferenceTest {
    @Test
    void matchesPilot() throws Exception {
        try (var tok = ModelFixture.tokenizer();
             var model = new OnnxEmbeddings(ModelFixture.directory().resolve("model.onnx"), tok, new EmbeddingProperties(256, 1, 1))) {
            assertThat(tok.encode(UTILITY_BILL, true, false).getIds()).containsExactly(19199, 4031, 151643);
            assertThat(tok.encode(UTILITY_BILL, false, false).getIds()).containsExactly(19199, 4031);
            var vector = model.embed(UTILITY_BILL);
            assertThat(vector).hasSize(1024);
            assertThat(Embeddings.dot(vector, vector)).isCloseTo(1, within(0.00001));
            float[] pilot = {-.05916779f, -.05059442f, -.01766469f, -.05155097f,
                    .03315587f, -.01155838f, -.01222246f, .04439127f};
            for (int i = 0; i < pilot.length; i++) assertThat(vector[i]).isCloseTo(pilot[i], within(.002f));
        }
    }
}

package io.nevis.search.inference;

public interface Embeddings {
    float[] embed(String text);

    static double dot(float[] a, float[] b) {
        double product = 0;
        for (int i = 0; i < a.length; i++) product += a[i] * b[i];
        return product;
    }
}

package io.nevis.search.api;

import io.nevis.search.document.ContentTooLargeException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

@ControllerAdvice
class BodyLimit extends RequestBodyAdviceAdapter {
    private static final String LIMIT_EXCEEDED = "HTTP body byte limit exceeded";
    private final int max;

    BodyLimit(
            @Value("${nevis.max-body-bytes}")
            int max) {
        if (max < 1 || max == Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid body limit");
        this.max = max;
    }

    @Override
    public boolean supports(MethodParameter parameter, Type type,
                            Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage input, MethodParameter parameter,
            Type type, Class<? extends HttpMessageConverter<?>> converter) throws IOException {
        if (input.getHeaders().getContentLength() > max) throw new ContentTooLargeException(LIMIT_EXCEEDED);
        byte[] bytes = input.getBody().readNBytes(max + 1);
        if (bytes.length > max) throw new ContentTooLargeException(LIMIT_EXCEEDED);
        return new HttpInputMessage() {
            @Override
            public InputStream getBody() {
                return new ByteArrayInputStream(bytes);
            }

            @Override
            public HttpHeaders getHeaders() {
                return input.getHeaders();
            }
        };
    }
}

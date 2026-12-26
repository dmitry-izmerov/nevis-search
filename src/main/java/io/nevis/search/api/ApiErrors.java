package io.nevis.search.api;

import io.nevis.generated.model.ApiError;
import io.nevis.search.document.ContentTooLargeException;
import io.nevis.search.document.IndexingProperties;
import io.nevis.search.document.UploadService;
import jakarta.validation.ConstraintViolationException;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    private static final String INVALID_REQUEST = "Invalid request";
    private static final String INTERNAL_ERROR = "Internal server error";
    private final String retryAfter;

    ApiErrors(IndexingProperties settings) {
        this.retryAfter = Integer.toString(settings.retryAfterSeconds());
    }

    @ExceptionHandler({IllegalArgumentException.class, ConstraintViolationException.class})
    ResponseEntity<ApiError> invalid(Exception exception) {
        log.debug("Invalid request error={}", exception.getClass().getSimpleName());
        return ResponseEntity.badRequest().body(new ApiError(INVALID_REQUEST));
    }

    @ExceptionHandler(ContentTooLargeException.class)
    ResponseEntity<ApiError> tooLarge(ContentTooLargeException e) {
        log.debug("Request size limit exceeded");
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(new ApiError(e.getMessage()));
    }

    @ExceptionHandler(UploadService.UnknownClient.class)
    ResponseEntity<ApiError> missing() {
        log.debug("Upload rejected for unknown client");
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("Unknown client"));
    }

    @ExceptionHandler(UploadService.Unavailable.class)
    ResponseEntity<ApiError> unavailable(UploadService.Unavailable exception) {
        boolean busy = exception.getCause() == null;
        if (busy) {
            log.warn("Upload capacity reached retryAfterSeconds={}", retryAfter);
        } else {
            log.warn("Indexing failed retryAfterSeconds={} error={}", retryAfter,
                    NestedExceptionUtils.getMostSpecificCause(exception).getClass().getSimpleName());
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, retryAfter)
                .body(new ApiError(busy ? "Upload capacity reached" : "Indexing unavailable"));
    }

    @ExceptionHandler(Exception.class)
    @Nullable
    ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
        return handleExceptionInternal(exception, null, HttpHeaders.EMPTY, HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    @Override
    @Nullable
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception,
            @Nullable
            Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, WebRequest.SCOPE_REQUEST);
        if (status.is5xxServerError()) {
            Throwable cause = NestedExceptionUtils.getMostSpecificCause(exception);
            log.error("Request failed status={} route={} error={}\n{}", status.value(), route,
                    cause.getClass().getName(), stackFrames(cause));
        } else {
            log.debug("Request rejected status={} route={} error={}", status.value(), route,
                    exception.getClass().getSimpleName());
        }
        return super.handleExceptionInternal(exception, body, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> createResponseEntity(
            @Nullable
            Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        return new ResponseEntity<>(new ApiError(messageFor(status)), headers, status);
    }

    // Database and model exception messages can contain client data.
    private static String stackFrames(Throwable cause) {
        return Arrays.stream(cause.getStackTrace())
                .map(frame -> "\tat " + frame)
                .collect(Collectors.joining("\n"));
    }

    private static String messageFor(HttpStatusCode status) {
        if (status.is5xxServerError()) return INTERNAL_ERROR;
        if (status.value() == HttpStatus.BAD_REQUEST.value()) return INVALID_REQUEST;
        HttpStatus known = HttpStatus.resolve(status.value());
        return known == null ? "Request failed" : known.getReasonPhrase();
    }
}

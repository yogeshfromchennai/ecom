package com.shopkube.cart;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * The single {@code {"error": "<message>"}} shape of api.md (copy of auth-service's handler). Every message
 * is a constant: exception messages are never returned or logged, because request and Jackson errors quote
 * the input (SEC-7).
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    public static final String INVALID_REQUEST = "Invalid request";
    public static final String UNAUTHORIZED = "Unauthorized";
    public static final String FORBIDDEN = "Forbidden";
    public static final String NOT_FOUND = "Not found";
    public static final String METHOD_NOT_ALLOWED = "Method not allowed";
    public static final String UNSUPPORTED_MEDIA_TYPE = "Unsupported media type";
    public static final String SERVER_ERROR = "Internal server error";

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    record ErrorBody(String error) {
    }

    /** For filters and security handlers, which run outside Spring MVC's exception handling. */
    public static void write(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JsonNodeFactory.instance.objectNode().put("error", message).toString());
    }

    /** Bad JSON, or a path id that is not a number. A type mismatch is not an {@link ErrorResponse}. */
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> invalidRequest() {
        return error(HttpStatus.BAD_REQUEST, HttpHeaders.EMPTY, INVALID_REQUEST);
    }

    /** Spring's own request errors keep their status and headers; anything else is a 500 with no detail. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> other(Exception e) {
        if (e instanceof ErrorResponse response && !response.getStatusCode().is5xxServerError()) {
            return error(response.getStatusCode(), response.getHeaders(), messageFor(response.getStatusCode()));
        }
        LOG.error("unhandled_error type={}", e.getClass().getName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, HttpHeaders.EMPTY, SERVER_ERROR);
    }

    private static String messageFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> INVALID_REQUEST;
        };
    }

    /** The content type is fixed so that an unusual {@code Accept} header cannot turn an error into another. */
    private static ResponseEntity<ErrorBody> error(HttpStatusCode status, HttpHeaders headers, String message) {
        return ResponseEntity.status(status)
                .headers(headers)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody(message));
    }
}

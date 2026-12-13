package com.shopkube.auth.web;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.shopkube.auth.user.InvalidCredentialsException;
import com.shopkube.auth.user.InvalidPasswordException;
import com.shopkube.auth.user.InvalidUsernameException;
import com.shopkube.auth.user.StoreUnavailableException;
import com.shopkube.auth.user.UsernameTakenException;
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

/**
 * The single {@code {"error": "<message>"}} shape of api.md. Every message is a constant: exception messages
 * are never returned or logged, because request and Jackson errors quote the input (SEC-6).
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    static final String USERNAME_RULE = "Username must be 3-32 characters: letters, digits, . _ -";
    static final String PASSWORD_RULE = "Password must be 8-72 characters and contain a letter and a digit";
    static final String USERNAME_TAKEN = "Username already taken";
    static final String BAD_LOGIN = "Invalid username or password";
    static final String INVALID_REQUEST = "Invalid request";
    static final String UNAUTHORIZED = "Unauthorized";
    static final String NOT_FOUND = "Not found";
    static final String METHOD_NOT_ALLOWED = "Method not allowed";
    static final String TOO_LARGE = "Request too large";
    static final String UNSUPPORTED_MEDIA_TYPE = "Unsupported media type";
    static final String UNAVAILABLE = "Service unavailable";
    static final String SERVER_ERROR = "Internal server error";

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** A well-formed body that lacks a field the endpoint needs. */
    static class InvalidRequestException extends RuntimeException {
    }

    record ErrorBody(String error) {
    }

    /** For filters and security handlers, which run outside Spring MVC's exception handling. */
    static void write(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JsonNodeFactory.instance.objectNode().put("error", message).toString());
    }

    @ExceptionHandler(InvalidUsernameException.class)
    ResponseEntity<ErrorBody> invalidUsername() {
        return error(HttpStatus.BAD_REQUEST, USERNAME_RULE);
    }

    @ExceptionHandler(InvalidPasswordException.class)
    ResponseEntity<ErrorBody> invalidPassword() {
        return error(HttpStatus.BAD_REQUEST, PASSWORD_RULE);
    }

    @ExceptionHandler({InvalidRequestException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ErrorBody> invalidRequest() {
        return error(HttpStatus.BAD_REQUEST, INVALID_REQUEST);
    }

    @ExceptionHandler(UsernameTakenException.class)
    ResponseEntity<ErrorBody> usernameTaken() {
        return error(HttpStatus.CONFLICT, USERNAME_TAKEN);
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    ResponseEntity<ErrorBody> invalidCredentials() {
        return error(HttpStatus.UNAUTHORIZED, BAD_LOGIN);
    }

    @ExceptionHandler(StoreUnavailableException.class)
    ResponseEntity<ErrorBody> storeUnavailable() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE);
    }

    /** Spring's own request errors keep their status and headers; anything else is a 500 with no detail. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> other(Exception e) {
        if (e instanceof ErrorResponse response && !response.getStatusCode().is5xxServerError()) {
            return error(response.getStatusCode(), response.getHeaders(), messageFor(response.getStatusCode()));
        }
        LOG.error("unhandled_error type={}", e.getClass().getName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, SERVER_ERROR);
    }

    private static String messageFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> INVALID_REQUEST;
        };
    }

    private static ResponseEntity<ErrorBody> error(HttpStatusCode status, String message) {
        return error(status, HttpHeaders.EMPTY, message);
    }

    /** The content type is fixed so that an unusual {@code Accept} header cannot turn an error into another. */
    private static ResponseEntity<ErrorBody> error(HttpStatusCode status, HttpHeaders headers, String message) {
        return ResponseEntity.status(status)
                .headers(headers)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorBody(message));
    }
}

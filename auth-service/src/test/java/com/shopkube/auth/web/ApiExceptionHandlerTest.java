package com.shopkube.auth.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopkube.auth.support.LogCapture;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void an_unexpected_error_is_a_500_that_neither_returns_nor_logs_its_message() { // REQ-001 SEC-6
        try (LogCapture logs = new LogCapture()) {
            ResponseEntity<ApiExceptionHandler.ErrorBody> response =
                    handler.other(new IllegalStateException("MARKER-secret-value"));

            assertThat(response.getStatusCode().value()).isEqualTo(500);
            assertThat(response.getBody()).isEqualTo(new ApiExceptionHandler.ErrorBody("Internal server error"));
            assertThat(LogCapture.text(logs.events()))
                    .contains("IllegalStateException")
                    .doesNotContain("MARKER-secret-value");
        }
    }

    @Test
    void the_login_response_never_prints_its_token() { // REQ-001 AC-8
        var response = new AuthController.LoginResponse("aaa.bbb.ccc", Instant.EPOCH, List.of("CUSTOMER"));

        assertThat(response.toString()).doesNotContain("aaa.bbb.ccc");
    }
}

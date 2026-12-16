package com.shopkube.order;

import com.shopkube.order.security.ServiceCredentialConfig;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Reserves stock in product-service with the service credential only, never the shopper's token (SEC-5). A reserve
 * is not idempotent, so there is no retry; timeouts come from the {@code RestClient}.
 */
@Component
public class ReservationClient {

    static final String SERVICE_TOKEN_HEADER = "X-Service-Token";
    private static final String FAILED = "reservation failed";

    private final RestClient products;
    private final ServiceCredentialConfig credential;

    public ReservationClient(@Qualifier("productRestClient") RestClient products, ServiceCredentialConfig credential) {
        this.products = products;
        this.credential = credential;
    }

    /**
     * Reserves {@code qty} of a product. Throws {@link CheckoutException}: 409 or 404 with the downstream message,
     * else 502 {@code reservation failed}.
     */
    public void reserve(long productId, int qty) {
        int downstream;
        try {
            downstream = products.post().uri("/products/{id}/reserve", productId)
                    .header(SERVICE_TOKEN_HEADER, credential.token())
                    .body(Map.of("qty", qty)).retrieve().toBodilessEntity().getStatusCode().value();
        } catch (RestClientResponseException e) {
            throw failure(e);
        } catch (RestClientException e) {
            throw new CheckoutException(Outcome.RESERVATION_FAILED, HttpStatus.BAD_GATEWAY, FAILED, null);
        }
        if (downstream < 200 || downstream > 299) {
            throw new CheckoutException(Outcome.RESERVATION_FAILED, HttpStatus.BAD_GATEWAY, FAILED, downstream);
        }
    }

    private static CheckoutException failure(RestClientResponseException e) {
        HttpStatusCode code = e.getStatusCode();
        int status = code.value();
        if (status == 409 || status == 404) {
            String message = errorText(e);
            if (message != null) {
                return new CheckoutException(
                        status == 409 ? Outcome.INSUFFICIENT_STOCK : Outcome.RESERVATION_FAILED,
                        HttpStatus.valueOf(status), message, status);
            }
        }
        Outcome outcome = status == 401 || status == 403
                ? Outcome.SERVICE_CREDENTIAL_REJECTED : Outcome.RESERVATION_FAILED;
        return new CheckoutException(outcome, HttpStatus.BAD_GATEWAY, FAILED, status);
    }

    /** The downstream {@code error} string, or null when the body has none (or cannot be read). */
    private static String errorText(RestClientResponseException e) {
        try {
            Map<?, ?> body = e.getResponseBodyAs(Map.class);
            Object error = body == null ? null : body.get("error");
            return error instanceof String text && !text.isBlank() ? text : null;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }
}

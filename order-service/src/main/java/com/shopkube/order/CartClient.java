package com.shopkube.order;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Calls cart-service with the shopper's own {@code Authorization} header (BR-2); never the service credential
 * (SEC-5). Timeouts come from the {@code RestClient} (OrderServiceApplication); there is no retry.
 */
@Component
public class CartClient {

    private final RestClient cart;

    public CartClient(@Qualifier("cartRestClient") RestClient cart) {
        this.cart = cart;
    }

    /**
     * Reads the shopper's cart. Throws {@link CheckoutException}: 401 when cart-service rejects the token, 400 when
     * the cart is empty, 502 for any other failure (non-2xx, timeout, connection error, unreadable or missing body).
     */
    public Cart read(String authorization) {
        ResponseEntity<Cart> response;
        try {
            response = cart.get().uri("/cart/me").header(HttpHeaders.AUTHORIZATION, authorization)
                    .retrieve().toEntity(Cart.class);
        } catch (RestClientResponseException e) {
            throw failure(e.getStatusCode());
        } catch (RestClientException e) {
            throw failure(null);
        }
        Cart body = response.getBody();
        if (!response.getStatusCode().is2xxSuccessful() || body == null || body.items() == null) {
            throw failure(response.getStatusCode());
        }
        if (body.items().isEmpty()) {
            throw new CheckoutException(Outcome.EMPTY_CART, HttpStatus.BAD_REQUEST, "cart is empty", null);
        }
        return body;
    }

    /**
     * Clears the shopper's cart. Throws a {@link RestClientException} on any failure, including a redirect or 304
     * (anything but 2xx), so the cart is never silently left behind; the caller only logs it (AC-19).
     */
    public void clear(String authorization) {
        ResponseEntity<Void> response = cart.delete().uri("/cart/me").header(HttpHeaders.AUTHORIZATION, authorization)
                .retrieve().toBodilessEntity();
        if (!response.getStatusCode().is2xxSuccessful()) {
            throw new RestClientResponseException("cart clear failed", response.getStatusCode(),
                    "cart clear failed", null, null, null);
        }
    }

    private static CheckoutException failure(HttpStatusCode downstream) {
        Integer code = downstream == null ? null : downstream.value();
        if (code != null && code == 401) {
            return new CheckoutException(Outcome.TOKEN_REJECTED, HttpStatus.UNAUTHORIZED, "Unauthorized", code);
        }
        return new CheckoutException(Outcome.CART_UNAVAILABLE, HttpStatus.BAD_GATEWAY, "cart unavailable", code);
    }
}

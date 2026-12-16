package com.shopkube.order;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP mapping only. The user is the verified token's {@code sub}; any user name in the path, query, header or
 * body is ignored (BR-1).
 */
@RestController
@RequestMapping("/orders/me")
public class OrderController {

    private final CheckoutService checkout;

    public OrderController(CheckoutService checkout) {
        this.checkout = checkout;
    }

    @PostMapping("/checkout")
    public ResponseEntity<Order> checkout(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return ResponseEntity.status(HttpStatus.CREATED).body(checkout.checkout(jwt.getSubject(), authorization));
    }

    @GetMapping
    public List<Order> list(@AuthenticationPrincipal Jwt jwt) {
        return checkout.ordersOf(jwt.getSubject());
    }

    /** The {@code {"error": ...}} answer of api.md; 401 carries the Bearer challenge. */
    @ExceptionHandler(CheckoutException.class)
    ResponseEntity<Map<String, String>> checkoutFailed(CheckoutException e) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(e.status());
        if (e.status() == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return response.body(Map.of("error", e.getMessage()));
    }
}

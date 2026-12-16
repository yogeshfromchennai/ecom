package com.shopkube.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import com.shopkube.order.audit.AuditLog;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Order service: checks out a cart (cart-service) and reserves stock (product-service). */
@RestController
@RequestMapping("/orders")
public class OrderController {

    private final CartClient cart;
    private final ReservationClient reservations;
    private final AuditLog audit;
    private final List<Order> orders = new CopyOnWriteArrayList<>();
    private final AtomicLong ids = new AtomicLong(1000);

    public OrderController(CartClient cart, ReservationClient reservations, AuditLog audit) {
        this.cart = cart;
        this.reservations = reservations;
        this.audit = audit;
    }

    @PostMapping("/{user}/checkout")
    public ResponseEntity<?> checkout(@PathVariable String user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        long started = System.nanoTime();
        try {
            Cart c = cart.read(authorization);
            for (CartItem item : c.items()) {
                reservations.reserve(item.productId(), item.qty());
            }
            Order order = new Order(ids.incrementAndGet(), user, c.items(), c.total(), "CONFIRMED",
                    Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                    System.getenv().getOrDefault("HOSTNAME", "local"));
            orders.add(order);
            try {
                cart.clear(authorization);
            } catch (RestClientResponseException e) {
                // the order stands (AC-19): log it, still answer 201
                audit.cartClearFailed(order.orderId(), e.getStatusCode().value());
            } catch (RestClientException e) {
                audit.cartClearFailed(order.orderId(), null);
            }
            audit.checkout(Outcome.CONFIRMED, order.orderId(), null, elapsedMs(started));
            return ResponseEntity.status(HttpStatus.CREATED).body(order);
        } catch (CheckoutException e) {
            audit.checkout(e.outcome(), null, e.downstreamStatus(), elapsedMs(started));
            ResponseEntity.BodyBuilder response = ResponseEntity.status(e.status());
            if (e.status() == HttpStatus.UNAUTHORIZED) {
                response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            }
            return response.body(Map.of("error", e.getMessage()));
        }
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    @GetMapping("/{user}")
    public List<Order> list(@PathVariable String user) {
        return orders.reversed().stream().filter(o -> o.user().equals(user)).toList();
    }
}

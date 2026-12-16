package com.shopkube.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import com.shopkube.order.audit.AuditLog;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The checkout sequence and the order list (AC-7 to AC-10, AC-13, AC-14, AC-18, AC-19). The owner is always the
 * verified token's {@code sub}, passed in by the controller (BR-1); orders are in memory, as before.
 */
@Service
public class CheckoutService {

    private final CartClient cart;
    private final ReservationClient reservations;
    private final AuditLog audit;
    private final List<Order> orders = new CopyOnWriteArrayList<>();
    private final AtomicLong ids = new AtomicLong(1000);

    public CheckoutService(CartClient cart, ReservationClient reservations, AuditLog audit) {
        this.cart = cart;
        this.reservations = reservations;
        this.audit = audit;
    }

    /**
     * Reads the shopper's cart with their own {@code Authorization} header, reserves each item (first failure
     * stops), records the order, then clears the cart. A failed clear is only logged (AC-19). Writes one
     * {@code checkout} event for the outcome; no username or token is logged (SEC-7).
     *
     * @throws CheckoutException when a step fails; no order is recorded and the cart is kept
     */
    public Order checkout(String user, String authorization) {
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
            clearCart(order.orderId(), authorization);
            audit.checkout(Outcome.CONFIRMED, order.orderId(), null, elapsedMs(started));
            return order;
        } catch (CheckoutException e) {
            audit.checkout(e.outcome(), null, e.downstreamStatus(), elapsedMs(started));
            throw e;
        }
    }

    /** The user's orders, newest first; empty when there are none. */
    public List<Order> ordersOf(String user) {
        return orders.reversed().stream().filter(o -> o.user().equals(user)).toList();
    }

    private void clearCart(long orderId, String authorization) {
        try {
            cart.clear(authorization);
        } catch (RestClientResponseException e) {
            // the order stands (AC-19): log it, still answer 201
            audit.cartClearFailed(orderId, e.getStatusCode().value());
        } catch (RestClientException e) {
            audit.cartClearFailed(orderId, null);
        }
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}

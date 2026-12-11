package com.shopkube.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Order service: checks out a cart (cart-service) and reserves stock (product-service). */
@RestController
@RequestMapping("/orders")
public class OrderController {

    public record CartItem(long productId, String name, String emoji, double price, int qty, double lineTotal) {}
    public record Cart(String user, List<CartItem> items, double total) {}
    public record Order(long orderId, String user, List<CartItem> items, double total,
                        String status, String createdAt, String servedBy) {}

    private final RestClient cart;
    private final RestClient products;
    private final List<Order> orders = new CopyOnWriteArrayList<>();
    private final AtomicLong ids = new AtomicLong(1000);

    public OrderController(@Qualifier("cartClient") RestClient cart,
                           @Qualifier("productClient") RestClient products) {
        this.cart = cart;
        this.products = products;
    }

    @PostMapping("/{user}/checkout")
    public ResponseEntity<?> checkout(@PathVariable String user) {
        Cart c = cart.get().uri("/cart/{user}", user).retrieve().body(Cart.class);
        if (c == null || c.items().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "cart is empty"));
        }
        for (CartItem item : c.items()) {
            try {
                products.post().uri("/products/{id}/reserve", item.productId())
                        .body(Map.of("qty", item.qty())).retrieve().toBodilessEntity();
            } catch (HttpClientErrorException e) {
                Map<?, ?> err = e.getResponseBodyAs(Map.class);
                return ResponseEntity.status(e.getStatusCode())
                        .body(Map.of("error", err != null ? err.get("error") : "reservation failed"));
            }
        }
        Order order = new Order(ids.incrementAndGet(), user, c.items(), c.total(), "CONFIRMED",
                Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                System.getenv().getOrDefault("HOSTNAME", "local"));
        orders.add(order);
        cart.delete().uri("/cart/{user}", user).retrieve().toBodilessEntity();
        return ResponseEntity.status(HttpStatus.CREATED).body(order);
    }

    @GetMapping("/{user}")
    public List<Order> list(@PathVariable String user) {
        return orders.reversed().stream().filter(o -> o.user().equals(user)).toList();
    }
}

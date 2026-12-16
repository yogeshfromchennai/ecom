package com.shopkube.cart;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Cart service: each user's cart is a Redis hash (productId -> qty); prices come from product-service. */
@RestController
@RequestMapping("/cart")
public class CartController {

    public record Product(long id, String name, double price, int stock, String emoji) {}
    public record CartItem(long productId, String name, String emoji, double price, int qty, double lineTotal) {}
    public record Cart(String user, List<CartItem> items, double total) {}
    public record AddItemRequest(Long productId, Integer qty) {}

    private final StringRedisTemplate redis;
    private final RestClient products;

    public CartController(StringRedisTemplate redis, RestClient productClient) {
        this.redis = redis;
        this.products = productClient;
    }

    private static String key(String user) { return "cart:" + user; }

    private Product fetchProduct(long id) {
        return products.get().uri("/products/{id}", id).retrieve().body(Product.class);
    }

    /** The cart owner is always the token subject (BR-1); no path, query or body value can name another user. */
    @GetMapping("/me")
    public Cart get(@AuthenticationPrincipal Jwt jwt) {
        return cartOf(jwt.getSubject());
    }

    private Cart cartOf(String user) {
        Map<Object, Object> entries = redis.opsForHash().entries(key(user));
        List<CartItem> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (var e : entries.entrySet()) {
            Product p = fetchProduct(Long.parseLong(e.getKey().toString()));
            int qty = Integer.parseInt(e.getValue().toString());
            BigDecimal line = BigDecimal.valueOf(p.price()).multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            total = total.add(line);
            items.add(new CartItem(p.id(), p.name(), p.emoji(), p.price(), qty, line.doubleValue()));
        }
        items.sort((a, b) -> Long.compare(a.productId(), b.productId()));
        return new Cart(user, items, total.doubleValue());
    }

    @PostMapping("/me/items")
    public ResponseEntity<?> add(@AuthenticationPrincipal Jwt jwt, @RequestBody AddItemRequest req) {
        if (req == null || req.productId() == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", ApiExceptionHandler.INVALID_REQUEST));
        }
        String user = jwt.getSubject();
        int qty = req.qty() == null ? 1 : req.qty();
        try {
            fetchProduct(req.productId());
        } catch (HttpClientErrorException.NotFound e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "unknown product"));
        }
        redis.opsForHash().increment(key(user), String.valueOf(req.productId()), qty);
        return ResponseEntity.ok(cartOf(user));
    }

    @DeleteMapping("/me/items/{productId}")
    public Cart remove(@AuthenticationPrincipal Jwt jwt, @PathVariable long productId) {
        String user = jwt.getSubject();
        redis.opsForHash().delete(key(user), String.valueOf(productId));
        return cartOf(user);
    }

    @DeleteMapping("/me")
    public Map<String, Boolean> clear(@AuthenticationPrincipal Jwt jwt) {
        redis.delete(key(jwt.getSubject()));
        return Map.of("cleared", true);
    }
}

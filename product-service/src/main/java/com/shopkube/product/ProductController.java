package com.shopkube.product;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Product catalog: owns product data and stock levels (in memory, seeded at startup). */
@RestController
@RequestMapping("/products")
public class ProductController {

    private final Map<Long, Product> products = new ConcurrentHashMap<>();

    public ProductController() {
        List.of(
            new Product(1, "Wireless Headphones", 79.99, 25, "🎧"),
            new Product(2, "Mechanical Keyboard", 109.50, 12, "⌨️"),
            new Product(3, "4K Monitor", 329.00, 8, "🖥️"),
            new Product(4, "Ergonomic Mouse", 39.99, 40, "🖱️"),
            new Product(5, "USB-C Hub", 24.99, 60, "🔌"),
            new Product(6, "Laptop Stand", 49.00, 18, "💻")
        ).forEach(p -> products.put(p.getId(), p));
    }

    @GetMapping
    public List<Product> list() {
        return products.values().stream().sorted(Comparator.comparingLong(Product::getId)).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Product> get(@PathVariable long id) {
        Product p = products.get(id);
        return p == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(p);
    }

    public record ReserveRequest(int qty) {}

    /** Called by order-service at checkout to take items out of stock. */
    @PostMapping("/{id}/reserve")
    public ResponseEntity<?> reserve(@PathVariable long id, @RequestBody ReserveRequest req) {
        Product p = products.get(id);
        if (p == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "product not found"));
        }
        if (!p.reserve(req.qty())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error", "only " + p.getStock() + " left of " + p.getName()));
        }
        return ResponseEntity.ok(p);
    }
}

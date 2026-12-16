package com.shopkube.order;

import java.util.List;

public record Order(long orderId, String user, List<CartItem> items, double total,
                    String status, String createdAt, String servedBy) {}

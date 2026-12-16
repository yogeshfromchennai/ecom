package com.shopkube.order;

public record CartItem(long productId, String name, String emoji, double price, int qty, double lineTotal) {}

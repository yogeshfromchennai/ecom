package com.shopkube.order;

import java.util.List;

public record Cart(String user, List<CartItem> items, double total) {}

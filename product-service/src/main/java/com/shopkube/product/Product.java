package com.shopkube.product;

public class Product {
    private final long id;
    private final String name;
    private final double price;
    private final String emoji;
    private int stock;

    public Product(long id, String name, double price, int stock, String emoji) {
        this.id = id;
        this.name = name;
        this.price = price;
        this.stock = stock;
        this.emoji = emoji;
    }

    public long getId() { return id; }
    public String getName() { return name; }
    public double getPrice() { return price; }
    public String getEmoji() { return emoji; }
    public synchronized int getStock() { return stock; }

    /** Atomically takes qty units out of stock; returns false if not enough left. */
    public synchronized boolean reserve(int qty) {
        if (qty < 1 || stock < qty) return false;
        stock -= qty;
        return true;
    }
}

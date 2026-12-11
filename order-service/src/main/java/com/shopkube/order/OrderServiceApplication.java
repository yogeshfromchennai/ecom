package com.shopkube.order;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;

@SpringBootApplication
public class OrderServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }

    @Bean
    RestClient cartClient(@Value("${cart-service.url}") String url) {
        return RestClient.builder().baseUrl(url).build();
    }

    @Bean
    RestClient productClient(@Value("${product-service.url}") String url) {
        return RestClient.builder().baseUrl(url).build();
    }
}

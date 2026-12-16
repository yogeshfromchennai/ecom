package com.shopkube.order.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Replaces the application's two downstream {@code RestClient}s (same bean names) with ones bound to a
 * {@link MockRestServiceServer} each, so a flow test runs the real security chain and controller without a network.
 */
@TestConfiguration
public class DownstreamStubConfig {

    public static final String CART = "http://cart.test";
    public static final String PRODUCTS = "http://products.test";

    /** The two stub servers and the clients that talk to them. */
    public record Stubs(MockRestServiceServer cartServer, RestClient cartClient,
                        MockRestServiceServer productServer, RestClient productClient) {}

    @Bean
    public Stubs stubs() {
        RestClient.Builder cartBuilder = RestClient.builder().baseUrl(CART);
        RestClient.Builder productBuilder = RestClient.builder().baseUrl(PRODUCTS);
        MockRestServiceServer cartServer = MockRestServiceServer.bindTo(cartBuilder).build();
        MockRestServiceServer productServer = MockRestServiceServer.bindTo(productBuilder).build();
        return new Stubs(cartServer, cartBuilder.build(), productServer, productBuilder.build());
    }

    @Bean
    public RestClient cartRestClient(Stubs stubs) {
        return stubs.cartClient();
    }

    @Bean
    public RestClient productRestClient(Stubs stubs) {
        return stubs.productClient();
    }
}

package com.shopkube.order;

import com.shopkube.order.audit.AuditLog;
import java.net.http.HttpClient;
import java.time.Duration;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@SpringBootApplication
public class OrderServiceApplication {

    static final String REQUEST_ID_HEADER = "X-Request-Id";

    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }

    @Bean
    RestClient cartRestClient(@Value("${cart-service.url}") String url,
            @Value("${downstream.timeout:2s}") Duration timeout) {
        return downstream(url, timeout);
    }

    @Bean
    RestClient productRestClient(@Value("${product-service.url}") String url,
            @Value("${downstream.timeout:2s}") Duration timeout) {
        return downstream(url, timeout);
    }

    /**
     * HTTP/1.1 with a connect and read timeout, no retry (a resent reserve would double-reserve; the JDK client
     * does not resend), and the request id forwarded so one checkout can be followed across services (OPS-10).
     * Redirects are not followed, so a credential header never goes to another host.
     */
    private static RestClient downstream(String url, Duration timeout) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(timeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(timeout);
        ClientHttpRequestInterceptor forwardRequestId = (request, body, execution) -> {
            String requestId = MDC.get(AuditLog.REQUEST_ID_KEY);
            if (requestId != null) {
                request.getHeaders().set(REQUEST_ID_HEADER, requestId);
            }
            return execution.execute(request, body);
        };
        return RestClient.builder().baseUrl(url).requestFactory(factory).requestInterceptor(forwardRequestId)
                .build();
    }
}

package com.shopkube.cart.support;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shopkube.cart.CartServiceApplication;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Real security chain and real decoder with the test key and a mutable clock; Redis is a mock, the product
 * service is never reached by these tests. Environment-style properties are used so the tests do not depend on
 * internal property names.
 */
@SpringBootTest(classes = {CartServiceApplication.class, CartSpringTestBase.TestClock.class}, properties = {
        "JWT_SECRET=" + TestKeys.SECRET,
        "management.health.redis.enabled=false"
})
@AutoConfigureMockMvc
public abstract class CartSpringTestBase {

    @TestConfiguration
    public static class TestClock {
        @Bean
        MutableClock clock() {
            return new MutableClock();
        }
    }

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected MutableClock clock;
    @MockBean
    protected StringRedisTemplate redis;

    protected HashOperations<String, Object, Object> hashOps;
    protected LogCapture logs;

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void baseSetUp() {
        clock.reset();
        hashOps = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn((HashOperations) hashOps);
        logs = new LogCapture();
    }

    @AfterEach
    void baseTearDown() {
        logs.close();
    }

    protected String bearer(String sub) {
        return "Bearer " + TestTokens.valid(clock.instant(), sub, List.of("CUSTOMER"));
    }
}

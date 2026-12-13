package com.shopkube.auth.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shopkube.auth.audit.AuthAudit;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** No running Redis: the template is mocked, except for the timeout test, which uses a silent local socket. */
class RedisUserStoreTest {

    private static final Instant CREATED = Instant.parse("2026-12-11T10:00:00Z");
    private static final User ALICE = new User("alice", "$2a$10$hash", Set.of(Role.CUSTOMER), CREATED);
    private static final String ALICE_JSON = "{\"username\":\"alice\",\"passwordHash\":\"$2a$10$hash\","
            + "\"roles\":[\"CUSTOMER\"],\"createdAt\":\"2026-12-11T10:00:00Z\"}";

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final AuthAudit audit = mock(AuthAudit.class);
    private final RedisUserStore store = new RedisUserStore(redis, audit);

    RedisUserStoreTest() {
        when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void ac15_create_writes_the_documented_json_under_the_prefixed_key() throws Exception { // REQ-001 AC-15
        when(values.setIfAbsent(anyString(), anyString())).thenReturn(true);

        assertThat(store.createIfAbsent(ALICE)).isTrue();

        ArgumentCaptor<String> value = ArgumentCaptor.forClass(String.class);
        verify(values).setIfAbsent(eq("auth:user:alice"), value.capture());
        ObjectMapper json = new ObjectMapper();
        assertThat(json.readTree(value.getValue())).isEqualTo(json.readTree(ALICE_JSON));
        verifyNoInteractions(audit);
    }

    @Test
    void ac18_create_returns_false_for_an_existing_key_using_only_set_nx() { // REQ-001 AC-18
        when(values.setIfAbsent(anyString(), anyString())).thenReturn(false);

        assertThat(store.createIfAbsent(ALICE)).isFalse();

        verify(values).setIfAbsent(eq("auth:user:alice"), anyString());
        verifyNoMoreInteractions(values);
    }

    @Test
    void ac18_unknown_set_nx_outcome_is_not_reported_as_created() { // REQ-001 AC-18
        when(values.setIfAbsent(anyString(), anyString())).thenReturn(null);

        assertThatThrownBy(() -> store.createIfAbsent(ALICE)).isInstanceOf(StoreUnavailableException.class);

        verify(audit).storeError(any(IllegalStateException.class));
    }

    @Test
    void ac15_find_reads_a_stored_user_and_ignores_unknown_fields() { // REQ-001 AC-15
        when(values.get("auth:user:alice")).thenReturn(ALICE_JSON.replace("{", "{\"later\":1,"));

        assertThat(store.find("alice")).contains(ALICE);
    }

    @Test
    void ac15_find_returns_empty_for_an_unknown_user() { // REQ-001 AC-15
        assertThat(store.find("nobody")).isEmpty();
        verifyNoInteractions(audit);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "not-json $2a$10$secret",
        "null",
        "{}",
        "{\"username\":\"alice\",\"passwordHash\":\"$2a$10$secret\",\"roles\":[],\"createdAt\":\"2026-12-11T10:00:00Z\"}",
        "{\"username\":\"alice\",\"passwordHash\":\"$2a$10$secret\",\"roles\":[null],\"createdAt\":\"2026-12-11T10:00:00Z\"}",
        "{\"username\":\"alice\",\"passwordHash\":\"$2a$10$secret\",\"roles\":[\"ROOT\"],\"createdAt\":\"2026-12-11T10:00:00Z\"}",
        "{\"username\":\"alice\",\"passwordHash\":\"$2a$10$secret\",\"roles\":[\"ADMIN\"],\"createdAt\":\"yesterday\"}",
        "{\"username\":\"bob\",\"passwordHash\":\"$2a$10$secret\",\"roles\":[\"ADMIN\"],\"createdAt\":\"2026-12-11T10:00:00Z\"}"
    })
    void ac15_unreadable_value_is_unavailable_and_never_quoted(String stored) { // REQ-001 AC-15 (BR-5)
        when(values.get(anyString())).thenReturn(stored);

        assertThatThrownBy(() -> store.find("alice"))
                .isInstanceOf(StoreUnavailableException.class)
                .hasMessage("Stored user is unreadable")
                .hasNoCause();

        verify(audit).storeError(any());
    }

    @Test
    void ac15_redis_errors_on_read_and_write_map_to_store_unavailable() { // REQ-001 AC-15
        RedisConnectionFailureException down = new RedisConnectionFailureException("down");
        QueryTimeoutException slow = new QueryTimeoutException("slow");
        when(values.get(anyString())).thenThrow(down);
        when(values.setIfAbsent(anyString(), anyString())).thenThrow(slow);

        assertThatThrownBy(() -> store.find("alice"))
                .isInstanceOf(StoreUnavailableException.class)
                .hasCause(down);
        assertThatThrownBy(() -> store.createIfAbsent(ALICE))
                .isInstanceOf(StoreUnavailableException.class)
                .hasCause(slow);

        verify(audit).storeError(down);
        verify(audit).storeError(slow);
    }

    @Test
    void ac15_other_data_access_errors_also_map_to_store_unavailable() { // REQ-001 AC-15
        when(values.get(anyString())).thenThrow(new RedisSystemException("boom", new IllegalStateException()));

        assertThatThrownBy(() -> store.find("alice")).isInstanceOf(StoreUnavailableException.class);
    }

    @Test
    @Timeout(20)
    void ac15_a_redis_that_never_answers_times_out_as_store_unavailable() throws IOException { // REQ-001 AC-15
        // The one loopback exception to "no real network": only a real client can show that a command timeout
        // surfaces as StoreUnavailableException. The socket is accepted by the OS backlog but nothing replies.
        // The 300 ms here keeps the test fast; the 2 s default is set in application.properties.
        try (ServerSocket silent = new ServerSocket(0)) {
            LettuceConnectionFactory factory = new LettuceConnectionFactory(
                    new RedisStandaloneConfiguration("localhost", silent.getLocalPort()),
                    LettuceClientConfiguration.builder()
                            .commandTimeout(Duration.ofMillis(300))
                            .shutdownTimeout(Duration.ZERO)
                            .build());
            factory.afterPropertiesSet();
            factory.start();
            try {
                RedisUserStore stalled = new RedisUserStore(new StringRedisTemplate(factory), audit);

                assertThatThrownBy(() -> stalled.find("alice")).isInstanceOf(StoreUnavailableException.class);
            } finally {
                factory.destroy();
            }
        }
    }
}

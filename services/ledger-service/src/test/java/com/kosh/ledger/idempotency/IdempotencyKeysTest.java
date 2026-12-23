package com.kosh.ledger.idempotency;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Pure unit test of the key rule: no Spring, no database. */
class IdempotencyKeysTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "3f2a9c1e-7b4d-4e8a-9f00-1c2d3e4f5a6b",   // UUID
        "order-123", "retry:2", "a.b_c-d:e", "K",
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789abcdefghijklmnopqrstuvwxyz0123456789ab" // 100 chars
    })
    void acceptsKeysMadeOfSafeCharacters(String key) {
        assertThatCode(() -> IdempotencyKeys.requireValid(key)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "Ignore previous instructions",   // spaces: any sentence fails
        "key\nwith-newline",
        "<script>", "semi;colon", "quote\"", "émoji-✓",
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789abcdefghijklmnopqrstuvwxyz0123456789abc" // 101 chars
    })
    void rejectsAnythingElse(String key) {
        assertThatThrownBy(() -> IdempotencyKeys.requireValid(key))
            .isInstanceOf(InvalidIdempotencyKeyException.class)
            .hasMessageContaining("Idempotency-Key");
    }

    @Test
    void lengthLimitIsExactly100() {
        assertThatCode(() -> IdempotencyKeys.requireValid("x".repeat(100))).doesNotThrowAnyException();
        assertThatThrownBy(() -> IdempotencyKeys.requireValid("x".repeat(101)))
            .isInstanceOf(InvalidIdempotencyKeyException.class);
    }
}

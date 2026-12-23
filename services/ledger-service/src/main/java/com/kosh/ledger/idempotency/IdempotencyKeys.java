package com.kosh.ledger.idempotency;

import java.util.regex.Pattern;

/** Rules for the Idempotency-Key header. The key ends up in journal_entry.request_id forever, so only allow what a key needs. */
public final class IdempotencyKeys {

    // Compiled once, when the class loads. The whole key: 1 to 100 of letters, digits, '.', '_', ':', '-'
    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9._:-]{1,100}$");

    private IdempotencyKeys() {
    }

    public static void requireValid(String key) {
        // matches() = the WHOLE string must match (find() would accept a valid key hidden inside a sentence)
        if (key == null || !VALID.matcher(key).matches()) {
            throw new InvalidIdempotencyKeyException(
                "Idempotency-Key must be 1-100 characters: letters, digits, '.', '_', ':' or '-'");
        }
    }
}

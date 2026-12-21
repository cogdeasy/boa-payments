package com.bofa.payments.security;

import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountTokenCipherTest {

    private final AccountTokenCipher cipher = new AccountTokenCipher(randomKey());

    @Test
    void roundTrips() {
        String token = cipher.encrypt("4532015112830366");

        assertThat(token).startsWith("v2:").doesNotContain("4532015112830366");
        assertThat(cipher.decrypt(token)).isEqualTo("4532015112830366");
    }

    @Test
    void sameAccountNumberEncryptsToDifferentTokens() {
        assertThat(cipher.encrypt("4532015112830366")).isNotEqualTo(cipher.encrypt("4532015112830366"));
    }

    @Test
    void longestAccountNumberFitsTheColumn() {
        assertThat(cipher.encrypt("123456789012345678901234567890").length()).isLessThanOrEqualTo(128);
    }

    @Test
    void rejectsTamperedToken() {
        byte[] raw = Base64.getDecoder().decode(cipher.encrypt("4532015112830366").substring(3));
        raw[raw.length - 1] ^= 1;
        String tampered = "v2:" + Base64.getEncoder().encodeToString(raw);

        assertThatThrownBy(() -> cipher.decrypt(tampered)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsTokenUnderAnotherKey() {
        String token = new AccountTokenCipher(randomKey()).encrypt("4532015112830366");

        assertThatThrownBy(() -> cipher.decrypt(token)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsKeysThatAreNot256Bit() {
        assertThatThrownBy(() -> new AccountTokenCipher(new byte[16])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountTokenCipher(null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }
}

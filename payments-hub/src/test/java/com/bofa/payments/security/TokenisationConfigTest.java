package com.bofa.payments.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenisationConfigTest {

    private final TokenisationConfig config = new TokenisationConfig();

    @Test
    void usesTheConfiguredKey() {
        TokenisationProperties properties = new TokenisationProperties();
        properties.setKey(Base64.getEncoder().encodeToString(new byte[32]));

        AccountTokenCipher cipher = config.accountTokenCipher(properties, new MockEnvironment());

        assertThat(new AccountTokenCipher(new byte[32]).decrypt(cipher.encrypt("77120334"))).isEqualTo("77120334");
    }

    @Test
    void refusesToStartWithoutAKeyOutsideTheInMemoryLocalProfile() {
        MockEnvironment oracle = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:oracle:thin:@//db:1521/PMTHUB");
        oracle.setActiveProfiles("local", "oracle");

        assertThatThrownBy(() -> config.accountTokenCipher(new TokenisationProperties(), oracle))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> config.accountTokenCipher(new TokenisationProperties(), new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:h2:mem:payments")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsAMalformedKeyWithoutEchoingIt() {
        TokenisationProperties properties = new TokenisationProperties();
        properties.setKey("not*base64*material");

        assertThatThrownBy(() -> config.accountTokenCipher(properties, new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("material")
                .hasNoCause();
    }
}

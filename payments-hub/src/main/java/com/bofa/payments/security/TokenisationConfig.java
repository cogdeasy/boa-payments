package com.bofa.payments.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.util.Base64;

@Configuration
public class TokenisationConfig {

    private static final Logger log = LoggerFactory.getLogger(TokenisationConfig.class);

    @Bean
    public AccountTokenCipher accountTokenCipher(TokenisationProperties properties, Environment env) {
        if (StringUtils.hasText(properties.getKey())) {
            byte[] key;
            try {
                key = Base64.getDecoder().decode(properties.getKey().trim());
            } catch (IllegalArgumentException e) {
                // Do not chain the cause: its message can quote key material.
                throw new IllegalStateException("boa.tokenisation.key is not valid base64");
            }
            return new AccountTokenCipher(key);
        }
        // Only a throwaway in-memory database may run on a throwaway key.
        String datasourceUrl = env.getProperty("spring.datasource.url", "");
        if (env.acceptsProfiles(Profiles.of("local")) && datasourceUrl.startsWith("jdbc:h2:mem:")) {
            log.warn("boa.tokenisation.key is not set; using an ephemeral key for the in-memory local database");
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            return new AccountTokenCipher(key);
        }
        throw new IllegalStateException(
                "boa.tokenisation.key (BOA_TOKENISATION_KEY) must be set to a base64 32-byte key");
    }
}

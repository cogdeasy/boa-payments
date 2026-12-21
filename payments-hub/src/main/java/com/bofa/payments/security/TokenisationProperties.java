package com.bofa.payments.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Payee account tokenisation settings. The key is never committed: it is supplied at runtime
 * through {@code BOA_TOKENISATION_KEY} (or the secret store mapped to {@code boa.tokenisation.key}).
 */
@ConfigurationProperties(prefix = "boa.tokenisation")
public class TokenisationProperties {

    /** Base64 of the 32-byte AES-256 key. */
    private String key;

    /** Re-encrypt TKN-1 (LegacyTokenCipher) rows in PAYEE.ACCOUNT_TOKEN at startup. */
    private boolean migrateLegacy;

    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }
    public boolean isMigrateLegacy() { return migrateLegacy; }
    public void setMigrateLegacy(boolean migrateLegacy) { this.migrateLegacy = migrateLegacy; }
}

package com.bofa.payments.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.mock.env.MockEnvironment;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretConfigGuardTest {

    private static final Pattern CREDENTIAL_KEY =
            Pattern.compile("(?i).*(password|passwd|secret|token|api-?key|credential)[^.]*$");
    private static final Pattern ENV_ONLY = Pattern.compile("^\\$\\{[A-Z][A-Z0-9_]*:?}$");

    @Test
    void noCredentialIsCommittedInApplicationYaml() throws Exception {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:application*.yml");
        assertTrue(files.length >= 4, "expected the base, local, platform and oracle files");
        List<String> committed = new ArrayList<>();
        for (Resource file : files) {
            YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
            yaml.setResources(file);
            Properties properties = yaml.getObject();
            for (String key : properties.stringPropertyNames()) {
                String value = properties.getProperty(key).trim();
                boolean literalCredential = CREDENTIAL_KEY.matcher(key).matches()
                        && !value.isEmpty() && !ENV_ONLY.matcher(value).matches();
                if (literalCredential || value.contains("{noop}")) {
                    committed.add(file.getFilename() + ": " + key);
                }
            }
        }
        assertEquals(new ArrayList<String>(), committed, "credentials committed in configuration");
    }

    @Test
    void sharedCoreBankingUrlAndLoginsAreNotCommitted() throws Exception {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new PathMatchingResourcePatternResolver()
                .getResources("classpath:application-oracle.yml"));
        Properties oracle = yaml.getObject();
        assertEquals("${PMT_CORE_BASE_URL:}", oracle.getProperty("core.banking.base-url"));
        assertEquals("${PMT_DB_USERNAME:}", oracle.getProperty("spring.datasource.username"));

        yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new PathMatchingResourcePatternResolver().getResources("classpath:application.yml"));
        assertEquals("${PMT_CORE_USERNAME:}", yaml.getObject().getProperty("core.banking.username"));
    }

    @Test
    void localStubStartsWithoutCoreBankingLogin() {
        MockEnvironment env = env("local")
                .withProperty("core.banking.base-url", "http://localhost:8081/__stub/core/api/v1");
        assertDoesNotThrow(() -> SecretConfigGuard.check(env));
    }

    @Test
    void realCoreBankingRequiresLogin() {
        MockEnvironment env = env("platform")
                .withProperty("core.banking.base-url", "http://localhost:8080/api/v1")
                .withProperty("core.banking.username", "")
                .withProperty("core.banking.password", "${PMT_CORE_PASSWORD}");
        String message = assertThrows(IllegalStateException.class, () -> SecretConfigGuard.check(env)).getMessage();
        assertTrue(message.contains("core.banking.username is not set"), message);
        assertTrue(message.contains("core.banking.password is not set"), message);
    }

    @Test
    void localProfilePointedAtRealCoreBankingRequiresLogin() {
        MockEnvironment env = env("local", "platform")
                .withProperty("core.banking.base-url", "http://localhost:8080/api/v1");
        assertThrows(IllegalStateException.class, () -> SecretConfigGuard.check(env));
    }

    @Test
    void oracleRequiresDatabaseLoginAndHttpsCoreBanking() {
        MockEnvironment env = env("platform", "oracle")
                .withProperty("core.banking.base-url", "http://core-banking.example:8080/api/v1")
                .withProperty("core.banking.username", "svc")
                .withProperty("core.banking.password", "x");
        String message = assertThrows(IllegalStateException.class, () -> SecretConfigGuard.check(env)).getMessage();
        assertTrue(message.contains("spring.datasource.username is not set"), message);
        assertTrue(message.contains("spring.datasource.password is not set"), message);
        assertTrue(message.contains("must use https://"), message);
    }

    @Test
    void oracleStartsWhenEverythingIsSupplied() {
        MockEnvironment env = env("platform", "oracle")
                .withProperty("core.banking.base-url", "https://core-banking.example/api/v1")
                .withProperty("core.banking.username", "svc")
                .withProperty("core.banking.password", "x")
                .withProperty("spring.datasource.username", "app")
                .withProperty("spring.datasource.password", "y");
        assertDoesNotThrow(() -> SecretConfigGuard.check(env));
    }

    @Test
    void localProfileCannotBeCombinedWithOracle() {
        MockEnvironment env = env("local", "oracle")
                .withProperty("core.banking.base-url", "https://core-banking.example/api/v1")
                .withProperty("core.banking.username", "svc")
                .withProperty("core.banking.password", "x")
                .withProperty("spring.datasource.username", "app")
                .withProperty("spring.datasource.password", "y");
        assertThrows(IllegalStateException.class, () -> SecretConfigGuard.check(env));
    }

    private static MockEnvironment env(String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        return env;
    }
}

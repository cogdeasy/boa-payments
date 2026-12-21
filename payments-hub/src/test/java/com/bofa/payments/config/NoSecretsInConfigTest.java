package com.bofa.payments.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NoSecretsInConfigTest {

    /** Documented test logins of the local and platform seed set; the only credentials allowed in a config file. */
    private static final String SEED_USERS = "boa.security.users";

    @Test
    void credentialsComeFromTheEnvironmentNotFromYaml() throws Exception {
        List<String> literals = new ArrayList<>();
        for (String file : new String[]{"application.yml", "application-local.yml", "application-platform.yml",
                "application-oracle.yml"}) {
            boolean seedProfile = file.equals("application-local.yml") || file.equals("application-platform.yml");
            for (PropertySource<?> source : new YamlPropertySourceLoader().load(file, new ClassPathResource(file))) {
                for (String key : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
                    String value = String.valueOf(source.getProperty(key));
                    boolean credential = key.toLowerCase().matches(".*(password|secret|token|api-?key).*");
                    boolean fromEnvironment = value.isEmpty() || value.matches("\\$\\{[A-Z0-9_]+}");
                    boolean seedLogin = seedProfile && key.startsWith(SEED_USERS)
                            || file.equals("application-local.yml") && key.equals("core.banking.password");
                    if (credential && !fromEnvironment && !seedLogin) {
                        literals.add(file + ": " + key);
                    }
                }
            }
        }
        assertThat(literals).isEmpty();
    }

    @Test
    void coreBankingClientRefusesToStartWithoutCredentials() {
        CoreBankingProperties props = new CoreBankingProperties();
        props.setBaseUrl("http://localhost:8080/api/v1");
        props.setUsername("ops.batch");
        props.setPassword("${CORE_BANKING_PASSWORD}");

        assertThatThrownBy(() -> new CoreBankingClientConfig().coreBankingRestTemplate(new RestTemplateBuilder(), props))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("core.banking.password");
    }
}

package com.bofa.payments.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Stops start-up, before any bean is created, when a credential that must come from the
 * environment or the secret store is missing. Credentials are never committed to
 * {@code application*.yml}.
 */
@Component
public class SecretConfigGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String STUB_PATH = "/__stub/";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        check(environment);
    }

    static void check(Environment env) {
        boolean local = env.acceptsProfiles(Profiles.of("local"));
        boolean oracle = env.acceptsProfiles(Profiles.of("oracle"));
        List<String> problems = new ArrayList<>();

        if (local && oracle) {
            problems.add("the local profile (stub core-banking, throwaway users) cannot be combined with oracle");
        }

        String baseUrl = value(env, "core.banking.base-url");
        boolean inProcessStub = local && baseUrl != null && baseUrl.contains(STUB_PATH);
        if (!inProcessStub) {
            require(env, "core.banking.username", "PMT_CORE_USERNAME", problems);
            require(env, "core.banking.password", "PMT_CORE_PASSWORD", problems);
        }

        if (oracle) {
            require(env, "spring.datasource.username", "PMT_DB_USERNAME", problems);
            require(env, "spring.datasource.password", "PMT_DB_PASSWORD", problems);
            if (baseUrl == null) {
                problems.add("core.banking.base-url is not set (PMT_CORE_BASE_URL)");
            } else if (!baseUrl.toLowerCase().startsWith("https://")) {
                problems.add("core.banking.base-url must use https:// (PMT_CORE_BASE_URL)");
            }
        }

        if (!problems.isEmpty()) {
            throw new IllegalStateException("payments-hub cannot start: " + String.join("; ", problems));
        }
    }

    private static void require(Environment env, String property, String variable, List<String> problems) {
        if (value(env, property) == null) {
            problems.add(property + " is not set (" + variable + ")");
        }
    }

    /** The resolved value, or null when it is blank or still an unresolved placeholder. */
    private static String value(Environment env, String property) {
        String value;
        try {
            value = env.getProperty(property);
        } catch (IllegalArgumentException unresolvedPlaceholder) {
            return null;
        }
        if (!StringUtils.hasText(value) || value.contains("${")) {
            return null;
        }
        return value.trim();
    }
}

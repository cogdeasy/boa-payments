package com.bofa.payments.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.UrlHandlerFilter;

@Configuration
public class WebConfig {

    /**
     * Spring MVC no longer matches {@code /payees/} to {@code /payees}; clients that send the
     * trailing slash keep working.
     */
    @Bean
    public UrlHandlerFilter trailingSlashFilter() {
        return UrlHandlerFilter.trailingSlashHandler("/api/v1/payments/**").wrapRequest().build();
    }
}

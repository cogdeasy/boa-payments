package com.bofa.payments.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SwaggerConfig {

    @Bean
    public OpenAPI paymentsApiInfo() {
        return new OpenAPI().info(new Info()
                .title("BofA Payments Hub")
                .description("Bill pay, P2P transfers and payee management")
                .version("v1"));
    }

    @Bean
    public GroupedOpenApi paymentsApi() {
        return GroupedOpenApi.builder()
                .group("payments")
                .packagesToScan("com.bofa.payments.web")
                .pathsToMatch("/api/v1/payments/**")
                .build();
    }
}

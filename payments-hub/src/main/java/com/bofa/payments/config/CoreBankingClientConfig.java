package com.bofa.payments.config;

import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.TimeValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.RetryCallback;
import org.springframework.retry.RetryContext;
import org.springframework.retry.RetryListener;
import org.springframework.retry.backoff.FixedBackOffPolicy;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Collections;

@Configuration
public class CoreBankingClientConfig {

    private static final Logger log = LoggerFactory.getLogger(CoreBankingClientConfig.class);

    @Bean
    public RestTemplate coreBankingRestTemplate(RestTemplateBuilder builder, CoreBankingProperties props) {
        return builder
                .requestFactoryBuilder(ClientHttpRequestFactoryBuilder.httpComponents()
                        .withHttpClientCustomizer(client -> client.setRetryStrategy(new DroppedConnectionRetryStrategy())))
                .rootUri(props.getBaseUrl())
                .basicAuthentication(props.getUsername(), props.getPassword())
                .connectTimeout(Duration.ofMillis(props.getConnectTimeoutMs()))
                .readTimeout(Duration.ofMillis(props.getReadTimeoutMs()))
                .build();
    }

    /**
     * Resends an idempotent request (account lookups) whose connection dropped, as HttpClient 4 did.
     * Unlike the HttpClient 5 default it never resends because of a 429 or 503 response, which would
     * re-post a transfer outside {@code coreRetry}.
     */
    static class DroppedConnectionRetryStrategy extends DefaultHttpRequestRetryStrategy {

        DroppedConnectionRetryStrategy() {
            super(3, TimeValue.ZERO_MILLISECONDS);
        }

        @Override
        public boolean retryRequest(HttpResponse response, int execCount, HttpContext context) {
            return false;
        }
    }

    /**
     * Retries core-banking calls that fail with an I/O error (connect refused, read timed out).
     * Business rejections (4xx) are never retried.
     */
    @Bean
    public RetryTemplate coreBankingRetryTemplate(CoreBankingProperties props) {
        RetryTemplate template = new RetryTemplate();
        template.setRetryPolicy(new SimpleRetryPolicy(props.getMaxAttempts(),
                Collections.singletonMap(ResourceAccessException.class, true)));
        FixedBackOffPolicy backOff = new FixedBackOffPolicy();
        backOff.setBackOffPeriod(props.getBackoffMs());
        template.setBackOffPolicy(backOff);
        template.registerListener(new RetryListener() {
            @Override
            public <T, E extends Throwable> void onError(RetryContext context, RetryCallback<T, E> callback,
                                                         Throwable throwable) {
                log.warn("core-banking call failed (attempt {}/{}): {}", context.getRetryCount(),
                        props.getMaxAttempts(), throwable.getMessage());
            }
        });
        return template;
    }
}

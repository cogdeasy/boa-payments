package com.bofa.payments.config;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class CoreBankingClientConfigTest {

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();

    @BeforeEach
    void startCoreBanking() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/transfers", exchange -> {
            calls.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopCoreBanking() {
        server.stop(0);
    }

    @Test
    void transferRejectedWith503IsSentOnce() {
        CoreBankingProperties props = new CoreBankingProperties();
        props.setBaseUrl("http://localhost:" + server.getAddress().getPort());
        props.setUsername("svc");
        props.setPassword("unused");
        RestTemplate rest = new CoreBankingClientConfig().coreBankingRestTemplate(new RestTemplateBuilder(), props);

        HttpStatusCodeException rejected = catchThrowableOfType(
                () -> rest.postForObject("/transfers", Collections.singletonMap("amount", "1.00"), String.class),
                HttpStatusCodeException.class);

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(calls.get()).isEqualTo(1);
    }
}

package com.bofa.payments.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class CoreBankingClientConfigTest {

    private static final String DROP = null;
    private static final String UNAVAILABLE = "HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
    private static final String OK = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok";

    private ServerSocket server;
    private final AtomicInteger calls = new AtomicInteger();
    private RestTemplate rest;

    @BeforeEach
    void openSocket() throws Exception {
        server = new ServerSocket(0);
        CoreBankingProperties props = new CoreBankingProperties();
        props.setBaseUrl("http://localhost:" + server.getLocalPort());
        props.setUsername("svc");
        props.setPassword("unused");
        rest = new CoreBankingClientConfig().coreBankingRestTemplate(new RestTemplateBuilder(), props);
    }

    @AfterEach
    void closeSocket() throws Exception {
        server.close();
    }

    @Test
    void transferRejectedWith503IsSentOnce() {
        coreBankingAnswers(UNAVAILABLE, OK);

        HttpStatusCodeException rejected = catchThrowableOfType(
                () -> rest.postForObject("/transfers", Collections.singletonMap("amount", "1.00"), String.class),
                HttpStatusCodeException.class);

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void transferOnDroppedConnectionIsSentOnce() {
        coreBankingAnswers(DROP, OK);

        ResourceAccessException failed = catchThrowableOfType(
                () -> rest.postForObject("/transfers", Collections.singletonMap("amount", "1.00"), String.class),
                ResourceAccessException.class);

        assertThat(failed).isNotNull();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void accountLookupOnDroppedConnectionIsResent() {
        coreBankingAnswers(DROP, OK);

        assertThat(rest.getForObject("/accounts/104000123455", String.class)).isEqualTo("ok");
        assertThat(calls.get()).isEqualTo(2);
    }

    /** Answers one connection per entry; a {@code null} entry closes the connection without a response. */
    private void coreBankingAnswers(String... responses) {
        Thread thread = new Thread(() -> {
            for (String response : responses) {
                try (Socket socket = server.accept()) {
                    BufferedReader in = new BufferedReader(
                            new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    int contentLength = 0;
                    for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                        if (line.toLowerCase().startsWith("content-length:")) {
                            contentLength = Integer.parseInt(line.substring(15).trim());
                        }
                    }
                    for (int i = 0; i < contentLength; i++) {
                        in.read();
                    }
                    calls.incrementAndGet();
                    if (response != null) {
                        socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                    }
                } catch (IOException e) {
                    return;
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }
}

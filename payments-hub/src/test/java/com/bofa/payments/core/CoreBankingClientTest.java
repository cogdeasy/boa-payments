package com.bofa.payments.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class CoreBankingClientTest {

    private MockRestServiceServer server;
    private CoreBankingClient client;

    @BeforeEach
    void setUp() {
        RestTemplate rest = new RestTemplateBuilder().rootUri("http://core/api/v1").build();
        server = MockRestServiceServer.bindTo(rest).build();
        client = new CoreBankingClient(rest, new ObjectMapper());
    }

    @Test
    void duplicateCarriesTheTransferIdFieldWhenCoreSendsIt() {
        CoreBankingException e = postAndCatch("{\"code\":\"DUPLICATE\","
                + "\"message\":\"Transfer already submitted as TRF-20261221-000230\","
                + "\"transferId\":\"TRF-20261221-000231\"}");

        assertThat(e.getCode()).isEqualTo("DUPLICATE");
        assertThat(e.getTransferId()).isEqualTo("TRF-20261221-000231");
    }

    @Test
    void duplicateWithoutTheFieldTakesTheTransferIdFromTheMessage() {
        CoreBankingException e = postAndCatch(
                "{\"code\":\"DUPLICATE\",\"message\":\"Transfer already submitted as TRF-20261221-000230\"}");

        assertThat(e.getCode()).isEqualTo("DUPLICATE");
        assertThat(e.getTransferId()).isEqualTo("TRF-20261221-000230");
    }

    @Test
    void otherRejectionsCarryNoTransferId() {
        CoreBankingException e = postAndCatch(
                "{\"code\":\"NSF\",\"message\":\"Transfer already submitted as TRF-20261221-000230\"}");

        assertThat(e.getCode()).isEqualTo("NSF");
        assertThat(e.getTransferId()).isNull();
    }

    private CoreBankingException postAndCatch(String errorBody) {
        server.expect(requestTo("http://core/api/v1/transfers"))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON).body(errorBody));
        TransferRequest request = new TransferRequest("104000123455", "307000555010", "25.00", "P2P test",
                "P2P-20261221-000001");
        return catchThrowableOfType(() -> client.postTransfer(request), CoreBankingException.class);
    }
}

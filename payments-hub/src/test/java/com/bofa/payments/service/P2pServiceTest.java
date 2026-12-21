package com.bofa.payments.service;

import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.TransferResponse;
import com.bofa.payments.domain.PaymentType;
import com.bofa.payments.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.stream.Collectors;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "boa.billpay.release-cron=-")
@AutoConfigureMockMvc
class P2pServiceTest {

    private static final ZoneId BANK_ZONE = ZoneId.of("America/New_York");

    @Autowired
    private MockMvc mvc;

    @MockBean
    private CoreBankingClient core;

    @MockBean
    private Clock clock;

    @Autowired
    private PaymentRepository payments;

    @BeforeEach
    void coreAcceptsTransfers() {
        Date testEra = Date.from(ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, BANK_ZONE).toInstant());
        payments.deleteAll(payments.findAll().stream()
                .filter(p -> p.getType() == PaymentType.P2P && !p.getCreatedAt().before(testEra))
                .collect(Collectors.toList()));
        CoreAccount account = new CoreAccount();
        account.setAccountNumber("104000123455");
        account.setCif("100000001");
        account.setStatus("OPEN");
        account.setAvailableBalance("50000.00");
        given(core.getAccount("104000123455")).willReturn(account);
        TransferResponse posted = new TransferResponse();
        posted.setTransferId("TRF-TEST");
        posted.setStatus("POSTED");
        given(core.postTransfer(any())).willReturn(posted);
    }

    @Test
    void dailyLimitIsEnforcedAfterTheEveningCutoff() throws Exception {
        bankTimeIs(2027, 3, 9, 20, 30);
        send("2500.00").andExpect(status().isCreated());

        bankTimeIs(2027, 3, 9, 20, 45);
        send("2500.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("LIMIT_EXCEEDED"));
    }

    @Test
    void dailyLimitIsEnforcedBeforeTheEveningCutoff() throws Exception {
        bankTimeIs(2027, 4, 13, 10, 0);
        send("2000.00").andExpect(status().isCreated());

        bankTimeIs(2027, 4, 13, 15, 0);
        send("500.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("LIMIT_EXCEEDED"));
        send("500.00").andExpect(status().isCreated());
    }

    @Test
    void sendsAfterTheCutoffCountAgainstTheNextBusinessDay() throws Exception {
        bankTimeIs(2027, 5, 11, 19, 30);
        send("2500.00").andExpect(status().isCreated());

        bankTimeIs(2027, 5, 11, 20, 30);
        send("1500.00").andExpect(status().isCreated());

        bankTimeIs(2027, 5, 12, 9, 0);
        send("1000.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("LIMIT_EXCEEDED"));
        send("1000.00").andExpect(status().isCreated());
    }

    private void bankTimeIs(int year, int month, int day, int hour, int minute) {
        given(clock.instant()).willReturn(ZonedDateTime.of(year, month, day, hour, minute, 0, 0, BANK_ZONE).toInstant());
    }

    private ResultActions send(String amount) throws Exception {
        return mvc.perform(post("/api/v1/payments/p2p")
                .with(httpBasic("dana.whitfield", "Welcome1!"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"cif\":\"100000001\",\"fromAccount\":\"104000123455\","
                        + "\"recipient\":{\"email\":\"jordan.lee@example.com\"},\"amount\":\"" + amount + "\"}"));
    }
}

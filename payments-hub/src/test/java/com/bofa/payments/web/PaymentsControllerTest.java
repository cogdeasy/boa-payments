package com.bofa.payments.web;

import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.TransferRequest;
import com.bofa.payments.core.TransferResponse;
import com.bofa.common.util.BankDates;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Date;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "boa.billpay.release-cron=-")
@AutoConfigureMockMvc
class PaymentsControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private CoreBankingClient core;

    @Test
    void payeesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v1/payments/payees").param("cif", "100000001"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void customerListsOwnPayees() throws Exception {
        mvc.perform(get("/api/v1/payments/payees").param("cif", "100000001")
                        .with(httpBasic("dana.whitfield", "Welcome1!")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].payeeId").value("PY-1001"))
                .andExpect(jsonPath("$[0].name").value("Con Edison"))
                .andExpect(jsonPath("$[0].accountRef").value("****7781"));
    }

    @Test
    void customerSchedulesBillPayment() throws Exception {
        CoreAccount account = new CoreAccount();
        account.setAccountNumber("104000123455");
        account.setCif("100000001");
        account.setStatus("OPEN");
        account.setAvailableBalance("4712.33");
        given(core.getAccount("104000123455")).willReturn(account);

        mvc.perform(post("/api/v1/payments/bill")
                        .with(httpBasic("dana.whitfield", "Welcome1!"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cif\":\"100000001\",\"fromAccount\":\"104000123455\",\"payeeId\":\"PY-1001\","
                                + "\"amount\":\"125.40\",\"sendOn\":\"" + inAWeek() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentId").value(org.hamcrest.Matchers.startsWith("BP-")))
                .andExpect(jsonPath("$.status").value("SCHEDULED"));
    }

    private static String inAWeek() {
        return BankDates.formatDate(BankDates.addDays(BankDates.businessDate(new Date()), 7));
    }

    @Test
    void customerCannotScheduleBillForAnotherCustomer() throws Exception {
        mvc.perform(post("/api/v1/payments/bill")
                        .with(httpBasic("dana.whitfield", "Welcome1!"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cif\":\"100000002\",\"fromAccount\":\"211000048218\",\"payeeId\":\"PY-1004\","
                                + "\"amount\":\"10.00\",\"sendOn\":\"2026-12-01\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void removingPayeeCancelsItsScheduledPaymentsSoTheyAreNotReleased() throws Exception {
        CoreAccount account = new CoreAccount();
        account.setAccountNumber("211000048218");
        account.setCif("100000002");
        account.setStatus("OPEN");
        account.setAvailableBalance("1045.12");
        given(core.getAccount("211000048218")).willReturn(account);
        TransferResponse posted = new TransferResponse();
        posted.setTransferId("TRF-TEST-000001");
        given(core.postTransfer(any(TransferRequest.class))).willReturn(posted);

        // seed: PY-1005 (GEICO) has a 131.50 bill payment due today for CIF 100000002
        mvc.perform(delete("/api/v1/payments/payees/PY-1005").param("cif", "100000002")
                        .with(httpBasic("marcus.oyelaran", "Welcome1!")))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/payments/ops/release-bills").with(httpBasic("ops.batch", "Ops#Batch1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.released").value(0));

        verify(core, never()).postTransfer(any(TransferRequest.class));
        mvc.perform(get("/api/v1/payments/history").param("cif", "100000002").param("status", "RELEASED")
                        .with(httpBasic("marcus.oyelaran", "Welcome1!")))
                .andExpect(jsonPath("$[?(@.payeeId == 'PY-1005')]").isEmpty());
        mvc.perform(get("/api/v1/payments/history").param("cif", "100000002").param("status", "CANCELLED")
                        .with(httpBasic("marcus.oyelaran", "Welcome1!")))
                .andExpect(jsonPath("$[0].payeeId").value("PY-1005"))
                .andExpect(jsonPath("$[0].amount").value("131.50"));
    }
}

package com.bofa.payments.export;

import com.bofa.common.money.Money;
import com.bofa.common.util.BankDates;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.domain.PaymentType;
import com.bofa.payments.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.xpath;

/** The remittance block of a monthly statement: completed payments of that month, with biller names. */
@SpringBootTest(properties = "boa.billpay.release-cron=-")
@AutoConfigureMockMvc
class RemittanceExportTest {

    private static final String CIF = "100000001";
    private static final String ACCOUNT = "104000123455";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private PaymentRepository payments;

    @MockBean
    private CoreBankingClient core;

    @BeforeEach
    void seedMarch2025() {
        if (payments.findByPaymentId("BP-T-MAR-RELEASED").isPresent()) {
            return;
        }
        bill("BP-T-2024-RELEASED", "PY-1001", "61.00", "2024-06-14", PaymentStatus.RELEASED);
        bill("BP-T-FEB-RELEASED", "PY-1002", "30.00", "2025-02-28", PaymentStatus.RELEASED);
        bill("BP-T-MAR-RELEASED", "PY-1001", "112.40", "2025-03-10", PaymentStatus.RELEASED);
        p2p("P2P-T-MAR-SENT", "jordan.lee@example.com", "45.00", "2025-03-12", PaymentStatus.SENT);
        bill("BP-T-MAR-FAILED", "PY-1002", "89.99", "2025-03-15", PaymentStatus.FAILED);
        bill("BP-T-MAR-CANCELLED", "PY-1002", "20.00", "2025-03-16", PaymentStatus.CANCELLED);
        p2p("P2P-T-MAR-FAILED", "jordan.lee@example.com", "500.00", "2025-03-17", PaymentStatus.FAILED);
        bill("BP-T-MAR-LAST-DAY", "PY-1002", "75.00", "2025-03-31", PaymentStatus.RELEASED);
        bill("BP-T-APR-RELEASED", "PY-1001", "10.00", "2025-04-01", PaymentStatus.RELEASED);
    }

    @Test
    void exportListsOnlyPaymentsOfTheStatementMonth() throws Exception {
        export("2025-03")
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[@paymentId='BP-T-MAR-RELEASED']").exists())
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[@paymentId='BP-T-MAR-LAST-DAY']").exists())
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[@paymentId='P2P-T-MAR-SENT']").exists())
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[not(starts-with(sendOn,'2025-03-'))]")
                        .nodeCount(0));
    }

    @Test
    void exportLeavesOutPaymentsThatNeverWentOut() throws Exception {
        export("2025-03")
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[status!='RELEASED' and status!='SENT']")
                        .nodeCount(0))
                .andExpect(xpath("sum(/RemittanceAdvice/Payments/Payment[starts-with(sendOn,'2025-03-')]/amount)")
                        .number(232.40));
    }

    @Test
    void billPaymentShowsBillerNameAndP2pShowsRecipient() throws Exception {
        export("2025-03")
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[@paymentId='BP-T-MAR-RELEASED']/payee")
                        .string("Con Edison"))
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[@paymentId='P2P-T-MAR-SENT']/payee")
                        .string("jordan.lee@example.com"))
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[starts-with(payee,'PY-')]").nodeCount(0));
    }

    @Test
    void exportDefaultsToTheCurrentStatementMonth() throws Exception {
        mvc.perform(get("/api/v1/payments/history/export").param("cif", CIF)
                        .with(httpBasic("dana.whitfield", "Welcome1!")))
                .andExpect(status().isOk())
                .andExpect(xpath("/RemittanceAdvice/Payments/Payment[starts-with(@paymentId,'BP-T-') "
                        + "or starts-with(@paymentId,'P2P-T-')]").nodeCount(0));
    }

    @Test
    void malformedMonthIsRejected() throws Exception {
        mvc.perform(get("/api/v1/payments/history/export").param("cif", CIF).param("month", "2025-13")
                        .with(httpBasic("dana.whitfield", "Welcome1!")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_MONTH"));
    }

    @Test
    void customerCannotExportAnotherCustomersPayments() throws Exception {
        mvc.perform(get("/api/v1/payments/history/export").param("cif", "100000002").param("month", "2025-03")
                        .with(httpBasic("dana.whitfield", "Welcome1!")))
                .andExpect(status().isForbidden());
    }

    private ResultActions export(String month) throws Exception {
        return mvc.perform(get("/api/v1/payments/history/export").param("cif", CIF).param("month", month)
                        .with(httpBasic("dana.whitfield", "Welcome1!")))
                .andExpect(status().isOk());
    }

    private void bill(String paymentId, String payeeId, String amount, String sendOn, PaymentStatus status) {
        Payment p = base(PaymentType.BILL, paymentId, amount, sendOn, status);
        p.setPayeeId(payeeId);
        payments.save(p);
    }

    private void p2p(String paymentId, String email, String amount, String sendOn, PaymentStatus status) {
        Payment p = base(PaymentType.P2P, paymentId, amount, sendOn, status);
        p.setRecipientEmail(email);
        payments.save(p);
    }

    private static Payment base(PaymentType type, String paymentId, String amount, String sendOn,
                                PaymentStatus status) {
        Payment p = new Payment();
        p.setPaymentId(paymentId);
        p.setType(type);
        p.setCif(CIF);
        p.setFromAccount(ACCOUNT);
        p.setAmount(Money.of(amount));
        p.setSendOn(BankDates.parseDate(sendOn));
        p.setStatus(status);
        p.setCreatedAt(BankDates.parseDate(sendOn));
        return p;
    }
}

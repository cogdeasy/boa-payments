package com.bofa.payments.job;

import com.bofa.common.money.Money;
import com.bofa.payments.config.CoreBankingProperties;
import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.CoreBankingException;
import com.bofa.payments.core.TransferRequest;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.repository.PaymentRepository;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class BillPaymentReleaseJobTest {

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final CoreBankingClient core = mock(CoreBankingClient.class);
    private final BillPaymentReleaseJob job = new BillPaymentReleaseJob(payments, core, new CoreBankingProperties());

    @Test
    void retryAfterLostResponseKeepsCoreTransferId() {
        Payment payment = duePayment();
        given(core.postTransfer(any(TransferRequest.class))).willThrow(new CoreBankingException(409, "DUPLICATE",
                "Transfer already submitted as TRF-20261221-000231"));

        int released = job.releaseDue();

        assertThat(released).isEqualTo(1);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.RELEASED);
        assertThat(payment.getCoreTransferId()).isEqualTo("TRF-20261221-000231");
    }

    @Test
    void duplicateWithoutTransferIdIsNotMarkedReleased() {
        Payment payment = duePayment();
        given(core.postTransfer(any(TransferRequest.class))).willThrow(new CoreBankingException(409, "DUPLICATE",
                "Idempotency key already used"));

        int released = job.releaseDue();

        assertThat(released).isZero();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SCHEDULED);
        assertThat(payment.getCoreTransferId()).isNull();
    }

    private Payment duePayment() {
        Payment payment = new Payment();
        payment.setPaymentId("BP-20261220-000006");
        payment.setPayeeId("PY-1005");
        payment.setFromAccount("211000048218");
        payment.setAmount(Money.of("131.50"));
        payment.setStatus(PaymentStatus.SCHEDULED);
        given(payments.findByStatusAndSendOnLessThanEqualOrderBySendOnAsc(eq(PaymentStatus.SCHEDULED), any(Date.class)))
                .willReturn(Collections.singletonList(payment));
        CoreAccount account = new CoreAccount();
        account.setAccountNumber("211000048218");
        account.setStatus("OPEN");
        account.setAvailableBalance("1045.12");
        given(core.getAccount("211000048218")).willReturn(account);
        return payment;
    }
}

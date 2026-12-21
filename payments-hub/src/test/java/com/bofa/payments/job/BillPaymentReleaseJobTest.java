package com.bofa.payments.job;

import com.bofa.common.money.Money;
import com.bofa.payments.config.CoreBankingProperties;
import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.TransferRequest;
import com.bofa.payments.core.TransferResponse;
import com.bofa.payments.domain.Payee;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.domain.PaymentType;
import com.bofa.payments.repository.PayeeRepository;
import com.bofa.payments.repository.PaymentRepository;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class BillPaymentReleaseJobTest {

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final PayeeRepository payees = mock(PayeeRepository.class);
    private final CoreBankingClient core = mock(CoreBankingClient.class);
    private final BillPaymentReleaseJob job =
            new BillPaymentReleaseJob(payments, payees, core, new CoreBankingProperties());

    @Test
    void cancelsDuePaymentWhosePayeeWasRemoved() {
        Payment payment = duePayment();
        given(payees.findByPayeeId("PY-1005")).willReturn(Optional.of(payee(false)));

        int released = job.releaseDue();

        assertThat(released).isZero();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(payment.getFailureReason()).isEqualTo("PAYEE_REMOVED");
        verifyNoInteractions(core);
    }

    @Test
    void releasesDuePaymentWhosePayeeIsActive() {
        Payment payment = duePayment();
        given(payees.findByPayeeId("PY-1005")).willReturn(Optional.of(payee(true)));
        CoreAccount account = new CoreAccount();
        account.setStatus("OPEN");
        account.setAvailableBalance("1045.12");
        given(core.getAccount("211000048218")).willReturn(account);
        TransferResponse posted = new TransferResponse();
        posted.setTransferId("TRF-TEST-000001");
        given(core.postTransfer(any(TransferRequest.class))).willReturn(posted);

        int released = job.releaseDue();

        assertThat(released).isEqualTo(1);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.RELEASED);
        assertThat(payment.getCoreTransferId()).isEqualTo("TRF-TEST-000001");
    }

    private Payment duePayment() {
        Payment payment = new Payment();
        payment.setType(PaymentType.BILL);
        payment.setPaymentId("BP-20261220-000006");
        payment.setCif("100000002");
        payment.setFromAccount("211000048218");
        payment.setPayeeId("PY-1005");
        payment.setAmount(Money.of("131.50"));
        payment.setSendOn(new Date());
        payment.setStatus(PaymentStatus.SCHEDULED);
        given(payments.findByStatusAndSendOnLessThanEqualOrderBySendOnAsc(eq(PaymentStatus.SCHEDULED), any(Date.class)))
                .willReturn(Collections.singletonList(payment));
        return payment;
    }

    private static Payee payee(boolean active) {
        Payee payee = new Payee();
        payee.setPayeeId("PY-1005");
        payee.setCif("100000002");
        payee.setActive(active);
        return payee;
    }
}

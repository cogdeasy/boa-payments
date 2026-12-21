package com.bofa.payments.job;

import com.bofa.common.money.Money;
import com.bofa.payments.config.CoreBankingProperties;
import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.CoreBankingException;
import com.bofa.payments.core.CoreTransfer;
import com.bofa.payments.core.TransferRequest;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class BillPaymentReleaseJobTest {

    private static final String PAYMENT_ID = "BP-20261125-000124";
    private static final String FROM = "211000048218";
    private static final String SUSPENSE = "307000555010";
    private static final String HUB_LOGIN = "ops.batch";
    private static final String EXISTING = "TRF-20261125-000231";

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final CoreBankingClient core = mock(CoreBankingClient.class);
    private final CoreBankingProperties props = new CoreBankingProperties();
    private final BillPaymentReleaseJob job = new BillPaymentReleaseJob(payments, core, props);
    private final Payment payment = new Payment();

    @BeforeEach
    void setUp() {
        props.setUsername(HUB_LOGIN);
        payment.setPaymentId(PAYMENT_ID);
        payment.setFromAccount(FROM);
        payment.setPayeeId("PY-1004");
        payment.setAmount(Money.of("900.00"));
        payment.setStatus(PaymentStatus.SCHEDULED);
        given(payments.findByStatusAndSendOnLessThanEqualOrderBySendOnAsc(eq(PaymentStatus.SCHEDULED), any(Date.class)))
                .willReturn(Collections.singletonList(payment));
        CoreAccount account = new CoreAccount();
        account.setStatus("OPEN");
        account.setAvailableBalance("1045.12");
        given(core.getAccount(FROM)).willReturn(account);
        given(core.postTransfer(any(TransferRequest.class))).willThrow(new CoreBankingException(409, "DUPLICATE",
                "Transfer already submitted as " + EXISTING));
    }

    @Test
    void duplicateOfAnotherCustomersTransferIsNotReleased() {
        // A customer posted one cent between their own accounts with this payment's ID as the key.
        given(core.getTransfer(EXISTING))
                .willReturn(transfer("104000123455", "104000123463", "0.01", "dana.whitfield"));

        assertThat(job.releaseDue()).isZero();

        assertNotReleased("DUPLICATE_MISMATCH");
    }

    @Test
    void duplicateWithMatchingAccountsButDifferentAmountIsNotReleased() {
        given(core.getTransfer(EXISTING)).willReturn(transfer(FROM, SUSPENSE, "0.01", HUB_LOGIN));

        assertThat(job.releaseDue()).isZero();

        assertNotReleased("DUPLICATE_MISMATCH");
    }

    @Test
    void duplicatePostedUnderAnotherLoginIsNotReleased() {
        given(core.getTransfer(EXISTING)).willReturn(transfer(FROM, SUSPENSE, "900.00", "teller01"));

        assertThat(job.releaseDue()).isZero();

        assertNotReleased("DUPLICATE_MISMATCH");
    }

    @Test
    void duplicateThatCannotBeLookedUpIsNotReleased() {
        given(core.getTransfer(EXISTING))
                .willThrow(new CoreBankingException(404, "TRANSFER_NOT_FOUND", "Transfer not found"));

        assertThat(job.releaseDue()).isZero();

        assertNotReleased("DUPLICATE_UNVERIFIED");
    }

    @Test
    void duplicateWithoutATransferIdIsNotReleased() {
        given(core.postTransfer(any(TransferRequest.class)))
                .willThrow(new CoreBankingException(409, "DUPLICATE", "Idempotency key already used"));

        assertThat(job.releaseDue()).isZero();

        assertNotReleased("DUPLICATE_UNVERIFIED");
    }

    @Test
    void duplicateOfThisPaymentsOwnPostingIsReleasedWithItsTransferId() {
        given(core.getTransfer(EXISTING)).willReturn(transfer(FROM, SUSPENSE, "900.0", HUB_LOGIN));

        assertThat(job.releaseDue()).isEqualTo(1);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.RELEASED);
        assertThat(payment.getCoreTransferId()).isEqualTo(EXISTING);
        assertThat(payment.getReleasedAt()).isNotNull();
    }

    private void assertNotReleased(String reason) {
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(payment.getFailureReason()).isEqualTo(reason);
        assertThat(payment.getCoreTransferId()).isNull();
        assertThat(payment.getReleasedAt()).isNull();
    }

    private static CoreTransfer transfer(String from, String to, String amount, String initiatedBy) {
        CoreTransfer t = new CoreTransfer();
        t.setTransferId(EXISTING);
        t.setFromAccount(from);
        t.setToAccount(to);
        t.setAmount(amount);
        t.setInitiatedBy(initiatedBy);
        return t;
    }
}

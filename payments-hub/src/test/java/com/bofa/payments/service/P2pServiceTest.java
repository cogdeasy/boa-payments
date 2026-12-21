package com.bofa.payments.service;

import com.bofa.common.util.BankDates;
import com.bofa.payments.config.CoreBankingProperties;
import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.CoreBankingException;
import com.bofa.payments.core.TransferRequest;
import com.bofa.payments.core.TransferResponse;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.repository.PaymentRepository;
import com.bofa.payments.web.dto.P2pRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.retry.backoff.NoBackOffPolicy;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;

import java.util.Collections;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class P2pServiceTest {

    private static final String FROM = "104000123455";

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final CoreBankingClient core = mock(CoreBankingClient.class);
    private final CoreBankingProperties props = new CoreBankingProperties();
    private P2pService service;

    @BeforeEach
    void setUp() {
        props.setMaxAttempts(3);
        props.setSuspenseAccount("307000555010");
        RetryTemplate retry = new RetryTemplate();
        retry.setRetryPolicy(new SimpleRetryPolicy(props.getMaxAttempts(),
                Collections.singletonMap(ResourceAccessException.class, true)));
        retry.setBackOffPolicy(new NoBackOffPolicy());
        service = new P2pService(payments, core, retry, props);

        CoreAccount account = new CoreAccount();
        account.setAccountNumber(FROM);
        account.setCif("100000001");
        account.setStatus("OPEN");
        given(core.getAccount(FROM)).willReturn(account);
        given(payments.save(any(Payment.class))).willAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", 42L);
            return p;
        });
    }

    @Test
    void retriesAfterReadTimeoutReuseThePaymentIdAsIdempotencyKey() {
        given(core.postTransfer(any(TransferRequest.class)))
                .willThrow(new ResourceAccessException("Read timed out"))
                .willThrow(new ResourceAccessException("Read timed out"))
                .willReturn(posted("TRF-20261118-000231"));

        Payment payment = service.send(request(), "dana.whitfield");

        ArgumentCaptor<TransferRequest> sent = ArgumentCaptor.forClass(TransferRequest.class);
        verify(core, times(3)).postTransfer(sent.capture());
        assertThat(sent.getAllValues()).extracting(TransferRequest::getIdempotencyKey)
                .containsOnly(payment.getPaymentId());
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SENT);
        assertThat(payment.getCoreTransferId()).isEqualTo("TRF-20261118-000231");
    }

    @Test
    void duplicateFromCoreIsSuccessAndReadsBackTheExistingTransfer() {
        TransferResponse existing = posted("TRF-20261118-000231");
        existing.setIdempotencyKey("P2P-" + today() + "-000042");
        given(core.postTransfer(any(TransferRequest.class)))
                .willThrow(new ResourceAccessException("Read timed out"))
                .willThrow(new CoreBankingException(409, "DUPLICATE",
                        "Transfer already submitted as TRF-20261118-000231"));
        given(core.getTransfer("TRF-20261118-000231")).willReturn(existing);

        Payment payment = service.send(request(), "dana.whitfield");

        verify(core, times(2)).postTransfer(any(TransferRequest.class));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SENT);
        assertThat(payment.getCoreTransferId()).isEqualTo("TRF-20261118-000231");
    }

    @Test
    void duplicateForAnotherPaymentsTransferIsNotTreatedAsSent() {
        TransferResponse other = posted("TRF-20261118-000231");
        other.setIdempotencyKey("P2P-20261118-000007");
        given(core.postTransfer(any(TransferRequest.class))).willThrow(new CoreBankingException(409, "DUPLICATE",
                "Transfer already submitted as TRF-20261118-000231"));
        given(core.getTransfer("TRF-20261118-000231")).willReturn(other);

        catchThrowableOfType(() -> service.send(request(), "dana.whitfield"), CoreUnavailableException.class);

        assertThat(saved().getStatus()).isEqualTo(PaymentStatus.PROCESSING);
        assertThat(saved().getCoreTransferId()).isNull();
    }

    @Test
    void timeoutOnEveryAttemptLeavesThePaymentPendingNotFailed() {
        given(core.postTransfer(any(TransferRequest.class))).willThrow(new ResourceAccessException("Read timed out"));

        CoreUnavailableException e = catchThrowableOfType(() -> service.send(request(), "dana.whitfield"),
                CoreUnavailableException.class);

        assertThat(e).isNotNull();
        ArgumentCaptor<TransferRequest> sent = ArgumentCaptor.forClass(TransferRequest.class);
        verify(core, times(3)).postTransfer(sent.capture());
        assertThat(sent.getAllValues()).extracting(TransferRequest::getIdempotencyKey)
                .containsOnly(saved().getPaymentId());
        assertThat(saved().getStatus()).isEqualTo(PaymentStatus.PROCESSING);
        assertThat(saved().getFailureReason()).isNull();
    }

    @Test
    void businessRejectionStillFailsThePayment() {
        given(core.postTransfer(any(TransferRequest.class)))
                .willThrow(new CoreBankingException(422, "NSF", "Insufficient available funds"));

        PaymentRejectedException e = catchThrowableOfType(() -> service.send(request(), "dana.whitfield"),
                PaymentRejectedException.class);

        assertThat(e.getCode()).isEqualTo("NSF");
        verify(core, times(1)).postTransfer(any(TransferRequest.class));
        assertThat(saved().getStatus()).isEqualTo(PaymentStatus.FAILED);
    }

    private Payment saved() {
        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(payments).save(saved.capture());
        return saved.getValue();
    }

    private static String today() {
        return BankDates.formatDate(BankDates.businessDate(new Date())).replace("-", "");
    }

    private static TransferResponse posted(String transferId) {
        TransferResponse response = new TransferResponse();
        response.setTransferId(transferId);
        response.setStatus("POSTED");
        return response;
    }

    private static P2pRequest request() {
        P2pRequest.Recipient recipient = new P2pRequest.Recipient();
        recipient.setEmail("sam@example.com");
        P2pRequest r = new P2pRequest();
        r.setCif("100000001");
        r.setFromAccount(FROM);
        r.setRecipient(recipient);
        r.setAmount("250.00");
        return r;
    }
}

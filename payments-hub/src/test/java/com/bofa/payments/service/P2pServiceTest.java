package com.bofa.payments.service;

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
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class P2pServiceTest {

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final CoreBankingClient core = mock(CoreBankingClient.class);
    private final P2pService service = new P2pService(payments, core, retryTemplate(), new CoreBankingProperties());

    @BeforeEach
    void setUp() {
        CoreAccount account = new CoreAccount();
        account.setAccountNumber("104000123455");
        account.setCif("100000001");
        account.setStatus("OPEN");
        account.setAvailableBalance("4712.33");
        given(core.getAccount("104000123455")).willReturn(account);
        given(payments.save(any(Payment.class))).willAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", 4492L);
            return p;
        });
    }

    @Test
    void retriesAfterReadTimeoutReuseTheSameIdempotencyKey() {
        given(core.postTransfer(any(TransferRequest.class)))
                .willThrow(new ResourceAccessException("Read timed out"))
                .willThrow(new ResourceAccessException("Read timed out"))
                .willReturn(posted("TRF-20261118-084900"));

        Payment payment = service.send(request(), "dana.whitfield");

        List<String> keys = postedKeys(3);
        assertThat(keys.stream().distinct().collect(Collectors.toList())).hasSize(1);
        assertThat(keys.get(0)).isEqualTo(payment.getPaymentId());
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SENT);
        assertThat(payment.getCoreTransferId()).isEqualTo("TRF-20261118-084900");
    }

    @Test
    void duplicateOnRetryMeansTheFirstAttemptPostedAndThePaymentIsSent() {
        given(core.postTransfer(any(TransferRequest.class)))
                .willThrow(new ResourceAccessException("Read timed out"))
                .willThrow(new CoreBankingException(409, "DUPLICATE", "Idempotency key already used",
                        "TRF-20261118-084901"));

        Payment payment = service.send(request(), "dana.whitfield");

        assertThat(postedKeys(2).stream().distinct().collect(Collectors.toList())).hasSize(1);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SENT);
        assertThat(payment.getCoreTransferId()).isEqualTo("TRF-20261118-084901");
    }

    @Test
    void duplicateOnTheFirstAttemptIsARejectionNotASend() {
        given(core.postTransfer(any(TransferRequest.class)))
                .willThrow(new CoreBankingException(409, "DUPLICATE", "Idempotency key already used",
                        "TRF-20261118-000001"));

        PaymentRejectedException e = catchThrowableOfType(() -> service.send(request(), "dana.whitfield"),
                PaymentRejectedException.class);

        assertThat(e.getCode()).isEqualTo("DUPLICATE");
        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(payments).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(saved.getValue().getCoreTransferId()).isNull();
    }

    @Test
    void exhaustedRetriesFailThePaymentWithOneKeyAcrossAllAttempts() {
        given(core.postTransfer(any(TransferRequest.class)))
                .willThrow(new ResourceAccessException("Read timed out"));

        CoreUnavailableException e = catchThrowableOfType(() -> service.send(request(), "dana.whitfield"),
                CoreUnavailableException.class);

        assertThat(e).isNotNull();
        assertThat(postedKeys(3).stream().distinct().collect(Collectors.toList())).hasSize(1);
    }

    private List<String> postedKeys(int attempts) {
        ArgumentCaptor<TransferRequest> requests = ArgumentCaptor.forClass(TransferRequest.class);
        verify(core, times(attempts)).postTransfer(requests.capture());
        return requests.getAllValues().stream().map(TransferRequest::getIdempotencyKey).collect(Collectors.toList());
    }

    private static RetryTemplate retryTemplate() {
        RetryTemplate template = new RetryTemplate();
        template.setRetryPolicy(new SimpleRetryPolicy(3,
                Collections.singletonMap(ResourceAccessException.class, true)));
        return template;
    }

    private static TransferResponse posted(String transferId) {
        TransferResponse response = new TransferResponse();
        response.setTransferId(transferId);
        return response;
    }

    private static P2pRequest request() {
        P2pRequest.Recipient recipient = new P2pRequest.Recipient();
        recipient.setEmail("marcus.o@example.com");
        P2pRequest r = new P2pRequest();
        r.setCif("100000001");
        r.setFromAccount("104000123455");
        r.setRecipient(recipient);
        r.setAmount("25.00");
        r.setMemo("Lunch");
        return r;
    }
}

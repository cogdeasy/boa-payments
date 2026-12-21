package com.bofa.payments.service;

import com.bofa.payments.config.CoreBankingProperties;
import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.TransferRequest;
import com.bofa.payments.core.TransferResponse;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.repository.PaymentRepository;
import com.bofa.payments.web.dto.P2pRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class P2pServiceTest {

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final CoreBankingClient core = mock(CoreBankingClient.class);
    private final CoreBankingProperties coreProps = new CoreBankingProperties();
    private final P2pService service = new P2pService(payments, core, new RetryTemplate(), coreProps);

    @BeforeEach
    void coreAcceptsTransfers() {
        CoreAccount account = new CoreAccount();
        account.setAccountNumber("104000123455");
        account.setCif("100000001");
        account.setStatus("OPEN");
        given(core.getAccount("104000123455")).willReturn(account);
        given(payments.save(any(Payment.class))).willAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", 4102L);
            return p;
        });
        TransferResponse posted = new TransferResponse();
        posted.setTransferId("TRF-20261221-000231");
        given(core.postTransfer(any(TransferRequest.class))).willReturn(posted);
    }

    @Test
    void longMemoIsCutToTheCoreMemoColumnWidth() {
        String memo = "Thanks for covering dinner and the cab home last Friday I owe you one. "
                + "Also the concert tickets for next month and half of the birthday gift";
        assertThat(memo).hasSize(140);

        Payment payment = service.send(request(memo), "dana.whitfield");

        TransferRequest sent = postedTransfer();
        assertThat(sent.getMemo()).hasSize(P2pService.CORE_MEMO_MAX_LENGTH);
        assertThat(sent.getMemo()).startsWith("P2P " + payment.getPaymentId() + " Thanks for covering dinner");
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SENT);
        assertThat(payment.getMemo()).isEqualTo(memo);
    }

    @Test
    void shortMemoIsSentToCoreUnchanged() {
        Payment payment = service.send(request("Lunch"), "dana.whitfield");

        assertThat(postedTransfer().getMemo()).isEqualTo("P2P " + payment.getPaymentId() + " Lunch");
    }

    @Test
    void missingMemoSendsOnlyThePaymentReference() {
        Payment payment = service.send(request(null), "dana.whitfield");

        assertThat(postedTransfer().getMemo()).isEqualTo("P2P " + payment.getPaymentId());
    }

    private TransferRequest postedTransfer() {
        ArgumentCaptor<TransferRequest> captor = ArgumentCaptor.forClass(TransferRequest.class);
        verify(core).postTransfer(captor.capture());
        return captor.getValue();
    }

    private static P2pRequest request(String memo) {
        P2pRequest.Recipient recipient = new P2pRequest.Recipient();
        recipient.setEmail("marcus.o@example.com");
        P2pRequest r = new P2pRequest();
        r.setCif("100000001");
        r.setFromAccount("104000123455");
        r.setRecipient(recipient);
        r.setAmount("25.00");
        r.setMemo(memo);
        return r;
    }
}

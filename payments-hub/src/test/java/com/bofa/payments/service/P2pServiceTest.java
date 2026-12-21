package com.bofa.payments.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bofa.payments.config.CoreBankingProperties;
import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.TransferResponse;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.repository.PaymentRepository;
import com.bofa.payments.web.dto.P2pRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class P2pServiceTest {

    private static final String FROM_ACCOUNT = "104000123455";

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final CoreBankingClient core = mock(CoreBankingClient.class);
    private final P2pService service = new P2pService(payments, core, new RetryTemplate(),
            new CoreBankingProperties());

    private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(P2pService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void captureLogs() {
        appender.start();
        serviceLogger.addAppender(appender);

        CoreAccount account = new CoreAccount();
        account.setStatus("OPEN");
        when(core.getAccount(FROM_ACCOUNT)).thenReturn(account);
        TransferResponse posted = new TransferResponse();
        posted.setTransferId("TRF-1");
        when(core.postTransfer(any())).thenReturn(posted);
        when(payments.save(any(Payment.class))).thenAnswer(invocation -> {
            Payment p = invocation.getArgument(0);
            ReflectionTestUtils.setField(p, "id", 1L);
            return p;
        });
    }

    @AfterEach
    void releaseLogs() {
        serviceLogger.detachAppender(appender);
    }

    @Test
    void doesNotLogRecipientEmailOrFullAccountNumber() {
        service.send(request("p.ruiz@example.com", null), "dana.whitfield");

        String logged = loggedText();
        assertThat(logged).contains("P2P send requested");
        assertThat(logged).doesNotContain("p.ruiz@example.com").doesNotContain("@");
        assertThat(logged).doesNotContain(FROM_ACCOUNT);
        assertThat(logged).contains("fromAccount=********3455").contains("recipientType=EMAIL");
    }

    @Test
    void doesNotLogRecipientPhone() {
        service.send(request(null, "7185550199"), "dana.whitfield");

        String logged = loggedText();
        assertThat(logged).doesNotContain("7185550199");
        assertThat(logged).doesNotContain(FROM_ACCOUNT);
        assertThat(logged).contains("recipientType=PHONE");
    }

    private String loggedText() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
    }

    private static P2pRequest request(String email, String phone) {
        P2pRequest.Recipient recipient = new P2pRequest.Recipient();
        recipient.setEmail(email);
        recipient.setPhone(phone);
        P2pRequest r = new P2pRequest();
        r.setCif("100000001");
        r.setFromAccount(FROM_ACCOUNT);
        r.setRecipient(recipient);
        r.setAmount("20.00");
        return r;
    }
}

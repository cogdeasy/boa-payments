package com.bofa.payments.service;

import com.bofa.common.money.Money;
import com.bofa.common.util.AccountNumbers;
import com.bofa.common.util.AuditLogger;
import com.bofa.common.util.BankDates;
import com.bofa.payments.config.CoreBankingProperties;
import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.CoreBankingException;
import com.bofa.payments.core.TransferRequest;
import com.bofa.payments.core.TransferResponse;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.domain.P2pLimitLock;
import com.bofa.payments.domain.PaymentType;
import com.bofa.payments.repository.P2pLimitLockRepository;
import com.bofa.payments.repository.PaymentRepository;
import com.bofa.payments.web.dto.P2pRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

import java.time.Clock;
import java.util.Date;
import java.util.UUID;

/**
 * Person-to-person transfers to an email or US mobile number. Funds are debited from the customer's
 * DDA into the P2P settlement suspense GL immediately; the network settles from there.
 */
@Service
public class P2pService {

    private static final Logger log = LoggerFactory.getLogger(P2pService.class);

    static final Money PER_TRANSFER_LIMIT = Money.of("2500.00");
    static final Money DAILY_LIMIT = Money.of("2500.00");
    static final int MAX_MEMO_FOR_CORE = 35;

    private final PaymentRepository payments;
    private final CoreBankingClient core;
    private final RetryTemplate coreRetry;
    private final CoreBankingProperties coreProps;
    private final Clock clock;
    private final P2pLimitLockRepository limitLocks;
    private final TransactionTemplate tx;

    public P2pService(PaymentRepository payments, CoreBankingClient core, RetryTemplate coreBankingRetryTemplate,
                      CoreBankingProperties coreProps, Clock clock, P2pLimitLockRepository limitLocks,
                      PlatformTransactionManager transactionManager) {
        this.payments = payments;
        this.core = core;
        this.coreRetry = coreBankingRetryTemplate;
        this.coreProps = coreProps;
        this.clock = clock;
        this.limitLocks = limitLocks;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * Not one transaction: the limit check and the PROCESSING row commit together under the customer's
     * limit lock before core-banking is called, so overlapping sends see each other's amounts.
     */
    public Payment send(P2pRequest request, String actor) {
        P2pRequest.Recipient recipient = request.getRecipient();
        boolean hasEmail = recipient.getEmail() != null && !recipient.getEmail().isEmpty();
        boolean hasPhone = recipient.getPhone() != null && !recipient.getPhone().isEmpty();
        if (hasEmail == hasPhone) {
            throw new PaymentRejectedException("INVALID_RECIPIENT", "Provide exactly one of email or phone");
        }
        String recipientValue = hasEmail ? recipient.getEmail().trim().toLowerCase() : recipient.getPhone();

        log.info("P2P send requested cif={} fromAccount={} recipient={} amount={}", request.getCif(),
                request.getFromAccount(), recipientValue, request.getAmount());

        Money amount = Money.of(request.getAmount());
        if (amount.compareTo(Money.zero()) <= 0) {
            throw new PaymentRejectedException("INVALID_AMOUNT", "Amount must be positive");
        }
        if (amount.isGreaterThan(PER_TRANSFER_LIMIT)) {
            throw new PaymentRejectedException("LIMIT_EXCEEDED", "Amount exceeds the per-transfer P2P limit");
        }
        if (!AccountNumbers.isValid(request.getFromAccount())) {
            throw new PaymentRejectedException("INVALID_ACCOUNT", "Invalid account number");
        }
        CoreAccount account;
        try {
            account = core.getAccount(request.getFromAccount());
        } catch (CoreBankingException e) {
            throw new PaymentRejectedException(e.getCode(), "Account lookup failed");
        }
        if (!account.isOpen()) {
            throw new PaymentRejectedException("ACCOUNT_NOT_OPEN", "Account is not open");
        }

        Date now = Date.from(clock.instant());
        Date businessDate = BankDates.businessDate(now);
        ensureLimitLock(request.getCif());
        Payment payment = tx.execute(status -> {
            limitLocks.lockByCif(request.getCif());
            Money committed = payments.sumCommittedOn(request.getCif(), PaymentType.P2P, businessDate);
            if (committed == null) {
                committed = Money.zero();
            }
            if (committed.plus(amount).isGreaterThan(DAILY_LIMIT)) {
                throw new PaymentRejectedException("LIMIT_EXCEEDED", "Amount exceeds the daily P2P limit");
            }
            Payment reserved = new Payment();
            reserved.setType(PaymentType.P2P);
            reserved.setCif(request.getCif());
            reserved.setFromAccount(request.getFromAccount());
            if (hasEmail) {
                reserved.setRecipientEmail(recipientValue);
            } else {
                reserved.setRecipientPhone(recipientValue);
            }
            reserved.setAmount(amount);
            reserved.setMemo(memoForCore(request.getMemo()));
            reserved.setSendOn(businessDate);
            reserved.setStatus(PaymentStatus.PROCESSING);
            reserved.setCreatedAt(now);
            reserved = payments.save(reserved);
            reserved.setPaymentId(PaymentReferences.paymentId("P2P", businessDate, reserved.getId()));
            return reserved;
        });
        final Payment p = payment;

        try {
            TransferResponse posted = coreRetry.execute(ctx -> core.postTransfer(new TransferRequest(
                    p.getFromAccount(),
                    coreProps.getSuspenseAccount(),
                    p.getAmount().getAmount().toPlainString(),
                    "P2P " + p.getPaymentId() + (p.getMemo() == null ? "" : " " + p.getMemo()),
                    UUID.randomUUID().toString())));
            payment.setStatus(PaymentStatus.SENT);
            payment.setCoreTransferId(posted.getTransferId());
            payment.setReleasedAt(Date.from(clock.instant()));
            payments.save(payment);
        } catch (CoreBankingException e) {
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason(e.getCode());
            payments.save(payment);
            log.warn("P2P rejected by core paymentId={} code={}", payment.getPaymentId(), e.getCode());
            throw new PaymentRejectedException(e.getCode(), "Transfer rejected");
        } catch (ResourceAccessException e) {
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason("CORE_TIMEOUT");
            payments.save(payment);
            log.error("P2P failed paymentId={} core-banking unavailable after {} attempts", payment.getPaymentId(),
                    coreProps.getMaxAttempts());
            throw new CoreUnavailableException("core-banking unavailable", e);
        }

        log.info("P2P sent paymentId={} transferId={} amount={}", payment.getPaymentId(),
                payment.getCoreTransferId(), amount.getAmount());
        AuditLogger.record("AUD-P2P-SEND", actor, "paymentId=" + payment.getPaymentId() + " cif=" + payment.getCif());
        return payment;
    }

    private void ensureLimitLock(String cif) {
        if (limitLocks.existsById(cif)) {
            return;
        }
        try {
            limitLocks.saveAndFlush(new P2pLimitLock(cif));
        } catch (DataIntegrityViolationException e) {
            // a parallel request created the row first
        }
    }

    /** Core-banking keeps 35 characters of transfer memo after the payment reference. */
    private static String memoForCore(String memo) {
        if (memo == null) {
            return null;
        }
        return memo.trim().substring(0, Math.min(MAX_MEMO_FOR_CORE, memo.length()));
    }
}

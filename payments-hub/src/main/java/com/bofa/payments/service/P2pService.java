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
import com.bofa.payments.domain.PaymentType;
import com.bofa.payments.repository.PaymentRepository;
import com.bofa.payments.web.dto.P2pRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.ResourceAccessException;

import java.util.Date;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    private static final Pattern TRANSFER_ID = Pattern.compile("TRF-\\d{8}-\\d+");

    private final PaymentRepository payments;
    private final CoreBankingClient core;
    private final RetryTemplate coreRetry;
    private final CoreBankingProperties coreProps;

    public P2pService(PaymentRepository payments, CoreBankingClient core, RetryTemplate coreBankingRetryTemplate,
                      CoreBankingProperties coreProps) {
        this.payments = payments;
        this.core = core;
        this.coreRetry = coreBankingRetryTemplate;
        this.coreProps = coreProps;
    }

    @Transactional(noRollbackFor = {CoreUnavailableException.class, PaymentRejectedException.class})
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
        Date now = new Date();
        Date businessDate = BankDates.businessDate(now);
        Money sentToday = payments.sumSentOrPendingSince(request.getCif(), PaymentType.P2P, businessDate);
        if (sentToday == null) {
            sentToday = Money.zero();
        }
        if (sentToday.plus(amount).isGreaterThan(DAILY_LIMIT)) {
            throw new PaymentRejectedException("LIMIT_EXCEEDED", "Amount exceeds the daily P2P limit");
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

        Payment payment = new Payment();
        payment.setType(PaymentType.P2P);
        payment.setCif(request.getCif());
        payment.setFromAccount(request.getFromAccount());
        if (hasEmail) {
            payment.setRecipientEmail(recipientValue);
        } else {
            payment.setRecipientPhone(recipientValue);
        }
        payment.setAmount(amount);
        payment.setMemo(memoForCore(request.getMemo()));
        payment.setSendOn(businessDate);
        payment.setStatus(PaymentStatus.PROCESSING);
        payment.setCreatedAt(now);
        payment = payments.save(payment);
        payment.setPaymentId(PaymentReferences.paymentId("P2P", businessDate, payment.getId()));
        final Payment p = payment;

        try {
            // One key per payment: a retry after a read timeout must not post a second transfer.
            TransferRequest transfer = new TransferRequest(
                    p.getFromAccount(),
                    coreProps.getSuspenseAccount(),
                    p.getAmount().getAmount().toPlainString(),
                    "P2P " + p.getPaymentId() + (p.getMemo() == null ? "" : " " + p.getMemo()),
                    p.getPaymentId());
            String transferId;
            try {
                transferId = coreRetry.execute(ctx -> core.postTransfer(transfer)).getTransferId();
            } catch (CoreBankingException e) {
                if (!"DUPLICATE".equals(e.getCode())) {
                    throw e;
                }
                transferId = coreRetry.execute(ctx -> existingTransferId(p, e));
                log.info("P2P already posted paymentId={} transferId={}", payment.getPaymentId(), transferId);
            }
            payment.setStatus(PaymentStatus.SENT);
            payment.setCoreTransferId(transferId);
            payment.setReleasedAt(new Date());
        } catch (CoreBankingException e) {
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason(e.getCode());
            log.warn("P2P rejected by core paymentId={} code={}", payment.getPaymentId(), e.getCode());
            throw new PaymentRejectedException(e.getCode(), "Transfer rejected");
        } catch (ResourceAccessException | UnconfirmedTransferException e) {
            // Outcome unknown: core may have posted. Stays PROCESSING for reconciliation, never FAILED.
            log.error("P2P unconfirmed paymentId={} core-banking outcome unknown after {} attempts, left {}",
                    payment.getPaymentId(), coreProps.getMaxAttempts(), PaymentStatus.PROCESSING);
            AuditLogger.record("AUD-P2P-PENDING", actor,
                    "paymentId=" + payment.getPaymentId() + " cif=" + payment.getCif());
            throw new CoreUnavailableException("core-banking outcome unknown", e);
        }

        log.info("P2P sent paymentId={} transferId={} amount={}", payment.getPaymentId(),
                payment.getCoreTransferId(), amount.getAmount());
        AuditLogger.record("AUD-P2P-SEND", actor, "paymentId=" + payment.getPaymentId() + " cif=" + payment.getCif());
        return payment;
    }

    /**
     * Core-banking answered DUPLICATE: an earlier attempt for this payment already posted. Reads that
     * transfer back and checks it is this payment's debit.
     */
    private String existingTransferId(Payment payment, CoreBankingException duplicate) {
        Matcher m = TRANSFER_ID.matcher(String.valueOf(duplicate.getMessage()));
        if (!m.find()) {
            throw new UnconfirmedTransferException("DUPLICATE without a transfer reference");
        }
        TransferResponse existing;
        try {
            existing = core.getTransfer(m.group());
        } catch (CoreBankingException e) {
            throw new UnconfirmedTransferException("transfer " + m.group() + " not readable: " + e.getCode());
        }
        if (existing == null || !payment.getPaymentId().equals(existing.getIdempotencyKey())) {
            throw new UnconfirmedTransferException("transfer " + m.group() + " does not belong to this payment");
        }
        return existing.getTransferId();
    }

    /** A DUPLICATE answer whose existing transfer could not be confirmed as this payment's. */
    private static final class UnconfirmedTransferException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        UnconfirmedTransferException(String message) {
            super(message);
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

package com.bofa.payments.job;

import com.bofa.common.money.Money;
import com.bofa.common.util.AuditLogger;
import com.bofa.common.util.BankDates;
import com.bofa.payments.config.CoreBankingProperties;
import com.bofa.payments.core.CoreAccount;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.core.CoreBankingException;
import com.bofa.payments.core.CoreTransfer;
import com.bofa.payments.core.TransferRequest;
import com.bofa.payments.core.TransferResponse;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.repository.PaymentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.ResourceAccessException;

import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Releases scheduled bill payments whose send-on date has arrived: checks available funds in
 * core-banking and posts the debit to the bill pay suspense GL. Payments that hit an I/O error are
 * marked FAILED with CORE_UNAVAILABLE so they show up in the daily exceptions report.
 */
@Component
public class BillPaymentReleaseJob {

    private static final Logger log = LoggerFactory.getLogger(BillPaymentReleaseJob.class);

    private static final Pattern TRANSFER_ID = Pattern.compile("TRF-\\d{8}-\\d{6,}");

    private final PaymentRepository payments;
    private final CoreBankingClient core;
    private final CoreBankingProperties coreProps;

    public BillPaymentReleaseJob(PaymentRepository payments, CoreBankingClient core, CoreBankingProperties coreProps) {
        this.payments = payments;
        this.core = core;
        this.coreProps = coreProps;
    }

    @Scheduled(cron = "${boa.billpay.release-cron:0 */5 * * * *}", zone = "America/New_York")
    public void scheduledRun() {
        releaseDue();
    }

    @Transactional
    public int releaseDue() {
        Date businessDate = BankDates.businessDate(new Date());
        List<Payment> due = payments.findByStatusAndSendOnLessThanEqualOrderBySendOnAsc(PaymentStatus.SCHEDULED,
                businessDate);
        if (due.isEmpty()) {
            return 0;
        }
        log.info("bill pay release starting businessDate={} due={}", BankDates.formatDate(businessDate), due.size());
        int released = 0;
        for (Payment payment : due) {
            if (release(payment)) {
                released++;
            }
        }
        log.info("bill pay release finished released={} of {}", released, due.size());
        return released;
    }

    private boolean release(Payment payment) {
        try {
            CoreAccount account = core.getAccount(payment.getFromAccount());
            if (!account.isOpen()) {
                fail(payment, "ACCOUNT_NOT_OPEN");
                return false;
            }
            if (payment.getAmount().isGreaterThan(Money.of(account.getAvailableBalance()))) {
                fail(payment, "NSF");
                return false;
            }
            TransferResponse posted = core.postTransfer(new TransferRequest(
                    payment.getFromAccount(),
                    coreProps.getSuspenseAccount(),
                    payment.getAmount().getAmount().toPlainString(),
                    "BILLPAY " + payment.getPaymentId() + " " + payment.getPayeeId(),
                    payment.getPaymentId()));
            markReleased(payment, posted.getTransferId());
            return true;
        } catch (CoreBankingException e) {
            if ("DUPLICATE".equals(e.getCode())) {
                return releaseIfAlreadyPosted(payment, e);
            }
            fail(payment, e.getCode());
            return false;
        } catch (ResourceAccessException e) {
            log.warn("bill payment release failed paymentId={}: {}", payment.getPaymentId(), e.getMessage());
            fail(payment, "CORE_UNAVAILABLE");
            return false;
        }
    }

    /**
     * DUPLICATE only says the key was seen before. The payment is released only when the transfer
     * core-banking holds under that key is this payment's own debit; anything else is left FAILED
     * for the exceptions report, with no transfer id recorded.
     */
    private boolean releaseIfAlreadyPosted(Payment payment, CoreBankingException duplicate) {
        Matcher id = TRANSFER_ID.matcher(String.valueOf(duplicate.getMessage()));
        if (!id.find()) {
            fail(payment, "DUPLICATE_UNVERIFIED");
            return false;
        }
        CoreTransfer existing;
        try {
            existing = core.getTransfer(id.group());
        } catch (CoreBankingException | ResourceAccessException e) {
            log.warn("bill payment duplicate could not be checked paymentId={}: {}", payment.getPaymentId(),
                    e.getMessage());
            fail(payment, "DUPLICATE_UNVERIFIED");
            return false;
        }
        if (existing == null || !isDebitFor(payment, existing)) {
            fail(payment, "DUPLICATE_MISMATCH");
            return false;
        }
        log.info("bill payment already posted paymentId={}", payment.getPaymentId());
        markReleased(payment, existing.getTransferId());
        return true;
    }

    private boolean isDebitFor(Payment payment, CoreTransfer existing) {
        if (existing.getTransferId() == null || existing.getAmount() == null || coreProps.getUsername() == null) {
            return false;
        }
        Money posted;
        try {
            posted = Money.of(existing.getAmount());
        } catch (RuntimeException e) {
            return false;
        }
        return coreProps.getUsername().equals(existing.getInitiatedBy())
                && payment.getFromAccount().equals(existing.getFromAccount())
                && coreProps.getSuspenseAccount().equals(existing.getToAccount())
                && payment.getAmount().compareTo(posted) == 0;
    }

    private void markReleased(Payment payment, String transferId) {
        payment.setStatus(PaymentStatus.RELEASED);
        payment.setCoreTransferId(transferId);
        payment.setReleasedAt(new Date());
        log.info("bill payment released paymentId={} transferId={}", payment.getPaymentId(), transferId);
        AuditLogger.record("AUD-BP-RELEASE", "system", "paymentId=" + payment.getPaymentId());
    }

    private void fail(Payment payment, String reason) {
        payment.setStatus(PaymentStatus.FAILED);
        payment.setFailureReason(reason);
        log.warn("bill payment failed paymentId={} reason={}", payment.getPaymentId(), reason);
        AuditLogger.record("AUD-BP-FAIL", "system", "paymentId=" + payment.getPaymentId() + " reason=" + reason);
    }
}

package com.bofa.payments.job;

import com.bofa.common.money.Money;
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
 * core-banking and posts the debit to the bill pay suspense GL. Payments that hit an I/O error stay
 * SCHEDULED and are picked up by the next run. A RELEASED payment always carries its core transfer id.
 */
@Component
public class BillPaymentReleaseJob {

    private static final Logger log = LoggerFactory.getLogger(BillPaymentReleaseJob.class);

    private static final Pattern TRANSFER_ID = Pattern.compile("\\bTRF-\\d{8}-\\d+\\b");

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
                String transferId = duplicateTransferId(payment, e);
                if (transferId == null) {
                    log.error("bill payment already posted paymentId={} but core did not return its transfer id; "
                            + "not marked RELEASED: {}", payment.getPaymentId(), e.getMessage());
                    return false;
                }
                log.info("bill payment already posted paymentId={}", payment.getPaymentId());
                markReleased(payment, transferId);
                return true;
            }
            fail(payment, e.getCode());
            return false;
        } catch (ResourceAccessException e) {
            log.warn("bill payment release deferred paymentId={}: {}", payment.getPaymentId(), e.getMessage());
            return false;
        }
    }

    /**
     * The earlier attempt posted in core-banking but its response never reached us, so the payment has
     * no transfer id yet. Core names the existing posting in the DUPLICATE rejection.
     */
    private static String duplicateTransferId(Payment payment, CoreBankingException e) {
        if (payment.getCoreTransferId() != null) {
            return payment.getCoreTransferId();
        }
        Matcher m = TRANSFER_ID.matcher(String.valueOf(e.getMessage()));
        return m.find() ? m.group() : null;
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

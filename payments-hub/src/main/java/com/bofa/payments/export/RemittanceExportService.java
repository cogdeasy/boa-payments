package com.bofa.payments.export;

import com.bofa.common.util.AccountNumbers;
import com.bofa.common.util.BankDates;
import com.bofa.common.xml.StatementXml;
import com.bofa.payments.domain.Payee;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.domain.PaymentType;
import com.bofa.payments.repository.PayeeRepository;
import com.bofa.payments.repository.PaymentRepository;
import com.bofa.payments.service.PaymentRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Builds the remittance block of a monthly statement: only payments that left the account
 * (RELEASED bill payments, SENT P2P) with a send date inside the statement month.
 */
@Service
public class RemittanceExportService {

    private static final Logger log = LoggerFactory.getLogger(RemittanceExportService.class);

    private static final List<PaymentStatus> COMPLETED = Arrays.asList(PaymentStatus.RELEASED, PaymentStatus.SENT);
    private static final Pattern MONTH = Pattern.compile("\\d{4}-(0[1-9]|1[0-2])");

    private final PaymentRepository payments;
    private final PayeeRepository payees;

    public RemittanceExportService(PaymentRepository payments, PayeeRepository payees) {
        this.payments = payments;
        this.payees = payees;
    }

    /** @param month statement month as {@code yyyy-MM}; the current bank month when null or empty */
    @Transactional(readOnly = true)
    public String exportXml(String cif, String month) {
        Date from = periodStart(month);
        Calendar cal = Calendar.getInstance(BankDates.BANK_TZ);
        cal.setTime(from);
        cal.add(Calendar.MONTH, 1);
        Date to = BankDates.addDays(cal.getTime(), -1);

        RemittanceAdvice advice = new RemittanceAdvice();
        advice.setCif(cif);
        advice.setGeneratedAt(BankDates.formatTimestamp(new Date()));
        for (Payment p : payments.findByCifAndStatusInAndSendOnBetweenOrderBySendOnAscIdAsc(cif, COMPLETED, from, to)) {
            advice.getPayments().add(new RemittanceAdvice.Line(p.getPaymentId(), p.getType().name(),
                    AccountNumbers.mask(p.getFromAccount()), paidTo(p),
                    p.getAmount().getAmount().setScale(2).toPlainString(), BankDates.formatDate(p.getSendOn()),
                    p.getStatus().name()));
        }
        return StatementXml.marshal(advice);
    }

    private static Date periodStart(String month) {
        if (month == null || month.isEmpty()) {
            return BankDates.startOfMonth(BankDates.businessDate(new Date()));
        }
        if (!MONTH.matcher(month).matches()) {
            throw new PaymentRejectedException("INVALID_MONTH", "month must be yyyy-MM");
        }
        return BankDates.parseDate(month + "-01");
    }

    private String paidTo(Payment p) {
        if (p.getType() != PaymentType.BILL) {
            return p.getRecipientEmail() != null ? p.getRecipientEmail() : p.getRecipientPhone();
        }
        String name = payees.findByPayeeId(p.getPayeeId()).map(Payee::getName).orElse(null);
        if (name == null) {
            log.warn("remittance export: no payee name for paymentId={} payeeId={}", p.getPaymentId(), p.getPayeeId());
            return p.getPayeeId();
        }
        return name;
    }
}

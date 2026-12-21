package com.bofa.payments.service;

import com.bofa.common.crypto.LegacyTokenCipher;
import com.bofa.common.util.AuditLogger;
import com.bofa.payments.domain.Payee;
import com.bofa.payments.domain.Payment;
import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.repository.PayeeRepository;
import com.bofa.payments.repository.PaymentRepository;
import com.bofa.payments.web.dto.NewPayeeRequest;
import com.bofa.payments.web.dto.PayeeView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class PayeeService {

    public static final String PAYEE_REMOVED = "PAYEE_REMOVED";

    private final PayeeRepository payees;
    private final PaymentRepository payments;

    public PayeeService(PayeeRepository payees, PaymentRepository payments) {
        this.payees = payees;
        this.payments = payments;
    }

    @Transactional(readOnly = true)
    public List<PayeeView> listPayees(String cif) {
        return payees.findByCifAndActiveTrueOrderByNameAsc(cif).stream()
                .map(PayeeService::toView)
                .collect(Collectors.toList());
    }

    @Transactional
    public PayeeView addPayee(NewPayeeRequest request, String actor) {
        Payee payee = new Payee();
        payee.setCif(request.getCif());
        payee.setName(request.getName().trim());
        payee.setCategory(request.getCategory());
        payee.setAccountToken(LegacyTokenCipher.encrypt(request.getAccountNumber()));
        // Billers print the account number with or without dashes; the last four are digits only.
        String acct = request.getAccountNumber().replace("-", "");
        payee.setAccountLast4(acct.substring(acct.length() - 4));
        payee = payees.save(payee);
        payee.setPayeeId(PaymentReferences.payeeId(payee.getId()));
        AuditLogger.record("AUD-PY-ADD", actor, "cif=" + payee.getCif() + " payeeId=" + payee.getPayeeId());
        return toView(payee);
    }

    /** Soft-deletes the payee and cancels its bill payments that have not been released yet. */
    @Transactional
    public void removePayee(String cif, String payeeId, String actor) {
        Payee payee = requireActivePayee(cif, payeeId);
        payee.setActive(false);
        AuditLogger.record("AUD-PY-DEL", actor, "cif=" + cif + " payeeId=" + payeeId);
        for (Payment payment : payments.findByPayeeIdAndStatus(payeeId, PaymentStatus.SCHEDULED)) {
            payment.setStatus(PaymentStatus.CANCELLED);
            payment.setFailureReason(PAYEE_REMOVED);
            AuditLogger.record("AUD-BP-CANCEL", actor,
                    "paymentId=" + payment.getPaymentId() + " reason=" + PAYEE_REMOVED);
        }
    }

    @Transactional(readOnly = true)
    public Payee requireActivePayee(String cif, String payeeId) {
        return payees.findByPayeeId(payeeId)
                .filter(p -> p.isActive() && p.getCif().equals(cif))
                .orElseThrow(() -> new PaymentRejectedException("PAYEE_NOT_FOUND", "Unknown payee " + payeeId));
    }

    static PayeeView toView(Payee p) {
        return new PayeeView(p.getPayeeId(), p.getName(), p.getCategory(), "****" + p.getAccountLast4());
    }
}

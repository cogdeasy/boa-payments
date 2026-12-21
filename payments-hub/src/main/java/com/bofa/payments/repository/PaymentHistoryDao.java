package com.bofa.payments.repository;

import com.bofa.payments.domain.PaymentStatus;
import com.bofa.payments.web.InvalidRequestException;
import com.bofa.payments.web.dto.PaymentView;
import com.bofa.common.util.AccountNumbers;
import com.bofa.common.util.BankDates;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Read side for the customer payment-activity screen. Plain JDBC so the online-banking team can
 * tune the query against the PAYMENT table without touching the JPA model.
 */
@Repository
public class PaymentHistoryDao {

    private static final String BASE_SELECT =
            "SELECT payment_id, type, cif, from_account, payee_id, recipient_email, recipient_phone, amount, memo, "
            + "send_on, status, core_transfer_id, created_at FROM payment WHERE cif = ?";

    private static final String DEFAULT_SORT = "created_at DESC";

    /** Every ORDER BY term a caller may ask for, keyed by its normalised request form. */
    private static final Map<String, String> SORT_TERMS = new HashMap<>();

    static {
        for (String column : new String[]{"payment_id", "type", "amount", "send_on", "status", "created_at"}) {
            SORT_TERMS.put(column, column + " ASC");
            SORT_TERMS.put(column + " asc", column + " ASC");
            SORT_TERMS.put(column + " desc", column + " DESC");
        }
    }

    private final JdbcTemplate jdbc;

    public PaymentHistoryDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @throws InvalidRequestException if {@code status} is not a {@link PaymentStatus} name or
     *                                 {@code sort} has a term outside {@link #SORT_TERMS}
     */
    public List<PaymentView> findHistory(String cif, String status, String sort) {
        StringBuilder sql = new StringBuilder(BASE_SELECT);
        List<Object> args = new ArrayList<>();
        args.add(cif);
        if (status != null && !status.isEmpty()) {
            sql.append(" AND status = ?");
            args.add(statusName(status));
        }
        sql.append(" ORDER BY ").append(orderBy(sort));
        return jdbc.query(sql.toString(), args.toArray(), ROW_MAPPER);
    }

    private static String statusName(String status) {
        try {
            return PaymentStatus.valueOf(status.toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("Unsupported status");
        }
    }

    private static String orderBy(String sort) {
        if (sort == null || sort.isEmpty()) {
            return DEFAULT_SORT;
        }
        List<String> terms = new ArrayList<>();
        for (String term : sort.split(",", -1)) {
            String allowed = SORT_TERMS.get(term.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " "));
            if (allowed == null) {
                throw new InvalidRequestException("Unsupported sort");
            }
            terms.add(allowed);
        }
        return String.join(", ", terms);
    }

    private static final RowMapper<PaymentView> ROW_MAPPER = (rs, rowNum) -> {
        PaymentView v = new PaymentView();
        v.setPaymentId(rs.getString("payment_id"));
        v.setType(rs.getString("type"));
        v.setCif(rs.getString("cif"));
        v.setFromAccount(AccountNumbers.mask(rs.getString("from_account")));
        v.setPayeeId(rs.getString("payee_id"));
        String email = rs.getString("recipient_email");
        v.setRecipient(email != null ? email : rs.getString("recipient_phone"));
        v.setAmount(rs.getBigDecimal("amount").setScale(2).toPlainString());
        v.setMemo(rs.getString("memo"));
        v.setSendOn(rs.getDate("send_on") == null ? null : BankDates.formatDate(rs.getDate("send_on")));
        v.setStatus(rs.getString("status"));
        v.setCoreTransferId(rs.getString("core_transfer_id"));
        v.setCreatedAt(BankDates.formatTimestamp(rs.getTimestamp("created_at")));
        return v;
    };
}

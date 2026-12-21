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
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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

    private static final Set<String> SORTABLE_COLUMNS = new HashSet<>(Arrays.asList(
            "payment_id", "type", "amount", "send_on", "status", "created_at"));

    private final JdbcTemplate jdbc;

    public PaymentHistoryDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @throws InvalidRequestException if {@code status} is not a payment status or {@code sort}
     *                                  is not a comma-separated list of {@code <column> [ASC|DESC]}
     *                                  over the sortable columns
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

    /** Builds the ORDER BY clause from fixed column names only; nothing from the caller is copied in. */
    private static String orderBy(String sort) {
        if (sort == null || sort.isEmpty()) {
            return DEFAULT_SORT;
        }
        List<String> terms = new ArrayList<>();
        for (String term : sort.split(",", -1)) {
            String[] parts = term.trim().split("\\s+");
            String column = parts[0].toLowerCase(Locale.ROOT);
            if (parts.length > 2 || !SORTABLE_COLUMNS.contains(column)) {
                throw new InvalidRequestException("Unsupported sort");
            }
            String direction = parts.length == 2 ? parts[1].toUpperCase(Locale.ROOT) : "ASC";
            if (!"ASC".equals(direction) && !"DESC".equals(direction)) {
                throw new InvalidRequestException("Unsupported sort");
            }
            terms.add(column + " " + direction);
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

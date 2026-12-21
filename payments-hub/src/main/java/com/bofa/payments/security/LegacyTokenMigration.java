package com.bofa.payments.security;

import com.bofa.common.crypto.LegacyTokenCipher;
import com.bofa.common.util.AuditLogger;
import com.bofa.payments.domain.Payee;
import com.bofa.payments.repository.PayeeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Re-encrypts PAYEE.ACCOUNT_TOKEN rows still in the TKN-1 (DES) format under the AES-256-GCM key.
 * Idempotent; enabled with {@code boa.tokenisation.migrate-legacy=true}. This is the only remaining
 * caller of {@link LegacyTokenCipher} and can be deleted once every environment has been migrated.
 */
@Component
@ConditionalOnProperty(prefix = "boa.tokenisation", name = "migrate-legacy", havingValue = "true")
public class LegacyTokenMigration implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LegacyTokenMigration.class);
    private static final int BATCH = 500;

    private final PayeeRepository payees;
    private final AccountTokenCipher cipher;
    private final TransactionTemplate tx;

    public LegacyTokenMigration(PayeeRepository payees, AccountTokenCipher cipher,
                                PlatformTransactionManager transactionManager) {
        this.payees = payees;
        this.cipher = cipher;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        int migrated = migrate();
        log.info("Payee token migration complete: {} row(s) re-encrypted", migrated);
    }

    /** @return number of rows re-encrypted */
    public int migrate() {
        int total = 0;
        int batch;
        do {
            batch = tx.execute(status -> migrateBatch());
            total += batch;
        } while (batch > 0);
        if (total > 0) {
            AuditLogger.record("AUD-PY-RETOKEN", "system", "rows=" + total);
        }
        return total;
    }

    private int migrateBatch() {
        List<Payee> legacy = payees.findByAccountTokenNotLikeOrderByIdAsc(
                AccountTokenCipher.PREFIX + "%", PageRequest.of(0, BATCH));
        for (Payee payee : legacy) {
            payee.setAccountToken(cipher.encrypt(LegacyTokenCipher.decrypt(payee.getAccountToken())));
        }
        payees.saveAll(legacy);
        return legacy.size();
    }
}

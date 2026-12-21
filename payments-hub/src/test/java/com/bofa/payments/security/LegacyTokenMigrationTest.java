package com.bofa.payments.security;

import com.bofa.common.crypto.LegacyTokenCipher;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.domain.Payee;
import com.bofa.payments.repository.PayeeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.Pageable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"boa.billpay.release-cron=-", "boa.tokenisation.migrate-legacy=true"})
class LegacyTokenMigrationTest {

    @Autowired
    private LegacyTokenMigration migration;

    @Autowired
    private PayeeRepository payees;

    @Autowired
    private AccountTokenCipher cipher;

    @MockBean
    private CoreBankingClient core;

    @Test
    void reEncryptsLegacyRowsAndIsIdempotent() {
        Long legacyId = payees.save(payee(LegacyTokenCipher.encrypt("6011000990139424"))).getId();
        String currentToken = cipher.encrypt("882301945500");
        Long currentId = payees.save(payee(currentToken)).getId();

        assertThat(migration.migrate()).isEqualTo(1);

        String migrated = payees.findById(legacyId).orElseThrow(AssertionError::new).getAccountToken();
        assertThat(cipher.decrypt(migrated)).isEqualTo("6011000990139424");
        assertThatThrownBy(() -> LegacyTokenCipher.decrypt(migrated)).isInstanceOf(IllegalStateException.class);
        assertThat(payees.findById(currentId).orElseThrow(AssertionError::new).getAccountToken())
                .isEqualTo(currentToken);
        assertThat(payees.findByAccountTokenNotLikeOrderByIdAsc("v2:%", Pageable.unpaged())).isEmpty();
        assertThat(migration.migrate()).isZero();
    }

    private static Payee payee(String token) {
        Payee p = new Payee();
        p.setCif("100000002");
        p.setName("Discover");
        p.setCategory("CARD");
        p.setAccountToken(token);
        p.setAccountLast4("9424");
        return p;
    }
}

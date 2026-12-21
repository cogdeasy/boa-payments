package com.bofa.payments.service;

import com.bofa.common.crypto.LegacyTokenCipher;
import com.bofa.payments.core.CoreBankingClient;
import com.bofa.payments.domain.Payee;
import com.bofa.payments.repository.PayeeRepository;
import com.bofa.payments.web.dto.NewPayeeRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "boa.billpay.release-cron=-")
class PayeeServiceTest {

    private static final String CARD = "4532-0151-1283-0366";

    @Autowired
    private PayeeService service;

    @Autowired
    private PayeeRepository payees;

    @MockBean
    private CoreBankingClient core;

    @Test
    void sameAccountNumberIsStoredAsDifferentTokens() {
        String first = tokenOf(service.addPayee(request("100000001"), "dana.whitfield").getPayeeId());
        String second = tokenOf(service.addPayee(request("100000002"), "marcus.oyelaran").getPayeeId());

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void storedTokenIsNotReadableWithTheLegacyKey() {
        String token = tokenOf(service.addPayee(request("100000001"), "dana.whitfield").getPayeeId());

        assertThat(legacyDecrypt(token)).isNotEqualTo(CARD);
    }

    @Test
    void seededPayeesAreNotReadableWithTheLegacyKey() {
        Payee conEd = payees.findByPayeeId("PY-1001").orElseThrow(AssertionError::new);

        assertThat(legacyDecrypt(conEd.getAccountToken())).isNotEqualTo("4410227781");
    }

    @Test
    void longestAccountNumberIsAccepted() {
        NewPayeeRequest request = request("100000001");
        request.setAccountNumber("123456789012345678901234567890");

        assertThat(service.addPayee(request, "dana.whitfield").getAccountRef()).isEqualTo("****7890");
    }

    private String tokenOf(String payeeId) {
        return payees.findByPayeeId(payeeId).orElseThrow(AssertionError::new).getAccountToken();
    }

    private static String legacyDecrypt(String token) {
        try {
            return LegacyTokenCipher.decrypt(token);
        } catch (IllegalStateException e) {
            return null;
        }
    }

    private static NewPayeeRequest request(String cif) {
        NewPayeeRequest r = new NewPayeeRequest();
        r.setCif(cif);
        r.setName("Customized Cash Rewards Visa Signature");
        r.setCategory("CARD");
        r.setAccountNumber(CARD);
        return r;
    }
}

package com.bofa.payments.security;

import com.bofa.payments.core.CoreBankingClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "boa.billpay.release-cron=-")
@AutoConfigureMockMvc
class ApiDocsSecurityTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private CoreBankingClient core;

    @ParameterizedTest
    @ValueSource(strings = {"/v2/api-docs", "/swagger-ui.html", "/swagger-resources", "/webjars/springfox-swagger-ui/springfox.js"})
    void anonymousCallerIsRefused(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v2/api-docs", "/swagger-ui.html", "/swagger-resources", "/webjars/springfox-swagger-ui/springfox.js"})
    void customerIsForbidden(String path) throws Exception {
        mvc.perform(get(path).with(httpBasic("dana.whitfield", "Welcome1!"))).andExpect(status().isForbidden());
    }

    @Test
    void tellerAndOpsCanReadTheSpec() throws Exception {
        mvc.perform(get("/v2/api-docs").with(httpBasic("teller01", "Teller#2019")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/api/v1/payments/ops/release-bills")));
        mvc.perform(get("/v2/api-docs").with(httpBasic("ops.batch", "Ops#Batch1")))
                .andExpect(status().isOk());
    }
}

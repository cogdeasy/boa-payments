package com.bofa.payments.security;

import com.bofa.payments.core.CoreBankingClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;


import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "boa.billpay.release-cron=-")
@AutoConfigureMockMvc
class ManagementEndpointSecurityTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private CoreBankingClient core;

    @Test
    void healthIsOpenButShowsNoDetailsToAnonymousCallers() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void metricsAreForOpsOnly() throws Exception {
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics").with(httpBasic("dana.whitfield", "Welcome1!")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/actuator/metrics").with(httpBasic("ops.batch", "Ops#Batch1")))
                .andExpect(status().isOk());
    }

    @Test
    void sensitiveEndpointsAreNotExposedAtAll() throws Exception {
        for (String endpoint : new String[]{"env", "heapdump", "configprops", "beans", "loggers"}) {
            mvc.perform(get("/actuator/" + endpoint)).andExpect(status().isUnauthorized());
            mvc.perform(get("/actuator/" + endpoint).with(httpBasic("ops.batch", "Ops#Batch1")))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void h2ConsoleIsNotOpen() throws Exception {
        mvc.perform(get("/h2-console/")).andExpect(status().isUnauthorized());
        mvc.perform(get("/h2-console/").with(httpBasic("dana.whitfield", "Welcome1!")))
                .andExpect(status().isForbidden());
    }
}

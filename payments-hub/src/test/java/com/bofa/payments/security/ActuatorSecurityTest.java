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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "boa.billpay.release-cron=-")
@AutoConfigureMockMvc
class ActuatorSecurityTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private CoreBankingClient core;

    @ParameterizedTest
    @ValueSource(strings = {"", "/env", "/heapdump", "/configprops", "/beans", "/threaddump", "/loggers", "/mappings", "/metrics"})
    void anonymousCallerIsRefused(String endpoint) throws Exception {
        mvc.perform(get("/actuator" + endpoint)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/env", "/heapdump", "/configprops", "/beans", "/threaddump", "/loggers", "/mappings"})
    void sensitiveEndpointsAreNotExposedEvenToOps(String endpoint) throws Exception {
        mvc.perform(get("/actuator" + endpoint).with(httpBasic("ops.batch", "Ops#Batch1")))
                .andExpect(status().isNotFound());
    }

    @Test
    void customerCannotReadMetrics() throws Exception {
        mvc.perform(get("/actuator/metrics").with(httpBasic("dana.whitfield", "Welcome1!")))
                .andExpect(status().isForbidden());
    }

    @Test
    void opsCanReadMetrics() throws Exception {
        mvc.perform(get("/actuator/metrics").with(httpBasic("ops.batch", "Ops#Batch1")))
                .andExpect(status().isOk());
    }

    @Test
    void anonymousHealthShowsStatusOnly() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void opsSeesHealthDetails() throws Exception {
        mvc.perform(get("/actuator/health").with(httpBasic("ops.batch", "Ops#Batch1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.db.status").value("UP"));
    }
}

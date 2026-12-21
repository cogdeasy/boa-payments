package com.bofa.payments.web;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.sql.SQLException;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ApiExceptionHandlerTest {

    private static final String SQL = "SELECT payment_id, from_account FROM payment WHERE cif = ? ORDER BY nosuchcol";

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FailingController())
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    @Test
    void databaseErrorsDoNotLeakSqlOrDriverMessages() throws Exception {
        mvc.perform(get("/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("DB_ERROR"))
                .andExpect(jsonPath("$.message").value("Unexpected error"))
                .andExpect(content().string(not(containsString("SELECT"))))
                .andExpect(content().string(not(containsString("payment_id"))))
                .andExpect(content().string(not(containsString("NOSUCHCOL"))))
                .andExpect(content().string(not(containsString("SQL statement"))));
    }

    @RestController
    static class FailingController {
        @GetMapping("/boom")
        public String boom() {
            throw new BadSqlGrammarException("PreparedStatementCallback", SQL,
                    new SQLException("Column \"NOSUCHCOL\" not found; SQL statement:\n" + SQL + " [42122-200]"));
        }
    }
}

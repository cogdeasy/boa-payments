package com.bofa.payments.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.bofa.common.util.AccountNumbers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Thin client over the core-banking account and posting API ({@code /api/v1}).
 */
@Component
public class CoreBankingClient {

    private static final Logger log = LoggerFactory.getLogger(CoreBankingClient.class);

    /** Core releases that do not send {@code transferId} on 409 DUPLICATE name the transfer in the message. */
    private static final Pattern DUPLICATE_MESSAGE = Pattern.compile("already submitted as (TRF-[0-9]{8}-[0-9]+)$");

    private final RestTemplate rest;
    private final ObjectMapper mapper;

    public CoreBankingClient(RestTemplate coreBankingRestTemplate, ObjectMapper mapper) {
        this.rest = coreBankingRestTemplate;
        this.mapper = mapper;
    }

    public CoreAccount getAccount(String accountNumber) {
        try {
            return rest.getForObject("/accounts/{n}", CoreAccount.class, accountNumber);
        } catch (HttpStatusCodeException e) {
            throw toCoreException(e);
        }
    }

    public TransferResponse postTransfer(TransferRequest request) {
        long start = System.currentTimeMillis();
        log.info("core POST /transfers from={} to={} amount={} key={}", AccountNumbers.mask(request.getFromAccount()),
                AccountNumbers.mask(request.getToAccount()), request.getAmount(), request.getIdempotencyKey());
        try {
            TransferResponse response = rest.postForObject("/transfers", request, TransferResponse.class);
            log.info("core transfer posted transferId={} key={} durationMs={}", response.getTransferId(),
                    request.getIdempotencyKey(), System.currentTimeMillis() - start);
            return response;
        } catch (HttpStatusCodeException e) {
            throw toCoreException(e);
        }
    }

    private CoreBankingException toCoreException(HttpStatusCodeException e) {
        String code = "CORE_" + e.getRawStatusCode();
        String message = e.getStatusText();
        String transferId = null;
        try {
            JsonNode body = mapper.readTree(e.getResponseBodyAsString());
            if (body.hasNonNull("code")) {
                code = body.get("code").asText();
            }
            if (body.hasNonNull("message")) {
                message = body.get("message").asText();
            }
            if (body.hasNonNull("transferId")) {
                transferId = body.get("transferId").asText();
            }
        } catch (Exception ignored) {
            // non-JSON error page from the gateway; keep the status line
        }
        if (transferId == null && "DUPLICATE".equals(code) && message != null) {
            Matcher m = DUPLICATE_MESSAGE.matcher(message);
            if (m.find()) {
                transferId = m.group(1);
            }
        }
        return new CoreBankingException(e.getRawStatusCode(), code, message, transferId);
    }
}

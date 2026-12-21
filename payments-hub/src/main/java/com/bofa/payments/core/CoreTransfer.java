package com.bofa.payments.core;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Transfer record as returned by core-banking {@code GET /transfers/{transferId}}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class CoreTransfer {

    private String transferId;
    private String fromAccount;
    private String toAccount;
    private String amount;
    private String initiatedBy;

    public String getTransferId() { return transferId; }
    public void setTransferId(String transferId) { this.transferId = transferId; }
    public String getFromAccount() { return fromAccount; }
    public void setFromAccount(String fromAccount) { this.fromAccount = fromAccount; }
    public String getToAccount() { return toAccount; }
    public void setToAccount(String toAccount) { this.toAccount = toAccount; }
    public String getAmount() { return amount; }
    public void setAmount(String amount) { this.amount = amount; }
    public String getInitiatedBy() { return initiatedBy; }
    public void setInitiatedBy(String initiatedBy) { this.initiatedBy = initiatedBy; }
}

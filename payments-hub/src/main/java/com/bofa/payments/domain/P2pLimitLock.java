package com.bofa.payments.domain;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Table;

/** One row per customer; locked while a P2P send checks the daily limit and reserves its amount. */
@Entity
@Table(name = "P2P_LIMIT_LOCK")
public class P2pLimitLock {

    @Id
    @Column(length = 9)
    private String cif;

    protected P2pLimitLock() {
    }

    public P2pLimitLock(String cif) {
        this.cif = cif;
    }

    public String getCif() { return cif; }
}

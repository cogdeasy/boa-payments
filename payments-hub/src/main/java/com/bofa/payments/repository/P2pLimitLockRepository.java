package com.bofa.payments.repository;

import com.bofa.payments.domain.P2pLimitLock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
import java.util.Optional;

public interface P2pLimitLockRepository extends JpaRepository<P2pLimitLock, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from P2pLimitLock l where l.cif = :cif")
    Optional<P2pLimitLock> lockByCif(@Param("cif") String cif);
}

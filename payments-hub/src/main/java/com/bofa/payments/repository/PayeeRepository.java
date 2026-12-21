package com.bofa.payments.repository;

import com.bofa.payments.domain.Payee;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PayeeRepository extends JpaRepository<Payee, Long> {

    List<Payee> findByCifAndActiveTrueOrderByNameAsc(String cif);

    Optional<Payee> findByPayeeId(String payeeId);

    List<Payee> findByAccountTokenNotLikeOrderByIdAsc(String pattern, Pageable page);
}

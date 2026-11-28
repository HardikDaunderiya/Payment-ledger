package com.hardik.payledger.account;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByOwnerRefAndKindAndCurrency(String ownerRef, AccountKind kind, String currency);

    List<Account> findByOwnerRef(String ownerRef);

    Optional<Account> findFirstByKindAndCurrency(AccountKind kind, String currency);
}

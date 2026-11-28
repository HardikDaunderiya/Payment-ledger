package com.hardik.payledger.account.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.hardik.payledger.account.Account;
import com.hardik.payledger.account.AccountKind;
import com.hardik.payledger.account.AccountStatus;

import java.util.UUID;

/**
 * For a user account this carries both sides of the pair: {@code available} is
 * the spendable balance and {@code held} is what outstanding authorizations have
 * reserved. Non-user accounts report a single {@code balanceMinor}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AccountResponse(
        UUID id,
        String ownerRef,
        AccountKind kind,
        String currency,
        AccountStatus status,
        Long balanceMinor,
        Long available,
        Long held,
        UUID heldAccountId
) {

    public static AccountResponse single(Account account) {
        return new AccountResponse(account.getId(), account.getOwnerRef(), account.getKind(),
                account.getCurrency(), account.getStatus(), account.getBalanceMinor(),
                null, null, null);
    }

    public static AccountResponse userPair(Account available, Account held) {
        return new AccountResponse(available.getId(), available.getOwnerRef(), available.getKind(),
                available.getCurrency(), available.getStatus(), null,
                available.getBalanceMinor(), held.getBalanceMinor(), held.getId());
    }
}

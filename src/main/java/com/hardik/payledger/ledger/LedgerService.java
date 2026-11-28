package com.hardik.payledger.ledger;

import com.hardik.payledger.account.Account;
import com.hardik.payledger.account.AccountKind;
import com.hardik.payledger.account.AccountRepository;
import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The single choke point for money movement. Every balance change in the system
 * goes through {@link #post}, which enforces the double-entry invariants:
 * legs sum to zero, currencies match, and no account is left overdrawn.
 */
@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    /**
     * Kinds allowed to hold a negative balance. {@code EXTERNAL_CLEARING} represents
     * the outside world, so it goes negative by exactly the amount of money that has
     * entered the system — that is what keeps the system-wide sum at zero.
     */
    private static final java.util.Set<AccountKind> MAY_GO_NEGATIVE =
            java.util.EnumSet.of(AccountKind.EXTERNAL_CLEARING);

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;
    private final TransactionRepository transactions;

    public LedgerService(AccountRepository accounts,
                         LedgerEntryRepository entries,
                         TransactionRepository transactions) {
        this.accounts = accounts;
        this.entries = entries;
        this.transactions = transactions;
    }

    /**
     * Persists a transaction together with its balanced legs and applies them to
     * account balances, all in one transaction. Rejects unbalanced postings.
     *
     * @throws PayLedgerException {@code UNBALANCED_LEDGER} if the legs do not sum to zero,
     *                            {@code CURRENCY_MISMATCH} if any account currency differs
     *                            from the transaction currency, {@code INSUFFICIENT_FUNDS}
     *                            if a leg would overdraw an account
     */
    @Transactional
    public TransactionRecord post(TransactionRecord txn, List<Leg> legs) {
        validateBalanced(legs);

        // Merge legs per account so one account appearing twice in a posting nets out
        // to a single balance update — otherwise the second load would overwrite the first.
        Map<UUID, Long> deltasByAccount = new LinkedHashMap<>();
        for (Leg leg : legs) {
            deltasByAccount.merge(leg.accountId(), leg.signedAmount(), Long::sum);
        }

        List<Account> touched = new ArrayList<>(deltasByAccount.size());
        for (Map.Entry<UUID, Long> delta : deltasByAccount.entrySet()) {
            Account account = accounts.findById(delta.getKey())
                    .orElseThrow(() -> new PayLedgerException(ErrorCode.ACCOUNT_NOT_FOUND,
                            "Account not found: " + delta.getKey()));

            if (!account.getCurrency().equals(txn.getCurrency())) {
                throw new PayLedgerException(ErrorCode.CURRENCY_MISMATCH,
                        "Account %s is %s but transaction is %s"
                                .formatted(account.getId(), account.getCurrency(), txn.getCurrency()));
            }

            account.applyDelta(delta.getValue());

            if (account.getBalanceMinor() < 0 && !MAY_GO_NEGATIVE.contains(account.getKind())) {
                throw new PayLedgerException(ErrorCode.INSUFFICIENT_FUNDS,
                        "Account %s has insufficient funds: balance would be %d"
                                .formatted(account.getId(), account.getBalanceMinor()));
            }
            touched.add(account);
        }

        TransactionRecord saved = transactions.save(txn);
        for (Leg leg : legs) {
            entries.save(LedgerEntry.create(saved.getId(), leg.accountId(), leg.direction(), leg.amountMinor()));
        }
        // Explicit save so the @Version bump is unambiguous rather than relying on dirty checking.
        accounts.saveAll(touched);

        log.debug("Posted transaction {} type={} with {} legs", saved.getId(), saved.getType(), legs.size());
        return saved;
    }

    private void validateBalanced(List<Leg> legs) {
        if (legs == null || legs.size() < 2) {
            throw new PayLedgerException(ErrorCode.UNBALANCED_LEDGER,
                    "A posting needs at least two legs");
        }
        long sum = 0;
        for (Leg leg : legs) {
            sum += leg.signedAmount();
        }
        if (sum != 0) {
            throw new PayLedgerException(ErrorCode.UNBALANCED_LEDGER,
                    "Ledger legs must sum to zero, got: " + sum);
        }
    }
}

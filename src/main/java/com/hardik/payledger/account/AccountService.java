package com.hardik.payledger.account;

import com.hardik.payledger.account.dto.AccountResponse;
import com.hardik.payledger.account.dto.CreateAccountRequest;
import com.hardik.payledger.account.dto.LedgerEntryResponse;
import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.Money;
import com.hardik.payledger.common.OptimisticRetry;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.ledger.Leg;
import com.hardik.payledger.ledger.LedgerEntryRepository;
import com.hardik.payledger.ledger.LedgerService;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final LedgerService ledgerService;
    private final OptimisticRetry retry;

    public AccountService(AccountRepository accountRepository,
                          LedgerEntryRepository ledgerEntryRepository,
                          LedgerService ledgerService,
                          OptimisticRetry retry) {
        this.accountRepository = accountRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.ledgerService = ledgerService;
        this.retry = retry;
    }

    /**
     * Creates an account. Requesting {@code USER_AVAILABLE} or {@code USER_HELD}
     * creates both halves of the pair atomically, since a user can't meaningfully
     * exist as only one side of the split — every hold needs somewhere to land,
     * and every available balance needs a place authorizations can draw from.
     * {@code MERCHANT} and {@code EXTERNAL_CLEARING} are created as single accounts.
     */
    @Transactional
    public AccountResponse createAccount(CreateAccountRequest request) {
        if (request.kind() == AccountKind.USER_AVAILABLE || request.kind() == AccountKind.USER_HELD) {
            if (request.ownerRef() == null || request.ownerRef().isBlank()) {
                throw new PayLedgerException(ErrorCode.VALIDATION_FAILED,
                        "ownerRef is required for user accounts");
            }
            accountRepository.findByOwnerRefAndKindAndCurrency(
                    request.ownerRef(), AccountKind.USER_AVAILABLE, request.currency())
                    .ifPresent(a -> {
                        throw new PayLedgerException(ErrorCode.ACCOUNT_ALREADY_EXISTS,
                                "User %s already has a %s account".formatted(request.ownerRef(), request.currency()));
                    });

            Account available = Account.create(request.ownerRef(), AccountKind.USER_AVAILABLE, request.currency());
            Account held = Account.create(request.ownerRef(), AccountKind.USER_HELD, request.currency());
            accountRepository.save(available);
            accountRepository.save(held);
            return AccountResponse.userPair(available, held);
        }

        Account account = Account.create(request.ownerRef(), request.kind(), request.currency());
        accountRepository.save(account);
        return AccountResponse.single(account);
    }

    /**
     * Test/demo helper: moves funds from EXTERNAL_CLEARING into a USER_AVAILABLE account.
     * Every fund touches the shared clearing account, so concurrent funds collide on
     * its version; {@link OptimisticRetry} owns the transaction and re-runs the loser.
     */
    public AccountResponse fund(UUID accountId, long amountMinor) {
        Money.requirePositive(amountMinor, "amountMinor");
        return retry.run(() -> fundOnce(accountId, amountMinor));
    }

    private AccountResponse fundOnce(UUID accountId, long amountMinor) {
        Account destination = getOrThrow(accountId);

        if (destination.getKind() != AccountKind.USER_AVAILABLE) {
            throw new PayLedgerException(ErrorCode.INVALID_STATE,
                    "Only USER_AVAILABLE accounts can be funded directly, got: " + destination.getKind());
        }

        Account clearing = accountRepository.findFirstByKindAndCurrency(AccountKind.EXTERNAL_CLEARING, destination.getCurrency())
                .orElseGet(() -> accountRepository.save(
                        Account.create(null, AccountKind.EXTERNAL_CLEARING, destination.getCurrency())));

        TransactionRecord txn = TransactionRecord.create(TransactionType.FUND, TransactionStatus.CAPTURED,
                clearing.getId(), destination.getId(), amountMinor, destination.getCurrency(), null, null);

        ledgerService.post(txn, List.of(
                Leg.debit(clearing.getId(), amountMinor),
                Leg.credit(destination.getId(), amountMinor)
        ));

        return AccountResponse.single(getOrThrow(accountId));
    }

    /**
     * Every account, newest first. A user appears once, as its USER_AVAILABLE account
     * carrying both balances; held accounts are not listed separately.
     */
    @Transactional(readOnly = true)
    public List<AccountResponse> listAccounts() {
        List<Account> all = accountRepository.findAll(
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        Map<String, Account> heldByOwner = all.stream()
                .filter(a -> a.getKind() == AccountKind.USER_HELD)
                .collect(Collectors.toMap(a -> a.getOwnerRef() + "/" + a.getCurrency(), a -> a));
        return all.stream()
                .filter(a -> a.getKind() != AccountKind.USER_HELD)
                .map(a -> a.getKind() == AccountKind.USER_AVAILABLE
                        && heldByOwner.containsKey(a.getOwnerRef() + "/" + a.getCurrency())
                        ? AccountResponse.userPair(a, heldByOwner.get(a.getOwnerRef() + "/" + a.getCurrency()))
                        : AccountResponse.single(a))
                .toList();
    }

    @Transactional(readOnly = true)
    public AccountResponse getAccount(UUID accountId) {
        Account account = getOrThrow(accountId);

        if (account.getKind() == AccountKind.USER_AVAILABLE || account.getKind() == AccountKind.USER_HELD) {
            AccountKind counterpartKind = account.getKind() == AccountKind.USER_AVAILABLE
                    ? AccountKind.USER_HELD : AccountKind.USER_AVAILABLE;
            Account counterpart = accountRepository
                    .findByOwnerRefAndKindAndCurrency(account.getOwnerRef(), counterpartKind, account.getCurrency())
                    .orElseThrow(() -> new PayLedgerException(ErrorCode.ACCOUNT_NOT_FOUND,
                            "Missing counterpart account for owner " + account.getOwnerRef()));

            Account available = account.getKind() == AccountKind.USER_AVAILABLE ? account : counterpart;
            Account held = account.getKind() == AccountKind.USER_HELD ? account : counterpart;
            return AccountResponse.userPair(available, held);
        }

        return AccountResponse.single(account);
    }

    @Transactional(readOnly = true)
    public List<LedgerEntryResponse> getLedger(UUID accountId) {
        getOrThrow(accountId);
        return ledgerEntryRepository.findByAccountIdOrderByCreatedAtAsc(accountId).stream()
                .map(LedgerEntryResponse::from)
                .toList();
    }

    Account getOrThrow(UUID accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new PayLedgerException(ErrorCode.ACCOUNT_NOT_FOUND,
                        "Account not found: " + accountId));
    }
}

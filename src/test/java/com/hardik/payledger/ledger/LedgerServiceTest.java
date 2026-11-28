package com.hardik.payledger.ledger;

import com.hardik.payledger.account.Account;
import com.hardik.payledger.account.AccountKind;
import com.hardik.payledger.account.AccountRepository;
import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionRepository;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Exercises {@link LedgerService#post} against mocked repositories. Real
 * concurrency/lock behavior needs a live Postgres and is covered by the
 * Testcontainers integration suite (Day 4), not here.
 */
class LedgerServiceTest {

    private AccountRepository accountRepository;
    private LedgerEntryRepository ledgerEntryRepository;
    private TransactionRepository transactionRepository;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        accountRepository = Mockito.mock(AccountRepository.class);
        ledgerEntryRepository = Mockito.mock(LedgerEntryRepository.class);
        transactionRepository = Mockito.mock(TransactionRepository.class);
        ledgerService = new LedgerService(accountRepository, ledgerEntryRepository, transactionRepository);

        when(transactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(ledgerEntryRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(accountRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void balancedPostingUpdatesBothBalances() {
        Account clearing = Account.create(null, AccountKind.EXTERNAL_CLEARING, "INR");
        Account userAvailable = Account.create("user-1", AccountKind.USER_AVAILABLE, "INR");
        when(accountRepository.findById(clearing.getId())).thenReturn(Optional.of(clearing));
        when(accountRepository.findById(userAvailable.getId())).thenReturn(Optional.of(userAvailable));

        TransactionRecord txn = TransactionRecord.create(TransactionType.FUND, TransactionStatus.CAPTURED,
                clearing.getId(), userAvailable.getId(), 5_000, "INR", null, null);

        ledgerService.post(txn, List.of(
                Leg.debit(clearing.getId(), 5_000),
                Leg.credit(userAvailable.getId(), 5_000)
        ));

        assertThat(clearing.getBalanceMinor()).isEqualTo(-5_000L);
        assertThat(userAvailable.getBalanceMinor()).isEqualTo(5_000L);
    }

    @Test
    void unbalancedLegsAreRejectedBeforeTouchingRepositories() {
        UUID accountA = UUID.randomUUID();
        UUID accountB = UUID.randomUUID();
        TransactionRecord txn = TransactionRecord.create(TransactionType.FUND, TransactionStatus.CAPTURED,
                accountA, accountB, 5_000, "INR", null, null);

        assertThatThrownBy(() -> ledgerService.post(txn, List.of(
                Leg.debit(accountA, 5_000),
                Leg.credit(accountB, 4_000)
        )))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode())
                        .isEqualTo(ErrorCode.UNBALANCED_LEDGER));

        Mockito.verifyNoInteractions(accountRepository);
    }

    @Test
    void singleLegIsRejectedAsUnbalanced() {
        UUID accountA = UUID.randomUUID();
        TransactionRecord txn = TransactionRecord.create(TransactionType.FUND, TransactionStatus.CAPTURED,
                accountA, accountA, 5_000, "INR", null, null);

        assertThatThrownBy(() -> ledgerService.post(txn, List.of(Leg.debit(accountA, 5_000))))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode())
                        .isEqualTo(ErrorCode.UNBALANCED_LEDGER));
    }

    @Test
    void overdrawingAUserAccountIsRejected() {
        Account merchant = Account.create("merchant-1", AccountKind.MERCHANT, "INR");
        Account userHeld = Account.create("user-1", AccountKind.USER_HELD, "INR");
        // userHeld starts at 0; capturing more than it holds must fail.
        when(accountRepository.findById(merchant.getId())).thenReturn(Optional.of(merchant));
        when(accountRepository.findById(userHeld.getId())).thenReturn(Optional.of(userHeld));

        TransactionRecord txn = TransactionRecord.create(TransactionType.CAPTURE, TransactionStatus.CAPTURED,
                userHeld.getId(), merchant.getId(), 1_000, "INR", null, null);

        assertThatThrownBy(() -> ledgerService.post(txn, List.of(
                Leg.debit(userHeld.getId(), 1_000),
                Leg.credit(merchant.getId(), 1_000)
        )))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode())
                        .isEqualTo(ErrorCode.INSUFFICIENT_FUNDS));
    }

    @Test
    void externalClearingIsAllowedToGoNegative() {
        Account clearing = Account.create(null, AccountKind.EXTERNAL_CLEARING, "INR");
        Account userAvailable = Account.create("user-1", AccountKind.USER_AVAILABLE, "INR");
        when(accountRepository.findById(clearing.getId())).thenReturn(Optional.of(clearing));
        when(accountRepository.findById(userAvailable.getId())).thenReturn(Optional.of(userAvailable));

        TransactionRecord txn = TransactionRecord.create(TransactionType.FUND, TransactionStatus.CAPTURED,
                clearing.getId(), userAvailable.getId(), 10_000, "INR", null, null);

        ledgerService.post(txn, List.of(
                Leg.debit(clearing.getId(), 10_000),
                Leg.credit(userAvailable.getId(), 10_000)
        ));

        assertThat(clearing.getBalanceMinor()).isEqualTo(-10_000L);
    }

    @Test
    void currencyMismatchIsRejected() {
        Account clearingInr = Account.create(null, AccountKind.EXTERNAL_CLEARING, "INR");
        Account userUsd = Account.create("user-1", AccountKind.USER_AVAILABLE, "USD");
        when(accountRepository.findById(clearingInr.getId())).thenReturn(Optional.of(clearingInr));
        when(accountRepository.findById(userUsd.getId())).thenReturn(Optional.of(userUsd));

        TransactionRecord txn = TransactionRecord.create(TransactionType.FUND, TransactionStatus.CAPTURED,
                clearingInr.getId(), userUsd.getId(), 5_000, "INR", null, null);

        assertThatThrownBy(() -> ledgerService.post(txn, List.of(
                Leg.debit(clearingInr.getId(), 5_000),
                Leg.credit(userUsd.getId(), 5_000)
        )))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode())
                        .isEqualTo(ErrorCode.CURRENCY_MISMATCH));
    }

    @Test
    void sameAccountAppearingTwiceNetsToASingleUpdate() {
        // A contrived but valid balanced posting where one account is touched by two legs.
        Account account = Account.create("user-1", AccountKind.USER_AVAILABLE, "INR");
        Account counterpart = Account.create(null, AccountKind.EXTERNAL_CLEARING, "INR");
        when(accountRepository.findById(account.getId())).thenReturn(Optional.of(account));
        when(accountRepository.findById(counterpart.getId())).thenReturn(Optional.of(counterpart));

        TransactionRecord txn = TransactionRecord.create(TransactionType.FUND, TransactionStatus.CAPTURED,
                counterpart.getId(), account.getId(), 3_000, "INR", null, null);

        // +2000 and +1000 credited to the same account, netting to +3000, balanced by a single 3000 debit.
        ledgerService.post(txn, List.of(
                Leg.debit(counterpart.getId(), 3_000),
                Leg.credit(account.getId(), 2_000),
                Leg.credit(account.getId(), 1_000)
        ));

        assertThat(account.getBalanceMinor()).isEqualTo(3_000L);
        assertThat(counterpart.getBalanceMinor()).isEqualTo(-3_000L);
    }
}

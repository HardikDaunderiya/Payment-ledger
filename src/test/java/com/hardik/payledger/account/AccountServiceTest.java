package com.hardik.payledger.account;

import com.hardik.payledger.common.OptimisticRetry;
import com.hardik.payledger.ledger.LedgerEntryRepository;
import com.hardik.payledger.ledger.LedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountServiceTest {

    @Test
    void fundIsRetriedWhenTheCommitHitsAVersionConflict() {
        AccountRepository accounts = mock(AccountRepository.class);
        LedgerService ledger = mock(LedgerService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        AccountService service = new AccountService(accounts, mock(LedgerEntryRepository.class), ledger,
                new OptimisticRetry(txManager, 3, 0));

        Account user = Account.create("user-1", AccountKind.USER_AVAILABLE, "INR");
        Account clearing = Account.create(null, AccountKind.EXTERNAL_CLEARING, "INR");
        when(accounts.findById(user.getId())).thenReturn(Optional.of(user));
        when(accounts.findFirstByKindAndCurrency(AccountKind.EXTERNAL_CLEARING, "INR")).thenReturn(Optional.of(clearing));
        // Another fund touched the clearing account first: our commit loses once, then succeeds.
        doThrow(new ObjectOptimisticLockingFailureException(Account.class, clearing.getId()))
                .doNothing()
                .when(txManager).commit(any());

        service.fund(user.getId(), 5_000);

        verify(ledger, times(2)).post(any(), anyList());
        verify(txManager, times(2)).commit(any());
    }
}

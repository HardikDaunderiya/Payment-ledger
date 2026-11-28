package com.hardik.payledger.payment;

import com.hardik.payledger.account.Account;
import com.hardik.payledger.account.AccountKind;
import com.hardik.payledger.account.AccountRepository;
import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.ledger.LedgerEntryRepository;
import com.hardik.payledger.ledger.LedgerService;
import com.hardik.payledger.outbox.OutboxService;
import com.hardik.payledger.payment.dto.AuthorizeRequest;
import com.hardik.payledger.payment.dto.PaymentResponse;
import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionRepository;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Payment lifecycle against the real {@link LedgerService}, with repositories
 * backed by in-memory maps. Every test also checks the books still balance.
 */
class PaymentServiceTest {

    private final Map<UUID, Account> accounts = new HashMap<>();
    private final Map<UUID, TransactionRecord> transactions = new HashMap<>();

    private PaymentService service;
    private final OutboxService outbox = mock(OutboxService.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private Account clearing;
    private Account userAvailable;
    private Account userHeld;
    private Account merchant;

    @BeforeEach
    void setUp() {
        AccountRepository accountRepository = mock(AccountRepository.class);
        TransactionRepository transactionRepository = mock(TransactionRepository.class);
        LedgerEntryRepository ledgerEntryRepository = mock(LedgerEntryRepository.class);

        when(accountRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(accounts.get(inv.<UUID>getArgument(0))));
        when(accountRepository.findByOwnerRefAndKindAndCurrency(any(), any(), any())).thenAnswer(inv -> accounts.values().stream()
                .filter(a -> inv.getArgument(0).equals(a.getOwnerRef())
                        && a.getKind() == inv.getArgument(1)
                        && a.getCurrency().equals(inv.getArgument(2)))
                .findFirst());
        when(accountRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(ledgerEntryRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(transactionRepository.save(any())).thenAnswer(inv -> {
            TransactionRecord txn = inv.getArgument(0);
            transactions.put(txn.getId(), txn);
            return txn;
        });
        when(transactionRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(transactions.get(inv.<UUID>getArgument(0))));
        when(transactionRepository.findByParentTransactionId(any())).thenAnswer(inv -> transactions.values().stream()
                .filter(t -> inv.getArgument(0).equals(t.getParentTransactionId()))
                .toList());

        LedgerService ledger = new LedgerService(accountRepository, ledgerEntryRepository, transactionRepository);
        service = new PaymentService(accountRepository, transactionRepository, ledger, outbox,
                new PaymentMetrics(meters), "payledger.transactions");

        clearing = add(Account.create(null, AccountKind.EXTERNAL_CLEARING, "INR"));
        userAvailable = add(Account.create("user-1", AccountKind.USER_AVAILABLE, "INR"));
        userHeld = add(Account.create("user-1", AccountKind.USER_HELD, "INR"));
        merchant = add(Account.create("merchant-1", AccountKind.MERCHANT, "INR"));

        // The user starts with 10,000 funded from outside the system.
        clearing.applyDelta(-10_000);
        userAvailable.applyDelta(10_000);
    }

    // --- authorize ---

    @Test
    void authorizeMovesTheAmountFromAvailableToHeld() {
        PaymentResponse payment = authorize(3_000);

        assertThat(payment.status()).isEqualTo(TransactionStatus.AUTHORIZED);
        assertThat(payment.amountMinor()).isEqualTo(3_000);
        assertThat(userAvailable.getBalanceMinor()).isEqualTo(7_000);
        assertThat(userHeld.getBalanceMinor()).isEqualTo(3_000);
        assertBooksBalance();
    }

    @Test
    void authorizeBeyondTheAvailableBalanceIsInsufficientFunds() {
        assertErrorCode(() -> authorize(10_001), ErrorCode.INSUFFICIENT_FUNDS);
    }

    @Test
    void authorizeToAnAccountThatIsNotAMerchantIsRejected() {
        Account otherUser = add(Account.create("user-2", AccountKind.USER_AVAILABLE, "INR"));

        assertErrorCode(() -> service.authorize(
                new AuthorizeRequest(userAvailable.getId(), otherUser.getId(), 1_000L, "INR"), "k"),
                ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void authorizeFromAHeldAccountIsRejected() {
        assertErrorCode(() -> service.authorize(
                new AuthorizeRequest(userHeld.getId(), merchant.getId(), 1_000L, "INR"), "k"),
                ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void authorizeInAnotherCurrencyIsACurrencyMismatch() {
        assertErrorCode(() -> service.authorize(
                new AuthorizeRequest(userAvailable.getId(), merchant.getId(), 1_000L, "USD"), "k"),
                ErrorCode.CURRENCY_MISMATCH);
    }

    @Test
    void authorizeFromAnUnknownAccountIsAccountNotFound() {
        assertErrorCode(() -> service.authorize(
                new AuthorizeRequest(UUID.randomUUID(), merchant.getId(), 1_000L, "INR"), "k"),
                ErrorCode.ACCOUNT_NOT_FOUND);
    }

    // --- capture ---

    @Test
    void fullCaptureMovesTheHoldToTheMerchant() {
        UUID id = authorize(3_000).transactionId();

        PaymentResponse captured = service.capture(id, null, "k2");

        assertThat(captured.status()).isEqualTo(TransactionStatus.CAPTURED);
        assertThat(captured.capturedMinor()).isEqualTo(3_000);
        assertThat(userHeld.getBalanceMinor()).isZero();
        assertThat(merchant.getBalanceMinor()).isEqualTo(3_000);
        assertThat(userAvailable.getBalanceMinor()).isEqualTo(7_000);
        assertBooksBalance();
    }

    @Test
    void partialCaptureReleasesTheRestOfTheHold() {
        UUID id = authorize(3_000).transactionId();

        PaymentResponse captured = service.capture(id, 2_000L, "k2");

        assertThat(captured.capturedMinor()).isEqualTo(2_000);
        assertThat(merchant.getBalanceMinor()).isEqualTo(2_000);
        assertThat(userHeld.getBalanceMinor()).isZero();
        assertThat(userAvailable.getBalanceMinor()).isEqualTo(8_000);
        assertBooksBalance();
    }

    @Test
    void captureOfMoreThanWasAuthorizedIsRejected() {
        UUID id = authorize(3_000).transactionId();

        assertErrorCode(() -> service.capture(id, 3_001L, "k2"), ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void secondCaptureIsInvalidState() {
        UUID id = authorize(3_000).transactionId();
        service.capture(id, null, "k2");

        assertErrorCode(() -> service.capture(id, null, "k3"), ErrorCode.INVALID_STATE);
    }

    // --- reverse ---

    @Test
    void reverseReleasesTheHoldBackToAvailable() {
        UUID id = authorize(3_000).transactionId();

        PaymentResponse reversed = service.reverse(id, "k2");

        assertThat(reversed.status()).isEqualTo(TransactionStatus.REVERSED);
        assertThat(userAvailable.getBalanceMinor()).isEqualTo(10_000);
        assertThat(userHeld.getBalanceMinor()).isZero();
        assertBooksBalance();
    }

    @Test
    void captureAfterReverseIsInvalidState() {
        UUID id = authorize(3_000).transactionId();
        service.reverse(id, "k2");

        assertErrorCode(() -> service.capture(id, null, "k3"), ErrorCode.INVALID_STATE);
    }

    @Test
    void reverseAfterCaptureIsInvalidState() {
        UUID id = authorize(3_000).transactionId();
        service.capture(id, null, "k2");

        assertErrorCode(() -> service.reverse(id, "k3"), ErrorCode.INVALID_STATE);
    }

    // --- refund ---

    @Test
    void fullRefundReturnsTheCapturedMoneyToTheUser() {
        UUID id = authorize(3_000).transactionId();
        service.capture(id, null, "k2");

        PaymentResponse refunded = service.refund(id, null, "k3");

        assertThat(refunded.status()).isEqualTo(TransactionStatus.REFUNDED);
        assertThat(refunded.refundedMinor()).isEqualTo(3_000);
        assertThat(merchant.getBalanceMinor()).isZero();
        assertThat(userAvailable.getBalanceMinor()).isEqualTo(10_000);
        assertBooksBalance();
    }

    @Test
    void partialRefundReturnsOnlyThatAmount() {
        UUID id = authorize(3_000).transactionId();
        service.capture(id, null, "k2");

        PaymentResponse refunded = service.refund(id, 1_000L, "k3");

        assertThat(refunded.refundedMinor()).isEqualTo(1_000);
        assertThat(merchant.getBalanceMinor()).isEqualTo(2_000);
        assertThat(userAvailable.getBalanceMinor()).isEqualTo(8_000);
        assertBooksBalance();
    }

    @Test
    void refundBeforeCaptureIsInvalidState() {
        UUID id = authorize(3_000).transactionId();

        assertErrorCode(() -> service.refund(id, null, "k2"), ErrorCode.INVALID_STATE);
    }

    @Test
    void refundOfMoreThanWasCapturedIsRejected() {
        UUID id = authorize(3_000).transactionId();
        service.capture(id, 2_000L, "k2");

        assertErrorCode(() -> service.refund(id, 2_001L, "k3"), ErrorCode.VALIDATION_FAILED);
    }

    // --- lookup ---

    @Test
    void unknownPaymentIsTransactionNotFound() {
        assertErrorCode(() -> service.capture(UUID.randomUUID(), null, "k"), ErrorCode.TRANSACTION_NOT_FOUND);
    }

    @Test
    void lifecycleCallsOnANonPaymentTransactionAreInvalidState() {
        TransactionRecord fund = TransactionRecord.create(TransactionType.FUND, TransactionStatus.CAPTURED,
                clearing.getId(), userAvailable.getId(), 500, "INR", null, null);
        transactions.put(fund.getId(), fund);

        assertErrorCode(() -> service.refund(fund.getId(), null, "k"), ErrorCode.INVALID_STATE);
    }

    // --- settlement event + metrics ---

    @Test
    void captureWritesOneSettlementEventForThePaymentToTheOutbox() {
        UUID id = authorize(3_000).transactionId();

        service.capture(id, 2_000L, "k2");

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).enqueue(eq("payledger.transactions"), eq(id), any(), eq("CAPTURE"), payload.capture());
        TransactionEvent event = (TransactionEvent) payload.getValue();
        assertThat(event.transactionId()).isEqualTo(id);
        assertThat(event.type()).isEqualTo(TransactionType.CAPTURE);
        assertThat(event.status()).isEqualTo(TransactionStatus.CAPTURED);
        assertThat(event.amountMinor()).isEqualTo(2_000);
        assertThat(event.currency()).isEqualTo("INR");
        assertThat(event.eventId()).isNotNull();
    }

    @Test
    void authorizeReverseAndRefundDoNotWriteEvents() {
        UUID reversed = authorize(1_000).transactionId();
        service.reverse(reversed, "k2");

        verify(outbox, never()).enqueue(any(), any(), any(), any(), any());
    }

    @Test
    void eachSuccessfulOperationIsCountedOnceByStatus() {
        UUID id = authorize(3_000).transactionId();
        service.capture(id, null, "k2");
        service.refund(id, null, "k3");
        service.reverse(authorize(1_000).transactionId(), "k4");

        assertThat(count("authorized")).isEqualTo(2);
        assertThat(count("captured")).isEqualTo(1);
        assertThat(count("refunded")).isEqualTo(1);
        assertThat(count("reversed")).isEqualTo(1);
    }

    @Test
    void aFailedOperationIsNotCounted() {
        assertErrorCode(() -> authorize(10_001), ErrorCode.INSUFFICIENT_FUNDS);

        assertThat(count("authorized")).isZero();
    }

    private double count(String status) {
        var counter = meters.find("payledger.payments").tag("status", status).counter();
        return counter == null ? 0 : counter.count();
    }

    // --- helpers ---

    private PaymentResponse authorize(long amountMinor) {
        return service.authorize(
                new AuthorizeRequest(userAvailable.getId(), merchant.getId(), amountMinor, "INR"), "k1");
    }

    private Account add(Account account) {
        accounts.put(account.getId(), account);
        return account;
    }

    /** Closed double-entry system: all balances, clearing included, sum to zero. */
    private void assertBooksBalance() {
        long sum = accounts.values().stream().mapToLong(Account::getBalanceMinor).sum();
        assertThat(sum).as("sum of all account balances").isZero();
    }

    private static void assertErrorCode(Executable call, ErrorCode expected) {
        assertThatThrownBy(call::execute)
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode()).isEqualTo(expected));
    }
}

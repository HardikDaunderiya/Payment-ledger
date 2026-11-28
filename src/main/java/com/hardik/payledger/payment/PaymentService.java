package com.hardik.payledger.payment;

import com.hardik.payledger.account.Account;
import com.hardik.payledger.account.AccountKind;
import com.hardik.payledger.account.AccountRepository;
import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.Money;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.ledger.LedgerService;
import com.hardik.payledger.ledger.Leg;
import com.hardik.payledger.outbox.OutboxService;
import com.hardik.payledger.payment.dto.AuthorizeRequest;
import com.hardik.payledger.payment.dto.PaymentResponse;
import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionRepository;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Payment lifecycle: authorize → capture → refund, or authorize → reverse.
 *
 * <p>A payment is its AUTHORIZE transaction; its status is the payment's status.
 * Each money movement after that is a child transaction (CAPTURE, REVERSE,
 * REFUND) pointing at it via {@code parent_transaction_id}. On child
 * transactions, payer/payee are the accounts debited/credited.
 *
 * <p>Every method needs a surrounding transaction ({@code MANDATORY}). The caller,
 * {@code IdempotencyService} via {@code OptimisticRetry}, owns it, so a version
 * conflict re-runs the whole method against fresh data.
 */
@Service
public class PaymentService {

    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final LedgerService ledger;
    private final OutboxService outbox;
    private final PaymentMetrics metrics;
    private final String transactionsTopic;

    public PaymentService(AccountRepository accounts,
                          TransactionRepository transactions,
                          LedgerService ledger,
                          OutboxService outbox,
                          PaymentMetrics metrics,
                          @Value("${payledger.kafka.transactions-topic}") String transactionsTopic) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.ledger = ledger;
        this.outbox = outbox;
        this.metrics = metrics;
        this.transactionsTopic = transactionsTopic;
    }

    /** Places a hold: DEBIT the user's available, CREDIT their held. */
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentResponse authorize(AuthorizeRequest request, String idempotencyKey) {
        Account payer = account(request.payerAccountId());
        Account payee = account(request.payeeAccountId());
        requireKind(payer, AccountKind.USER_AVAILABLE, "payerAccountId");
        requireKind(payee, AccountKind.MERCHANT, "payeeAccountId");
        Money.requireSameCurrency(payer.getCurrency(), request.currency());
        Money.requireSameCurrency(payee.getCurrency(), request.currency());
        Account held = heldAccountOf(payer);

        long amount = request.amountMinor();
        TransactionRecord payment = ledger.post(
                TransactionRecord.create(TransactionType.AUTHORIZE, TransactionStatus.AUTHORIZED,
                        payer.getId(), payee.getId(), amount, request.currency(), null, idempotencyKey),
                List.of(Leg.debit(payer.getId(), amount), Leg.credit(held.getId(), amount)));
        MDC.put("transactionId", payment.getId().toString()); // cleared by RequestLoggingContext
        metrics.countAfterCommit(TransactionStatus.AUTHORIZED);
        return PaymentResponse.of(payment, 0, 0);
    }

    /**
     * Moves the hold to the merchant: DEBIT held, CREDIT merchant. A partial
     * capture also releases the rest of the hold back to available, posted as
     * a separate REVERSE child so each transaction's amount matches its legs.
     *
     * @param amountMinor {@code null} captures the full authorized amount
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentResponse capture(UUID paymentId, Long amountMinor, String idempotencyKey) {
        TransactionRecord payment = payment(paymentId);
        payment.transitionTo(TransactionStatus.CAPTURED);

        long authorized = payment.getAmountMinor();
        long capture = amountMinor == null ? authorized : amountMinor;
        if (capture > authorized) {
            throw new PayLedgerException(ErrorCode.VALIDATION_FAILED,
                    "Capture amount %d exceeds authorized amount %d".formatted(capture, authorized));
        }

        Account held = heldAccountOf(account(payment.getPayerAccountId()));
        postChild(payment, TransactionType.CAPTURE, TransactionStatus.CAPTURED,
                held.getId(), payment.getPayeeAccountId(), capture, idempotencyKey);

        long remainder = authorized - capture;
        if (remainder > 0) {
            postChild(payment, TransactionType.REVERSE, TransactionStatus.REVERSED,
                    held.getId(), payment.getPayerAccountId(), remainder, idempotencyKey);
        }

        // Same transaction as the capture: the event exists if and only if the capture committed.
        TransactionEvent event = TransactionEvent.captured(payment, capture);
        outbox.enqueue(transactionsTopic, payment.getId(), event.eventId(), TransactionType.CAPTURE.name(), event);
        metrics.countAfterCommit(TransactionStatus.CAPTURED);
        return view(payment);
    }

    /** Voids an uncaptured authorization: DEBIT held, CREDIT available. */
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentResponse reverse(UUID paymentId, String idempotencyKey) {
        TransactionRecord payment = payment(paymentId);
        payment.transitionTo(TransactionStatus.REVERSED);

        Account held = heldAccountOf(account(payment.getPayerAccountId()));
        postChild(payment, TransactionType.REVERSE, TransactionStatus.REVERSED,
                held.getId(), payment.getPayerAccountId(), payment.getAmountMinor(), idempotencyKey);
        metrics.countAfterCommit(TransactionStatus.REVERSED);
        return view(payment);
    }

    /**
     * Returns captured money to the user: DEBIT merchant, CREDIT available.
     * One refund per payment; it may be partial.
     *
     * @param amountMinor {@code null} refunds everything captured
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentResponse refund(UUID paymentId, Long amountMinor, String idempotencyKey) {
        TransactionRecord payment = payment(paymentId);
        payment.transitionTo(TransactionStatus.REFUNDED);

        long captured = sumOfChildren(payment, TransactionType.CAPTURE);
        long refund = amountMinor == null ? captured : amountMinor;
        if (refund > captured) {
            throw new PayLedgerException(ErrorCode.VALIDATION_FAILED,
                    "Refund amount %d exceeds captured amount %d".formatted(refund, captured));
        }

        postChild(payment, TransactionType.REFUND, TransactionStatus.REFUNDED,
                payment.getPayeeAccountId(), payment.getPayerAccountId(), refund, idempotencyKey);
        metrics.countAfterCommit(TransactionStatus.REFUNDED);
        return view(payment);
    }

    private void postChild(TransactionRecord payment, TransactionType type, TransactionStatus status,
                           UUID debitAccountId, UUID creditAccountId, long amount, String idempotencyKey) {
        ledger.post(
                TransactionRecord.create(type, status, debitAccountId, creditAccountId, amount,
                        payment.getCurrency(), payment.getId(), idempotencyKey),
                List.of(Leg.debit(debitAccountId, amount), Leg.credit(creditAccountId, amount)));
    }

    private PaymentResponse view(TransactionRecord payment) {
        return PaymentResponse.of(payment,
                sumOfChildren(payment, TransactionType.CAPTURE),
                sumOfChildren(payment, TransactionType.REFUND));
    }

    private long sumOfChildren(TransactionRecord payment, TransactionType type) {
        return transactions.findByParentTransactionId(payment.getId()).stream()
                .filter(child -> child.getType() == type)
                .mapToLong(TransactionRecord::getAmountMinor)
                .sum();
    }

    private TransactionRecord payment(UUID paymentId) {
        TransactionRecord txn = transactions.findById(paymentId)
                .orElseThrow(() -> new PayLedgerException(ErrorCode.TRANSACTION_NOT_FOUND,
                        "Transaction not found: " + paymentId));
        if (txn.getType() != TransactionType.AUTHORIZE) {
            throw new PayLedgerException(ErrorCode.INVALID_STATE,
                    "Transaction %s is a %s, not a payment".formatted(paymentId, txn.getType()));
        }
        return txn;
    }

    private Account account(UUID accountId) {
        return accounts.findById(accountId)
                .orElseThrow(() -> new PayLedgerException(ErrorCode.ACCOUNT_NOT_FOUND,
                        "Account not found: " + accountId));
    }

    private Account heldAccountOf(Account available) {
        return accounts.findByOwnerRefAndKindAndCurrency(
                        available.getOwnerRef(), AccountKind.USER_HELD, available.getCurrency())
                .orElseThrow(() -> new PayLedgerException(ErrorCode.ACCOUNT_NOT_FOUND,
                        "No held account for owner " + available.getOwnerRef()));
    }

    private static void requireKind(Account account, AccountKind expected, String field) {
        if (account.getKind() != expected) {
            throw new PayLedgerException(ErrorCode.VALIDATION_FAILED,
                    "%s must be a %s account, got %s".formatted(field, expected, account.getKind()));
        }
    }
}

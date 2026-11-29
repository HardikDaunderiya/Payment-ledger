package com.hardik.payledger.payment;

import com.hardik.payledger.account.Account;
import com.hardik.payledger.account.AccountRepository;
import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.ledger.Direction;
import com.hardik.payledger.ledger.LedgerEntry;
import com.hardik.payledger.ledger.LedgerEntryRepository;
import com.hardik.payledger.payment.dto.PaymentDetailResponse;
import com.hardik.payledger.payment.dto.PaymentDetailResponse.LegView;
import com.hardik.payledger.payment.dto.PaymentDetailResponse.Step;
import com.hardik.payledger.payment.dto.PaymentResponse;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionRepository;
import com.hardik.payledger.transaction.TransactionType;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Read side of payments for the console: recent payments and one payment's full story. */
@Service
public class PaymentQueryService {

    static final int MAX_LIMIT = 200;

    private final TransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final AccountRepository accounts;

    public PaymentQueryService(TransactionRepository transactions, LedgerEntryRepository entries,
                               AccountRepository accounts) {
        this.transactions = transactions;
        this.entries = entries;
        this.accounts = accounts;
    }

    /** Newest first, at most {@value #MAX_LIMIT}. */
    @Transactional(readOnly = true)
    public List<PaymentResponse> recent(int limit) {
        List<TransactionRecord> payments = transactions.findByTypeOrderByCreatedAtDescIdDesc(
                TransactionType.AUTHORIZE, PageRequest.of(0, Math.max(1, Math.min(limit, MAX_LIMIT))));
        Map<UUID, List<TransactionRecord>> childrenByPayment = payments.isEmpty() ? Map.of()
                : transactions.findByParentTransactionIdIn(payments.stream().map(TransactionRecord::getId).toList())
                        .stream().collect(Collectors.groupingBy(TransactionRecord::getParentTransactionId));
        return payments.stream()
                .map(p -> view(p, childrenByPayment.getOrDefault(p.getId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public PaymentDetailResponse detail(UUID paymentId) {
        TransactionRecord payment = transactions.findById(paymentId)
                .filter(txn -> txn.getType() == TransactionType.AUTHORIZE)
                .orElseThrow(() -> new PayLedgerException(ErrorCode.TRANSACTION_NOT_FOUND,
                        "Payment not found: " + paymentId));

        List<TransactionRecord> children = new ArrayList<>(transactions.findByParentTransactionId(paymentId));
        // created_at is whole seconds; within a second, type order puts CAPTURE before the REVERSE of
        // a partial capture's remainder, and CAPTURE before REFUND.
        children.sort(Comparator.comparingLong(TransactionRecord::getCreatedAt)
                .thenComparing(txn -> txn.getType().ordinal()));
        List<TransactionRecord> postings = new ArrayList<>();
        postings.add(payment);
        postings.addAll(children);

        Map<UUID, List<LedgerEntry>> legsByTxn = entries.findByTransactionIdIn(
                        postings.stream().map(TransactionRecord::getId).toList())
                .stream().collect(Collectors.groupingBy(LedgerEntry::getTransactionId));
        Map<UUID, Account> accountsById = accounts.findAllById(legsByTxn.values().stream()
                        .flatMap(List::stream).map(LedgerEntry::getAccountId).distinct().toList())
                .stream().collect(Collectors.toMap(Account::getId, Function.identity()));

        List<Step> steps = postings.stream().map(txn -> new Step(txn.getId(), txn.getType(), txn.getStatus(),
                txn.getAmountMinor(), txn.getCreatedAt(),
                legsByTxn.getOrDefault(txn.getId(), List.of()).stream()
                        .sorted(Comparator.comparing(e -> e.getDirection() == Direction.DEBIT ? 0 : 1))
                        .map(e -> {
                            Account account = accountsById.get(e.getAccountId());
                            return new LegView(e.getAccountId(), account.getKind(), account.getOwnerRef(),
                                    e.getDirection(), e.getAmountMinor());
                        })
                        .toList()))
                .toList();
        return new PaymentDetailResponse(view(payment, children), steps);
    }

    private static PaymentResponse view(TransactionRecord payment, List<TransactionRecord> children) {
        return PaymentResponse.of(payment, sum(children, TransactionType.CAPTURE), sum(children, TransactionType.REFUND));
    }

    private static long sum(List<TransactionRecord> children, TransactionType type) {
        return children.stream().filter(c -> c.getType() == type).mapToLong(TransactionRecord::getAmountMinor).sum();
    }
}

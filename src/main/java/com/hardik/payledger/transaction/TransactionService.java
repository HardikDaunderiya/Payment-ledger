package com.hardik.payledger.transaction;

import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.transaction.dto.TransactionResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class TransactionService {

    private final TransactionRepository transactions;

    public TransactionService(TransactionRepository transactions) {
        this.transactions = transactions;
    }

    @Transactional(readOnly = true)
    public TransactionResponse get(UUID id) {
        return transactions.findById(id)
                .map(TransactionResponse::from)
                .orElseThrow(() -> new PayLedgerException(ErrorCode.TRANSACTION_NOT_FOUND,
                        "Transaction not found: " + id));
    }
}

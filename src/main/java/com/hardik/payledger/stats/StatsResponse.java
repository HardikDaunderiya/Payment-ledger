package com.hardik.payledger.stats;

import com.hardik.payledger.account.AccountKind;
import com.hardik.payledger.transaction.TransactionStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

public record StatsResponse(
        @Schema(description = "Payments (AUTHORIZE transactions) by current status; every status is present")
        Map<TransactionStatus, Long> paymentsByStatus,
        long capturedVolumeMinor,
        long refundedVolumeMinor,
        @Schema(description = "Sum of every account balance. Always 0 in a closed double-entry system.")
        long systemBalanceMinor,
        @Schema(description = "Total balance per account kind; every kind is present and they add up to systemBalanceMinor")
        Map<AccountKind, Long> balanceByKind,
        @Schema(description = "Transactions whose ledger legs don't sum to zero. Always 0.")
        long unbalancedTransactions
) {
}

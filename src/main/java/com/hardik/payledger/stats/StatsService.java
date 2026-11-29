package com.hardik.payledger.stats;

import com.hardik.payledger.account.AccountKind;
import com.hardik.payledger.transaction.TransactionStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.Map;

/** Aggregates for the console's overview, straight from the ledger tables. */
@Service
public class StatsService {

    private final JdbcTemplate jdbc;

    public StatsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public StatsResponse stats() {
        Map<TransactionStatus, Long> byStatus = new EnumMap<>(TransactionStatus.class);
        for (TransactionStatus status : TransactionStatus.values()) {
            byStatus.put(status, 0L);
        }
        jdbc.query("SELECT status, count(*) AS n FROM transactions WHERE type = 'AUTHORIZE' GROUP BY status",
                row -> {
                    byStatus.put(TransactionStatus.valueOf(row.getString("status")), row.getLong("n"));
                });
        Map<AccountKind, Long> byKind = new EnumMap<>(AccountKind.class);
        for (AccountKind kind : AccountKind.values()) {
            byKind.put(kind, 0L);
        }
        jdbc.query("SELECT kind, coalesce(sum(balance_minor), 0) AS total FROM accounts GROUP BY kind",
                row -> {
                    byKind.put(AccountKind.valueOf(row.getString("kind")), row.getLong("total"));
                });
        return new StatsResponse(
                byStatus,
                sumOfType("CAPTURE"),
                sumOfType("REFUND"),
                jdbc.queryForObject("SELECT coalesce(sum(balance_minor), 0) FROM accounts", Long.class),
                byKind,
                jdbc.queryForObject("""
                        SELECT count(*) FROM (
                            SELECT transaction_id FROM ledger_entries GROUP BY transaction_id
                            HAVING sum(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE -amount_minor END) <> 0
                        ) unbalanced""", Long.class));
    }

    private long sumOfType(String type) {
        return jdbc.queryForObject(
                "SELECT coalesce(sum(amount_minor), 0) FROM transactions WHERE type = ?", Long.class, type);
    }
}

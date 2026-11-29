package com.hardik.payledger.account;

import com.hardik.payledger.account.dto.AccountResponse;
import com.hardik.payledger.account.dto.CreateAccountRequest;
import com.hardik.payledger.account.dto.FundRequest;
import com.hardik.payledger.account.dto.LedgerEntryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@Tag(name = "Accounts", description = "Create accounts, add test funds, read balances and ledger history")
@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @Operation(summary = "Create an account",
            description = "kind USER_AVAILABLE (or USER_HELD) creates a user's AVAILABLE + HELD pair and needs ownerRef. "
                    + "MERCHANT creates a single merchant account.")
    @PostMapping
    public ResponseEntity<AccountResponse> createAccount(@Valid @RequestBody CreateAccountRequest request) {
        AccountResponse response = accountService.createAccount(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @Operation(summary = "List accounts",
            description = "Newest first. Users appear once, with available and held balances; merchants and the "
                    + "EXTERNAL_CLEARING account appear as single accounts.")
    @GetMapping
    public List<AccountResponse> listAccounts() {
        return accountService.listAccounts();
    }

    @Operation(summary = "Add test funds to a user",
            description = "Test/demo helper. Moves money from EXTERNAL_CLEARING into a USER_AVAILABLE account.")
    @PostMapping("/{id}/fund")
    public ResponseEntity<AccountResponse> fund(@PathVariable UUID id, @Valid @RequestBody FundRequest request) {
        return ResponseEntity.ok(accountService.fund(id, request.amountMinor()));
    }

    @Operation(summary = "Get an account and its balance",
            description = "For a user account, returns both available and held balances.")
    @GetMapping("/{id}")
    public ResponseEntity<AccountResponse> getAccount(@PathVariable UUID id) {
        return ResponseEntity.ok(accountService.getAccount(id));
    }

    @Operation(summary = "List an account's ledger entries", description = "Oldest first.")
    @GetMapping("/{id}/ledger")
    public ResponseEntity<List<LedgerEntryResponse>> getLedger(@PathVariable UUID id) {
        return ResponseEntity.ok(accountService.getLedger(id));
    }
}

package com.karishma.wallet.wallet;

import com.karishma.wallet.error.InvalidMonthException;
import com.karishma.wallet.ledger.HistoryService;
import com.karishma.wallet.ledger.SummaryService;
import com.karishma.wallet.wallet.dto.AmountRequest;
import com.karishma.wallet.wallet.dto.CreateWalletRequest;
import com.karishma.wallet.wallet.dto.PageResponse;
import com.karishma.wallet.wallet.dto.SummaryResponse;
import com.karishma.wallet.wallet.dto.TransactionResponse;
import com.karishma.wallet.wallet.dto.WalletResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.YearMonth;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/wallets")
public class WalletController {

    private final WalletService service;
    private final HistoryService history;
    private final SummaryService summary;

    public WalletController(WalletService service, HistoryService history, SummaryService summary) {
        this.service = service;
        this.history = history;
        this.summary = summary;
    }

    @Operation(summary = "Create a wallet", responses = @ApiResponse(responseCode = "201"))
    @PostMapping
    public ResponseEntity<WalletResponse> create(@Valid @RequestBody CreateWalletRequest request) {
        WalletResponse body = WalletResponse.from(service.create(request.ownerName()));
        return ResponseEntity.created(URI.create("/wallets/" + body.id())).body(body);
    }

    @Operation(summary = "Get a wallet and its balance")
    @GetMapping("/{id}")
    public WalletResponse get(@PathVariable UUID id) {
        return WalletResponse.from(service.get(id));
    }

    @Operation(summary = "Deposit money into a wallet")
    @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true,
            description = "Unique per operation; repeat the same key to retry safely", schema = @Schema(type = "string"))
    @PostMapping(path = "/{id}/deposit", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<TransactionResponse> deposit(@PathVariable UUID id, @RequestBody AmountRequest request) {
        return ResponseEntity.ok()
                .body(TransactionResponse.from(service.deposit(id, request.amountMinor())));
    }

    @Operation(summary = "Withdraw money, optionally with a spending category")
    @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true,
            description = "Unique per operation; repeat the same key to retry safely", schema = @Schema(type = "string"))
    @PostMapping(path = "/{id}/withdraw", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<TransactionResponse> withdraw(@PathVariable UUID id, @RequestBody AmountRequest request) {
        return ResponseEntity.ok()
                .body(TransactionResponse.from(service.withdraw(id, request.amountMinor(), request.category())));
    }

    @Operation(summary = "List a wallet's transactions, newest first")
    @GetMapping("/{id}/transactions")
    public PageResponse<TransactionResponse> transactions(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return history.history(id, page, size);
    }

    @Operation(summary = "Total withdrawals of one month (UTC) by category")
    @GetMapping("/{id}/summary")
    public SummaryResponse summary(@PathVariable UUID id,
            @Parameter(required = true, example = "2026-12") @RequestParam(required = false) String month) {
        if (month == null || !month.matches("\\d{4}-(0[1-9]|1[0-2])")) {
            throw new InvalidMonthException("month must be in the format YYYY-MM");
        }
        return summary.summary(id, YearMonth.parse(month));
    }
}

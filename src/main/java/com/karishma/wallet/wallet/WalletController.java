package com.karishma.wallet.wallet;

import com.karishma.wallet.ledger.HistoryService;
import com.karishma.wallet.wallet.dto.AmountRequest;
import com.karishma.wallet.wallet.dto.CreateWalletRequest;
import com.karishma.wallet.wallet.dto.PageResponse;
import com.karishma.wallet.wallet.dto.TransactionResponse;
import com.karishma.wallet.wallet.dto.WalletResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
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

    public WalletController(WalletService service, HistoryService history) {
        this.service = service;
        this.history = history;
    }

    @PostMapping
    public ResponseEntity<WalletResponse> create(@Valid @RequestBody CreateWalletRequest request) {
        WalletResponse body = WalletResponse.from(service.create(request.ownerName()));
        return ResponseEntity.created(URI.create("/wallets/" + body.id())).body(body);
    }

    @GetMapping("/{id}")
    public WalletResponse get(@PathVariable UUID id) {
        return WalletResponse.from(service.get(id));
    }

    @PostMapping("/{id}/deposit")
    public ResponseEntity<TransactionResponse> deposit(@PathVariable UUID id, @RequestBody AmountRequest request) {
        return ResponseEntity.ok()
                .body(TransactionResponse.from(service.deposit(id, request.amountMinor())));
    }

    @PostMapping("/{id}/withdraw")
    public ResponseEntity<TransactionResponse> withdraw(@PathVariable UUID id, @RequestBody AmountRequest request) {
        return ResponseEntity.ok()
                .body(TransactionResponse.from(service.withdraw(id, request.amountMinor(), request.category())));
    }

    @GetMapping("/{id}/transactions")
    public PageResponse<TransactionResponse> transactions(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return history.history(id, page, size);
    }
}

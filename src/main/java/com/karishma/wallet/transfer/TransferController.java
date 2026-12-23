package com.karishma.wallet.transfer;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/transfers")
public class TransferController {

    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    @Operation(summary = "Transfer money between two wallets")
    @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true,
            description = "Unique per operation; repeat the same key to retry safely", schema = @Schema(type = "string"))
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public TransferResult transfer(@Valid @RequestBody TransferRequest request) {
        return service.transfer(request.fromWalletId(), request.toWalletId(), request.amountMinor());
    }
}

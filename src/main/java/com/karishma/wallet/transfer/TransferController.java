package com.karishma.wallet.transfer;

import jakarta.validation.Valid;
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

    @PostMapping
    public TransferResult transfer(@Valid @RequestBody TransferRequest request) {
        return service.transfer(request.fromWalletId(), request.toWalletId(), request.amountMinor());
    }
}

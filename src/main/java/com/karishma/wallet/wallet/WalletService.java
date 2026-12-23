package com.karishma.wallet.wallet;

import com.karishma.wallet.error.WalletNotFoundException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletService {

    private final WalletRepository repository;

    public WalletService(WalletRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public Wallet create(String ownerName) {
        return repository.save(new Wallet(ownerName));
    }

    @Transactional(readOnly = true)
    public Wallet get(UUID id) {
        return repository.findById(id).orElseThrow(() -> new WalletNotFoundException(id));
    }
}

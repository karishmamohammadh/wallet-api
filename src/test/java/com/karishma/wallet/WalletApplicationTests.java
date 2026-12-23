package com.karishma.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import com.karishma.wallet.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;

class WalletApplicationTests extends IntegrationTestBase {

    @Test
    void contextLoadsAndFlywayCreatesTables() {
        Integer n = jdbc.queryForObject(
                "select count(*) from information_schema.tables where table_name in ('wallets','ledger_entries','outbox_events','shedlock')",
                Integer.class);
        assertThat(n).isEqualTo(4);
    }
}

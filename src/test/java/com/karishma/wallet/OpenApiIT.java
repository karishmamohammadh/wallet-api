package com.karishma.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.karishma.wallet.support.IntegrationTestBase;
import java.util.List;
import org.junit.jupiter.api.Test;

class OpenApiIT extends IntegrationTestBase {

    private static final List<String> MONEY_PATHS =
            List.of("/wallets/{id}/deposit", "/wallets/{id}/withdraw", "/transfers");

    @Test
    void swaggerJsonListsAllSevenEndpoints() {
        JsonNode docs = rest.getForObject("/v3/api-docs", JsonNode.class);
        assertThat(docs.at("/info/title").asText()).isEqualTo("Wallet API");
        JsonNode paths = docs.get("paths");
        assertThat(paths.fieldNames()).toIterable().containsExactlyInAnyOrder("/wallets", "/wallets/{id}",
                "/wallets/{id}/deposit", "/wallets/{id}/withdraw", "/transfers", "/wallets/{id}/transactions",
                "/wallets/{id}/summary");
        for (String get : List.of("/wallets/{id}", "/wallets/{id}/transactions", "/wallets/{id}/summary")) {
            assertThat(paths.path(get).path("get").path("summary").asText()).as(get).isNotBlank();
        }
        assertThat(paths.path("/wallets").path("post").path("summary").asText()).isNotBlank();
        for (String money : MONEY_PATHS) {
            JsonNode post = paths.path(money).path("post");
            assertThat(post.path("summary").asText()).as(money).isNotBlank();
            assertThat(post.path("parameters")).as(money).anySatisfy(p -> {
                assertThat(p.path("name").asText()).isEqualTo("Idempotency-Key");
                assertThat(p.path("in").asText()).isEqualTo("header");
                assertThat(p.path("required").asBoolean()).isTrue();
            });
        }
        assertThat(docs.at("/components/schemas/SummaryResponse/properties/month/type").asText()).isEqualTo("string");
    }
}

package com.karishma.wallet.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(info = @Info(title = "Wallet API", version = "v1",
        description = "Wallets, transfers and monthly spending. All amounts are whole paise (1 INR = 100 paise)."))
public class OpenApiConfig {}

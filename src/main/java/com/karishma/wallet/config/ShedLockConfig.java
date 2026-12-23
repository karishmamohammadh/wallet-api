package com.karishma.wallet.config;

import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock.InterceptMode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

// PROXY_SCHEDULER because the default mode refuses to lock methods that return a primitive (publishPending).
// It locks scheduled runs only, not direct calls.
@Configuration
@ConditionalOnProperty(name = "outbox.scheduling.enabled", matchIfMissing = true)
@EnableScheduling
@EnableSchedulerLock(defaultLockAtMostFor = "30s", interceptMode = InterceptMode.PROXY_SCHEDULER)
public class ShedLockConfig {

    @Bean
    LockProvider lockProvider(DataSource dataSource) {
        // database time, so clock differences between instances cannot break the lock
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}

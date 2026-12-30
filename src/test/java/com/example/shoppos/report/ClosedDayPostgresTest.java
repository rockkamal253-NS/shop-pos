package com.example.shoppos.report;

import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.Test;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.time.Duration;
import com.example.shoppos.sale.Sale;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The same test on the production database, because row locks work differently there. */
@Testcontainers(disabledWithoutDocker = true)
class ClosedDayPostgresTest extends ClosedDayTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Test
    void twoRegistersDoNotWaitForEachOther() throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Sale> other = new TransactionTemplate(transactions).execute(tx -> {
                sell(tea);
                Future<Sale> second = pool.submit(() -> sell(rice));
                assertThat(second).as("the second register waited for the first one").succeedsWithin(Duration.ofSeconds(10));
                return second;
            });
            assertThat(other.get().getId()).isNotNull();
        }
    }
}

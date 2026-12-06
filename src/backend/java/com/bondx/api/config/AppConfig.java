package com.bondx.api.config;

import com.bondx.marketdata.TreasuryCurveRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {

    /** Immutable, loaded once at startup, shared read-only by every request thread. */
    @Bean
    TreasuryCurveRepository treasuryCurveRepository() {
        return TreasuryCurveRepository.loadDefault();
    }
}

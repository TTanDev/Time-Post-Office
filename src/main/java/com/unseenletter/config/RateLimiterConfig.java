package com.unseenletter.config;

import com.unseenletter.util.RateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RateLimiterConfig {

    @Bean
    public RateLimiter verifyCodeRateLimiter() {
        return new RateLimiter(10, 3600);
    }

    @Bean
    public RateLimiter submitRateLimiter() {
        return new RateLimiter(10, 60);
    }

    @Bean
    public RateLimiter queryRateLimiter() {
        return new RateLimiter(30, 60);
    }

    @Bean
    public RateLimiter adminLoginRateLimiter() {
        return new RateLimiter(5, 60);
    }

    @Bean
    public RateLimiter ossSignatureRateLimiter() {
        return new RateLimiter(30, 3600);
    }
}

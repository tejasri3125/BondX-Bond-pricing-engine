package com.bondx.batch;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/** Owns the fixed CPU-sized platform thread pool used for batch pricing; shut down with the application. */
@Component
public class PricingExecutor {

    private final ExecutorService service;
    private final int threads;

    public PricingExecutor(@Value("${bondx.pricing.threads:0}") int configured) {
        this.threads = configured > 0 ? configured : Runtime.getRuntime().availableProcessors();
        this.service = Executors.newFixedThreadPool(threads, namedDaemonThreads("bondx-pricer"));
    }

    public static ThreadFactory namedDaemonThreads(String prefix) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    public ExecutorService service() {
        return service;
    }

    public int threads() {
        return threads;
    }

    @PreDestroy
    void shutdown() {
        service.shutdownNow();
    }
}

package com.bondx;

import java.util.Locale;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * BondX entry point.
 *
 * <p>Modes (property {@code bondx.mode}):
 * <ul>
 *   <li>{@code serve} (default): start the REST API + web UI on port 8080, after running the sample evaluation.</li>
 *   <li>{@code evaluate}: price the sample evaluation data, run invariant and Treasury parity checks, print the
 *       report, and exit (non-zero exit code if any check fails).</li>
 *   <li>{@code benchmark}: run the performance benchmark, write {@code benchmarks/results/}, and exit.</li>
 * </ul>
 */
@SpringBootApplication
public class BondxApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(BondxApplication.class);
        String mode = resolveMode(args);
        if (mode.equals("evaluate") || mode.equals("benchmark")) {
            app.setWebApplicationType(WebApplicationType.NONE); // batch modes: no HTTP server
        }
        app.run(args);
    }

    static String resolveMode(String[] args) {
        for (String a : args) {
            if (a.startsWith("--bondx.mode=")) {
                return a.substring("--bondx.mode=".length()).trim().toLowerCase(Locale.ROOT);
            }
        }
        String env = System.getenv("BONDX_MODE");
        return env == null || env.isBlank() ? "serve" : env.trim().toLowerCase(Locale.ROOT);
    }
}

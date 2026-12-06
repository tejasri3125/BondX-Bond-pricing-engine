package com.bondx.marketdata;

import com.bondx.engine.curve.CurveBootstrapper;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.io.Csv;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Real US Treasury daily par yield curve rates (home.treasury.gov, "Daily Treasury Par Yield Curve Rates"),
 * loaded from {@code data/market/ust_par_yield_curve_2026.csv} at startup.
 *
 * <h2>Market data processing</h2>
 * <ul>
 *   <li>Tenor headers ("1 Mo", "1.5 Month", "2 Yr", ...) are parsed into year fractions, not hard-coded, so a newer
 *       file with added or removed tenors loads unchanged.</li>
 *   <li>Blank cells (tenors not published that day) are skipped rather than interpolated or zero-filled.</li>
 *   <li>Rates are converted from percent to decimals exactly ({@code movePointLeft(2)}).</li>
 *   <li>Rows that fail to parse are reported, never silently dropped; duplicate dates are rejected.</li>
 *   <li>Bootstrapped curves are cached per date ({@link ConcurrentHashMap#computeIfAbsent}); the bootstrap is a pure
 *       function, so caching cannot change results.</li>
 * </ul>
 */
public final class TreasuryCurveRepository {

    public static final String DEFAULT_RESOURCE = "/data/market/ust_par_yield_curve_2026.csv";
    public static final String SOURCE = "U.S. Department of the Treasury, Daily Treasury Par Yield Curve Rates "
            + "(home.treasury.gov), downloaded 2026-12-06";

    private static final Pattern TENOR = Pattern.compile("^([0-9]+(?:\\.[0-9]+)?)\\s*(mo|month|months|yr|year|years)$");
    private static final DateTimeFormatter US_DATE = DateTimeFormatter.ofPattern("MM/dd/yyyy", Locale.ROOT);
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);

    public record TenorColumn(String label, BigDecimal years) {
    }

    public record Snapshot(LocalDate date, List<CurveBootstrapper.Quote> quotes, List<String> labels) {
    }

    public record LoadReport(int rowsRead, int rowsLoaded, List<String> errors) {
    }

    private final NavigableMap<LocalDate, Snapshot> snapshots;
    private final List<TenorColumn> columns;
    private final LoadReport loadReport;
    private final Map<LocalDate, CurveBootstrapper.Result> cache = new ConcurrentHashMap<>();

    private TreasuryCurveRepository(NavigableMap<LocalDate, Snapshot> snapshots, List<TenorColumn> columns,
                                    LoadReport report) {
        this.snapshots = Collections.unmodifiableNavigableMap(snapshots);
        this.columns = List.copyOf(columns);
        this.loadReport = report;
    }

    public static TreasuryCurveRepository loadDefault() {
        try (InputStream in = TreasuryCurveRepository.class.getResourceAsStream(DEFAULT_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing market data resource " + DEFAULT_RESOURCE);
            }
            return parse(in);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read market data", e);
        }
    }

    public static TreasuryCurveRepository parse(InputStream in) throws IOException {
        Csv.Table table = Csv.parse(in, 50_000);
        List<String> header = table.header();
        if (header.isEmpty() || !header.get(0).equals("date")) {
            throw new InvalidInputException("file", "first column must be 'Date'");
        }
        List<TenorColumn> cols = new ArrayList<>();
        for (int i = 1; i < header.size(); i++) {
            cols.add(new TenorColumn(header.get(i), parseTenor(header.get(i))));
        }
        NavigableMap<LocalDate, Snapshot> map = new TreeMap<>();
        List<String> errors = new ArrayList<>();
        for (Csv.Row row : table.rows()) {
            try {
                LocalDate date = parseDate(row.get("date"));
                if (map.containsKey(date)) {
                    throw new IllegalArgumentException("duplicate date " + date);
                }
                List<CurveBootstrapper.Quote> quotes = new ArrayList<>();
                List<String> labels = new ArrayList<>();
                for (TenorColumn col : cols) {
                    String cell = row.get(col.label());
                    if (cell == null || cell.isEmpty() || cell.equalsIgnoreCase("N/A")) {
                        continue;
                    }
                    BigDecimal pct = new BigDecimal(cell);
                    if (pct.abs().compareTo(BigDecimal.valueOf(50)) > 0) {
                        throw new IllegalArgumentException("implausible rate " + cell + "% for " + col.label());
                    }
                    quotes.add(new CurveBootstrapper.Quote(col.years(), pct.movePointLeft(2)));
                    labels.add(prettyLabel(col.label()));
                }
                if (quotes.size() < 2) {
                    throw new IllegalArgumentException("fewer than 2 tenors");
                }
                map.put(date, new Snapshot(date, List.copyOf(quotes), List.copyOf(labels)));
            } catch (RuntimeException e) {
                errors.add("line " + row.lineNumber() + ": " + e.getMessage());
            }
        }
        if (map.isEmpty()) {
            throw new InvalidInputException("file", "no valid curve rows; first errors: "
                    + errors.subList(0, Math.min(3, errors.size())));
        }
        return new TreasuryCurveRepository(map, cols,
                new LoadReport(table.rows().size(), map.size(), List.copyOf(errors)));
    }

    public static BigDecimal parseTenor(String label) {
        Matcher m = TENOR.matcher(label.trim().toLowerCase(Locale.ROOT));
        if (!m.matches()) {
            throw new InvalidInputException("header", "unrecognised tenor column '" + label + "'");
        }
        BigDecimal n = new BigDecimal(m.group(1));
        return m.group(2).startsWith("y") ? n : n.divide(TWELVE, 12, RoundingMode.HALF_EVEN);
    }

    private static String prettyLabel(String label) {
        Matcher m = TENOR.matcher(label.trim().toLowerCase(Locale.ROOT));
        if (!m.matches()) {
            return label;
        }
        return m.group(1) + (m.group(2).startsWith("y") ? "Y" : "M");
    }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isEmpty()) {
            throw new IllegalArgumentException("missing date");
        }
        try {
            return s.contains("/") ? LocalDate.parse(s, US_DATE) : LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("invalid date '" + s + "'");
        }
    }

    public List<LocalDate> dates() {
        return List.copyOf(snapshots.keySet());
    }

    public LocalDate latestDate() {
        return snapshots.lastKey();
    }

    public List<TenorColumn> columns() {
        return columns;
    }

    public LoadReport loadReport() {
        return loadReport;
    }

    public NavigableMap<LocalDate, Snapshot> snapshots() {
        return snapshots;
    }

    /** Snapshot for a date; if the date is not a publication day, the latest earlier one (no look-ahead). */
    public Snapshot snapshotOnOrBefore(LocalDate date) {
        Map.Entry<LocalDate, Snapshot> e = snapshots.floorEntry(date);
        if (e == null) {
            throw new InvalidInputException("curveDate", "no Treasury curve on or before " + date + "; data starts "
                    + snapshots.firstKey());
        }
        return e.getValue();
    }

    public CurveBootstrapper.Result curve(LocalDate date) {
        Snapshot s = snapshotOnOrBefore(date);
        return cache.computeIfAbsent(s.date(),
                d -> CurveBootstrapper.bootstrap(s.quotes(), CurveBootstrapper.QuoteType.PAR));
    }
}

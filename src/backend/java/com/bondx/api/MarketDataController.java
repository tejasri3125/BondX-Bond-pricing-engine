package com.bondx.api;

import com.bondx.api.dto.PriceRequest;
import com.bondx.engine.curve.CurveBootstrapper;
import com.bondx.engine.curve.YieldCurve;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.Precision;
import com.bondx.io.Csv;
import com.bondx.marketdata.TreasuryCurveRepository;
import com.bondx.service.PricingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Real Treasury market data, curve bootstrapping and curve analytics. */
@RestController
@RequestMapping("/api/v1/market")
public class MarketDataController {

    public record CurveSummary(String source, LocalDate firstDate, LocalDate latestDate, int dates,
                               List<String> tenors, List<LocalDate> availableDates, int rejectedRows) {
    }

    public record QuoteRow(String label, BigDecimal tenorYears, BigDecimal rate) {
    }

    public record CurveRowDto(BigDecimal tenorYears, BigDecimal parYield, BigDecimal discountFactor,
                              BigDecimal zeroRateContinuous, BigDecimal zeroRateSemiAnnual, BigDecimal forwardRate,
                              boolean inputNode) {
    }

    public record CurveResponse(LocalDate date, String source, String quoteType, List<QuoteRow> quotes,
                                List<CurveRowDto> curve) {
    }

    public record HistoryPoint(LocalDate date, Map<String, BigDecimal> rates, BigDecimal spread2s10s,
                               BigDecimal spread3m10y) {
    }

    public record BootstrapRequest(String quoteType, List<PriceRequest.QuoteDto> quotes) {
    }

    private final TreasuryCurveRepository repo;

    public MarketDataController(TreasuryCurveRepository repo) {
        this.repo = repo;
    }

    @GetMapping("/curves")
    public CurveSummary summary() {
        List<String> labels = repo.snapshots().lastEntry().getValue().labels();
        return new CurveSummary(TreasuryCurveRepository.SOURCE, repo.dates().get(0), repo.latestDate(),
                repo.dates().size(), labels, repo.dates(), repo.loadReport().errors().size());
    }

    @GetMapping("/curves/{date}")
    public CurveResponse curve(@PathVariable LocalDate date) {
        TreasuryCurveRepository.Snapshot snap = repo.snapshotOnOrBefore(date);
        CurveBootstrapper.Result r = repo.curve(snap.date());
        List<QuoteRow> quotes = new ArrayList<>();
        for (int i = 0; i < snap.quotes().size(); i++) {
            CurveBootstrapper.Quote q = snap.quotes().get(i);
            quotes.add(new QuoteRow(snap.labels().get(i), q.tenorYears().stripTrailingZeros(), Precision.yield(q.rate())));
        }
        return new CurveResponse(snap.date(), TreasuryCurveRepository.SOURCE, "PAR", quotes, rows(r));
    }

    @GetMapping("/history")
    public List<HistoryPoint> history(@RequestParam(defaultValue = "3M,2Y,5Y,10Y,30Y") List<String> tenors) {
        if (tenors.size() > 20) {
            throw new InvalidInputException("tenors", "at most 20 tenors");
        }
        List<HistoryPoint> out = new ArrayList<>();
        for (TreasuryCurveRepository.Snapshot s : repo.snapshots().values()) {
            Map<String, BigDecimal> byLabel = new LinkedHashMap<>();
            for (int i = 0; i < s.labels().size(); i++) {
                byLabel.put(s.labels().get(i), s.quotes().get(i).rate());
            }
            Map<String, BigDecimal> selected = new LinkedHashMap<>();
            for (String t : tenors) {
                BigDecimal v = byLabel.get(t.trim().toUpperCase());
                if (v != null) {
                    selected.put(t.trim().toUpperCase(), v);
                }
            }
            BigDecimal s2s10s = diff(byLabel.get("10Y"), byLabel.get("2Y"));
            BigDecimal s3m10y = diff(byLabel.get("10Y"), byLabel.get("3M"));
            out.add(new HistoryPoint(s.date(), selected, s2s10s, s3m10y));
        }
        return out;
    }

    @PostMapping("/bootstrap")
    public CurveResponse bootstrap(@RequestBody BootstrapRequest req) {
        if (req == null || req.quotes() == null) {
            throw new InvalidInputException("quotes", "are required");
        }
        CurveBootstrapper.QuoteType type = PricingService.parseQuoteType(req.quoteType());
        List<CurveBootstrapper.Quote> quotes = req.quotes().stream()
                .map(q -> new CurveBootstrapper.Quote(q == null ? null : q.tenorYears(), q == null ? null : q.rate()))
                .toList();
        return toResponse(CurveBootstrapper.bootstrap(quotes, type), "CUSTOM");
    }

    /** Upload a custom curve as CSV with columns {@code tenor_years,rate} (decimal rates). */
    @PostMapping(value = "/bootstrap-csv", consumes = "multipart/form-data")
    public CurveResponse bootstrapCsv(@RequestPart("file") MultipartFile file,
                                      @RequestParam(defaultValue = "PAR") String quoteType) throws IOException {
        Csv.Table t = Csv.parse(file.getInputStream(), 500);
        List<CurveBootstrapper.Quote> quotes = new ArrayList<>();
        for (Csv.Row r : t.rows()) {
            try {
                quotes.add(new CurveBootstrapper.Quote(new BigDecimal(r.get("tenor_years")), new BigDecimal(r.get("rate"))));
            } catch (RuntimeException e) {
                throw new InvalidInputException("file", "line " + r.lineNumber()
                        + ": expected numeric tenor_years and rate columns");
            }
        }
        return toResponse(CurveBootstrapper.bootstrap(quotes, PricingService.parseQuoteType(quoteType)), "UPLOAD");
    }

    private static CurveResponse toResponse(CurveBootstrapper.Result r, String source) {
        List<QuoteRow> quotes = r.quotes().stream()
                .map(q -> new QuoteRow(q.tenorYears().stripTrailingZeros().toPlainString() + "Y",
                        q.tenorYears().stripTrailingZeros(), Precision.yield(q.rate())))
                .toList();
        return new CurveResponse(null, source, r.quoteType().name(), quotes, rows(r));
    }

    static List<CurveRowDto> rows(CurveBootstrapper.Result r) {
        YieldCurve c = r.curve();
        List<CurveRowDto> out = new ArrayList<>();
        BigDecimal prevT = BigDecimal.ZERO;
        for (CurveBootstrapper.CurveRow row : r.rows()) {
            BigDecimal fwd = prevT.signum() == 0 ? row.zeroRateContinuous() : c.forwardRate(prevT, row.tenorYears());
            out.add(new CurveRowDto(row.tenorYears().stripTrailingZeros(),
                    row.parYield() == null ? null : Precision.yield(row.parYield()),
                    Precision.factor(row.discountFactor()), Precision.yield(row.zeroRateContinuous()),
                    Precision.yield(row.zeroRateSemiAnnual()), Precision.yield(fwd), row.inputNode()));
            prevT = row.tenorYears();
        }
        return out;
    }

    private static BigDecimal diff(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? null : a.subtract(b);
    }
}

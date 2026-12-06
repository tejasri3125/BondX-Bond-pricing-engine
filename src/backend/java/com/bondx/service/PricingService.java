package com.bondx.service;

import com.bondx.api.dto.PriceRequest;
import com.bondx.api.dto.PriceResponse;
import com.bondx.engine.bond.TermSheet;
import com.bondx.engine.curve.CurveBootstrapper;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.BondCashFlows;
import com.bondx.engine.pricing.BondPricer;
import com.bondx.engine.pricing.CashFlow;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.engine.pricing.PricingResult.PricingMode;
import com.bondx.engine.risk.KeyRateAnalyzer;
import com.bondx.engine.risk.RiskCalculator;
import com.bondx.engine.schedule.CouponPeriod;
import com.bondx.engine.schedule.CouponSchedule;
import com.bondx.marketdata.TreasuryCurveRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Application service: turns API requests into engine calls and engine results into rounded API responses.
 * Holds no mutable state; the only shared object is the immutable market-data repository.
 */
@Service
public class PricingService {

    public static final List<Integer> DEFAULT_SHIFTS = List.of(-300, -200, -150, -100, -50, -25, 0, 25, 50, 100, 150,
            200, 300);
    public static final String ROUNDING_POLICY = "Internal: 34 significant digits (decimal128), HALF_EVEN. "
            + "Output: prices 6dp, amounts 2dp, yields 10dp, risk 6dp, HALF_EVEN; clean = round(dirty) - round(accrued).";

    private final TreasuryCurveRepository curves;

    public PricingService(TreasuryCurveRepository curves) {
        this.curves = curves;
    }

    /** Engine-level pricing of a request (full precision). */
    public record Priced(PricingResult result, CurveContext curve) {
    }

    public record CurveContext(LocalDate curveDate, CurveBootstrapper.Result bootstrap) {
    }

    public Priced priceRaw(PriceRequest req) {
        if (req == null || req.termSheet() == null) {
            throw new InvalidInputException("termSheet", "is required");
        }
        if (req.mode() == null) {
            throw new InvalidInputException("mode", "is required (YIELD, PRICE or CURVE)");
        }
        TermSheet ts = req.termSheet().toTermSheet();
        LocalDate settlement = resolveSettlement(req, ts);
        return switch (req.mode()) {
            case YIELD -> new Priced(BondPricer.priceFromYield(ts, settlement, req.yield()), null);
            case PRICE -> new Priced(BondPricer.priceFromClean(ts, settlement, req.cleanPrice()), null);
            case CURVE -> {
                CurveContext ctx = resolveCurve(req.curve(), settlement);
                yield new Priced(BondPricer.priceFromCurve(ts, settlement, ctx.bootstrap().curve(), req.zSpread()), ctx);
            }
        };
    }

    public PriceResponse price(PriceRequest req) {
        long t0 = System.nanoTime();
        Priced priced = priceRaw(req);
        PricingResult r = priced.result();
        boolean detail = req.detail() == null || req.detail();

        RiskCalculator.RiskMetrics m = RiskCalculator.metrics(r);
        List<PriceResponse.Scenario> scenarios = null;
        List<PriceResponse.CashFlowRow> flows = null;
        PriceResponse.KeyRates keyRates = null;
        if (detail) {
            List<Integer> shifts = req.scenarioShiftsBp() == null || req.scenarioShiftsBp().isEmpty()
                    ? DEFAULT_SHIFTS : req.scenarioShiftsBp();
            if (shifts.size() > 100 || shifts.stream().anyMatch(s -> s == null || Math.abs(s) > 5000)) {
                throw new InvalidInputException("scenarioShiftsBp", "at most 100 shifts, each within +/-5000bp");
            }
            scenarios = new ArrayList<>();
            for (RiskCalculator.Scenario s : RiskCalculator.scenarios(r, shifts)) {
                scenarios.add(new PriceResponse.Scenario(s.shiftBp(), Precision.yield(s.yield()),
                        Precision.price(s.fullRepriceDirty()), Precision.price(s.durationApprox()),
                        Precision.price(s.durationConvexityApprox()), Precision.risk(s.pctChange())));
            }
            flows = cashFlowRows(r);
            if (priced.curve() != null) {
                CurveBootstrapper.Result b = priced.curve().bootstrap();
                KeyRateAnalyzer.Result kr = KeyRateAnalyzer.analyze(r.cashFlows(), b.quotes(), b.quoteType(),
                        r.zSpread());
                List<PriceResponse.KeyRate> rows = kr.keyRates().stream()
                        .map(k -> new PriceResponse.KeyRate(k.tenorYears().stripTrailingZeros(),
                                Precision.risk(k.duration()), Precision.risk(k.dv01Per100())))
                        .toList();
                keyRates = new PriceResponse.KeyRates(priced.curve().curveDate(), rows,
                        Precision.risk(kr.parallelDuration()), Precision.risk(kr.sumOfKeyRates()));
            }
        }
        long micros = (System.nanoTime() - t0) / 1_000;
        return new PriceResponse(r.cashFlows().termSheet().id(), r.mode(), r.cashFlows().settlement(),
                pricing(r), risk(m), scenarios, keyRates, flows, scheduleInfo(r.cashFlows()),
                new PriceResponse.Diagnostics(r.solver() == null ? "NONE" : r.solver().method().name(),
                        r.solver() == null ? 0 : r.solver().iterations(), micros,
                        priced.curve() == null ? null : priced.curve().curveDate(), ROUNDING_POLICY));
    }

    static PriceResponse.Pricing pricing(PricingResult r) {
        BigDecimal face = r.cashFlows().termSheet().faceValue();
        BigDecimal dirty = Precision.price(r.dirtyPrice());
        BigDecimal accrued = Precision.price(r.accrued());
        BigDecimal clean = Precision.displayedClean(r.dirtyPrice(), r.accrued());
        BigDecimal settlementAmount = Precision.amount(r.dirtyPrice().multiply(face, Precision.MC)
                .divide(Precision.HUNDRED, Precision.MC));
        BigDecimal accruedAmount = Precision.amount(r.accrued().multiply(face, Precision.MC)
                .divide(Precision.HUNDRED, Precision.MC));
        // principal = settlement - accrued so the cash amounts also add up exactly
        BigDecimal principalAmount = settlementAmount.subtract(accruedAmount);
        return new PriceResponse.Pricing(clean, dirty, accrued, r.cashFlows().accruedDays(), Precision.yield(r.yield()),
                r.zSpread() == null ? null : Precision.yield(r.zSpread()), r.cashFlows().exCoupon(), face,
                settlementAmount, principalAmount, accruedAmount);
    }

    static PriceResponse.Risk risk(RiskCalculator.RiskMetrics m) {
        return new PriceResponse.Risk(Precision.risk(m.macaulayDuration()), Precision.risk(m.modifiedDuration()),
                Precision.risk(m.convexity()),
                m.effectiveDuration() == null ? null : Precision.risk(m.effectiveDuration()),
                m.effectiveConvexity() == null ? null : Precision.risk(m.effectiveConvexity()),
                Precision.risk(m.dv01Per100()), Precision.amount(m.dv01Position()), Precision.risk(m.yieldElasticity()));
    }

    static List<PriceResponse.CashFlowRow> cashFlowRows(PricingResult r) {
        BigDecimal face = r.cashFlows().termSheet().faceValue();
        List<PriceResponse.CashFlowRow> out = new ArrayList<>();
        int i = 0;
        for (PricingResult.FlowValue fv : r.flowValues()) {
            CashFlow f = fv.flow();
            out.add(new PriceResponse.CashFlowRow(i++, f.type().name(), f.accrualStart(), f.accrualEnd(),
                    f.paymentDate(), Precision.price(f.amountPer100()),
                    Precision.amount(f.amountPer100().multiply(face, Precision.MC).divide(Precision.HUNDRED,
                            Precision.MC)),
                    Precision.risk(f.periods()), Precision.risk(f.years()), Precision.factor(fv.discountFactor()),
                    Precision.price(fv.presentValue())));
        }
        return out;
    }

    static PriceResponse.ScheduleInfo scheduleInfo(BondCashFlows cf) {
        CouponSchedule s = cf.schedule();
        int regular = (int) s.periods().stream().filter(CouponPeriod::regular).count();
        CouponPeriod cur = s.periods().get(cf.currentPeriodIndex());
        return new PriceResponse.ScheduleInfo(s.size(), regular, s.first().regular(), s.last().regular(),
                cf.currentPeriodIndex(), cur.start(), cur.end(), cf.flows().size());
    }

    LocalDate resolveSettlement(PriceRequest req, TermSheet ts) {
        if (req.settlementDate() != null) {
            return req.settlementDate();
        }
        if (req.tradeDate() == null) {
            throw new InvalidInputException("settlementDate", "settlementDate or tradeDate is required");
        }
        int lag = req.settlementDays() == null ? 1 : req.settlementDays();
        if (lag < 0 || lag > 30) {
            throw new InvalidInputException("settlementDays", "must be between 0 and 30");
        }
        return ts.calendar().addBusinessDays(req.tradeDate(), lag);
    }

    public CurveContext resolveCurve(PriceRequest.CurveSpec spec, LocalDate settlement) {
        String source = spec == null || spec.source() == null ? "TREASURY" : spec.source().toUpperCase();
        switch (source) {
            case "TREASURY" -> {
                LocalDate requested = spec == null || spec.date() == null ? settlement : spec.date();
                TreasuryCurveRepository.Snapshot snap = curves.snapshotOnOrBefore(requested);
                return new CurveContext(snap.date(), curves.curve(snap.date()));
            }
            case "CUSTOM" -> {
                if (spec.quotes() == null || spec.quotes().isEmpty()) {
                    throw new InvalidInputException("curve.quotes", "required for a CUSTOM curve");
                }
                CurveBootstrapper.QuoteType type = parseQuoteType(spec.quoteType());
                List<CurveBootstrapper.Quote> quotes = spec.quotes().stream()
                        .map(q -> new CurveBootstrapper.Quote(q == null ? null : q.tenorYears(),
                                q == null ? null : q.rate()))
                        .toList();
                return new CurveContext(spec.date(), CurveBootstrapper.bootstrap(quotes, type));
            }
            default -> throw new InvalidInputException("curve.source", "must be TREASURY or CUSTOM");
        }
    }

    public static CurveBootstrapper.QuoteType parseQuoteType(String s) {
        if (s == null || s.isBlank()) {
            return CurveBootstrapper.QuoteType.PAR;
        }
        try {
            return CurveBootstrapper.QuoteType.valueOf(s.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new InvalidInputException("curve.quoteType", "must be PAR or ZERO");
        }
    }

    public TreasuryCurveRepository curves() {
        return curves;
    }

    /** Convenience used by tests and batch: resolve a mode-less engine call. */
    public static PricingMode modeOf(String s) {
        try {
            return PricingMode.valueOf(s.trim().toUpperCase());
        } catch (RuntimeException e) {
            throw new InvalidInputException("mode", "must be YIELD, PRICE or CURVE");
        }
    }
}

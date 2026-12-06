package com.bondx.api.dto;

import com.bondx.engine.pricing.PricingResult.PricingMode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Pricing response. All numbers are rounded once, here, according to {@code Precision}. */
public record PriceResponse(
        String id,
        PricingMode mode,
        LocalDate settlementDate,
        Pricing pricing,
        Risk risk,
        List<Scenario> scenarios,
        KeyRates keyRates,
        List<CashFlowRow> cashFlows,
        ScheduleInfo schedule,
        Diagnostics diagnostics) {

    public record Pricing(BigDecimal cleanPrice, BigDecimal dirtyPrice, BigDecimal accruedInterest, long accruedDays,
                          BigDecimal yield, BigDecimal zSpread, boolean exCoupon, BigDecimal faceValue,
                          BigDecimal settlementAmount, BigDecimal principalAmount, BigDecimal accruedAmount) {
    }

    public record Risk(BigDecimal macaulayDuration, BigDecimal modifiedDuration, BigDecimal convexity,
                       BigDecimal effectiveDuration, BigDecimal effectiveConvexity, BigDecimal dv01Per100,
                       BigDecimal dv01Position, BigDecimal yieldElasticity) {
    }

    public record Scenario(int shiftBp, BigDecimal yield, BigDecimal fullRepriceDirty, BigDecimal durationApprox,
                           BigDecimal durationConvexityApprox, BigDecimal pctChange) {
    }

    public record KeyRates(LocalDate curveDate, List<KeyRate> rates, BigDecimal parallelDuration,
                           BigDecimal sumOfKeyRates) {
    }

    public record KeyRate(BigDecimal tenorYears, BigDecimal duration, BigDecimal dv01Per100) {
    }

    public record CashFlowRow(int index, String type, LocalDate accrualStart, LocalDate accrualEnd,
                              LocalDate paymentDate, BigDecimal amountPer100, BigDecimal amount, BigDecimal periods,
                              BigDecimal years, BigDecimal discountFactor, BigDecimal presentValue) {
    }

    public record ScheduleInfo(int totalPeriods, int regularPeriods, boolean firstPeriodRegular,
                               boolean lastPeriodRegular, int currentPeriodIndex, LocalDate previousCouponDate,
                               LocalDate nextCouponDate, int remainingFlows) {
    }

    public record Diagnostics(String solverMethod, int solverIterations, long computeMicros, LocalDate curveDate,
                              String roundingPolicy) {
    }
}

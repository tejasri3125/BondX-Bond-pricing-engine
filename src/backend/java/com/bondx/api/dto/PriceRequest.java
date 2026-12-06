package com.bondx.api.dto;

import com.bondx.engine.pricing.PricingResult.PricingMode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Pricing request.
 *
 * @param termSheet         the bond
 * @param settlementDate    explicit settlement date; if absent, {@code tradeDate + settlementDays} business days
 * @param tradeDate         trade date (used when settlementDate is absent)
 * @param settlementDays    T+n settlement lag in business days (default 1)
 * @param mode              YIELD (yield -> price), PRICE (clean price -> yield) or CURVE (curve + z-spread -> price)
 * @param yield             decimal yield for YIELD mode
 * @param cleanPrice        clean price per 100 face for PRICE mode
 * @param curve             curve specification for CURVE mode
 * @param zSpread           decimal z-spread over the curve (CURVE mode; default 0)
 * @param scenarioShiftsBp  parallel yield shifts for scenario analysis (default -300..+300bp)
 * @param detail            false to skip cash flows, scenarios and key rates (lean batch path)
 */
public record PriceRequest(
        TermSheetDto termSheet,
        LocalDate settlementDate,
        LocalDate tradeDate,
        Integer settlementDays,
        PricingMode mode,
        BigDecimal yield,
        BigDecimal cleanPrice,
        CurveSpec curve,
        BigDecimal zSpread,
        List<Integer> scenarioShiftsBp,
        Boolean detail) {

    /**
     * @param source    TREASURY (real par curve for {@code date}, or the latest earlier publication) or CUSTOM
     * @param date      curve date for TREASURY (default: settlement date)
     * @param quoteType PAR or ZERO for CUSTOM quotes
     * @param quotes    CUSTOM quotes
     */
    public record CurveSpec(String source, LocalDate date, String quoteType, List<QuoteDto> quotes) {
    }

    public record QuoteDto(BigDecimal tenorYears, BigDecimal rate) {
    }
}

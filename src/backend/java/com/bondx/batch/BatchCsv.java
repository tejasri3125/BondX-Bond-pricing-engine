package com.bondx.batch;

import com.bondx.api.dto.PriceRequest;
import com.bondx.api.dto.TermSheetDto;
import com.bondx.engine.bond.BondType;
import com.bondx.engine.bond.YieldConvention;
import com.bondx.engine.calendar.BusinessDayConvention;
import com.bondx.engine.daycount.DayCountConvention;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.pricing.PricingResult.PricingMode;
import com.bondx.engine.schedule.Frequency;
import com.bondx.engine.schedule.StubType;
import com.bondx.io.Csv;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * CSV <-> batch pricing rows. One row = one bond + pricing instruction. A malformed row becomes an error item for
 * that row only; it never aborts the batch.
 *
 * <p>Columns (header names, case-insensitive; only the first block is mandatory):
 * {@code id, bond_type, coupon_rate, maturity_date, dated_date, settlement_date, mode, yield | clean_price | curve_date}
 * and optionally {@code face_value, frequency, day_count, first_coupon_date, penultimate_coupon_date, stub_type,
 * end_of_month, business_day_convention, ex_coupon_days, redemption_pct, yield_convention, z_spread}.
 * Rates are decimals (0.0525 = 5.25%).
 */
public final class BatchCsv {

    public static final int MAX_ROWS = 100_000;

    public static final List<String> COLUMNS = List.of("id", "bond_type", "face_value", "coupon_rate", "frequency",
            "day_count", "dated_date", "maturity_date", "settlement_date", "first_coupon_date",
            "penultimate_coupon_date", "stub_type", "end_of_month", "business_day_convention", "ex_coupon_days",
            "redemption_pct", "yield_convention", "mode", "yield", "clean_price", "curve_date", "z_spread");

    /** A parsed row: either a request or the reason it could not be parsed. */
    public record Item(int row, String id, PriceRequest request, String parseError) {
    }

    private static final Map<String, DayCountConvention> DAY_COUNT_ALIASES = Map.ofEntries(
            Map.entry("ACT/360", DayCountConvention.ACT_360), Map.entry("A360", DayCountConvention.ACT_360),
            Map.entry("ACT/365", DayCountConvention.ACT_365F), Map.entry("ACT/365F", DayCountConvention.ACT_365F),
            Map.entry("ACT/ACT", DayCountConvention.ACT_ACT_ICMA),
            Map.entry("ACT/ACT ICMA", DayCountConvention.ACT_ACT_ICMA),
            Map.entry("ACT/ACT ISDA", DayCountConvention.ACT_ACT_ISDA),
            Map.entry("30/360", DayCountConvention.THIRTY_360_US),
            Map.entry("30E/360", DayCountConvention.THIRTY_E_360));

    private BatchCsv() {
    }

    public static List<Item> parse(Csv.Table table) {
        if (!table.header().contains("id") && !table.header().contains("maturity_date")) {
            throw new InvalidInputException("file", "header must contain the BondX batch columns; download the "
                    + "template from /api/v1/batch/template");
        }
        List<Item> out = new ArrayList<>(table.rows().size());
        for (Csv.Row r : table.rows()) {
            String id = r.has("id") ? r.get("id") : "row-" + r.lineNumber();
            try {
                out.add(new Item(r.lineNumber(), id, toRequest(r, id), null));
            } catch (InvalidInputException e) {
                out.add(new Item(r.lineNumber(), id, null, e.getMessage()));
            } catch (RuntimeException e) {
                out.add(new Item(r.lineNumber(), id, null, e.getClass().getSimpleName() + ": " + e.getMessage()));
            }
        }
        return out;
    }

    static PriceRequest toRequest(Csv.Row r, String id) {
        TermSheetDto ts = new TermSheetDto(
                id,
                enumOf(BondType.class, r.get("bond_type"), "bond_type"),
                dec(r, "face_value"),
                dec(r, "coupon_rate"),
                frequency(r.get("frequency")),
                dayCount(r.get("day_count")),
                date(r, "dated_date"),
                date(r, "maturity_date"),
                date(r, "first_coupon_date"),
                date(r, "penultimate_coupon_date"),
                enumOf(StubType.class, r.get("stub_type"), "stub_type"),
                bool(r.get("end_of_month")),
                enumOf(BusinessDayConvention.class, r.get("business_day_convention"), "business_day_convention"),
                null,
                r.has("ex_coupon_days") ? Integer.valueOf(r.get("ex_coupon_days")) : null,
                dec(r, "redemption_pct"),
                enumOf(YieldConvention.class, r.get("yield_convention"), "yield_convention"));
        PricingMode mode = enumOf(PricingMode.class, r.get("mode"), "mode");
        if (mode == null) {
            mode = r.has("clean_price") ? PricingMode.PRICE : r.has("yield") ? PricingMode.YIELD : PricingMode.CURVE;
        }
        PriceRequest.CurveSpec curve = mode == PricingMode.CURVE
                ? new PriceRequest.CurveSpec("TREASURY", date(r, "curve_date"), null, null) : null;
        return new PriceRequest(ts, date(r, "settlement_date"), null, null, mode, dec(r, "yield"),
                dec(r, "clean_price"), curve, dec(r, "z_spread"), null, Boolean.FALSE);
    }

    private static BigDecimal dec(Csv.Row r, String col) {
        if (!r.has(col)) {
            return null;
        }
        String v = r.get(col);
        if (v.length() > 40) {
            throw new InvalidInputException(col, "value too long");
        }
        try {
            BigDecimal d = new BigDecimal(v);
            if (Math.abs(d.scale()) > 40) {
                throw new InvalidInputException(col, "exponent out of range: " + v);
            }
            return d;
        } catch (NumberFormatException e) {
            throw new InvalidInputException(col, "not a number: '" + v + "'");
        }
    }

    private static LocalDate date(Csv.Row r, String col) {
        if (!r.has(col)) {
            return null;
        }
        try {
            return LocalDate.parse(r.get(col));
        } catch (DateTimeParseException e) {
            throw new InvalidInputException(col, "expected an ISO date (yyyy-MM-dd), got '" + r.get(col) + "'");
        }
    }

    private static Boolean bool(String v) {
        if (v == null || v.isEmpty()) {
            return null;
        }
        return switch (v.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "y", "1" -> Boolean.TRUE;
            case "false", "no", "n", "0" -> Boolean.FALSE;
            default -> throw new InvalidInputException("end_of_month", "expected true/false, got '" + v + "'");
        };
    }

    private static Frequency frequency(String v) {
        if (v == null || v.isEmpty()) {
            return null;
        }
        if (v.chars().allMatch(Character::isDigit) && v.length() <= 3) {
            try {
                return Frequency.ofPerYear(Integer.parseInt(v));
            } catch (IllegalArgumentException e) {
                throw new InvalidInputException("frequency", e.getMessage());
            }
        }
        return enumOf(Frequency.class, v, "frequency");
    }

    private static DayCountConvention dayCount(String v) {
        if (v == null || v.isEmpty()) {
            return null;
        }
        DayCountConvention alias = DAY_COUNT_ALIASES.get(v.toUpperCase(Locale.ROOT));
        return alias != null ? alias : enumOf(DayCountConvention.class, v, "day_count");
    }

    public static <E extends Enum<E>> E enumOf(Class<E> type, String v, String field) {
        if (v == null || v.isEmpty()) {
            return null;
        }
        String norm = v.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        try {
            return Enum.valueOf(type, norm);
        } catch (IllegalArgumentException e) {
            List<String> allowed = new ArrayList<>();
            for (E c : type.getEnumConstants()) {
                allowed.add(c.name());
            }
            throw new InvalidInputException(field, "'" + v + "' is not one of " + allowed);
        }
    }

    /** Results as CSV (used for export and the evaluation output file). */
    public static String write(List<BatchPricingService.Row> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("row,id,status,mode,settlement_date,clean_price,dirty_price,accrued_interest,yield,z_spread,")
                .append("macaulay_duration,modified_duration,convexity,dv01_per_100,settlement_amount,error\n");
        for (BatchPricingService.Row r : rows) {
            sb.append(r.row()).append(',')
                    .append(Csv.escape(r.id())).append(',')
                    .append(r.status()).append(',')
                    .append(s(r.mode())).append(',')
                    .append(s(r.settlementDate())).append(',')
                    .append(s(r.cleanPrice())).append(',')
                    .append(s(r.dirtyPrice())).append(',')
                    .append(s(r.accruedInterest())).append(',')
                    .append(s(r.yield())).append(',')
                    .append(s(r.zSpread())).append(',')
                    .append(s(r.macaulayDuration())).append(',')
                    .append(s(r.modifiedDuration())).append(',')
                    .append(s(r.convexity())).append(',')
                    .append(s(r.dv01Per100())).append(',')
                    .append(s(r.settlementAmount())).append(',')
                    .append(Csv.escape(r.error())).append('\n');
        }
        return sb.toString();
    }

    private static String s(Object o) {
        if (o == null) {
            return "";
        }
        return o instanceof BigDecimal b ? b.toPlainString() : Csv.escape(o.toString());
    }

    public static String template() {
        return String.join(",", COLUMNS) + "\n"
                + "UST-4.625-2033,FIXED,1000000,0.04625,2,ACT/ACT ICMA,2026-11-30,2033-11-30,2026-12-04,,,SHORT_FIRST,"
                + "true,FOLLOWING,0,100,STREET,YIELD,0.0465,,,\n"
                + "CORP-30360,FIXED,500000,0.0575,2,30/360,2025-02-15,2035-02-15,2026-12-04,,,SHORT_FIRST,false,"
                + "MODIFIED_FOLLOWING,0,100,STREET,PRICE,,98.75,,\n"
                + "ZERO-10Y,ZERO,1000000,0,2,ACT/ACT ICMA,2026-01-15,2036-01-15,2026-12-04,,,SHORT_FIRST,false,"
                + "FOLLOWING,0,100,COMPOUNDED,CURVE,,,2026-12-03,0.0015\n";
    }
}

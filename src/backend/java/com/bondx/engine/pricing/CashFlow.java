package com.bondx.engine.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A future cash flow of a bond as seen from a settlement date. Amounts are per 100 face value.
 *
 * @param type          COUPON or PRINCIPAL
 * @param accrualStart  start of the accrual period (coupons) / maturity (principal)
 * @param accrualEnd    end of the accrual period (the unadjusted scheduled date)
 * @param paymentDate   business-day adjusted payment date
 * @param amountPer100  cash amount per 100 face
 * @param periods       time from settlement in coupon periods (the yield-discounting exponent)
 * @param years         time from settlement to the payment date in years, ACT/365F (curve discounting)
 */
public record CashFlow(Type type, LocalDate accrualStart, LocalDate accrualEnd, LocalDate paymentDate,
                       BigDecimal amountPer100, BigDecimal periods, BigDecimal years) {

    public enum Type { COUPON, PRINCIPAL }
}

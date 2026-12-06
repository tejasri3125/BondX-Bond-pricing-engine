package com.bondx.engine.calendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * Business-day calendar: Saturdays and Sundays plus an explicit holiday list supplied with the term sheet.
 *
 * <p>Deliberately no built-in holiday tables: holidays are market data that change every year, so they are an
 * input, not code. Immutable and thread-safe.
 */
public final class HolidayCalendar {

    public static final HolidayCalendar WEEKENDS_ONLY = new HolidayCalendar(Set.of());

    /** Guard against unbounded loops on adversarial calendars (e.g. every day marked a holiday). */
    private static final int MAX_SCAN_DAYS = 3660;

    private final Set<LocalDate> holidays;

    public HolidayCalendar(Collection<LocalDate> holidays) {
        this.holidays = Collections.unmodifiableSet(new TreeSet<>(holidays));
    }

    public Set<LocalDate> holidays() {
        return holidays;
    }

    public boolean isBusinessDay(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && !holidays.contains(date);
    }

    public LocalDate nextBusinessDay(LocalDate date) {
        LocalDate d = date;
        for (int i = 0; i < MAX_SCAN_DAYS; i++) {
            if (isBusinessDay(d)) {
                return d;
            }
            d = d.plusDays(1);
        }
        throw new IllegalArgumentException("No business day found within " + MAX_SCAN_DAYS + " days after " + date);
    }

    public LocalDate previousBusinessDay(LocalDate date) {
        LocalDate d = date;
        for (int i = 0; i < MAX_SCAN_DAYS; i++) {
            if (isBusinessDay(d)) {
                return d;
            }
            d = d.minusDays(1);
        }
        throw new IllegalArgumentException("No business day found within " + MAX_SCAN_DAYS + " days before " + date);
    }

    /** Adds {@code n >= 0} business days (T+n settlement). */
    public LocalDate addBusinessDays(LocalDate date, int n) {
        if (n < 0) {
            throw new IllegalArgumentException("business day offset must be >= 0");
        }
        LocalDate d = date;
        int added = 0;
        int scanned = 0;
        while (added < n) {
            d = d.plusDays(1);
            if (++scanned > MAX_SCAN_DAYS) {
                throw new IllegalArgumentException("Calendar has no business days near " + date);
            }
            if (isBusinessDay(d)) {
                added++;
            }
        }
        return d;
    }
}

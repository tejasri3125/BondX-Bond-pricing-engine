package com.bondx.io;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Minimal RFC 4180 CSV reader/writer (quoted fields, escaped quotes, CRLF/LF, UTF-8 BOM). Hand-written to keep the
 * dependency surface (and supply-chain risk) small; covered by unit and adversarial tests.
 */
public final class Csv {

    /** Header-addressable row; keys are the header names lower-cased and trimmed. */
    public record Row(int lineNumber, Map<String, String> values) {
        public String get(String column) {
            String v = values.get(column.toLowerCase(Locale.ROOT));
            return v == null ? null : v.trim();
        }

        public boolean has(String column) {
            String v = get(column);
            return v != null && !v.isEmpty();
        }
    }

    public record Table(List<String> header, List<Row> rows) {
    }

    private Csv() {
    }

    public static Table parse(InputStream in, int maxRows) throws IOException {
        return parse(new InputStreamReader(in, StandardCharsets.UTF_8), maxRows);
    }

    public static Table parse(String text, int maxRows) throws IOException {
        return parse(new StringReader(text), maxRows);
    }

    public static Table parse(Reader reader, int maxRows) throws IOException {
        List<List<String>> records = readRecords(new BufferedReader(reader), maxRows + 1);
        if (records.isEmpty()) {
            throw new IllegalArgumentException("CSV is empty");
        }
        List<String> header = new ArrayList<>();
        for (String h : records.get(0)) {
            String name = h.trim().toLowerCase(Locale.ROOT);
            if (header.isEmpty() && name.startsWith("﻿")) {
                name = name.substring(1);
            }
            header.add(name);
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i < records.size(); i++) {
            List<String> rec = records.get(i);
            if (rec.size() == 1 && rec.get(0).isBlank()) {
                continue; // blank line
            }
            Map<String, String> map = new LinkedHashMap<>();
            for (int c = 0; c < header.size(); c++) {
                map.put(header.get(c), c < rec.size() ? rec.get(c) : "");
            }
            rows.add(new Row(i + 1, map));
        }
        return new Table(List.copyOf(header), List.copyOf(rows));
    }

    private static List<List<String>> readRecords(BufferedReader r, int maxRecords) throws IOException {
        List<List<String>> out = new ArrayList<>();
        List<String> current = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        boolean fieldStarted = false;
        int ch;
        while ((ch = r.read()) != -1) {
            char c = (char) ch;
            if (inQuotes) {
                if (c == '"') {
                    r.mark(1);
                    int next = r.read();
                    if (next == '"') {
                        field.append('"');
                    } else {
                        inQuotes = false;
                        if (next != -1) {
                            r.reset();
                        }
                    }
                } else {
                    field.append(c);
                }
                continue;
            }
            switch (c) {
                case '"' -> {
                    if (!fieldStarted || field.isEmpty()) {
                        inQuotes = true;
                        fieldStarted = true;
                    } else {
                        field.append(c);
                    }
                }
                case ',' -> {
                    current.add(field.toString());
                    field.setLength(0);
                    fieldStarted = false;
                }
                case '\r' -> {
                    // swallow; \n terminates the record
                }
                case '\n' -> {
                    current.add(field.toString());
                    field.setLength(0);
                    fieldStarted = false;
                    out.add(current);
                    current = new ArrayList<>();
                    if (out.size() > maxRecords) {
                        throw new IllegalArgumentException("CSV exceeds the maximum of " + (maxRecords - 1) + " rows");
                    }
                }
                default -> {
                    field.append(c);
                    fieldStarted = true;
                }
            }
            if (field.length() > 10_000) {
                throw new IllegalArgumentException("CSV field longer than 10000 characters");
            }
        }
        if (inQuotes) {
            throw new IllegalArgumentException("CSV ends inside a quoted field");
        }
        if (fieldStarted || !field.isEmpty() || !current.isEmpty()) {
            current.add(field.toString());
            out.add(current);
        }
        return out;
    }

    /** Escapes one value for CSV output. */
    public static String escape(String v) {
        if (v == null) {
            return "";
        }
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            return '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }
}

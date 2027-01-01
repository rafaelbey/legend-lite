// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.protocol.spec.CBoolean;
import com.legend.protocol.spec.CDate;
import com.legend.protocol.spec.CDecimal;
import com.legend.protocol.spec.CFloat;
import com.legend.protocol.spec.CInteger;
import com.legend.protocol.spec.CLatestDate;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.CTime;
import com.legend.protocol.spec.EnumValue;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;
import com.legend.values.PureDateLiteral;
import com.legend.values.PureTimeLiteral;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The values an access point is read with, {@code #P{product.accessPoint(%2026-12-22, 'C1')}#}: a literal, a variable
 * ({@code $day}), an enumeration's value ({@code a::Side.BUY}) or a list of these. Anything else is refused with an
 * {@link IllegalArgumentException}, which the caller places. The text and the JSON share this reader, so both read
 * alike: legend-studio's JSON holds each value as its own text ({@code V1_DataProductAccessor.parameters}).
 */
public final class AccessPointValues {

    private AccessPointValues() {
    }

    /** The values between the brackets, in order: none where there is nothing between them. */
    public static List<ValueSpecification> list(String brackets) {
        List<ValueSpecification> values = new ArrayList<>();
        readList(brackets, 0, false, values);
        return values;
    }

    /** The one value {@code text} holds. */
    static ValueSpecification one(String text) {
        List<ValueSpecification> values = list(text);
        if (values.size() != 1) {
            throw new IllegalArgumentException("\"" + text + "\" holds " + values.size() + " values, not one");
        }
        return values.get(0);
    }

    /** Adds to {@code out} the values at {@code from}, separated by commas, up to the text's end or, {@code inner} a
     *  list, its {@code ]}; returns where they end. */
    private static int readList(String text, int from, boolean inner, List<ValueSpecification> out) {
        int at = skipBlanks(text, from);
        while (!ends(text, at, inner)) {
            int value = at;
            at = skipBlanks(text, readValue(text, value, inner, out));
            if (ends(text, at, inner)) {
                break;
            }
            if (text.charAt(at) != ',') {
                throw refused(text, value);
            }
            at = skipBlanks(text, at + 1);
            if (ends(text, at, inner)) {
                throw refused(text, at);
            }
        }
        return at;
    }

    private static boolean ends(String text, int at, boolean inner) {
        if (inner && at == text.length()) {
            throw new IllegalArgumentException("a list of values is not closed");
        }
        return at == text.length() || inner && text.charAt(at) == ']';
    }

    private static int skipBlanks(String text, int from) {
        int at = from;
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    /** Adds to {@code out} the value at {@code from}; returns where it ends. */
    private static int readValue(String text, int from, boolean inner, List<ValueSpecification> out) {
        if (!inner && text.charAt(from) == '[') {
            List<ValueSpecification> list = new ArrayList<>();
            int close = readList(text, from + 1, true, list);
            out.add(new PureCollection(list));
            return close + 1;
        }
        boolean negative = text.charAt(from) == '-';
        int at = negative ? from + 1 : from;
        if (at == text.length()) {
            throw refused(text, from);
        }
        IslandScan.Scalar s = IslandScan.scanScalar(text, at, text.length());
        if (negative && s.kind() != IslandScan.ScalarKind.INT && s.kind() != IslandScan.ScalarKind.NUMERICISH) {
            throw refused(text, from);
        }
        out.add(switch (s.kind()) {
            case INT -> new CInteger(negative ? -s.intValue() : s.intValue());
            case NUMERICISH -> number(text, from, (negative ? "-" : "") + s.a());
            case STRING -> new CString(s.a());
            case BOOL -> new CBoolean(s.a().equals("true"));
            case LATEST -> new CLatestDate();
            case DATE -> s.a().contains(":") && !s.a().contains("-")
                    ? new CTime(PureTimeLiteral.parse(s.a()), s.a(), null)
                    : new CDate(PureDateLiteral.parse(s.a()), s.a(), null);
            case VAR -> new Variable(s.a());
            case ENUM -> new EnumValue(s.a(), s.b());
            case SKIP, OTHER -> throw refused(text, from);
        });
        return s.next();
    }

    /** A Float, or with {@code D} a Decimal. */
    private static ValueSpecification number(String text, int from, String digits) {
        boolean decimal = digits.endsWith("D") || digits.endsWith("d");
        try {
            BigDecimal n = new BigDecimal(decimal ? digits.substring(0, digits.length() - 1) : digits);
            return decimal ? new CDecimal(n) : new CFloat(Double.parseDouble(digits));
        } catch (NumberFormatException e) {
            throw refused(text, from);
        }
    }

    private static IllegalArgumentException refused(String text, int from) {
        int comma = text.indexOf(',', from);
        return new IllegalArgumentException("'" + text.substring(from, comma < 0 ? text.length() : comma).strip()
                + "' is not a value: write a literal (%2026-12-22, 'C1', 5, true), a variable ($day), an enumeration's"
                + " value (a::Side.BUY) or a list of these ([1, 2])");
    }
}

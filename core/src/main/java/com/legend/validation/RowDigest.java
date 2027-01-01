// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.validation;

import static com.legend.validation.DataQualityQuery.name;
import static com.legend.validation.DataQualityQuery.none;
import static com.legend.validation.DataQualityQuery.text;

import com.legend.compiler.element.type.Type;
import com.legend.error.LakehouseFeature;
import com.legend.error.NotImplementedException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A row's digest, the MD5 of the text legend-engine's comparison makes of a row (dataquality.pure and datarecon.pure at
 * the pin): in the order of the columns' names, each column's name and its value, three separator characters before
 * either; a value that is missing is left out with its name. A value's text is its {@code toString()}, but for a date, a
 * date-time and a Float, whose text the comparison writes itself: a Float's to 16 digits and a power of ten.
 */
final class RowDigest {

    /** U+001E, U+001F, U+001D: what upstream's source holds between its quotes. */
    private static final String SEPARATOR = "\036\037\035";

    /** The least size a Float's digits are worked out at. */
    private static final double LEAST = 1e-300;

    private static final String HASH = "meta::pure::functions::hash::";
    private static final String DATE = "meta::pure::functions::date::";

    private RowDigest() {
    }

    /** {@code relation} with the digest of its {@code columns} beside them, as {@code named}, and of {@code same}, columns
     *  by their names that every row holds one text in; what a Float's text is worked out from stands beside it too, once
     *  each. A key is asked for a missing value as any column is: a row may lack what its table declares. */
    static String with(String relation, List<Type.Column> columns, Map<String, String> same, String named) {
        List<String> exponents = new ArrayList<>();
        List<String> digits = new ArrayList<>();
        Map<String, String> parts = new TreeMap<>();
        same.forEach((column, value) -> parts.put(column, text(SEPARATOR + column + SEPARATOR + value)));
        for (Type.Column c : columns) {
            if (c.type() == Type.Primitive.FLOAT) {
                exponents.add(name(exponent(c)) + ": row|" + exponentOf(c));
                digits.add(name(digits(c)) + ": row|" + digitsOf(c));
            }
            parts.put(c.name(), "if(" + read(c.name()) + "->isEmpty(), |'', |" + text(SEPARATOR + c.name() + SEPARATOR)
                    + " + " + textOf(c) + ")");
        }
        return relation + (exponents.isEmpty() ? "" : "->extend(~[" + String.join(", ", exponents) + "])->extend(~["
                + String.join(", ", digits) + "])") + "->extend(~" + named + ": row|" + HASH + "hash(" + String.join(" + ",
                        parts.values()) + ", " + HASH + "HashType.MD5))";
    }

    private static String read(String column) {
        return "$row." + name(column);
    }

    /** The value of {@code column}, which is there, as text. */
    private static String textOf(Type.Column column) {
        String value = read(column.name()) + "->toOne()";
        return switch (column.type()) {
            case Type.Primitive p -> switch (p) {
                case FLOAT -> textOfAFloat(column, value);
                case STRICT_DATE -> value + "->" + DATE + "formatDate(" + DATE + "StrictDateFormat.ISO8601)";
                case DATE_TIME -> value + "->" + DATE + "formatDate(" + DATE + "DateTimeFormat.ISO8601_NanoSecondPrecision)";
                case BYTE -> throw new NotImplementedException(LakehouseFeature.DATA_QUALITY, "the column '" + column.name()
                        + "' is Binary: a data quality rule reads no text of one yet");
                case INTEGER, DECIMAL, NUMBER, STRING, BOOLEAN, DATE, LATEST_DATE, STRICT_TIME -> value + "->toString()";
            };
            default -> value + "->toString()";
        };
    }

    // ---- a Float: its sign, a digit, a point, fifteen digits, and its power of ten

    private static String exponent(Type.Column c) {
        return "DQ_E_" + c.name();
    }

    private static String digits(Type.Column c) {
        return "DQ_D_" + c.name();
    }

    /** The power of ten the value's first digit stands at. A database's logarithm errs in its last digit, Snowflake's of
     *  1000 down and every one's of the value just before it up: it is asked for a little more, so that it never falls
     *  short, and what it gives is held to the value. None for a value with no digits to work out ({@link
     *  #textOfAFloat}): zero, and what is no number, infinite, or too near to zero for a power of ten to divide. */
    private static String exponentOf(Type.Column c) {
        String size = read(c.name()) + "->toOne()->abs()";
        String none = none(Type.Primitive.INTEGER);
        String power = "(" + size + "->log10() + 0.000000001)->floor()";
        return "if(" + read(c.name()) + "->isEmpty(), |" + none + ", |if(" + size + " < " + LEAST + ", |" + none + ", |if("
                + size + " > " + Double.MAX_VALUE + ", |" + none + ", |if(" + size + " < 10->pow(" + power + "), |" + power
                + " - 1, |" + power + "))))";
    }

    /** Its first sixteen digits as a whole number. */
    private static String digitsOf(Type.Column c) {
        String exponent = read(exponent(c));
        return "if(" + exponent + "->isEmpty(), |" + none(Type.Primitive.INTEGER) + ", |(" + read(c.name())
                + "->toOne()->abs() / 10->pow(" + exponent + "->toOne()) * 10->pow(15))->round())";
    }

    /** Zero as upstream writes it, and a value with no digits to work out as the database does. */
    private static String textOfAFloat(Type.Column c, String value) {
        String digits = read(digits(c)) + "->toOne()";
        String exponent = read(exponent(c));
        return "if(" + value + " == 0, |'0.000000000000000E+000', |if(" + exponent + "->isEmpty(), |" + value
                + "->toString(), |if(" + value + " < 0, |'-', |'') + (" + digits + " / 10->pow(15))->floor()->toString() + '.' + "
                + digits + "->mod(1000000000000000)->toString()->lpad(15, '0') + 'E' + if(" + exponent
                + "->toOne() >= 0, |'+', |'-') + " + exponent + "->toOne()->abs()->toString()->lpad(3, '0')))";
    }
}

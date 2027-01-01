// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.builtin.DynaFn;
import com.legend.builtin.Pure;
import com.legend.compiler.RelationalArrayRules;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.error.CatalogFeature;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.RelationalOperation;
import com.legend.model.RelationalOperation.FunctionCall;

import java.util.Map;
import java.util.Set;

/**
 * The array functions of the relational language ({@code array_size}, {@code array_to_string}, ...) over an array read
 * out of a document ({@code extractFromSemiStructured(col, 'legs[*].hop', 'VARCHAR[]')}), as Pure's collection
 * functions. An array is a flat Pure collection, so an element that is null or absent is none of its elements.
 *
 * <p>An array is a value only inside such a function: one mapped as it is, and a function that reads an element by its
 * position ({@code array_first}, {@code array_slice}), are refused by name.
 */
final class SemiStructuredArrays {

    private static final String FILTER = "array_filter";
    private static final String TRANSFORM = "array_transform";
    private static final String ARRAY = "[]";
    /** Before a lambda parameter's name among the tables the translator has in reach, where no table's name has it. */
    static final String PARAMETER = "$";
    private static final Set<String> SUMMED = Set.of("Integer", "Float", "Decimal");
    private static final Set<String> ORDERED = Set.of("Integer", "Float", "Decimal", "StrictDate", "DateTime");

    /** The Pure function each array function is. */
    private static final Map<DynaFn, String> PURE = Map.of(
            DynaFn.ARRAY_SIZE, "size", DynaFn.ARRAY_MAX, "max", DynaFn.ARRAY_MIN, "min",
            DynaFn.ARRAY_CONTAINS, "contains", DynaFn.ARRAY_SORT, "sort", DynaFn.ARRAY_REVERSE, "reverse",
            DynaFn.ARRAY_DISTINCT, "removeDuplicates", DynaFn.ARRAY_APPEND, "add",
            DynaFn.ARRAY_CONCATENATE, "concatenate");

    /** An array as a Pure collection, and the Pure type of its elements where the operation names it. */
    private record Elements(TypedSpec collection, @com.legend.base.Nullable String type) {
    }

    private final BodyBuilder b;
    /** Translates an operation that is one value. */
    private final RelOpTranslator values;

    SemiStructuredArrays(BodyBuilder b, RelOpTranslator values) {
        this.b = b;
        this.values = values;
    }

    /** The one value {@code call}, a function over an array, answers; null when it is no such function. */
    @com.legend.base.Nullable TypedSpec value(FunctionCall call) {
        DynaFn fn = RelOpTranslator.dyna(call);
        if (FILTER.equals(call.name()) || TRANSFORM.equals(call.name()) || arrayExtraction(call)) {
            throw notOneValue(call.name());
        }
        if (fn == null) {
            return null;
        }
        return switch (fn) {
            case ARRAY_SIZE -> pure(fn, counted(only(call)).collection());
            case ARRAY_MAX, ARRAY_MIN -> pure(fn, of(ORDERED, call));
            case ARRAY_SUM -> b.exact(Pure.Lite.ARRAY_SUM, of(SUMMED, call));
            case ARRAY_CONTAINS -> pure(fn, ofValues(call, first(call, 2)).collection(),
                    one(call.args().get(1)));
            case ARRAY_TO_STRING -> {
                Elements read = first(call, 2);
                yield b.exact(Pure.Lite.ARRAY_TO_STRING, texts(read), one(call.args().get(1)));
            }
            case ARRAY_APPEND, ARRAY_CONCATENATE, ARRAY_DISTINCT, ARRAY_FLATTEN, ARRAY_REVERSE, ARRAY_SORT ->
                    throw notOneValue(call.name());
            default -> null;
        };
    }

    private Elements array(RelationalOperation op) {
        if (op instanceof RelationalOperation.Group g) {
            return array(g.inner());
        }
        if (!(op instanceof FunctionCall written)) {
            throw noArray();
        }
        FunctionCall call = RelationalArrayRules.withoutWildcards(written);
        if (arrayExtraction(call)) {
            String type = elementType(call);
            return new Elements(b.toMany(document(call), type), type);
        }
        if (FILTER.equals(call.name()) && lambdaOfOne(call) instanceof RelationalOperation.Lambda keep) {
            Elements from = array(call.args().get(0));
            return new Elements(b.filter(from.collection(), elementOf(keep),
                    element -> inside(keep, element).values.translate(keep.body())), from.type());
        }
        if (TRANSFORM.equals(call.name()) && lambdaOfOne(call) instanceof RelationalOperation.Lambda each) {
            // (a body that yields an array makes an array of arrays, which no Pure collection is: `one` refuses it)
            return new Elements(b.map(transformed(array(call.args().get(0))).collection(), elementOf(each),
                    element -> inside(each, element).values.translate(each.body())), extractedType(each.body()));
        }
        DynaFn fn = RelOpTranslator.dyna(call);
        if (fn == null) {
            throw noArray();
        }
        return switch (fn) {
            case ARRAY_FLATTEN -> flattened(call);
            case ARRAY_SORT -> same(fn, ofValues(call, only(call)));
            case ARRAY_REVERSE -> same(fn, only(call));
            case ARRAY_DISTINCT -> same(fn, ofValues(call, only(call)));
            case ARRAY_APPEND -> {
                Elements read = ofValues(call, first(call, 2));
                yield new Elements(pure(fn, read.collection(), one(call.args().get(1))),
                        read.type());
            }
            case ARRAY_CONCATENATE -> {
                Elements left = first(call, 2);
                Elements right = array(call.args().get(1));
                yield new Elements(pure(fn, left.collection(), right.collection()),
                        java.util.Objects.equals(left.type(), right.type()) ? left.type() : null);
            }
            default -> throw noArray();
        };
    }

    /** {@code array_flatten(array_transform(xs, x | an array))}: Pure's map, whose collection is flat already. */
    private Elements flattened(FunctionCall call) {
        if (call.args().size() == 1 && call.args().get(0) instanceof FunctionCall inner
                && TRANSFORM.equals(inner.name()) && lambdaOfOne(inner) instanceof RelationalOperation.Lambda each
                && each.body() instanceof FunctionCall body) {
            FunctionCall yielded = RelationalArrayRules.withoutWildcards(body);
            if (arrayExtraction(yielded)) {
                return new Elements(b.map(transformed(array(inner.args().get(0))).collection(), elementOf(each),
                        element -> inside(each, element).array(yielded).collection()), elementType(yielded));
            }
        }
        throw refused("array_flatten is supported over an array_transform that extracts an array from each"
                + " element, and over nothing else yet");
    }

    private Elements same(DynaFn fn, Elements of) {
        return new Elements(pure(fn, of.collection()), of.type());
    }

    private TypedSpec pure(DynaFn fn, TypedSpec... args) {
        return b.call(java.util.Objects.requireNonNull(PURE.get(fn), fn.name()), args);
    }

    private Elements only(FunctionCall call) {
        return first(call, 1);
    }

    private Elements first(FunctionCall call, int takes) {
        if (call.args().size() != takes) {
            throw refused(call.name() + " takes " + takes + " argument" + (takes == 1 ? "" : "s")
                    + ", and is written with " + call.args().size());
        }
        return array(call.args().get(0));
    }

    private TypedSpec of(Set<String> types, FunctionCall call) {
        Elements read = only(call);
        if (read.type() == null || !types.contains(read.type())) {
            throw refused(call.name() + " over an array of " + (read.type() == null
                    ? "values whose type the array does not name" : read.type())
                    + " is not supported by this platform yet");
        }
        return read.collection();
    }

    /** {@code read}, the array of documents a size is asked of. Legend-engine counts a null among values, which a Pure
     *  collection does not hold: the size of an array of values is refused, never answered one of the two ways. */
    private static Elements counted(Elements read) {
        if (!PlatformTypes.VARIANT.equals(read.type())) {
            throw refused("array_size over an array of values, a null of which legend-engine counts and Pure"
                    + " does not, is not supported by this platform yet");
        }
        return read;
    }

    /** {@code from}, the array of documents a transform maps. Legend-engine gives its lambda a null among values, as it
     *  counts one ({@link #counted}): a transform of values is refused for the same reason. */
    private static Elements transformed(Elements from) {
        if (!PlatformTypes.VARIANT.equals(from.type())) {
            throw refused("array_transform over an array of values, a null of which legend-engine transforms"
                    + " and Pure does not hold, is not supported by this platform yet");
        }
        return from;
    }

    /** {@code read}, whose elements {@code call} compares: values, never documents. */
    private static Elements ofValues(FunctionCall call, Elements read) {
        if (PlatformTypes.VARIANT.equals(read.type())) {
            throw overDocuments(call.name());
        }
        return read;
    }

    private static RuntimeException overDocuments(String fn) {
        return refused(fn + " over an array of documents is not supported by this platform yet");
    }

    /** Each element's text as the database casts it, which is what it joins. */
    private TypedSpec texts(Elements read) {
        if ("String".equals(read.type())) {
            return read.collection();
        }
        if (PlatformTypes.VARIANT.equals(read.type())) {
            throw overDocuments("array_to_string");
        }
        if ("Boolean".equals(read.type())) {
            throw refused("array_to_string over an array of Boolean is not supported by this platform yet");
        }
        return b.map(read.collection(), "array_element", element -> b.cast(element, "String"));
    }

    private TypedSpec one(RelationalOperation op) {
        return b.one(values.translate(op));
    }

    /** The document's value at the path of {@code call}, an extraction of an array. */
    private TypedSpec document(FunctionCall call) {
        if (!(call.args().get(1) instanceof RelationalOperation.Literal path && path.value() instanceof String steps)) {
            throw refused("extractFromSemiStructured is supported with a path written as a string only");
        }
        return SemiStructuredPath.read(b, values.translate(call.args().get(0)), steps);
    }

    /** The name the one parameter of {@code lambda} is written under: its own, as a row's variable may have the name the
     *  store's author chose. */
    private static String elementOf(RelationalOperation.Lambda lambda) {
        return "array_" + lambda.parameters().get(0);
    }

    /** This, in the body of {@code lambda}, whose one parameter is {@code element}. */
    private SemiStructuredArrays inside(RelationalOperation.Lambda lambda, TypedSpec element) {
        return new SemiStructuredArrays(b, values.with(PARAMETER + lambda.parameters().get(0), element));
    }

    private static RelationalOperation.@com.legend.base.Nullable Lambda lambdaOfOne(FunctionCall call) {
        return call.args().size() == 2 && call.args().get(1) instanceof RelationalOperation.Lambda l
                && l.parameters().size() == 1 ? l : null;
    }

    private static boolean arrayExtraction(FunctionCall call) {
        return sqlType(call) instanceof String type && type.endsWith(ARRAY);
    }

    private static String elementType(FunctionCall extraction) {
        String type = java.util.Objects.requireNonNull(sqlType(extraction), "no array extraction");
        return pureType(type.substring(0, type.length() - ARRAY.length()));
    }

    /** The Pure type of what a transform's {@code body} yields, null where it is no extraction. */
    private static @com.legend.base.Nullable String extractedType(RelationalOperation body) {
        return body instanceof FunctionCall call && sqlType(call) instanceof String type ? pureType(type) : null;
    }

    private static String pureType(String sqlType) {
        return "SEMISTRUCTURED".equalsIgnoreCase(sqlType) ? PlatformTypes.VARIANT : RelOpTranslator.pureTypeFor(sqlType);
    }

    private static @com.legend.base.Nullable String sqlType(FunctionCall call) {
        return RelOpTranslator.dyna(call) == DynaFn.EXTRACT_FROM_SEMI_STRUCTURED && call.args().size() == 3
                && call.args().get(2) instanceof RelationalOperation.Literal type
                && type.value() instanceof String name ? name : null;
    }

    /** A dynafunction's form lite does not write: a refusal of that feature, by {@code reason}. */
    private static UnsupportedMappingException refused(String reason) {
        return new UnsupportedMappingException(CatalogFeature.DYNAFUNCTION, reason);
    }

    private static RuntimeException notOneValue(String fn) {
        return refused(fn + " answers an array here, where one value is read: an array is supported inside"
                + " an array function that answers one value (array_size, array_to_string, ...), and anywhere else is not"
                + " supported by this platform yet");
    }

    private static RuntimeException noArray() {
        return refused("an array function is supported over an array that extractFromSemiStructured names"
                + " ('VARCHAR[]'), and over array_filter, array_transform, array_flatten, array_sort, array_reverse,"
                + " array_distinct, array_append and array_concatenate of one; any other argument is not supported by"
                + " this platform yet");
    }
}

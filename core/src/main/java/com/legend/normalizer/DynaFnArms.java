package com.legend.normalizer;

import com.legend.builtin.DynaFn;
import com.legend.builtin.Pure;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The mapping translator's DECLARED arm facts — public so the registry's test
 * can hold the declarations against the code and the catalog:
 * <ul>
 *   <li>{@link #ARMS}: every engine dynafunction {@code RelOpTranslator}, or
 *       {@code SemiStructuredArrays} for it, has a rewriting arm for (the {@code case … when dyna(call) == DynaFn.X}
 *       guards). The test derives the same set from the translator's SOURCE —
 *       every {@code DynaFn.X} member it names — and holds them equal; every
 *       {@code DynaFn.Resolution.TRANSLATED} name is in here, and every name in
 *       here that is not TRANSLATED is PURE (the arm rewrites the engine's EXTRA
 *       shape — {@code and(a, b, c)}, {@code parseDate(s, fmt)} — and pure's own
 *       shape passes through to the catalog).</li>
 *   <li>{@link #LANDINGS}: the {@link Pure.Lite} identities the arms
 *       land on — engine vocabulary with a shape pure lacks (a format
 *       argument; no value over an empty array). With the registry's SHIM rows they ARE
 *       {@code Pure.ENGINE_VOCAB_SHIMS}; the test holds that equality.</li>
 * </ul>
 */
public final class DynaFnArms {

    private DynaFnArms() {
    }

    /** Every engine dynafunction with a translator arm. */
    public static final Set<DynaFn> ARMS = Collections.unmodifiableSet(EnumSet.of(
            DynaFn.ADD, DynaFn.ADJUST, DynaFn.AND,
            DynaFn.ARRAY_APPEND, DynaFn.ARRAY_CONCATENATE, DynaFn.ARRAY_CONTAINS,
            DynaFn.ARRAY_DISTINCT, DynaFn.ARRAY_FLATTEN, DynaFn.ARRAY_MAX, DynaFn.ARRAY_MIN,
            DynaFn.ARRAY_REVERSE, DynaFn.ARRAY_SIZE, DynaFn.ARRAY_SORT,
            DynaFn.ARRAY_SUM, DynaFn.ARRAY_TO_STRING, DynaFn.CASE,
            DynaFn.COALESCE,
            DynaFn.CONCAT, DynaFn.CONVERT_DATE,
            DynaFn.CONVERT_DATE_TIME, DynaFn.CONVERT_TIME_ZONE,
            DynaFn.CONVERT_VARCHAR128, DynaFn.DAY_OF_WEEK,
            DynaFn.DAY_OF_WEEK_NUMBER, DynaFn.EXTRACT_FROM_SEMI_STRUCTURED,
            DynaFn.GROUP, DynaFn.IF, DynaFn.INDEX_OF,
            DynaFn.IS_NOT_NULL, DynaFn.IS_NULL,
            DynaFn.MD5, DynaFn.MONTH, DynaFn.MONTH_NAME, DynaFn.NULL_SAFE_EQUAL, DynaFn.OR,
            DynaFn.PARSE_DATE, DynaFn.POSITION, DynaFn.QUARTER,
            DynaFn.SHA1, DynaFn.SHA256, DynaFn.SPLIT_PART, DynaFn.SQL_NULL, DynaFn.SUB,
            DynaFn.SUBSTRING, DynaFn.TO_TIMESTAMP));

    /** The Lite identities the format arms land on. */
    public static final Map<DynaFn, String> LANDINGS = Map.of(
            DynaFn.ARRAY_SUM, Pure.Lite.ARRAY_SUM,
            DynaFn.ARRAY_TO_STRING, Pure.Lite.ARRAY_TO_STRING,
            DynaFn.PARSE_DATE, Pure.Lite.PARSE_DATE_FORMAT,
            DynaFn.CONVERT_DATE, Pure.Lite.CONVERT_DATE_FORMAT,
            DynaFn.CONVERT_DATE_TIME, Pure.Lite.CONVERT_DATE_TIME_FORMAT,
            DynaFn.TO_TIMESTAMP, Pure.Lite.CONVERT_DATE_TIME_FORMAT,
            DynaFn.CONVERT_TIME_ZONE, Pure.Lite.CONVERT_TIME_ZONE_FORMAT);

}

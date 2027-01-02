// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The Java enums the MIR names, each with its constants in declaration order and the exact `name()` of each: what
//! MirJson writes for a constant, and the one spelling its reader takes.

/// An enum whose constants are a Java enum's: `as_str` is the constant's `name()`, `from_name` its `valueOf`.
macro_rules! java_enum {
    ($(#[$meta:meta])* $name:ident { $($variant:ident => $java:literal),+ $(,)? }) => {
        $(#[$meta])*
        #[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
        pub enum $name {
            $($variant),+
        }

        impl $name {
            /// Every constant, in Java's declaration order (`values()`).
            pub const ALL: &'static [$name] = &[$($name::$variant),+];

            /// The constant's Java `name()`.
            pub fn as_str(self) -> &'static str {
                match self {
                    $($name::$variant => $java),+
                }
            }

            /// The constant whose Java `name()` is `name`.
            pub fn from_name(name: &str) -> Option<$name> {
                match name {
                    $($java => Some($name::$variant),)+
                    _ => None,
                }
            }
        }

        impl std::fmt::Display for $name {
            fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                f.write_str(self.as_str())
            }
        }
    };
}

java_enum! {
    /// Java's `SqlFn`: the semantic functions a `Call` names.
    SqlFn {
        And => "AND",
        Or => "OR",
        Not => "NOT",
        Equal => "EQUAL",
        NotEqual => "NOT_EQUAL",
        Less => "LESS",
        LessEqual => "LESS_EQUAL",
        Greater => "GREATER",
        GreaterEqual => "GREATER_EQUAL",
        Plus => "PLUS",
        Minus => "MINUS",
        Times => "TIMES",
        Divide => "DIVIDE",
        Mod => "MOD",
        Rem => "REM",
        Negate => "NEGATE",
        Abs => "ABS",
        IsNull => "IS_NULL",
        IsNotNull => "IS_NOT_NULL",
        In => "IN",
        Coalesce => "COALESCE",
        // NULLIF(x, y): x, or NULL where x equals y -- the lean SQL's divisor NULL where it is 0 (main's NullGuards, #250,
        // 2026-12-12; merged 2026-12-16 at `5947f98e7b`)
        Nullif => "NULLIF",
        ParseInt => "PARSE_INT",
        // the database's own cast of a text to its 64-bit integer and to its double, no grammar check before it (main's
        // `CAST_INT`, `CAST_FLOAT`, the edition program's step 5, 2026-11-26; merged 2026-11-30 at `8d6bc27c5`)
        CastInt => "CAST_INT",
        CastFloat => "CAST_FLOAT",
        Concat => "CONCAT",
        Length => "LENGTH",
        Upper => "UPPER",
        Lower => "LOWER",
        Greatest => "GREATEST",
        Least => "LEAST",
        ConcatJoin => "CONCAT_JOIN",
        // texts joined by a separator, an empty part skipped with its separator (main's `CONCAT_WS`, 2026-11-16)
        ConcatWs => "CONCAT_WS",
        ListFilter => "LIST_FILTER",
        ListTransform => "LIST_TRANSFORM",
        ListConcat => "LIST_CONCAT",
        ListGet => "LIST_GET",
        ListPosition => "LIST_POSITION",
        // (list, position): the element at a 1-based position the list's own construction names, list and position
        // written once (main's SqlFn.LIST_AT, 2026-11-03; merged 2026-11-10)
        ListAt => "LIST_AT",
        ListExists => "LIST_EXISTS",
        ListForAll => "LIST_FOR_ALL",
        StructInsert => "STRUCT_INSERT",
        Unnest => "UNNEST",
        ListFlatten => "LIST_FLATTEN",
        JsonMergePatch => "JSON_MERGE_PATCH",
        Sqrt => "SQRT",
        Cbrt => "CBRT",
        Exp => "EXP",
        Ln => "LN",
        Log10 => "LOG10",
        Pow => "POW",
        Pi => "PI",
        // the error function (main at `e1ec68ff6f`; stage R, step R3, as the four below)
        Erf => "ERF",
        Sin => "SIN",
        Cos => "COS",
        Tan => "TAN",
        Asin => "ASIN",
        Acos => "ACOS",
        Atan => "ATAN",
        Atan2 => "ATAN2",
        Sinh => "SINH",
        Cosh => "COSH",
        Tanh => "TANH",
        // acos and asin of a value the statement's own guard holds within [-1, 1] (main's, register S119)
        AcosInDomain => "ACOS_IN_DOMAIN",
        AsinInDomain => "ASIN_IN_DOMAIN",
        Ceiling => "CEILING",
        Floor => "FLOOR",
        Round => "ROUND",
        Sign => "SIGN",
        Xor => "XOR",
        BitAnd => "BIT_AND",
        BitOr => "BIT_OR",
        BitXor => "BIT_XOR",
        BitShiftLeft => "BIT_SHIFT_LEFT",
        BitShiftRight => "BIT_SHIFT_RIGHT",
        BitNot => "BIT_NOT",
        RegexpExtract => "REGEXP_EXTRACT",
        RegexpExtractAll => "REGEXP_EXTRACT_ALL",
        RegexpReplace => "REGEXP_REPLACE",
        RegexpFullMatch => "REGEXP_FULL_MATCH",
        // whether the whole text is a decimal number, a full match of `NUMERIC_TEXT` (main's, census J20)
        IsNumeric => "IS_NUMERIC",
        MapFromLists => "MAP_FROM_LISTS",
        MapFromEntries => "MAP_FROM_ENTRIES",
        MapEmpty => "MAP_EMPTY",
        MapExtract => "MAP_EXTRACT",
        MapKeys => "MAP_KEYS",
        MapValues => "MAP_VALUES",
        MapConcat => "MAP_CONCAT",
        Substring => "SUBSTRING",
        // the database's own SUBSTRING over the arguments as given (main's, A3 of the compatibility program)
        SubstringAsGiven => "SUBSTRING_AS_GIVEN",
        Strpos => "STRPOS",
        StartsWith => "STARTS_WITH",
        EndsWith => "ENDS_WITH",
        Matches => "MATCHES",
        Left => "LEFT",
        Right => "RIGHT",
        Lpad => "LPAD",
        Rpad => "RPAD",
        Trim => "TRIM",
        Ltrim => "LTRIM",
        Rtrim => "RTRIM",
        Replace => "REPLACE",
        Split => "SPLIT",
        SplitPart => "SPLIT_PART",
        Translate => "TRANSLATE",
        PureSplitPart => "PURE_SPLIT_PART",
        ReverseString => "REVERSE_STRING",
        AsciiCode => "ASCII_CODE",
        Chr => "CHR",
        UcFirst => "UC_FIRST",
        LcFirst => "LC_FIRST",
        BinaryCollate => "BINARY_COLLATE",
        EncodeBase64 => "ENCODE_BASE64",
        Levenshtein => "LEVENSHTEIN",
        Guid => "GUID",
        Format => "FORMAT",
        Hash => "HASH",
        Md5 => "MD5",
        Sha1 => "SHA1",
        Sha256 => "SHA256",
        Random => "RANDOM",
        Extract => "EXTRACT",
        Today => "TODAY",
        Now => "NOW",
        // the time in UTC as the statement runs, where NOW may be when its transaction began
        Clock => "CLOCK",
        DateTruncDay => "DATE_TRUNC_DAY",
        MakeDate => "MAKE_DATE",
        MakeTimestamp => "MAKE_TIMESTAMP",
        DateTrunc => "DATE_TRUNC",
        AddInterval => "ADD_INTERVAL",
        DateDiff => "DATE_DIFF",
        TimeBucket => "TIME_BUCKET",
        Timezone => "TIMEZONE",
        DateAtTime => "DATE_AT_TIME",
        EpochNs => "EPOCH_NS",
        FromEpochNs => "FROM_EPOCH_NS",
        AddIntervalTemporal => "ADD_INTERVAL_TEMPORAL",
        EpochSeconds => "EPOCH_SECONDS",
        EpochMs => "EPOCH_MS",
        FromEpochSeconds => "FROM_EPOCH_SECONDS",
        FromEpochMs => "FROM_EPOCH_MS",
        Dayname => "DAYNAME",
        Monthname => "MONTHNAME",
        Cot => "COT",
        Radians => "RADIANS",
        Degrees => "DEGREES",
        IntDivide => "INT_DIVIDE",
        RepeatStr => "REPEAT_STR",
        JaroWinkler => "JARO_WINKLER",
        DecodeBase64 => "DECODE_BASE64",
        CurrentUserFn => "CURRENT_USER_FN",
        // the number the statement asked before this one answered, which its connection keeps (a landing's)
        AskedBefore => "ASKED_BEFORE",
        ListLength => "LIST_LENGTH",
        // whether a list a function is given holds a value that is none of the texts written after it
        ListHoldsOther => "LIST_HOLDS_OTHER",
        ListZip => "LIST_ZIP",
        ListDistinct => "LIST_DISTINCT",
        ListAppend => "LIST_APPEND",
        ListSum => "LIST_SUM",
        ListMin => "LIST_MIN",
        ListMax => "LIST_MAX",
        ListAvg => "LIST_AVG",
        ListMedian => "LIST_MEDIAN",
        ListMode => "LIST_MODE",
        ListSort => "LIST_SORT",
        ListSortDesc => "LIST_SORT_DESC",
        ListTail => "LIST_TAIL",
        ListInit => "LIST_INIT",
        RangeFn => "RANGE_FN",
        ListProduct => "LIST_PRODUCT",
        ListReduce => "LIST_REDUCE",
        ListSlice => "LIST_SLICE",
        RepeatValue => "REPEAT_VALUE",
        ListBoolAnd => "LIST_BOOL_AND",
        ListBoolOr => "LIST_BOOL_OR",
        IsDistinctFrom => "IS_DISTINCT_FROM",
        AllDistinct => "ALL_DISTINCT",
        NullSafeEqual => "NULL_SAFE_EQUAL",
        NullSafeNotEqual => "NULL_SAFE_NOT_EQUAL",
        // two sides' typed values the same, in order and in any order (main's, item 3's S4, 2026-11-22)
        SameInOrder => "SAME_IN_ORDER",
        SameInAnyOrder => "SAME_IN_ANY_ORDER",
        Strftime => "STRFTIME",
        Strptime => "STRPTIME",
        ParseDate => "PARSE_DATE",
        ListReverse => "LIST_REVERSE",
        Typeof => "TYPEOF",
        // the date-time a JSON document's text spells, in UTC, as Pure reads one
        JsonDateTime => "JSON_DATE_TIME",
        RoundHalfUp => "ROUND_HALF_UP",
        // the database's own ROUND, and its own cast to a bare DECIMAL (main's, the edition program's step 5)
        RoundRaw => "ROUND_RAW",
        DecimalRaw => "DECIMAL_RAW",
        Error => "ERROR",
        // (FLOOR_RAW, the database's own floor of a double as a double: gone on main, `3a77e88968`, merged 2026-12-02 --
        // its one writer was FLOAT_SHORTEST_TEXT's composition)
        ToVariant => "TO_VARIANT",
        BoolToText => "BOOL_TO_TEXT",
        DecimalToText => "DECIMAL_TO_TEXT",
        // (FLOAT_CANON: gone on main, `8a718b128`; FLOAT_PRINT renamed FLOAT_SHORTEST_TEXT, census B9, 2026-11-17, and
        // FLOAT_SHORTEST_TEXT gone on main, `3a77e88968`, merged 2026-12-02: legend-pure's print of a Float is Java's at
        // a last step, at the edge)
        // a Float's text (six decimals), its full-precision text as the database writes it, a DateTime's text, the
        // judges' canon of a timestamp, and an element's text in a makeString (main's, phase D and census C5)
        FloatToText => "FLOAT_TO_TEXT",
        FloatFullText => "FLOAT_FULL_TEXT",
        DatetimeToText => "DATETIME_TO_TEXT",
        DatetimeCanonText => "DATETIME_CANON_TEXT",
        CellText => "CELL_TEXT",
        VariantElements => "VARIANT_ELEMENTS",
        VariantGet => "VARIANT_GET",
        JsonType => "JSON_TYPE",
        JsonArrayLength => "JSON_ARRAY_LENGTH",
        JsonPretty => "JSON_PRETTY",
    }
}

impl SqlFn {
    /// Java's `SqlFn.RAISING` (main's `5b7803675`, merged 2026-11-23; at `8d6bc27c5` with CAST_INT, CAST_FLOAT,
    /// ACOS_IN_DOMAIN, ASIN_IN_DOMAIN and DECIMAL_RAW, merged 2026-11-30), in its `EnumSet`'s order: the functions that
    /// raise, or answer a fresh value, when evaluated -- never moved out of a branch, never dropped unread.
    pub const RAISING: &'static [SqlFn] = &[
        SqlFn::ParseInt,
        SqlFn::CastInt,
        SqlFn::CastFloat,
        SqlFn::Asin,
        SqlFn::Acos,
        SqlFn::AcosInDomain,
        SqlFn::AsinInDomain,
        SqlFn::Guid,
        SqlFn::MakeDate,
        SqlFn::MakeTimestamp,
        SqlFn::AddInterval,
        SqlFn::Timezone,
        SqlFn::AddIntervalTemporal,
        SqlFn::Strptime,
        SqlFn::ParseDate,
        SqlFn::JsonDateTime,
        SqlFn::DecimalRaw,
        SqlFn::Error,
    ];

    /// Java's `SqlFn.MAY_SKIP_AN_ARGUMENT` (main's `ea6b4f7b7`, merged 2026-11-30), in its `EnumSet`'s order: the
    /// functions that may leave an argument unevaluated on some dialect -- AND, OR, COALESCE and every function a
    /// dialect renders with a branch; any other evaluates all its arguments on every dialect.
    pub const MAY_SKIP_AN_ARGUMENT: &'static [SqlFn] = &[
        SqlFn::And,
        SqlFn::Or,
        SqlFn::Mod,
        SqlFn::Rem,
        SqlFn::Coalesce,
        SqlFn::ParseInt,
        SqlFn::Concat,
        SqlFn::Length,
        SqlFn::ConcatJoin,
        SqlFn::ConcatWs,
        SqlFn::ListConcat,
        SqlFn::ListGet,
        SqlFn::ListPosition,
        SqlFn::Unnest,
        SqlFn::ListFlatten,
        SqlFn::Cbrt,
        SqlFn::Asin,
        SqlFn::Acos,
        SqlFn::Round,
        SqlFn::BitShiftRight,
        SqlFn::RegexpExtractAll,
        SqlFn::IsNumeric,
        SqlFn::MapFromLists,
        SqlFn::MapFromEntries,
        SqlFn::MapExtract,
        SqlFn::MapKeys,
        SqlFn::MapValues,
        SqlFn::Left,
        SqlFn::Right,
        SqlFn::Lpad,
        SqlFn::Rpad,
        SqlFn::Split,
        SqlFn::SplitPart,
        SqlFn::PureSplitPart,
        SqlFn::AsciiCode,
        SqlFn::EncodeBase64,
        SqlFn::Levenshtein,
        SqlFn::Hash,
        SqlFn::Md5,
        SqlFn::Sha1,
        SqlFn::Sha256,
        SqlFn::AddInterval,
        SqlFn::AddIntervalTemporal,
        SqlFn::EpochSeconds,
        SqlFn::EpochMs,
        SqlFn::Dayname,
        SqlFn::Monthname,
        SqlFn::IntDivide,
        SqlFn::RepeatStr,
        SqlFn::JaroWinkler,
        SqlFn::DecodeBase64,
        SqlFn::ListDistinct,
        SqlFn::ListAppend,
        SqlFn::ListAvg,
        SqlFn::ListMedian,
        SqlFn::ListMode,
        SqlFn::ListSort,
        SqlFn::ListSortDesc,
        SqlFn::ListTail,
        SqlFn::ListInit,
        SqlFn::RangeFn,
        SqlFn::ListProduct,
        SqlFn::ListSlice,
        SqlFn::RepeatValue,
        SqlFn::ListBoolAnd,
        SqlFn::ListBoolOr,
        SqlFn::ParseDate,
        SqlFn::ListReverse,
        SqlFn::JsonDateTime,
        SqlFn::RoundHalfUp,
        SqlFn::ToVariant,
        SqlFn::BoolToText,
        SqlFn::DecimalToText,
        SqlFn::FloatToText,
        SqlFn::FloatFullText,
        SqlFn::DatetimeToText,
        SqlFn::DatetimeCanonText,
        SqlFn::VariantElements,
        SqlFn::VariantGet,
        SqlFn::JsonType,
    ];

    /// Java's `SqlFn.NUMERIC_TEXT` (main's, census J20): `IS_NUMERIC`'s rule as a regular expression every
    /// dialect's full match reads alike.
    pub const NUMERIC_TEXT: &'static str = "[+-]?([0-9]+([.][0-9]*)?|[.][0-9]+)([eE][+-]?[0-9]+)?";

    /// Java's `drawsAfresh()` (main's `74080d0f8`): the database's random float or uuid, drawn afresh at every place
    /// it is written, so two places of it are two values.
    pub fn draws_afresh(self) -> bool {
        matches!(self, SqlFn::Random | SqlFn::Guid)
    }
}

java_enum! {
    /// Java's `SqlAgg.Fn`: the aggregate and window functions.
    AggFn {
        Sum => "SUM",
        Count => "COUNT",
        Avg => "AVG",
        Min => "MIN",
        Max => "MAX",
        AnyValue => "ANY_VALUE",
        StddevSamp => "STDDEV_SAMP",
        StddevPop => "STDDEV_POP",
        VarSamp => "VAR_SAMP",
        VarPop => "VAR_POP",
        Median => "MEDIAN",
        Mode => "MODE",
        StringAgg => "STRING_AGG",
        List => "LIST",
        QuantileCont => "QUANTILE_CONT",
        QuantileDisc => "QUANTILE_DISC",
        Corr => "CORR",
        CovarSamp => "COVAR_SAMP",
        CovarPop => "COVAR_POP",
        ArgMax => "ARG_MAX",
        ArgMin => "ARG_MIN",
        Wavg => "WAVG",
        HashList => "HASH_LIST",
        BoolAnd => "BOOL_AND",
        BoolOr => "BOOL_OR",
        IsDistinctMark => "IS_DISTINCT_MARK",
        UniqueValueOnly => "UNIQUE_VALUE_ONLY",
        Variance => "VARIANCE",
        Stddev => "STDDEV",
        // an ordered window's exponential moving average: its value, then alpha (main at `e1ec68ff6f`; stage R, R3)
        Ema => "EMA",
        RowNumber => "ROW_NUMBER",
        Rank => "RANK",
        DenseRank => "DENSE_RANK",
        PercentRank => "PERCENT_RANK",
        CumeDist => "CUME_DIST",
        Ntile => "NTILE",
        Lag => "LAG",
        Lead => "LEAD",
        FirstValue => "FIRST_VALUE",
        LastValue => "LAST_VALUE",
        NthValue => "NTH_VALUE",
    }
}

java_enum! {
    /// Java's `SqlType.Scalar`: the scalar SQL types.
    Scalar {
        Boolean => "BOOLEAN",
        Integer => "INTEGER",
        Bigint => "BIGINT",
        Hugeint => "HUGEINT",
        Double => "DOUBLE",
        Varchar => "VARCHAR",
        Date => "DATE",
        Timestamp => "TIMESTAMP",
        Timestamptz => "TIMESTAMPTZ",
        Time => "TIME",
        Json => "JSON",
        TemporalText => "TEMPORAL_TEXT",
        DecimalText => "DECIMAL_TEXT",
    }
}

java_enum! {
    /// Java's `DateFmt.Part`: a date-format directive.
    DateFmtPart {
        Year4 => "YEAR4",
        Month2 => "MONTH2",
        Day2 => "DAY2",
        Hour2 => "HOUR2",
        Min2 => "MIN2",
        Sec2 => "SEC2",
        SubsecMicro => "SUBSEC_MICRO",
        SubsecNano => "SUBSEC_NANO",
        SubsecMin => "SUBSEC_MIN",
        MonthAbbrev => "MONTH_ABBREV",
        MonthName => "MONTH_NAME",
        WeekdayName => "WEEKDAY_NAME",
        Hour12 => "HOUR12",
        Hour12Nopad => "HOUR12_NOPAD",
        Ampm => "AMPM",
    }
}

java_enum! {
    /// Java's `DatePart`: a date or time part.
    DatePart {
        Year => "YEAR",
        Quarter => "QUARTER",
        Month => "MONTH",
        Week => "WEEK",
        Day => "DAY",
        Hour => "HOUR",
        Minute => "MINUTE",
        Second => "SECOND",
        Millisecond => "MILLISECOND",
        Microsecond => "MICROSECOND",
        Nanosecond => "NANOSECOND",
        DayOfYear => "DAY_OF_YEAR",
        IsoDayOfWeek => "ISO_DAY_OF_WEEK",
    }
}

java_enum! {
    /// Java's `JsonKind`: a JSON value's kind.
    JsonKind {
        Object => "OBJECT",
        Array => "ARRAY",
        Null => "NULL",
        String => "STRING",
        Integer => "INTEGER",
        UnsignedInteger => "UNSIGNED_INTEGER",
        Float => "FLOAT",
        Boolean => "BOOLEAN",
    }
}

java_enum! {
    /// Java's `DeclaredKind` (main's P4, `4793298ba`, merged 2026-11-23): a run-time parameter whose placeholder each
    /// database types by its declared Pure type -- a Float's, a Decimal's, a Number's, a Date's and a DateTime's. It
    /// replaces the type hole's `ValueKind` and `ValueTyping`, which main deleted.
    DeclaredKind {
        Float => "FLOAT",
        Decimal => "DECIMAL",
        Number => "NUMBER",
        Date => "DATE",
        DateTime => "DATE_TIME",
    }
}

java_enum! {
    /// Java's `OutputCol.Origin`: where a column name was born.
    Origin {
        Physical => "PHYSICAL",
        PhysicalQuoted => "PHYSICAL_QUOTED",
        Derived => "DERIVED",
        PerKey => "PER_KEY",
    }
}

java_enum! {
    /// Java's `SqlSelect.SortKey.NullOrder`.
    NullOrder {
        NullsFirst => "NULLS_FIRST",
        NullsLast => "NULLS_LAST",
    }
}

java_enum! {
    /// Java's `SqlSource.Join.Kind`.
    JoinKind {
        Inner => "INNER",
        Left => "LEFT",
        Right => "RIGHT",
        Full => "FULL",
        Cross => "CROSS",
        CrossLateral => "CROSS_LATERAL",
        AsofLeft => "ASOF_LEFT",
        LeftLateral => "LEFT_LATERAL",
    }
}

java_enum! {
    /// Java's `SqlSource.GridReport.Part` (main's, 2026-10-30): a raw grid's column names, its cells one row each (as
    /// values or as text), its rows each as the list of its cells.
    GridReportPart {
        Columns => "COLUMNS",
        Cells => "CELLS",
        Texts => "TEXTS",
        Rows => "ROWS",
    }
}

java_enum! {
    /// Java's `SqlSource.SourceUrl.Form` (main's `2f164ec44`, merged 2026-11-23): what one row of the source is -- an
    /// array's element, or a JSON connection's record and its place.
    SourceUrlForm {
        Elements => "ELEMENTS",
        Records => "RECORDS",
    }
}

java_enum! {
    /// Java's `SqlSource.Catalog.Grid`.
    CatalogGrid {
        Schemas => "SCHEMAS",
        Tables => "TABLES",
        Columns => "COLUMNS",
        PrimaryKeys => "PRIMARY_KEYS",
    }
}

java_enum! {
    /// Java's `SqlExpr.PlanParam.ValueType` (main's `PlanParam.Kind` until L-B.PlanParam, 2026-11-18; merged 2026-11-30 at
    /// `8d6bc27c5`): the parameter's declared Pure type as a value class -- `OTHER` exactly the declared types with no
    /// value class of their own. MirJson still writes it under the key `kind`. (`RAW`, the temp-table protocol's bare
    /// splice, went with it: legend-engine's plan-template placeholder is the compatibility edge's.)
    ParamValueType {
        String => "STRING",
        Date => "DATE",
        StrictDate => "STRICT_DATE",
        Datetime => "DATETIME",
        Float => "FLOAT",
        Boolean => "BOOLEAN",
        Enum => "ENUM",
        Other => "OTHER",
    }
}

java_enum! {
    /// Java's `SqlExpr.Quantifier`.
    Quantifier {
        Any => "ANY",
        All => "ALL",
    }
}

java_enum! {
    /// Java's `SqlExpr.TaggedList.Order` (the dialect seam's form of a tagged list, 2026-11-30): the order a tagged
    /// list's positions hold, which its root's rows are returned in.
    TaggedOrder {
        Position => "POSITION",
        PositionDesc => "POSITION_DESC",
        Comparable => "COMPARABLE",
        ComparableDesc => "COMPARABLE_DESC",
        ComparableThenType => "COMPARABLE_THEN_TYPE",
        ComparableThenTypeDesc => "COMPARABLE_THEN_TYPE_DESC",
    }
}

java_enum! {
    /// Java's `SqlExpr.FloatLit.Kind` (register S20, main's Phase 5b, merged 2026-11-30): how a target's database computes
    /// with a Float literal -- the double, or the DECIMAL of its digits. The kind rides in the literal's type fact.
    FloatLitKind {
        Double => "DOUBLE",
        Decimal => "DECIMAL",
    }
}

java_enum! {
    /// Java's `RaiseKind` (main's phase D, D1.1; merged 2026-11-30 at `8d6bc27c5`): the kinds of a product raise, what a
    /// statement's guard refuses, one closed list. A raise's message is a `RaiseText` of one of these; its WORDS are the
    /// error layer's (`com.legend.error.ErrorKind`), never SQL.
    RaiseKind {
        DivideByZero => "DIVIDE_BY_ZERO",
        ShiftOutOfRange => "SHIFT_OUT_OF_RANGE",
        DatePartAbsent => "DATE_PART_ABSENT",
        IndexOutOfBounds => "INDEX_OUT_OF_BOUNDS",
        InsertOutOfBounds => "INSERT_OUT_OF_BOUNDS",
        SqrtOfNegative => "SQRT_OF_NEGATIVE",
        InverseTrigOutOfDomain => "INVERSE_TRIG_OUT_OF_DOMAIN",
        // log of a value at or below 0, raised as legend-pure's interpreter does (main's #268, `01156627f9`; merged
        // 2026-12-16 at `5947f98e7b`)
        LogOutOfDomain => "LOG_OUT_OF_DOMAIN",
        SizeNotMultiplicity => "SIZE_NOT_MULTIPLICITY",
        SliceBoundsInverted => "SLICE_BOUNDS_INVERTED",
        DateComponentInvalid => "DATE_COMPONENT_INVALID",
        CastImpossible => "CAST_IMPOSSIBLE",
        InstanceNotOf => "INSTANCE_NOT_OF",
        MatchFailure => "MATCH_FAILURE",
        RangeStepZero => "RANGE_STEP_ZERO",
        ListLengthsDiffer => "LIST_LENGTHS_DIFFER",
        MapKeysMisaligned => "MAP_KEYS_MISALIGNED",
        MapKeyNull => "MAP_KEY_NULL",
        MapKeysNotUnique => "MAP_KEYS_NOT_UNIQUE",
        TextNotInteger => "TEXT_NOT_INTEGER",
        TextNotFloat => "TEXT_NOT_FLOAT",
        TextNotDate => "TEXT_NOT_DATE",
        InverseTrigNan => "INVERSE_TRIG_NAN",
        ParsedNanNotHeld => "PARSED_NAN_NOT_HELD",
        NotFiniteNotHeld => "NOT_FINITE_NOT_HELD",
        DatePastYears => "DATE_PAST_YEARS",
        DateOutsideYears => "DATE_OUTSIDE_YEARS",
        IntegerPast64Bits => "INTEGER_PAST_64_BITS",
        MixedRankInexact => "MIXED_RANK_INEXACT",
        ParameterFractionNotKept => "PARAMETER_FRACTION_NOT_KEPT",
        // main's 62 kinds of `e1ec68ff6f` (stage R, step R3) are in Java's declaration order below: a parameter's, a
        // text's fraction, and those of a landing, of the deployed views and of a deployed read, which are refused
        // under the swap before a statement holds one -- a kind travels by its name, its words by its site's number
        ParameterNotOfEnumeration => "PARAMETER_NOT_OF_ENUMERATION",
        ParameterOfTooFew => "PARAMETER_OF_TOO_FEW",
        SecondFractionNotKept => "SECOND_FRACTION_NOT_KEPT",
        TextFractionNotKept => "TEXT_FRACTION_NOT_KEPT",
        JudgedInstantNotHeld => "JUDGED_INSTANT_NOT_HELD",
        JudgedTreeNotTyped => "JUDGED_TREE_NOT_TYPED",
        CsvTooWide => "CSV_TOO_WIDE",
        TableNotAsDeclared => "TABLE_NOT_AS_DECLARED",
        TableColumnOfAnotherType => "TABLE_COLUMN_OF_ANOTHER_TYPE",
        TableWithoutAColumn => "TABLE_WITHOUT_A_COLUMN",
        TableKeyedOtherwise => "TABLE_KEYED_OTHERWISE",
        TableKeptOtherwise => "TABLE_KEPT_OTHERWISE",
        TableNotDeployed => "TABLE_NOT_DEPLOYED",
        TableNotIceberg => "TABLE_NOT_ICEBERG",
        FileHeaderDiffers => "FILE_HEADER_DIFFERS",
        FileNotAsDeclared => "FILE_NOT_AS_DECLARED",
        FileNotWhole => "FILE_NOT_WHOLE",
        FileHeaderBreaksOtherwise => "FILE_HEADER_BREAKS_OTHERWISE",
        FileColumnTwice => "FILE_COLUMN_TWICE",
        FileRowWidthDiffers => "FILE_ROW_WIDTH_DIFFERS",
        FileLineNotAnObject => "FILE_LINE_NOT_AN_OBJECT",
        FileValueMissing => "FILE_VALUE_MISSING",
        FileNumberNotWhole => "FILE_NUMBER_NOT_WHOLE",
        FileDateWrittenOtherwise => "FILE_DATE_WRITTEN_OTHERWISE",
        FileTextTooLong => "FILE_TEXT_TOO_LONG",
        FileDocumentNotKept => "FILE_DOCUMENT_NOT_KEPT",
        FileKeyTwice => "FILE_KEY_TWICE",
        FilePeriodBackwards => "FILE_PERIOD_BACKWARDS",
        FilePeriodsOverlap => "FILE_PERIODS_OVERLAP",
        FileNotThere => "FILE_NOT_THERE",
        FileReplaced => "FILE_REPLACED",
        TimeZoneNotKnown => "TIME_ZONE_NOT_KNOWN",
        TableOfAnotherIngest => "TABLE_OF_ANOTHER_INGEST",
        PeriodsLandedOtherwise => "PERIODS_LANDED_OTHERWISE",
        RequestLandedOtherwise => "REQUEST_LANDED_OTHERWISE",
        RequestLandedWithOtherAttributes => "REQUEST_LANDED_WITH_OTHER_ATTRIBUTES",
        BarrierDoesNotHold => "BARRIER_DOES_NOT_HOLD",
        FileEmpty => "FILE_EMPTY",
        FileGivenTwice => "FILE_GIVEN_TWICE",
        FilesKeyTwice => "FILES_KEY_TWICE",
        FilesRowsDiffer => "FILES_ROWS_DIFFER",
        FileColumnMissing => "FILE_COLUMN_MISSING",
        FilesColumnMissing => "FILES_COLUMN_MISSING",
        FileColumnNeeded => "FILE_COLUMN_NEEDED",
        RequestReadOtherwise => "REQUEST_READ_OTHERWISE",
        FileLandedAlready => "FILE_LANDED_ALREADY",
        SnapshotEmpty => "SNAPSHOT_EMPTY",
        SnapshotTooSmall => "SNAPSHOT_TOO_SMALL",
        FileLandedBefore => "FILE_LANDED_BEFORE",
        DeployedNameTaken => "DEPLOYED_NAME_TAKEN",
        DeployedKindChanged => "DEPLOYED_KIND_CHANGED",
        DeployedParametersChanged => "DEPLOYED_PARAMETERS_CHANGED",
        DeployedColumnChanged => "DEPLOYED_COLUMN_CHANGED",
        DeployedColumnLost => "DEPLOYED_COLUMN_LOST",
        DeployedFormOld => "DEPLOYED_FORM_OLD",
        FunctionsAreEverybodys => "FUNCTIONS_ARE_EVERYBODYS",
        ProductNotDeployed => "PRODUCT_NOT_DEPLOYED",
        ProductNotAllowed => "PRODUCT_NOT_ALLOWED",
        ProductNotFound => "PRODUCT_NOT_FOUND",
        ProductAmongOthers => "PRODUCT_AMONG_OTHERS",
        ProductMoved => "PRODUCT_MOVED",
        ProductStandsOn => "PRODUCT_STANDS_ON",
        ProductCircle => "PRODUCT_CIRCLE",
        ReaderUnknown => "READER_UNKNOWN",
        ViewKeyTwice => "VIEW_KEY_TWICE",
        ViewValueChanged => "VIEW_VALUE_CHANGED",
        WindowFrameInverted => "WINDOW_FRAME_INVERTED",
        WindowFrameOffsetInvalid => "WINDOW_FRAME_OFFSET_INVALID",
        SubstringOutOfRange => "SUBSTRING_OUT_OF_RANGE",
        AssertTrue => "ASSERT_TRUE",
        AssertFalse => "ASSERT_FALSE",
        AssertNotEmpty => "ASSERT_NOT_EMPTY",
        UserFail => "USER_FAIL",
    }
}

impl RaiseKind {
    /// Java's `RaiseKind.MARK`, U+001C: the mark a product raise's text opens with, before its kind's name.
    pub const MARK: char = '\u{1c}';

    /// Java's `RaiseKind.TOKEN`: what a raise site's token opens with -- the mark, then `LG#`.
    pub const TOKEN: &'static str = "\u{1c}LG#";

    /// Java's `RaiseKind.token(n)`: the text a statement raises for its site `n`.
    pub fn token(n: i32) -> String {
        format!("{}{n}", RaiseKind::TOKEN)
    }

    /// Java's `RaiseKind.COUNT`: what stands before each number a raise's text ends with.
    pub const COUNT: char = ',';

    /// Java's `RaiseKind.counts(operands)` (main at `e1ec68ff6f`): how many numbers a raise of this kind, written with
    /// `operands` operands, sends after its site's number -- a row's kind one where it is written with more operands
    /// than its row's facts, the files' rows one, a snapshot's size two, any other none.
    pub fn counts(self, operands: usize) -> usize {
        match self.row_facts() {
            Some(facts) => usize::from(operands > facts),
            None => match self {
                RaiseKind::FilesRowsDiffer => 1,
                RaiseKind::SnapshotTooSmall => 2,
                _ => 0,
            },
        }
    }

    /// Java's `RaiseKind.ofARow()`: whether the kind is of one row of a file.
    pub fn of_a_row(self) -> bool {
        self.row_facts().is_some()
    }

    /// Java's `RaiseKind.OF_A_ROW`: the facts a row's kind is written with.
    fn row_facts(self) -> Option<usize> {
        match self {
            RaiseKind::FileRowWidthDiffers | RaiseKind::FileLineNotAnObject => Some(1),
            RaiseKind::FileValueMissing | RaiseKind::FileNumberNotWhole | RaiseKind::FileDocumentNotKept => Some(2),
            RaiseKind::FileDateWrittenOtherwise | RaiseKind::FileTextTooLong => Some(3),
            _ => None,
        }
    }

    /// Java's `RaiseKind.sent(text)` (main at `e1ec68ff6f`, where it replaces `siteNumber`): what `text` sends where it
    /// is a raise's -- the mark, `LG#`, its site's number (at least 1, at most nine digits) and then each number after
    /// a [`RaiseKind::COUNT`] (one to eighteen digits), nothing else -- or none where it is no token (a user's `LG#1`,
    /// unmarked, is none).
    pub fn sent(text: &str) -> Option<Sent> {
        let mut parts = text.strip_prefix(RaiseKind::TOKEN)?.split(RaiseKind::COUNT);
        let digits = |t: &str, most: usize| !t.is_empty() && t.len() <= most && t.bytes().all(|b| b.is_ascii_digit());
        let site = parts.next()?;
        if !digits(site, 9) || site.starts_with('0') {
            return None;
        }
        let mut numbers = Vec::new();
        for n in parts {
            if !digits(n, 18) {
                return None;
            }
            numbers.push(n.parse::<i64>().ok()?);
        }
        Some(Sent {
            site: site.parse().ok()?,
            numbers,
        })
    }
}

/// Java's `RaiseKind.Sent`: what a raise's text sends -- its site's number, and the numbers written after it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Sent {
    pub site: i32,
    pub numbers: Vec<i64>,
}

/// Java's `SqlExpr.Reason` (main's E-4, the cast-and-case rule, ruled 2026-11-12; merged 2026-11-30 at `8d6bc27c5`): WHY
/// a `Cast` or a `Case` is in the SQL -- the user's own Pure call or a named product rule. MirJson spells it by its
/// `code()`, never its `name()`, and refuses an unknown spelling with `Reason.of`'s own words. `DATABASE_TEXT`
/// (`database_text`: a value's text as the database writes it, legend-engine's in-query cast) is main's, merged
/// 2026-12-02 at `f9d7c7c530` (`3a77e88968`, `ee59e3e55c`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Reason {
    User,
    Declared,
    Conform,
    Operator,
    Carrier,
    Print,
    Raise,
    Dialect,
    Judge,
    JudgeNanos,
    DatabaseText,
    Slot,
}

impl Reason {
    /// Every constant, in Java's declaration order (`values()`).
    pub const ALL: &'static [Reason] = &[
        Reason::User,
        Reason::Declared,
        Reason::Conform,
        Reason::Operator,
        Reason::Carrier,
        Reason::Print,
        Reason::Raise,
        Reason::Dialect,
        Reason::Judge,
        Reason::JudgeNanos,
        Reason::DatabaseText,
        Reason::Slot,
    ];

    /// The constant's Java `name()` (its record text, `reason=DIALECT`).
    pub fn as_str(self) -> &'static str {
        match self {
            Reason::User => "USER",
            Reason::Declared => "DECLARED",
            Reason::Conform => "CONFORM",
            Reason::Operator => "OPERATOR",
            Reason::Carrier => "CARRIER",
            Reason::Print => "PRINT",
            Reason::Raise => "RAISE",
            Reason::Dialect => "DIALECT",
            Reason::Judge => "JUDGE",
            Reason::JudgeNanos => "JUDGE_NANOS",
            Reason::DatabaseText => "DATABASE_TEXT",
            Reason::Slot => "SLOT",
        }
    }

    /// Java's `code()`: its spelling in a plan.
    pub fn code(self) -> &'static str {
        match self {
            Reason::User => "user",
            Reason::Declared => "declared",
            Reason::Conform => "conform",
            Reason::Operator => "operator",
            Reason::Carrier => "carrier",
            Reason::Print => "print",
            Reason::Raise => "raise",
            Reason::Dialect => "dialect",
            Reason::Judge => "judge",
            Reason::JudgeNanos => "judge_nanos",
            Reason::DatabaseText => "database_text",
            Reason::Slot => "slot",
        }
    }

    /// Java's `Reason.of(code)`: the reason a plan spells `code`, or `Reason.of`'s refusal by name.
    pub fn of(code: &str) -> Result<Reason, lite_json::Error> {
        Reason::ALL
            .iter()
            .copied()
            .find(|r| r.code() == code)
            .ok_or_else(|| lite_json::Error(format!("no cast-or-case reason is spelled '{code}'")))
    }
}

impl std::fmt::Display for Reason {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(self.as_str())
    }
}

java_enum! {
    /// Java's `SqlExpr.WindowCall.Frame.Kind`.
    FrameKind {
        Rows => "ROWS",
        Range => "RANGE",
    }
}

java_enum! {
    /// Java's `SqlDdl.ColumnType.Kind`: a plain declared column type.
    ColumnKind {
        Bigint => "BIGINT",
        Smallint => "SMALLINT",
        Tinyint => "TINYINT",
        Integer => "INTEGER",
        Float => "FLOAT",
        Double => "DOUBLE",
        Real => "REAL",
        Bit => "BIT",
        Timestamp => "TIMESTAMP",
        Date => "DATE",
        Time => "TIME",
        TimestampNs => "TIMESTAMP_NS",
        // main's #153 (`49c17cc978`, the setup-SQL build's part 8, merged at `2a35b99442`): the database's finest
        // date-time, the column legend-engine's executeInDb declares where its text declares one finer than a
        // microsecond (ruling 7); read and written by its name, as every kind
        TimestampFinest => "TIMESTAMP_FINEST",
        Json => "JSON",
        Varchar => "VARCHAR",
        Other => "OTHER",
        Distinct => "DISTINCT",
        Array => "ARRAY",
        Object => "OBJECT",
    }
}

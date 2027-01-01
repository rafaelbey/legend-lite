// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.parser.PmcdParser;
import com.legend.protocol.spec.ValueSpecification;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE ONE-PASS READER (docs/designs/2026-12-16-pmcd-one-pass-reader.md): the JSON text read once into an index and
 * the records read from it. The older shapes upstream's converters bring current are read as the current shapes they
 * mean, where the reader meets them (until 2026-12-16 a walk of the whole tree rewrote them first; the corpus holds the
 * readers to that walk's answer, parser-equivalence's ModelReaderParityTest), and a refusal names the line and column
 * of what it refuses.
 */
class OnePassReaderTest {

    /** What lite writes for a lambda's JSON, read. */
    private static String read(String lambda) {
        return ProtocolEmitter.emitLambda(ProtocolReader.lambda(lambda));
    }

    private static String lambda(String parameter, String body) {
        return "{\"_type\":\"lambda\",\"body\":[" + body + "],\"parameters\":[" + parameter + "]}";
    }

    private static String type(String path) {
        return "{\"rawType\":{\"_type\":\"packageableType\",\"fullPath\":\"" + path + "\"},\"typeArguments\":[],"
                + "\"multiplicityArguments\":[],\"typeVariableValues\":[]}";
    }

    private static final String ONE = "\"multiplicity\":{\"lowerBound\":1,\"upperBound\":1}";
    private static final String X = "{\"_type\":\"var\",\"name\":\"x\"}";

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "a class | String",
        "a class by path | my::P",
    })
    void aVariableItsClassNamesIsReadAsItsType(String what, String path) {
        String older = lambda("{\"_type\":\"var\",\"name\":\"x\",\"class\":\"" + path + "\"," + ONE + "}", X);
        String current = lambda("{\"_type\":\"var\",\"name\":\"x\",\"genericType\":" + type(path) + "," + ONE + "}", X);
        assertEquals(read(current), read(older));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "named by its class | `\"class\":\"meta::pure::mapping::Result\"`",
        "a type with no type argument | `\"genericType\":{\"rawType\":{\"_type\":\"packageableType\",\"fullPath\":"
                + "\"meta::pure::mapping::Result\"},\"typeArguments\":[],\"multiplicityArguments\":[],"
                + "\"typeVariableValues\":[]}`",
        "a type with no type arguments field | `\"genericType\":{\"rawType\":{\"_type\":\"packageableType\","
                + "\"fullPath\":\"meta::pure::mapping::Result\"},\"multiplicityArguments\":[],"
                + "\"typeVariableValues\":[]}`",
    })
    void aResultWithNoTypeArgumentIsAResultOfAny(String what, String typed) {
        // upstream's converter: Result is Result<Any|1..*>
        String any = "{\"rawType\":{\"_type\":\"packageableType\",\"fullPath\":\"meta::pure::mapping::Result\"},"
                + "\"typeArguments\":[" + type("meta::pure::metamodel::type::Any") + "],"
                + "\"multiplicityArguments\":[{\"lowerBound\":1}],\"typeVariableValues\":[]}";
        String older = lambda("{\"_type\":\"var\",\"name\":\"x\"," + typed + "," + ONE + "}", X);
        String current = lambda("{\"_type\":\"var\",\"name\":\"x\",\"genericType\":" + any + "," + ONE + "}", X);
        assertEquals(read(current), read(older));
    }

    private static String key(String name, String expression) {
        return "{\"_type\":\"keyExpression\",\"add\":false,\"key\":{\"_type\":\"string\",\"value\":\"" + name + "\"},"
                + "\"expression\":" + expression + "}";
    }

    private static String newOf(String path, String... keys) {
        return "{\"_type\":\"func\",\"function\":\"new\",\"parameters\":[{\"_type\":\"packageableElementPtr\","
                + "\"fullPath\":\"" + path + "\"},{\"_type\":\"string\",\"value\":\"\"},{\"_type\":\"collection\","
                + "\"multiplicity\":{\"lowerBound\":" + keys.length + ",\"upperBound\":" + keys.length + "},"
                + "\"values\":[" + String.join(",", keys) + "]}]}";
    }

    private static String call(String function, String fControl, String... parameters) {
        return "{\"_type\":\"func\",\"function\":\"" + function + "\",\"fControl\":\"" + fControl + "\","
                + "\"parameters\":[" + String.join(",", parameters) + "]}";
    }

    private static final String ONE_INT = "{\"_type\":\"integer\",\"value\":1}";
    private static final String NAME = "{\"_type\":\"string\",\"value\":\"n\"}";
    private static final String DOC = "{\"_type\":\"string\",\"value\":\"d\"}";
    private static final String FN = "{\"_type\":\"lambda\",\"body\":[{\"_type\":\"var\",\"name\":\"r\"}],"
            + "\"parameters\":[{\"_type\":\"var\",\"name\":\"r\"}]}";
    private static final String EMPTY = "{\"_type\":\"collection\",\"values\":[]}";

    @Test
    void aNewOfAPairIsThePairCall() {
        assertEquals(read(lambda("", call("meta::pure::functions::collection::pair", "pair_U_1__V_1__Pair_1_",
                        ONE_INT, NAME))),
                read(lambda("", newOf("meta::pure::functions::collection::Pair", key("first", ONE_INT),
                        key("second", NAME)))));
        // a key left out is the empty collection
        assertEquals(read(lambda("", call("meta::pure::functions::collection::pair", "pair_U_1__V_1__Pair_1_",
                        EMPTY, NAME))),
                read(lambda("", newOf("Pair", key("second", NAME)))));
    }

    @Test
    void aNewOfAColumnSpecificationIsTheColCall() {
        assertEquals(read(lambda("", call("meta::pure::tds::col",
                        "col_Function_1__String_1__BasicColumnSpecification_1_", FN, NAME))),
                read(lambda("", newOf("meta::pure::tds::BasicColumnSpecification", key("func", FN),
                        key("name", NAME)))));
        assertEquals(read(lambda("", call("meta::pure::tds::col",
                        "col_Function_1__String_1__String_1__BasicColumnSpecification_1_", FN, NAME, DOC))),
                read(lambda("", newOf("BasicColumnSpecification", key("name", NAME), key("func", FN),
                        key("documentation", DOC)))));
    }

    @Test
    void aNewOfAnOlapRankIsTheFuncCall() {
        assertEquals(read(lambda("", call("meta::pure::tds::func", "func_FunctionDefinition_1__TdsOlapRank_1_", FN))),
                read(lambda("", newOf("meta::pure::tds::TdsOlapRank", key("func", FN)))));
    }

    @Test
    void aNewOfAnAggregateValueIsTheAggCall() {
        assertEquals(read(lambda("", call("meta::pure::tds::agg",
                        "agg_String_1__FunctionDefinition_1__FunctionDefinition_1__AggregateValue_1_", NAME, FN, FN))),
                read(lambda("", newOf("AggregateValue", key("name", NAME), key("mapFn", FN),
                        key("aggregateFn", FN)))));
        assertEquals(read(lambda("", call("meta::pure::functions::collection::agg",
                        "agg_FunctionDefinition_1__FunctionDefinition_1__AggregateValue_1_", FN, FN))),
                read(lambda("", newOf("meta::pure::functions::collection::AggregateValue", key("mapFn", FN),
                        key("aggregateFn", FN)))));
        IllegalArgumentException one = assertThrows(IllegalArgumentException.class,
                () -> read(lambda("", newOf("AggregateValue", key("mapFn", FN)))));
        assertTrue(one.getMessage().startsWith(
                "protocol JSON: Unexpected number of parameters values for AggregateValue, got 1, at line 1, column "),
                one.getMessage());
    }

    @Test
    void aNewOfAnotherClassIsReadAsWritten() {
        String other = newOf("my::P", key("name", NAME));
        assertFalse(read(lambda("", other)).contains("fControl"));
    }

    @Test
    void aNewWhoseKeysAreNoCollectionIsRefused() {
        String bad = "{\"_type\":\"func\",\"function\":\"new\",\"parameters\":[{\"_type\":\"packageableElementPtr\","
                + "\"fullPath\":\"Pair\"},{\"_type\":\"string\",\"value\":\"\"},{\"_type\":\"string\",\"value\":\"\"}]}";
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> read(lambda("", bad)));
        assertTrue(e.getMessage().contains("a new of Pair whose keys are not a collection"), e.getMessage());
    }

    @Test
    void aRefusalNamesTheLineAndColumnOfWhatItRefuses() {
        // a model's JSON as Studio sends it, on many lines; a field no rule takes, in its second element
        String json = Json.toPretty(Json.parse(SourceInformation.stripAll(PmcdParser.parseDocument("""
                Class my::A
                {
                  name: String[1];
                }

                Class my::B
                {
                  size: Integer[1];
                }
                """))));
        int b = json.indexOf("\"name\": \"B\"");
        assertTrue(b > 0, json);
        String bad = json.substring(0, b) + "\"bogus\": 1, " + json.substring(b);
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < b; i++) {
            if (bad.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        // the place of the refused field's value, after "bogus":
        String at = ", at line " + line + ", column " + (b - lineStart + "\"bogus\": ".length() + 1);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ModelReader.read(bad));
        assertTrue(e.getMessage().contains("'bogus'"), e.getMessage());
        assertTrue(e.getMessage().endsWith(at), e.getMessage() + " (expected " + at + ")");
    }

    @Test
    void aRefusalOfJsonHeldAsATreeHasNoPlace() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ModelReader.read(
                Json.parse("{\"_type\":\"data\",\"elements\":[{\"_type\":\"aNewElement\"}]}")));
        assertFalse(e.getMessage().contains(", at line "), e.getMessage());
    }

    @Test
    void aLambdaRefusalNamesItsPlace() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ProtocolReader.lambda("{\"_type\":\"lambda\",\n \"body\":[{\"_type\":\"var\",\"name\":\"x\","
                        + "\"what\":1}],\"parameters\":[]}"));
        // the place of the refused field's value, 1, on the second line
        assertTrue(e.getMessage().endsWith(", at line 2, column 43"), e.getMessage());
    }

    /** A lambda's text that is no JSON object is refused at its place, as every refusal of a text is (the third audit
     *  of PR #322, its nit 3). */
    @Test
    void aLambdaThatIsNoObjectIsRefusedAtItsPlace() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ProtocolReader.lambda("  [1]"));
        assertEquals("protocol JSON: a lambda is not a JSON object, at line 1, column 3", e.getMessage());
    }

    /** A multiplicity with no lower bound, which a literal's needs but the empty-set fix's does not, is refused once the
     *  literal is read, in its words and at its object, which is what this pins (PR #324's audit, M1: the refusal was
     *  made as every such multiplicity was read, a scan of the text before it each, though the empty-set fix raises
     *  none; it is now made when it is raised, which no assertion here can tell). */
    @Test
    void aMultiplicityWithNoLowerBoundIsRefusedAtItsObject() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ProtocolReader.lambda("{\"_type\":\"lambda\",\"parameters\":[],\n\"body\":[{\"_type\":\"integer\","
                        + "\"value\":1,\"multiplicity\":{\"upperBound\":1}}]}"));
        assertEquals("protocol JSON: multiplicity has no 'lowerBound', at line 2, column 53", e.getMessage());
    }

    @Test
    void aTypeNoRuleReadsIsRefusedAtItsObject() {
        // the body's second value, of a _type no rule reads: its object, on the third line at column 2
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ProtocolReader.lambda("{\"_type\":\"lambda\",\"parameters\":[],\n\"body\":[{\"_type\":\"integer\","
                        + "\"value\":1},\n {\"_type\":\"aNewValue\"}]}"));
        assertTrue(e.getMessage().contains("no reader rule for value specification _type 'aNewValue'"), e.getMessage());
        assertTrue(e.getMessage().endsWith(", at line 3, column 2"), e.getMessage());
    }

    @Test
    void aRuleCheckingWhatItReadIsRefusedAtItsObject() {
        // a string the wire never spells (multiLine:false), refused by its rule's own check, which holds no value to
        // name: the place of the object the rule reads, on the second line at column 9 -- named once
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ProtocolReader.lambda("{\"_type\":\"lambda\",\"parameters\":[],\n\"body\":[{\"_type\":\"string\","
                        + "\"value\":\"a\",\"multiLine\":false}]}"));
        assertTrue(e.getMessage().contains("multiLine:false"), e.getMessage());
        assertTrue(e.getMessage().endsWith(", at line 2, column 9"), e.getMessage());
        assertEquals(1, e.getMessage().split(", at line ", -1).length - 1, e.getMessage());
    }

    /** A request's parameter value is bound as the let the reader reads of
     *  {@code {"_type":"func","function":"letFunction","parameters":[{"_type":"string","value":name}, value]}} (the
     *  JSON the edge wrote into the lambda's until 2026-12-16), from its place in a request's text and from a tree
     *  alike. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"_type\":\"string\",\"value\":\"EMEA\"}",
            "{\"_type\":\"integer\",\"value\":5}",
            "{\"_type\":\"collection\",\"multiplicity\":{\"lowerBound\":1,\"upperBound\":1},\"values\":"
                    + "[{\"_type\":\"string\",\"value\":\"Alpha\"}]}",
            "{\"_type\":\"strictDate\",\"value\":\"2026-12-16\"}",
            "{\"_type\":\"classInstance\",\"type\":\"colSpec\",\"value\":{\"name\":\"a\"}}",
            "{\"_type\":\"property\",\"property\":\"EMEA\",\"parameters\":[{\"_type\":\"packageableElementPtr\","
                    + "\"fullPath\":\"my::Region\"}]}"})
    void aParameterValueIsBoundAsTheLetTheReaderReads(String value) {
        ValueSpecification read = ProtocolReader.valueSpec(Json.parse("{\"_type\":\"func\",\"function\":\"letFunction\","
                + "\"parameters\":[{\"_type\":\"string\",\"value\":\"x\"}," + value + "]}"));
        String request = "{\"parameterValues\": [{\"name\": \"x\", \"value\": " + value + "}]}";
        assertEquals(read, ProtocolReader.let("x", request, request.indexOf(value), new Json.Config(4096)));
        assertEquals(read, ProtocolReader.let("x", Json.parse(value)));
    }

    /**
     * Every refusal leaves the readers a plain IllegalArgumentException, as main's did: the doors name a refusal of the
     * JSON by its class (PR #322's second audit, must-fix 3). Each names its place: one raised where it is, one a rule
     * raises once its object's values are read at that object, and a request's let refused once its value is read at
     * the value; JSON held as a tree has none.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "an element no rule reads | model | `{\"_type\":\"data\",\"elements\":[{\"_type\":\"nosuchElement\"}]}`",
        "a field no rule takes | lambda | `{\"_type\":\"lambda\",\"body\":[{\"_type\":\"var\",\"name\":\"x\","
                + "\"y\":1}]}`",
        "a rule's check once its values are read | lambda | `{\"_type\":\"lambda\",\"body\":[{\"_type\":"
                + "\"string\",\"value\":\"a\",\"multiLine\":false}]}`",
        "a let's value checked once it is read | let | `{\"_type\":\"classInstance\",\"type\":\"colSpec\","
                + "\"value\":{\"name\":\"a\"},\"sourceInformation\":{\"sourceId\":\"\",\"startLine\":1,"
                + "\"startColumn\":2,\"endLine\":1,\"endColumn\":3}}`",
        "a model held as a tree | elements | `[]`",
    })
    void everyRefusalIsAnIllegalArgumentNamingItsPlace(String what, String entry, String json) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> {
            switch (entry) {
                case "model" -> ModelReader.read(json);
                case "lambda" -> ProtocolReader.lambda(json);
                case "let" -> ProtocolReader.let("x", json, 0, new Json.Config(4096));
                default -> ModelReader.elementNodes(Json.parse(json));
            }
        });
        assertEquals(IllegalArgumentException.class, e.getClass(), e.getMessage());
        assertTrue(e.getMessage().startsWith("protocol JSON: "), e.getMessage());
        assertEquals(!entry.equals("elements"), e.getMessage().contains(", at line 1, column "), e.getMessage());
    }

    /** A request's lambda is read where the request holds it, at the limit its caller gives: legend-engine's routes
     *  give the request's, 4096, as deep as main read it inside the request's tree (PR #322's second audit, must-fix 4:
     *  read at 1,024, a not 520 deep was refused). */
    @Test
    void aRequestsLambdaIsReadAtTheLimitItsCallerGives() throws Exception {
        String not = "{\"_type\":\"boolean\",\"value\":true}";
        for (int i = 0; i < 520; i++) {
            not = "{\"_type\":\"func\",\"function\":\"not\",\"parameters\":[" + not + "]}";
        }
        String lambda = "{\"_type\":\"lambda\",\"body\":[" + not + "]}";
        String request = "{\"lambda\":" + lambda + "}";
        int at = request.indexOf(lambda);
        assertEquals(onABigStack(() -> ProtocolEmitter.emitLambda(
                        ProtocolReader.lambda((Json.Obj) Json.parse(lambda, new Json.Config(4096))))),
                onABigStack(() -> ProtocolEmitter.emitLambda(ProtocolReader.lambda(request, at, new Json.Config(4096)))));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> onABigStack(() -> ProtocolReader.lambda(request, at, new Json.Config(1024))));
        assertTrue(e.getMessage().startsWith("Nesting depth exceeds limit of 1024"), e.getMessage());
    }

    /** {@code read}'s answer, or what it throws, read on a thread with a 64 MB stack: a deep read's stack is not what a
     *  test of a depth limit is about (on the JVM's default 1 MiB stack the reader reads 2,000 nested calls in a warm
     *  JVM and 2,400 in a fresh one, measured 2026-12-16 after the one-pass reader's follow-ups halved its frames a
     *  call; 800 and 1,000 before them). */
    static <T> T onABigStack(java.util.concurrent.Callable<T> read) throws Exception {
        java.util.concurrent.FutureTask<T> task = new java.util.concurrent.FutureTask<>(read);
        Thread t = new Thread(null, task, "a big stack", 64L << 20);
        t.start();
        try {
            return task.get();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof Exception x) {
                throw x;
            }
            throw e;
        }
    }

    /** A relation mapping's source function writes its parameters, none in the function form: one that leaves them out
     *  is refused, as main's reader refused it (PR #322's second audit, S2: read as an expression, it was emitted as the
     *  function form, and read back as that). */
    @Test
    void aRelationSourceFunctionWithNoParametersIsRefused() {
        // ~src w::thingsFn() as lite writes it (written as JSON: a relation mapping's source span is a known difference
        // of lite's emitter from the engine's, on one line, which the own corpus would harvest from its text)
        String written = "{\"_type\":\"func\",\"function\":\"w::thingsFn\",\"parameters\":[]}";
        String json = "{\"_type\":\"data\",\"elements\":[{\"_type\":\"mapping\",\"associationMappings\":[],"
                + "\"classMappings\":[{\"_type\":\"relation\",\"class\":\"w::Thing\",\"primaryKey\":[],"
                + "\"propertyMappings\":[{\"_type\":\"relationFunctionPropertyMapping\",\"column\":\"ID\","
                + "\"property\":{\"class\":\"w::Thing\",\"property\":\"id\"}}],\"root\":true,"
                + "\"sourceLambda\":{\"_type\":\"lambda\",\"body\":[" + written + "],\"parameters\":[]}}],"
                + "\"enumerationMappings\":[],\"includedMappings\":[],\"name\":\"M\",\"package\":\"w\",\"tests\":[]}]}";
        assertTrue(ProtocolEmitter.emit(ModelReader.read(json)).contains(written));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ModelReader.read(
                json.replace(written, "{\"_type\":\"func\",\"function\":\"w::thingsFn\"}")));
        assertTrue(e.getMessage().startsWith("protocol JSON: relation source function has no 'parameters', at line 1, "),
                e.getMessage());
    }

    private static final String SPANNED = """
            Class my::A
            {
              name: String[1];
              size: Integer[0..1];
              derived() {$this.name + '!'}: String[1];
            }

            function my::f(a: my::A[1]): String[1]
            {
              $a.name + 'x'
            }
            """;

    private static final String ENGINE_SPAN = "\\{\"endColumn\":(\\d+),\"endLine\":(\\d+),\"sourceId\":\"\","
            + "\"startColumn\":(\\d+),\"startLine\":(\\d+)\\}";

    /** A span is read to the same record however its JSON spells it: as the engine's writer does (taken at once,
     *  {@code JsonCursor.shaped}), on many lines, or its fields in another order. */
    @Test
    void aSpanReadsTheSameHoweverItIsSpelled() {
        String engine = PmcdParser.parseDocument(SPANNED);
        assertTrue(engine.contains("\"sourceInformation\":{\"endColumn\":"), engine);
        String reordered = engine.replaceAll(ENGINE_SPAN,
                "{\"startLine\":$4,\"startColumn\":$3,\"sourceId\":\"\",\"endLine\":$2,\"endColumn\":$1}");
        assertFalse(reordered.contains("{\"endColumn\":"), reordered);
        // written again in the engine's spelling, each span's numbers are the ones read
        assertEquals(engine, ProtocolEmitter.emit(ModelReader.read(engine)));
        assertEquals(engine, ProtocolEmitter.emit(ModelReader.read(reordered)));
        assertEquals(engine, ProtocolEmitter.emit(ModelReader.read(Json.toPretty(Json.parse(engine)))));
    }

    /** A span that is nearly the engine's spelling is read field by field, and refused there as any other is. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "a number past an int | `{\"endColumn\":12345678901,\"endLine\":$2,\"sourceId\":\"\",\"startColumn\":$3,"
                + "\"startLine\":$4}` | is out of an int's range: 12345678901",
        "a number with a fraction | `{\"endColumn\":$1,\"endLine\":1.5,\"sourceId\":\"\",\"startColumn\":$3,"
                + "\"startLine\":$4}` | endLine",
        "a zero before a number | `{\"endColumn\":0$1,\"endLine\":$2,\"sourceId\":\"\",\"startColumn\":$3,"
                + "\"startLine\":$4}` | Leading zeros",
        "a field missing | `{\"endColumn\":$1,\"endLine\":$2,\"sourceId\":\"\",\"startColumn\":$3}` "
                + "| has no 'startLine'",
        "a field no rule takes | `{\"endColumn\":$1,\"endLine\":$2,\"sourceId\":\"\",\"startColumn\":$3,"
                + "\"startLine\":$4,\"more\":1}` | 'more'",
        "a text for a number | `{\"endColumn\":\"$1\",\"endLine\":$2,\"sourceId\":\"\",\"startColumn\":$3,"
                + "\"startLine\":$4}` | endColumn",
    })
    void aSpanNearlyTheEnginesIsRefusedAsAnyOther(String what, String span, String says) {
        String bad = PmcdParser.parseDocument(SPANNED).replaceAll(ENGINE_SPAN, span);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ModelReader.read(bad));
        assertTrue(e.getMessage().contains(says), e.getMessage());
        assertTrue(e.getMessage().contains("line 1"), e.getMessage());
    }

    /** A span naming its source is no span of the engine's spelling, and keeps its source's name. */
    @Test
    void aSpanNamingItsSourceKeepsTheName() {
        String named = PmcdParser.parseDocument(SPANNED).replace("\"sourceId\":\"\"", "\"sourceId\":\"a.pure\"");
        assertEquals(named, ProtocolEmitter.emit(ModelReader.read(named)));
    }

    @Test
    void theTextAndTheTreeReadTheSameModel() {
        String json = SourceInformation.stripAll(PmcdParser.parseDocument("""
                Class my::A
                {
                  name: String[1];
                  derived() {$this.name + '!'}: String[1];
                }
                function my::f(r: meta::pure::mapping::Result[1]): Any[*] { $r.values }
                """));
        assertEquals(ProtocolEmitter.emit(ModelReader.read(Json.parse(json, new Json.Config(4096)))),
                ProtocolEmitter.emit(ModelReader.read(json)));
    }
}

// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import java.util.HashMap;
import java.util.Map;

/** A model that holds what is hard to write in Java: several supertypes, names Java keeps, names of java.lang's types,
 *  two classes of one name in two packages, associations that loop, defaults, keys, and text a comment must not end
 *  on. */
final class Zoo {

    private Zoo() {
    }

    static final String MODEL = """
            ###Pure
            Enum zoo::Color { RED, 'dark blue', class }
            Enum <<doc.deprecated>> {doc.doc = 'A size. */ <b>'} zoo::Size { {doc.doc = 'small */ one'} S, L }

            Class <<typemodifiers.abstract>> {doc.doc = 'A living thing. */ \\\\u0041 <b> @see {x}'} zoo::Animal
            {
                <<equality.Key>> id: Integer[1];
                {doc.doc = 'Its name.'} name: String[1];
                nickname: String[0..1];
                tags: String[*];
                color: zoo::Color[0..1];
            }
            Class zoo::Named { label: String[0..1]; }
            Class <<temporal.businesstemporal>> zoo::Dog extends zoo::Animal, zoo::Named
            {
                weight: Float[1];
                good: Boolean[1] = true;
                born: StrictDate[0..1];
                seen: DateTime[0..1];
                any: Date[0..1];
                price: Decimal[0..1];
                count: Number[0..1];
                legs: Integer[1] = 4;
                toys: zoo::Toy[1..*];
                pair: Integer[2];
                upTo: String[0..3];
                kind: zoo::Color[1] = zoo::Color.RED;
                'odd name': String[0..1];
                class: String[0..1];
                int: Integer[0..1];
                <<doc.deprecated>> old: String[0..1];
                fullName() { $this.name + ' the dog' }: String[1];
            }
            Class zoo::Puppy extends zoo::Dog
            [ young: $this.legs > 0 ]
            {
                ageWeeks: Integer[1];
            }
            Class zoo::Toy { squeaks: Boolean[0..1]; label: String[1]; }
            Class zoo::Builder { x: String[0..1]; }
            Class zoo::Fields { x: String[0..1]; }
            Class zoo::Object { b: zoo::Builder[0..1]; f: zoo::Fields[0..1]; list: zoo::List[*]; o: zoo::Objects[0..1]; }
            Class zoo::List { items: String[*]; }
            Class zoo::Objects { n: Integer[1]; over: zoo::Override[0..1]; }
            Class zoo::Override { n: Integer[0..1]; hashCode: Integer[0..1]; toString: String[0..1]; }
            Class other::Toy { owner: zoo::Toy[0..1]; self: other::Toy[0..1]; all: zoo::Animal[*]; }
            Association zoo::Ownership { owner: zoo::Named[0..1]; pets: zoo::Toy[*]; }
            Association zoo::Friends { friends: zoo::Toy[*]; friendOf: zoo::Toy[*]; }
            """;

    /** A model of the names the writer uses itself: its own locals, methods, nested types and constants as
     *  properties; the types of java.lang, java.util, java.time and the annotation libraries as classes of one
     *  package beside a class that uses every type; properties named as other properties' getters, setters and
     *  adders; two temporal supertypes; a class with nothing, with one property, with a property of its subclass. */
    static final String HARD = """
            ###Pure
            Enum hard::E { pureName, PURE_PATH, fromPureName, values, valueOf, name, ordinal, E, value }
            Class hard::Locals
            {
                o: String[0..1]; that: String[0..1]; other: String[0..1]; value: String[0..1]; values: String[*];
                built: String[0..1]; given: String[0..1]; result: String[0..1]; hash: Integer[0..1];
                builder: String[0..1]; build: String[0..1]; name: String[1]; size: Integer[0..1];
                equals: String[0..1]; hashCode: Integer[0..1]; toString: String[0..1]; getClass: String[0..1];
                clone: String[0..1]; Objects: String[0..1]; Override: String[0..1]; String: String[0..1];
                Object: String[0..1]; List: String[*]; PURE_PATH: String[0..1]; serialVersionUID: Integer[0..1];
                java: String[0..1]; pureName: String[0..1]; e: hard::E[0..1]; Locals: String[0..1];
            }
            Class hard::Nested { Builder: String[0..1]; Fields: String[0..1]; Impl: String[0..1]; NestedImpl: String[0..1]; }
            Class hard::Getters
            {
                x: String[0..1]; getX: String[0..1]; isX: Boolean[0..1]; setX: String[0..1]; withX: String[0..1];
                flag: Boolean[1]; isFlag: Boolean[1];
            }
            Class hard::Tags { tag: String[*]; }
            Class hard::MoreTags extends hard::Tags { addTag: String[0..1]; addAllTag: String[*]; allTag: String[*]; }
            Class hard::Parent { child: hard::Child[0..1]; }
            Class hard::Child extends hard::Parent { x: String[0..1]; }
            Class hard::Empty { }
            Class hard::One { only: String[1]; }
            Class <<temporal.businesstemporal>> hard::TA { a: String[0..1]; }
            Class <<temporal.businesstemporal>> hard::TB { b: String[0..1]; }
            Class <<temporal.bitemporal>> hard::TC extends hard::TA, hard::TB { c: String[0..1]; }
            Class hard::Defaults
            {
                a: Integer[1] = 3000000000; n: Number[1] = 0.12345678901234567890123D; f: Float[1] = 0.1;
                d: Decimal[1] = 0.12345678901234567890123D; i: Number[1] = 5; g: Float[1] = 16777217.0;
                s: String[1] = 'a"b'; whole: Float[1] = 2.0; day: StrictDate[1] = %2020-02-29;
                e: hard::E[1] = hard::E.value;
            }
            Class hard::Uses
            {
                d: StrictDate[0..1]; t: DateTime[0..1]; any: Date[0..1]; n: Decimal[0..1]; num: Number[0..1];
                i: Integer[1]; f: Float[1]; b: Boolean[1]; l: String[*]; two: Integer[2]; e: hard::E[1];
                <<equality.Key>> key: String[1]; many: hard::Uses[*];
            }
            Class hard::Long { v: String[0..1]; }
            Class hard::Double { v: String[0..1]; }
            Class hard::Deprecated { v: String[0..1]; }
            Class hard::Serializable { v: String[0..1]; }
            Class hard::Optional { v: String[0..1]; }
            Class hard::Collection { v: String[0..1]; }
            Class hard::Collections { v: String[0..1]; }
            Class hard::ArrayList { v: String[0..1]; }
            Class hard::LinkedHashSet { v: String[0..1]; }
            Class hard::Set { v: String[0..1]; }
            Class hard::Temporal { v: String[0..1]; }
            Class hard::LocalDate { v: String[0..1]; }
            Class hard::ZonedDateTime { v: String[0..1]; }
            Class hard::BigDecimal { v: String[0..1]; }
            Class hard::BigInteger { v: String[0..1]; }
            Class hard::JsonProperty { v: String[0..1]; }
            Class hard::JsonIgnore { v: String[0..1]; }
            Class hard::Generated { v: String[0..1]; }
            Class hard::Nullable { v: String[0..1]; }
            Class hard::NotNull { v: String[0..1]; }
            Class hard::Valid { v: String[0..1]; }
            Class hard::Size { v: String[0..1]; }
            Class hard::SerializedName { v: String[0..1]; }
            Class hard::IllegalArgumentException { v: String[0..1]; }
            Class hard::Enum { v: String[0..1]; }
            Class hard::locals::Thing { uses: hard::Uses[0..1]; hard: String[0..1]; E: String[0..1]; state: hard::E[1] = hard::E.value; }
            Class hard::locals::Uses { other: hard::Uses[0..1]; }
            Class hard::Rooted { hard: String[0..1]; E: String[0..1]; Enum: String[0..1]; state: hard::E[1] = hard::E.value; }
            Class hard::Accents { 'é': String[*]; 'é_': String[*]; 'addÉ': String[0..1]; 'naïve name': String[0..1]; }
            Class hard::Three { x: String[0..1]; x_: String[0..1]; getX: String[0..1]; tag: String[*]; tag_: Integer[*]; addAllTag: String[0..1]; }
            Association hard::Peers { peers: hard::Locals[*]; peerOf: hard::Locals[*]; }
            """;

    private static final Map<String, ModelContext> COMPILED = new HashMap<>();

    static ModelContext model() {
        return of(MODEL);
    }

    static synchronized ModelContext of(String text) {
        return COMPILED.computeIfAbsent(text, Compiler::compileModel);
    }

    static Map<String, String> generate(Map<String, String> settings) {
        return JavaClassGenerator.generate(model(), JavaClassOptions.of(settings));
    }
}

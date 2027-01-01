// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.legend.Compiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The feature a refusal names reaches whoever asks for it by its type, however far from the throw: a class's mapping
 *  withheld when it was normalized, a property refused where a query reads it. */
class RefusalFeatureTest {

    private static final String MODEL = """
            ###Pure
            Class f::Src { id: Integer[1]; name: String[0..1]; names: String[*]; all() { $this.names->joinStrings(',') }: String[1]; first() { $this.id + 1 }: Integer[1]; }
            Class f::Part { name: String[1]; }
            Association f::Parts { whole: f::Src[0..1]; parts: f::Part[*]; }
            Association f::Main { of: f::Src[0..1]; main: f::Part[0..1]; }
            Class f::View
            {
              id: Integer[1]; loud: String[*]; each: String[*]; any: Boolean[1]; alone: Boolean[1];
              routed: f::Named[0..1]; passed: f::Part[0..1];
            }
            Class f::Calls { kept: String[1]; loud: String[*]; all: String[1]; made: f::Part[1]; pair: f::Part[*]; derived: Integer[1]; called: Integer[1]; }
            function f::twice(s: f::Src[1]): Integer[1] { $s.id * 2 }
            Class f::Named { name: String[1]; }
            Class f::Row { id: Integer[1]; best: Integer[0..1]; }
            ###Relational
            Database f::DB ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(20)) Table N (ID INTEGER, NAME VARCHAR(20)) Join J(T.ID = N.ID) Join K(T.ID = N.ID) )
            ###Mapping
            Mapping f::M
            (
              *f::Src: Relational { ~mainTable [f::DB] T id: [f::DB] T.ID, name: [f::DB] T.NAME, names: [f::DB] @J | N.NAME }
              *f::Part: Relational { ~mainTable [f::DB] N name: [f::DB] N.NAME }
              f::Parts: Relational { AssociationMapping ( parts: [f::DB] @J, whole: [f::DB] @J ) }
              f::Main: Relational { AssociationMapping ( main: [f::DB] @K, of: [f::DB] @K ) }
              *f::Named[named]: Pure { ~src f::Part name: $src.name }
              *f::View: Pure
              {
                ~src f::Src
                id: $src.id,
                loud: $src.names->map(n|$n->toUpper()),
                each: $src.name->map(n|$src.names),
                any: $src.parts->isNotEmpty(),
                alone: $src.main->isNotEmpty(),
                routed[named]: $src.main,
                passed: $src.main
              }
              *f::Row: Relational { ~mainTable [f::DB] T id: [f::DB] T.ID, best: array_max([f::DB] T.NAME) }
            )
            Mapping f::Chained ( *f::Calls: Pure { ~src f::Src kept: $src.names->filter(n|$n != 'x')->joinStrings(','), loud: $src.names->map(n|$n->toUpper()), all: $src.all(), made: ^f::Part(name = $src.id->toString()), pair: [^f::Part(name = 'a'), ^f::Part(name = 'b')], derived: $src.first, called: f::twice($src) } )
            ###Connection
            ModelChainConnection f::Chain { mappings: [ f::M ]; }
            RelationalDatabaseConnection f::C { store: f::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime f::R { mappings: [ f::M ]; connections: [ f::DB: [ c: f::C ] ]; }
            Runtime f::Over { mappings: [ f::Chained ]; connections: [ ModelStore: [ m: f::Chain ], f::DB: [ c: f::C ] ]; }
            """;

    private static final String DATED = """
            ###Pure
            Class d::Item { id: Integer[1]; day: Date[1]; next: d::Item[0..1]; nexts: d::Item[*]; prices: d::Price[*]; }
            Class <<temporal.businesstemporal>> d::Price { amount: Integer[1]; }
            Class d::View { id: Integer[1]; day: Date[1]; next: d::View[0..1]; nexts: d::View[*]; prices: d::Shown[*]; dear: d::Dear[0..1]; }
            Class d::Dear { id: Integer[1]; name: String[1]; ids: Integer[*]; words: String[*]; next: d::Dear[0..1]; }
            Class <<temporal.businesstemporal>> d::Shown { amount: Integer[1]; }
            ###Relational
            Database d::DB
            (
              Table I (ID INTEGER PRIMARY KEY, DAY DATE NOT NULL, NXT INTEGER)
              Table P ( milestoning( business(BUS_FROM = F, BUS_THRU = T) ) ID INTEGER PRIMARY KEY, IID INTEGER NOT NULL, AMOUNT INTEGER NOT NULL, F DATE PRIMARY KEY, T DATE )
              Join IP(I.ID = P.IID) Join NX(I.NXT = {target}.ID)
            )
            ###Mapping
            Mapping d::M
            (
              *d::Item: Relational { ~mainTable [d::DB] I id: [d::DB] I.ID, day: [d::DB] I.DAY, next: [d::DB] @NX, nexts: [d::DB] @NX, prices: [d::DB] @IP }
              *d::Price: Relational { ~mainTable [d::DB] P amount: [d::DB] P.AMOUNT }
              *d::View: Pure { ~src d::Item id: $src.id, day: $src.day, next: $src.next, nexts: $src.nexts, pricesAllVersions: $src.pricesAllVersions, dear: $src }
              *d::Dear: Pure { ~src d::Item ~filter $src.id > 1 id: $src.id, name: $src.id->toString(), ids: $src.nexts.id, words: [$src.id->toString(), 'w'], next: $src.next }
              *d::Shown: Pure { ~src d::Price amount: $src.amount }
            )
            ###Connection
            RelationalDatabaseConnection d::C { store: d::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime d::R { mappings: [ d::M ]; connections: [ d::DB: [ c: d::C ] ]; }
            """;

    private static @com.legend.base.Nullable CatalogFeature of(String query, String runtime) {
        return of(MODEL, query, runtime);
    }

    private static @com.legend.base.Nullable CatalogFeature of(String model, String query, String runtime) {
        var ctx = Compiler.compileModel(model);
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> Compiler.query(ctx, query).executionPlan(runtime), query);
        return NotImplementedException.featureOf(e);
    }

    @Test
    void aWithheldMappingsRefusalNamesIt() {
        assertEquals(CatalogFeature.DYNAFUNCTION, of(MODEL
                .replace(" Join J(", " Filter Best(array_max(T.NAME) = 'a') Join J(")
                .replace("*f::Row: Relational { ", "*f::Row: Relational { ~filter [f::DB] Best "),
                "|f::Row.all()->project(~[id: x|$x.id])", "f::R"));
    }

    @Test
    void anUnsupportedLinesRefusalNamesIt() {
        assertEquals(CatalogFeature.DYNAFUNCTION, of("|f::Row.all()->project(~[best: x|$x.best])", "f::R"));
    }

    private static String fetch(String classFqn, String read) {
        String tree = "(#{" + classFqn + "{" + read + "}}#)";
        return "|" + classFqn + ".all()->graphFetch" + tree + "->serialize" + tree;
    }

    @ParameterizedTest
    @CsvSource({"f::View, each, f::R, FUNCTION_OVER_A_LIST", "f::Calls, pair{name}, f::Over, M2M_TARGET_INSTANTIATION"})
    void aPropertyRefusedAtUseNamesIt(String classFqn, String read, String runtime, CatalogFeature feature) {
        assertEquals(feature, of(fetch(classFqn, read), runtime));
    }

    /** A graph's value is the line's question of the source; their answers are in worked-answers/mapped-fetched.txt. */
    @ParameterizedTest
    @CsvSource({"f::View, loud, f::R", "f::View, any, f::R", "f::View, alone, f::R", "f::Calls, kept, f::Over",
            "f::Calls, loud, f::Over", "f::Calls, made{name}, f::Over"})
    void aFetchedValueWorkedOutOfTheSourceIsPlanned(String classFqn, String read, String runtime) {
        assertDoesNotThrow(() -> Compiler.query(Compiler.compileModel(MODEL), fetch(classFqn, read))
                .executionPlan(runtime));
    }

    @Test
    void aReadThatCannotBeAskedOfTheSourceNamesIt() {
        assertEquals(CatalogFeature.M2M_TRANSFORM, of("|f::View.all()->project(~[v: x|$x.routed])", "f::R"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"d::Item.all()->project(~[v: x|$x.next.prices($x.day).amount])",
            "d::Item.all()->project(~[v: x|$x.next.prices($x.next.day).amount])",
            "d::Item.all()->filter(x|$x.nexts.prices($x.day).amount == 1)->project(~[v: x|$x.id])",
            "d::Item.all()->project(~[v: x|$x.prices($x.day->adjust(1, DurationUnit.DAYS)).amount])",
            "d::View.all()->project(~[v: x|$x.next.prices($x.day).amount])",
            "d::View.all()->project(~[v: x|$x.nexts.prices($x.day).amount])",
            "d::View.all()->project(~[v: x|$x.prices($x.day->adjust(1, DurationUnit.DAYS)).amount])",
            "d::Item.all()->project(~[v: x|$x.prices($x.prices(%2020-06-01)->concatenate($x.prices(%2021-06-01))->first()"
                    + "->toOne().businessDate).amount])",
            "d::View.all()->project(~[v: x|$x.prices(d::Shown.all(%2020-06-01)->toOne().businessDate).amount])"})
    void aDateItsJoinCannotReadNamesIt(String query) {
        assertEquals(CatalogFeature.DATED_NAVIGATION, of(DATED, "|" + query, "d::R"));
    }

    /** What is asked of an object that its set's ~filter may leave out: a list, and whether one it leads to is there. */
    @ParameterizedTest
    @ValueSource(strings = {"project(~[v: x|$x.dear.ids])", "project(~[v: x|$x.dear.words->size()])",
            "project(~[v: x|$x.dear.words->joinStrings(',')])", "filter(x|$x.dear.words->contains('w'))->project(~[v: x|$x.id])",
            "project(~[v: x|$x.dear.next->isNotEmpty()])", "filter(x|$x.dear.next->isEmpty())->project(~[v: x|$x.id])",
            "project(~[v: x|$x.dear.next.next->size()])"})
    void whatIsAskedOfAnObjectThatMayBeLeftOutNamesIt(String query) {
        assertEquals(CatalogFeature.M2M_TRANSFORM, of(DATED, "|d::View.all()->" + query, "d::R"));
    }

    @Test
    void aRefusalOfNoneNamesNone() {
        assertNull(NotImplementedException.featureOf(new NotImplementedException("a gap")));
        assertNull(of("|f::Src.all()->project(~[n: x|$x.nowhere])", "f::R"));
        assertEquals(CatalogFeature.GROUP_BY, NotImplementedException.featureOf(new IllegalStateException("around",
                new NotImplementedException("outer", new NotImplementedException(CatalogFeature.GROUP_BY, "inner")))));
    }
}

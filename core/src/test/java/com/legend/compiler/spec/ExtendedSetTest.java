// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedNewInstance;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A SET THAT EXTENDS ANOTHER IS TYPED FROM ITS PARENT'S TYPING ({@link ExtendedSet}): the rows it reads and the value
 * of each property it inherits stand as the parent's function typed them, and its filter, its own lines and its
 * construction are typed against its own class. What it types as is what its own code types as
 * ({@link ExtendedSetTypings}).
 */
class ExtendedSetTest {

    /** The model every case extends: the sets a case adds go before the mapping's last line. */
    private static final String MODEL = """
            Class m::Account
            {
               id: String[1]; kind: String[1]; balance: Float[0..1]; cutoff: StrictTime[0..1]; owner: m::Owner[0..1];
            }
            Class m::Cash extends m::Account { }
            Class m::Margin extends m::Account { limit: Float[0..1]; ownerName: String[0..1]; }
            Class m::Segregated extends m::Cash { }
            Class m::Owner { name: String[1]; }
            Class m::Named extends m::Owner { }
            Class m::Ledger { id: String[1]; kind: StrictTime[0..1]; balance: Float[0..1]; owner: m::Owner[0..1]; }
            ###Relational
            Database m::DB
            (
               Table ACCOUNT (ID VARCHAR(10) PRIMARY KEY, KIND VARCHAR(10), BALANCE FLOAT, CREDIT_LIMIT FLOAT,
                  SEGREGATED BIT, OWNER_ID VARCHAR(10))
               Table OWNER (ID VARCHAR(10) PRIMARY KEY, NAME VARCHAR(50))
               Join Account_Owner(ACCOUNT.OWNER_ID = OWNER.ID)
               Filter Open(ACCOUNT.BALANCE is not null)
               Filter CashRows(ACCOUNT.KIND = 'CASH')
               Filter MarginRows(ACCOUNT.KIND = 'MARGIN')
               Filter SegregatedRows(ACCOUNT.SEGREGATED = 1)
            )
            ###Mapping
            Mapping m::M
            (
               *m::Account[base]: Relational
               {
                  ~mainTable [m::DB]ACCOUNT
                  id: [m::DB]ACCOUNT.ID,
                  kind: [m::DB]ACCOUNT.KIND,
                  balance: [m::DB]ACCOUNT.BALANCE,
                  owner: [m::DB]@Account_Owner
               }
               *m::Owner[owner]: Relational { ~mainTable [m::DB]OWNER  name: [m::DB]OWNER.NAME }
            )
            """;

    private static final String CASH = "   m::Cash[cash] extends [base]: Relational { ~filter [m::DB]CashRows }\n";

    private static String model(String sets) {
        int end = MODEL.lastIndexOf(')');
        return MODEL.substring(0, end) + sets + MODEL.substring(end);
    }

    /** {@code model} with its one {@code from} written as {@code to}. */
    private static String with(String model, String from, String to) {
        assertEquals(model.indexOf(from), model.lastIndexOf(from), from);
        assertTrue(model.contains(from), from);
        return model.replace(from, to);
    }

    private static TypedFunction set(ModelContext ctx, String name) {
        ctx.functionFqns();
        List<TypedFunction> functions = List.copyOf(ctx.findFunction(name));
        assertEquals(1, functions.size(), name);
        return functions.get(0);
    }

    private static TypedMap typed(SpecCompiler compiler, TypedFunction fn) {
        return (TypedMap) compiler.compile(fn).body().get(0);
    }

    private static TypedNewInstance made(TypedMap map) {
        return (TypedNewInstance) map.mapper().body().get(0);
    }

    @Test
    void aSetThatAddsAFilterTakesItsParentsRowsAndValues() {
        ModelContext ctx = Compiler.compileModel(model(CASH));
        SpecCompiler compiler = new SpecCompiler(ctx);
        TypedMap parent = typed(compiler, set(ctx, "m::M$class$m::Account"));
        TypedMap child = typed(compiler, set(ctx, "m::M$class$m::Cash"));

        assertEquals("m::Cash", made(child).classFqn());
        assertEquals(List.copyOf(made(parent).properties().keySet()), List.copyOf(made(child).properties().keySet()));
        // a plain column carries no identity: the child's value is the parent's typing itself
        assertSame(made(parent).properties().get("id"), made(child).properties().get("id"));
        assertSame(made(parent).properties().get("balance"), made(child).properties().get("balance"));
        // the child's rows are its own filter over the parent's rows, which carry no identity either
        assertSame(parent.source(), assertInstanceOf(TypedFilter.class, child.source()).source());
        assertNoDifference(ctx, 1);
    }

    @Test
    void aSetWithLinesOfItsOwnTypesThoseAndTakesTheRest() {
        ModelContext ctx = Compiler.compileModel(model("""
                   m::Margin[margin] extends [base]: Relational
                   {
                      ~filter [m::DB]MarginRows
                      balance: [m::DB]ACCOUNT.CREDIT_LIMIT,
                      limit: [m::DB]ACCOUNT.CREDIT_LIMIT
                   }
                """));
        SpecCompiler compiler = new SpecCompiler(ctx);
        TypedNewInstance parent = made(typed(compiler, set(ctx, "m::M$class$m::Account")));
        TypedNewInstance child = made(typed(compiler, set(ctx, "m::M$class$m::Margin")));

        assertSame(parent.properties().get("id"), child.properties().get("id"));
        assertSame(parent.properties().get("kind"), child.properties().get("kind"));
        assertNotSame(parent.properties().get("balance"), child.properties().get("balance"));
        assertTrue(String.valueOf(child.properties().get("balance")).contains("CREDIT_LIMIT"));
        assertTrue(child.properties().containsKey("limit"));
        assertNoDifference(ctx, 1);
    }

    @Test
    void aSetThatExtendsASetThatExtendsAnother() {
        ModelContext ctx = Compiler.compileModel(model(CASH + """
                   m::Segregated[segregated] extends [cash]: Relational { ~filter [m::DB]SegregatedRows }
                """));
        SpecCompiler compiler = new SpecCompiler(ctx);
        TypedNewInstance base = made(typed(compiler, set(ctx, "m::M$class$m::Account")));
        TypedNewInstance last = made(typed(compiler, set(ctx, "m::M$class$m::Segregated")));

        assertEquals("m::Segregated", last.classFqn());
        assertSame(base.properties().get("id"), last.properties().get("id"));
        assertNoDifference(ctx, 2);
    }

    @Test
    void aSetOfAnotherClassIsCheckedAgainstItsOwnClass() {
        // m::Ledger is no subclass of m::Account, and its kind is a StrictTime: the parent's value is refused for it
        String model = model("""
                   *m::Ledger[ledger] extends [base]: Relational { ~filter [m::DB]Open }
                """);
        List<String> errors = Compiler.compileErrors(model);
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).contains("m::M$class$m::Ledger") && errors.get(0).contains(
                "property 'kind' of 'm::Ledger': expected StrictTime, got String"), errors.get(0));
        assertNoDifference(Compiler.compileModel(model), 1);
    }

    @Test
    void aPropertyRefusedInTheParentIsRefusedInTheChildsOwnWords() {
        // the parent maps a string column to a StrictTime property: refused there, and in the child in its own words
        String model = with(model(CASH), "balance: [m::DB]ACCOUNT.BALANCE,",
                "balance: [m::DB]ACCOUNT.BALANCE, cutoff: [m::DB]ACCOUNT.KIND,");
        List<String> errors = Compiler.compileErrors(model);
        assertEquals(2, errors.size(), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("m::M$class$m::Account") && e.contains(
                "property 'cutoff' of 'm::Account': expected StrictTime, got String")), errors.toString());
        assertTrue(errors.stream().anyMatch(e -> e.contains("m::M$class$m::Cash") && e.contains(
                "property 'cutoff' of 'm::Cash': expected StrictTime, got String")), errors.toString());

        ModelContext ctx = Compiler.compileModel(model);
        SpecCompiler compiler = new SpecCompiler(ctx);
        TypedNewInstance parent = made(typed(compiler, set(ctx, "m::M$class$m::Account")));
        TypedNewInstance child = made(typed(compiler, set(ctx, "m::M$class$m::Cash")));
        // the values the parent's function typed are still the child's
        assertSame(parent.properties().get("id"), child.properties().get("id"));
        assertNotSame(parent.properties().get("cutoff"), child.properties().get("cutoff"));
        assertNoDifference(ctx, 1);
    }

    @Test
    void aSetWhoseParentRaisesIsTypedFromItsOwnCode() {
        // the parent's filter calls a function nothing defines: its function raises, and each child, which has a
        // filter of its own, compiles
        String model = with(with(model(CASH + """
                           m::Margin[margin] extends [base]: Relational { ~filter [m::DB]MarginRows }
                        """),
                "Filter Open(", "Filter Broken(noSuchFn(ACCOUNT.KIND) = 1)\n   Filter Open("),
                "~mainTable [m::DB]ACCOUNT\n", "~filter [m::DB]Broken\n      ~mainTable [m::DB]ACCOUNT\n");
        List<String> errors = Compiler.compileErrors(model);
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).contains("m::M$class$m::Account") && errors.get(0).contains("noSuchFn"),
                errors.toString());
        assertNoDifference(Compiler.compileModel(model), 2);
    }

    @Test
    void anErrorInTheChildsOwnFilterIsItsError() {
        String model = with(model(CASH), "Filter CashRows(ACCOUNT.KIND = 'CASH')",
                "Filter CashRows(noSuchFn(ACCOUNT.KIND) = 'CASH')");
        List<String> errors = Compiler.compileErrors(model);
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).contains("m::M$class$m::Cash") && errors.get(0).contains("noSuchFn"),
                errors.toString());
        assertNoDifference(Compiler.compileModel(model), 1);
    }

    @Test
    void aSetThatReadsWiderRowsTakesNoValueTypedForItsParentsRows() {
        // the child's own line reads a column through a join, so its rows are the table's joined to another: the
        // lines it inherits are written as the parent's are, and read rows of another type
        ModelContext ctx = Compiler.compileModel(model("""
                   m::Margin[margin] extends [base]: Relational
                   {
                      ownerName: [m::DB]@Account_Owner | [m::DB]OWNER.NAME
                   }
                """));
        SpecCompiler compiler = new SpecCompiler(ctx);
        TypedMap parent = typed(compiler, set(ctx, "m::M$class$m::Account"));
        TypedMap child = typed(compiler, set(ctx, "m::M$class$m::Margin"));

        assertNotEquals(parent.mapper().info(), child.mapper().info());
        assertNotSame(made(parent).properties().get("id"), made(child).properties().get("id"));
        assertNoDifference(ctx, 1);
    }

    /** Every generated function of {@code ctx} types as its own code does; {@code extending} sets extend another. */
    private static void assertNoDifference(ModelContext ctx, int extending) {
        ExtendedSetTypings.Found found = ExtendedSetTypings.of(ctx);
        assertEquals(List.of(), found.differences());
        assertEquals(extending, found.extending());
    }
}

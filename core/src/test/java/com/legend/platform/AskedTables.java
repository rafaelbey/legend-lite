// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.platform;

import com.legend.model.Function;
import com.legend.model.FunctionId;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The tables answered when asked, held to the whole tables built from the same declarations (2026-12-20,
 * docs/records/compiler-perf-2026-12-19): every id's declaration and row, every name's declarations in order, an id and a
 * name no declaration has, and then the whole views, asked of the table answered when asked last (they build it whole).
 */
final class AskedTables {

    private AskedTables() {
    }

    /** A model's declarations over a list, each in its order. */
    static DeclarationTable.Source over(List<? extends Function> model) {
        return new DeclarationTable.Source() {
            @Override
            public List<? extends Function> withId(FunctionId id) {
                return model.stream().filter(f -> FunctionId.of(f).equals(id)).toList();
            }

            @Override
            public List<? extends Function> at(String fqn) {
                return model.stream().filter(f -> f.qualifiedName().equals(fqn)).toList();
            }

            @Override
            public List<? extends Function> all() {
                return model;
            }
        };
    }

    /** The table answered when asked over {@code model}'s declarations alone (an empty catalog). */
    static DeclarationTable askedOver(List<? extends Function> model) {
        return DeclarationTable.asked(DeclarationTable.of(List.of()), over(model));
    }

    /** The whole table over {@code declarations} (all of them the model's) and the one answered when asked over them:
     *  the latter held to the former; the whole one answered. */
    static DeclarationTable both(List<? extends Function> declarations) {
        DeclarationTable whole = DeclarationTable.of(declarations);
        answersAsWhole(whole, askedOver(declarations));
        return whole;
    }

    /** {@code asked} answers as {@code whole}: each id's declaration (the same object), each name's declarations (the
     *  same objects, in order), an absent id and name, then the whole views. */
    static void answersAsWhole(DeclarationTable whole, DeclarationTable asked) {
        List<String> names = new ArrayList<>();
        for (FunctionId id : whole.ids()) {
            Function d = Objects.requireNonNull(whole.get(id));
            assertSame(d, asked.get(id), "the declaration of " + id);
            if (!names.contains(d.qualifiedName())) {
                names.add(d.qualifiedName());
            }
        }
        for (String name : names) {
            List<Function> w = whole.at(name);
            List<Function> a = asked.at(name);
            assertEquals(w.size(), a.size(), "the declarations at " + name);
            for (int i = 0; i < w.size(); i++) {
                assertSame(w.get(i), a.get(i), "the declarations at " + name + ", place " + i);
            }
        }
        assertNull(asked.get(new FunctionId("no::such::fn_Integer_1__Integer_1_")));
        assertEquals(List.of(), asked.at("no::such::fn"));
        assertEquals(List.of(), asked.at("bare"));
        // the whole views last: they build the table answered when asked whole
        assertEquals(new ArrayList<>(whole.ids()), new ArrayList<>(asked.ids()));
        assertEquals(whole.size(), asked.size());
        assertEquals(whole.duplicates(), asked.duplicates());
    }

    /** The whole table over {@code declarations} from {@code registrations}, and the one answered when asked over the
     *  same: the latter held to the former; the whole one answered. */
    static ImplementationTable both(List<? extends Function> declarations, Registrations registrations) {
        ImplementationTable whole = ImplementationTable.build(DeclarationTable.of(declarations), registrations);
        answersAsWhole(whole, ImplementationTable.asked(askedOver(declarations), registrations),
                DeclarationTable.of(declarations));
        return whole;
    }

    /** {@code asked} answers as {@code whole}, both over {@code declarations}: each id's row, an absent id, then the
     *  whole views (the rows in order, the dangling, the conflicts, the walled members). */
    static void answersAsWhole(ImplementationTable whole, ImplementationTable asked, DeclarationTable declarations) {
        for (FunctionId id : declarations.ids()) {
            assertEquals(whole.of(id), asked.of(id), "the row of " + id);
            Function d = Objects.requireNonNull(declarations.get(id));
            assertEquals(whole.rowOf(d), asked.rowOf(d), "rowOf " + id);
            assertEquals(whole.runsByRule(d), asked.runsByRule(d), "runsByRule " + id);
        }
        assertNull(asked.of(new FunctionId("no::such::fn_Integer_1__Integer_1_")));
        assertEquals(new ArrayList<>(whole.rows().entrySet()), new ArrayList<>(asked.rows().entrySet()));
        assertEquals(whole.dangling(), asked.dangling());
        assertEquals(whole.conflicts(), asked.conflicts());
        assertEquals(whole.memberWalls(), asked.memberWalls());
    }
}

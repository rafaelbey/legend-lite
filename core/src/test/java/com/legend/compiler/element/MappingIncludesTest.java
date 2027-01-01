// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.element;

import com.legend.Compiler;
import com.legend.model.MappingDefinition;
import com.legend.model.MappingDefinition.ClassBinding;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A mapping's bindings with its includes' ({@link MappingIncludes}): the one walk's answer
 * ({@link MappingDefinition#withIncludes}), keyed by class, and worked out once a model.
 */
class MappingIncludesTest {

    private static final String MODEL = """
            ###Pure
            Class w::Person { name: String[1]; }
            Class w::Firm { legalName: String[1]; }
            Class w::Desk { code: String[1]; }
            ###Relational
            Database w::DB (
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Table PERSON2 (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL_NAME VARCHAR(100))
              Table DESK (ID INTEGER PRIMARY KEY, CODE VARCHAR(100))
            )
            ###Mapping
            Mapping w::Desks ( w::Desk: Relational { ~mainTable [w::DB] DESK code: DESK.CODE } )
            Mapping w::Firms
            (
              include w::Desks
              w::Firm: Relational { ~mainTable [w::DB] FIRM legalName: FIRM.LEGAL_NAME }
            )
            Mapping w::People
            (
              include w::Desks
              w::Person[other]: Relational { ~mainTable [w::DB] PERSON2 name: PERSON2.NAME }
            )
            Mapping w::All
            (
              include w::Firms
              include w::People
              *w::Person[own]: Relational { ~mainTable [w::DB] PERSON name: PERSON.NAME }
            )
            """;

    private static List<String> names(List<MappingDefinition> mappings) {
        return mappings.stream().map(MappingDefinition::qualifiedName).toList();
    }

    @Test
    @DisplayName("the mapping first, then its includes depth first, each once")
    void theOrderIsTheOneWalks() {
        ModelContext ctx = Compiler.compileModel(MODEL);
        MappingDefinition all = ctx.findMapping("w::All").orElseThrow();
        assertEquals(List.of("w::All", "w::Firms", "w::Desks", "w::People"), names(all.withIncludes(ctx::findMapping)));
        assertEquals(List.of("w::Person", "w::Firm", "w::Desk", "w::Person"),
                MappingIncludes.bindings(ctx, all).stream().map(ClassBinding::classFqn).toList());
    }

    @Test
    @DisplayName("a class's bindings are each mapping's own, in the walk's order")
    void aClassesBindingsAcrossTheIncludes() {
        ModelContext ctx = Compiler.compileModel(MODEL);
        MappingDefinition all = ctx.findMapping("w::All").orElseThrow();
        List<ClassBinding> walked = new ArrayList<>();
        for (MappingDefinition m : all.withIncludes(ctx::findMapping)) {
            walked.addAll(m.bindings().ofClass("w::Person"));
        }
        assertEquals(2, walked.size());
        assertEquals(walked, MappingIncludes.ofClass(ctx, all, "w::Person"));
        assertSame(all.bindings().ofClass("w::Person").get(0), MappingIncludes.ofClass(ctx, all, "w::Person").get(0));
        assertEquals(1, MappingIncludes.ofClass(ctx, all, "w::Desk").size());
        assertEquals(List.of(), MappingIncludes.ofClass(ctx, all, "w::Nothing"));
        // an included mapping asked for itself answers its own includes alone
        MappingDefinition people = ctx.findMapping("w::People").orElseThrow();
        assertEquals(1, MappingIncludes.ofClass(ctx, people, "w::Person").size());
        assertEquals(List.of(), MappingIncludes.ofClass(ctx, people, "w::Firm"));
    }

    @Test
    @DisplayName("every binding, and those of several classes, are each mapping's in its declaration order")
    void everyBindingAndSeveralClasses() {
        ModelContext ctx = Compiler.compileModel(MODEL);
        MappingDefinition all = ctx.findMapping("w::All").orElseThrow();
        List<ClassBinding> every = new ArrayList<>();
        List<ClassBinding> two = new ArrayList<>();
        for (MappingDefinition m : all.withIncludes(ctx::findMapping)) {
            every.addAll(m.classBindings());
            two.addAll(m.bindings().ofClasses(List.of("w::Desk", "w::Person")));
        }
        assertEquals(4, every.size());
        assertEquals(every, MappingIncludes.bindings(ctx, all));
        assertEquals(two, MappingIncludes.ofClasses(ctx, all, List.of("w::Desk", "w::Person")));
        assertEquals(List.of(), MappingIncludes.ofClasses(ctx, all, List.of()));
    }

    @Test
    @DisplayName("a model works a mapping's includes out once")
    void workedOutOnce() {
        ModelContext ctx = Compiler.compileModel(MODEL);
        MappingDefinition all = ctx.findMapping("w::All").orElseThrow();
        assertSame(MappingIncludes.bindings(ctx, all), MappingIncludes.bindings(ctx, all));
        assertSame(MappingIncludes.ofClass(ctx, all, "w::Person"), MappingIncludes.ofClass(ctx, all, "w::Person"));
        // and another model its own
        ModelContext other = Compiler.compileModel(MODEL + "\n");
        MappingDefinition otherAll = other.findMapping("w::All").orElseThrow();
        assertSame(otherAll.bindings().ofClass("w::Person").get(0),
                MappingIncludes.ofClass(other, otherAll, "w::Person").get(0));
    }
}

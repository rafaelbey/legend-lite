// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.Gql;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The GraphQL AST wire read back -- the mirror of {@link GqlEmitter}, rule for rule: a bare-selection
 * operation has no {@code type}, an object type's {@code directives} is always empty, an input value
 * carries {@code defaultValue} only when it has one. Each object is one switch over its fields ({@link Fields}).
 */
final class GqlReader {

    private GqlReader() {
    }

    /** The document, its object open. */
    static Gql.Document document(Fields w) {
        w.type("executableDocument");
        List<Gql.Definition> definitions = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals("definitions")) {
                definitions = w.list(GqlReader::definition);
            } else {
                throw w.unknown();
            }
        }
        return new Gql.Document(w.need(definitions, "definitions"));
    }

    private static final Map<String, Function<Fields, Gql.Definition>> DEFINITIONS = Map.of(
            "operationDefinition", GqlReader::operation,
            "fragmentDefinition", GqlReader::fragment,
            "objectTypeDefinition", GqlReader::objectType,
            "schemaDefinition", GqlReader::schema,
            "directiveDefinition", GqlReader::directiveDef,
            "scalarTypeDefinition", GqlReader::scalarType,
            "interfaceTypeDefinition", GqlReader::interfaceType,
            "unionTypeDefinition", GqlReader::unionType,
            "enumTypeDefinition", GqlReader::enumType,
            "inputObjectTypeDefinition", GqlReader::inputObjectType);

    private static Gql.Definition definition(JsonCursor c) {
        Fields w = Fields.open(c, "GraphQL definition");
        return w.read(DEFINITIONS, w.type(), "GraphQL definition");
    }

    private static Gql.Definition operation(Fields w) {
        String type = null;
        String name = null;
        List<Gql.VariableDef> variables = null;
        List<Gql.Directive> directives = null;
        List<Gql.Selection> selections = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "type" -> type = w.str();
                case "name" -> name = w.str();
                case "variables" -> variables = w.list(GqlReader::variableDef);
                case "directives" -> directives = w.list(GqlReader::directive);
                case "selectionSet" -> selections = w.list(GqlReader::selection);
                default -> throw w.unknown();
            }
        }
        return new Gql.Operation(type, name, w.need(variables, "variables"), w.need(directives, "directives"),
                w.need(selections, "selectionSet"));
    }

    private static Gql.Definition fragment(Fields w) {
        String name = null;
        String typeCondition = null;
        List<Gql.Directive> directives = null;
        List<Gql.Selection> selections = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "typeCondition" -> typeCondition = w.str();
                case "directives" -> directives = w.list(GqlReader::directive);
                case "selectionSet" -> selections = w.list(GqlReader::selection);
                default -> throw w.unknown();
            }
        }
        return new Gql.Fragment(w.need(name, "name"), w.need(typeCondition, "typeCondition"),
                w.need(directives, "directives"), w.need(selections, "selectionSet"));
    }

    private static Gql.Definition objectType(Fields w) {
        boolean directives = false;
        String name = null;
        List<Gql.FieldDef> fields = null;
        List<String> implementsList = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "directives" -> {
                    w.emptyArray();
                    directives = true;
                }
                case "name" -> name = w.str();
                case "fields" -> fields = w.list(GqlReader::fieldDef);
                case "_implements" -> implementsList = w.strings();
                default -> throw w.unknown();
            }
        }
        w.need(directives, "directives");
        return new Gql.ObjectType(w.need(name, "name"), w.need(fields, "fields"),
                w.need(implementsList, "_implements"));
    }

    private static Gql.Definition schema(Fields w) {
        List<Gql.Directive> directives = null;
        List<Gql.RootOp> rootOps = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "directives" -> directives = w.list(GqlReader::directive);
                case "rootOperationTypeDefinitions" -> rootOps = w.objects("GraphQL root operation",
                        GqlReader::rootOp);
                default -> throw w.unknown();
            }
        }
        return new Gql.SchemaDef(w.need(directives, "directives"), w.need(rootOps, "rootOperationTypeDefinitions"));
    }

    private static Gql.Definition directiveDef(Fields w) {
        String name = null;
        List<Gql.InputValueDef> args = null;
        List<String> executable = null;
        List<String> typeSystem = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "argumentDefinitions" -> args = w.list(GqlReader::inputValue);
                case "executableLocation" -> executable = w.strings();
                case "typeSystemLocation" -> typeSystem = w.strings();
                default -> throw w.unknown();
            }
        }
        return new Gql.DirectiveDef(w.need(name, "name"), w.need(args, "argumentDefinitions"),
                w.need(executable, "executableLocation"), w.need(typeSystem, "typeSystemLocation"));
    }

    private static Gql.Definition scalarType(Fields w) {
        String name = null;
        List<Gql.Directive> directives = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "directives" -> directives = w.list(GqlReader::directive);
                default -> throw w.unknown();
            }
        }
        return new Gql.ScalarType(w.need(name, "name"), w.need(directives, "directives"));
    }

    private static Gql.Definition interfaceType(Fields w) {
        String name = null;
        List<Gql.Directive> directives = null;
        List<Gql.FieldDef> fields = null;
        List<String> implementsList = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "directives" -> directives = w.list(GqlReader::directive);
                case "fields" -> fields = w.list(GqlReader::fieldDef);
                case "_implements" -> implementsList = w.strings();
                default -> throw w.unknown();
            }
        }
        return new Gql.InterfaceType(w.need(name, "name"), w.need(directives, "directives"), w.need(fields, "fields"),
                w.need(implementsList, "_implements"));
    }

    private static Gql.Definition unionType(Fields w) {
        String name = null;
        List<Gql.Directive> directives = null;
        List<String> members = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "directives" -> directives = w.list(GqlReader::directive);
                case "members" -> members = w.strings();
                default -> throw w.unknown();
            }
        }
        return new Gql.UnionType(w.need(name, "name"), w.need(directives, "directives"), w.need(members, "members"));
    }

    private static Gql.Definition enumType(Fields w) {
        String name = null;
        List<Gql.Directive> directives = null;
        List<Gql.EnumValueDef> values = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "directives" -> directives = w.list(GqlReader::directive);
                case "values" -> values = w.objects("GraphQL enum value", GqlReader::enumValueDef);
                default -> throw w.unknown();
            }
        }
        return new Gql.EnumType(w.need(name, "name"), w.need(directives, "directives"), w.need(values, "values"));
    }

    private static Gql.Definition inputObjectType(Fields w) {
        String name = null;
        List<Gql.Directive> directives = null;
        List<Gql.InputValueDef> fields = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "directives" -> directives = w.list(GqlReader::directive);
                case "fields" -> fields = w.list(GqlReader::inputValue);
                default -> throw w.unknown();
            }
        }
        return new Gql.InputObjectType(w.need(name, "name"), w.need(directives, "directives"),
                w.need(fields, "fields"));
    }

    private static Gql.RootOp rootOp(Fields w) {
        String operationType = null;
        String type = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "operationType" -> operationType = w.str();
                case "type" -> type = w.str();
                default -> throw w.unknown();
            }
        }
        return new Gql.RootOp(w.need(operationType, "operationType"), w.need(type, "type"));
    }

    private static Gql.EnumValueDef enumValueDef(Fields w) {
        String value = null;
        List<Gql.Directive> directives = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "value" -> value = w.str();
                case "directives" -> directives = w.list(GqlReader::directive);
                default -> throw w.unknown();
            }
        }
        return new Gql.EnumValueDef(w.need(value, "value"), w.need(directives, "directives"));
    }

    private static Gql.FieldDef fieldDef(JsonCursor c) {
        return Fields.open(c, "GraphQL field definition").read(w -> {
            String name = null;
            Gql.TypeRef type = null;
            List<Gql.InputValueDef> args = null;
            List<Gql.Directive> directives = null;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "name" -> name = w.str();
                    case "type" -> type = typeRef(w.value());
                    case "argumentDefinitions" -> args = w.list(GqlReader::inputValue);
                    case "directives" -> directives = w.list(GqlReader::directive);
                    default -> throw w.unknown();
                }
            }
            return new Gql.FieldDef(w.need(name, "name"), w.need(type, "type"), w.need(args, "argumentDefinitions"),
                    w.need(directives, "directives"));
        });
    }

    private static Gql.InputValueDef inputValue(JsonCursor c) {
        return Fields.open(c, "GraphQL input value").read(w -> {
            String name = null;
            Gql.TypeRef type = null;
            Gql.Value defaultValue = null;
            List<Gql.Directive> directives = null;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "name" -> name = w.str();
                    case "type" -> type = typeRef(w.value());
                    case "defaultValue" -> defaultValue = value(w.value());
                    case "directives" -> directives = w.list(GqlReader::directive);
                    default -> throw w.unknown();
                }
            }
            return new Gql.InputValueDef(w.need(name, "name"), w.need(type, "type"), defaultValue,
                    w.need(directives, "directives"));
        });
    }

    private static Gql.VariableDef variableDef(JsonCursor c) {
        return Fields.open(c, "GraphQL variable definition").read(w -> {
            String name = null;
            Gql.TypeRef type = null;
            Gql.Value defaultValue = null;
            boolean directives = false;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "name" -> name = w.str();
                    case "type" -> type = typeRef(w.value());
                    case "defaultValue" -> defaultValue = value(w.value());
                    case "directives" -> {
                        w.emptyArray();
                        directives = true;
                    }
                    default -> throw w.unknown();
                }
            }
            w.need(directives, "directives");
            return new Gql.VariableDef(w.need(name, "name"), w.need(type, "type"), defaultValue);
        });
    }

    private static Gql.Selection selection(JsonCursor c) {
        Fields w = Fields.open(c, "GraphQL selection");
        String type = w.type();
        if ("field".equals(type)) {
            return w.read(GqlReader::field);
        }
        if ("fragmentSpread".equals(type)) {
            return w.read(GqlReader::fragmentSpread);
        }
        throw w.refuseHere("no reader rule for GraphQL selection _type '" + type + "'");
    }

    private static Gql.Selection field(Fields w) {
        String alias = null;
        String name = null;
        List<Gql.Argument> arguments = null;
        List<Gql.Directive> directives = null;
        List<Gql.Selection> selections = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "alias" -> alias = w.str();
                case "name" -> name = w.str();
                case "arguments" -> arguments = w.objects("GraphQL argument", GqlReader::argument);
                case "directives" -> directives = w.list(GqlReader::directive);
                case "selectionSet" -> selections = w.list(GqlReader::selection);
                default -> throw w.unknown();
            }
        }
        return new Gql.Field(alias, w.need(name, "name"), w.need(arguments, "arguments"),
                w.need(directives, "directives"), w.need(selections, "selectionSet"));
    }

    private static Gql.Selection fragmentSpread(Fields w) {
        String name = null;
        List<Gql.Directive> directives = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "directives" -> directives = w.list(GqlReader::directive);
                default -> throw w.unknown();
            }
        }
        return new Gql.FragmentSpread(w.need(name, "name"), w.need(directives, "directives"));
    }

    private static Gql.Argument argument(Fields w) {
        String name = null;
        Gql.Value value = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "name" -> name = w.str();
                case "value" -> value = value(w.value());
                default -> throw w.unknown();
            }
        }
        return new Gql.Argument(w.need(name, "name"), w.need(value, "value"));
    }

    private static Gql.Directive directive(JsonCursor c) {
        return Fields.open(c, "GraphQL directive").read(w -> {
            String name = null;
            List<Gql.Argument> arguments = null;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "name" -> name = w.str();
                    case "arguments" -> arguments = w.objects("GraphQL argument", GqlReader::argument);
                    default -> throw w.unknown();
                }
            }
            return new Gql.Directive(w.need(name, "name"), w.need(arguments, "arguments"));
        });
    }

    private static Gql.TypeRef typeRef(JsonCursor c) {
        Fields w = Fields.open(c, "GraphQL type reference");
        String type = w.type();
        boolean named = "namedTypeReference".equals(type);
        if (!named && !"listTypeReference".equals(type)) {
            throw w.refuseHere("no reader rule for GraphQL type reference _type '" + type + "'");
        }
        return w.read(t -> {
            String name = null;
            Gql.TypeRef item = null;
            Boolean nullable = null;
            for (String k; (k = t.next()) != null; ) {
                switch (k) {
                    case "name" -> {
                        if (!named) {
                            throw t.unknown();
                        }
                        name = t.str();
                    }
                    case "itemType" -> {
                        if (named) {
                            throw t.unknown();
                        }
                        item = typeRef(t.value());
                    }
                    case "nullable" -> nullable = t.bool();
                    default -> throw t.unknown();
                }
            }
            boolean n = t.need(nullable, "nullable");
            return named ? new Gql.NamedType(t.need(name, "name"), n) : new Gql.ListType(t.need(item, "itemType"), n);
        });
    }

    private static final Map<String, Function<Fields, Gql.Value>> VALUES = Map.of(
            "intValue", w -> one(w, "value", f -> new Gql.IntValue(f.lng())),
            "floatValue", w -> one(w, "value", f -> new Gql.FloatValue(f.dbl())),
            "stringValue", w -> one(w, "value", f -> new Gql.StringValue(f.str())),
            "booleanValue", w -> one(w, "value", f -> new Gql.BooleanValue(f.bool())),
            "nullValue", GqlReader::nullValue,
            "enumValue", w -> one(w, "value", f -> new Gql.EnumValue(f.str())),
            "variable", w -> one(w, "name", f -> new Gql.VariableRef(f.str())),
            "listValue", w -> one(w, "values", f -> new Gql.ListValue(f.list(GqlReader::value))),
            "objectValue", w -> one(w, "fields",
                    f -> new Gql.ObjectValue(f.objects("GraphQL argument", GqlReader::argument))));

    /** A value of one field, {@code key}, read by {@code read}. */
    private static Gql.Value one(Fields w, String key, Function<Fields, Gql.Value> read) {
        Gql.Value out = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals(key)) {
                out = read.apply(w);
            } else {
                throw w.unknown();
            }
        }
        return w.need(out, key);
    }

    private static Gql.Value nullValue(Fields w) {
        if (w.next() != null) {
            throw w.unknown();
        }
        return new Gql.NullValue();
    }

    private static Gql.Value value(JsonCursor c) {
        Fields w = Fields.open(c, "GraphQL value");
        return w.read(VALUES, w.type(), "GraphQL value");
    }
}

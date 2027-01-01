// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * One Java file being written: its lines, and the imports its types need. A type is named by {@link #ref}, which
 * answers its simple name and imports it, or its full name where the simple one already means another type here: a
 * type of the file's package, a nested type, or one imported before. It is also told each method and constructor a
 * type of the file declares, by name and parameter types, and keeps every one declared a second time
 * ({@link #twice}): Java refuses such a type, so whoever writes the file refuses it first, by name.
 */
final class Src {
    private final String packageName;
    private final String unit;
    private final Map<String, String> bound = new HashMap<>();
    private final Set<String> imports = new TreeSet<>();
    private final Set<String> variables = new TreeSet<>();
    private final StringBuilder body = new StringBuilder();
    private final List<Scope> scopes = new ArrayList<>();
    private final List<String> twice = new ArrayList<>();
    private int depth;

    /** A body that is open: a type's holds the members declared in it so far. */
    private record Scope(boolean type, Set<String> members) {
    }

    Src(String packageName, Set<String> typesOfThePackage, String unit) {
        this.packageName = packageName;
        this.unit = unit;
        typesOfThePackage.forEach(name -> bound.put(name, packageName + "." + name));
    }

    /** The fields' and parameters' names: where one is also a type's simple name, the type is written in full, since
     *  the variable would be read in its place wherever a call is made on the type. */
    void variables(java.util.Collection<String> names) {
        variables.addAll(names);
    }

    /** A nested type's name, which hides every other type of that name inside the file. */
    void nested(String outer, String name) {
        bound.put(name, packageName + "." + outer + "." + name);
    }

    String ref(String type) {
        int dot = type.lastIndexOf('.');
        if (dot < 0 || type.indexOf('<') >= 0 || type.indexOf('[') >= 0) {
            return type;
        }
        String simple = type.substring(dot + 1);
        if (variables.contains(simple)) {
            return type;
        }
        String known = bound.get(simple);
        if (known != null) {
            return known.equals(type) ? simple : type;
        }
        bound.put(simple, type);
        String from = type.substring(0, dot);
        if (!from.equals("java.lang") && !from.equals(packageName)) {
            imports.add(type);
        }
        return simple;
    }

    Src line(String text) {
        if (!text.isEmpty()) {
            body.append(unit.repeat(depth)).append(text);
        }
        body.append('\n');
        return this;
    }

    Src blank() {
        return line("");
    }

    /** Opens the body of a method, a constructor or a statement. */
    Src open(String text) {
        line(text + " {");
        scopes.add(new Scope(false, Set.of()));
        depth++;
        return this;
    }

    /** Opens the body of a class, an interface, an enumeration or a record. */
    Src openType(String text) {
        line(text + " {");
        scopes.add(new Scope(true, new TreeSet<>()));
        depth++;
        return this;
    }

    /** The lines after a signature that ended in a brace are its body. */
    Src indent() {
        depth++;
        return this;
    }

    Src close() {
        return close("}");
    }

    Src close(String text) {
        depth--;
        scopes.remove(scopes.size() - 1);
        return line(text);
    }

    /** Notes a method of the type whose body is open, by its name and its parameters' types. Whoever writes a
     *  member says so here, since it knows what it writes; nothing is read back out of the text. */
    void method(String name, List<String> parameterTypes) {
        declare(name, parameterTypes);
    }

    /** Notes a constructor of the type whose body is open, by its parameters' types. */
    void constructor(List<String> parameterTypes) {
        declare("new", parameterTypes);
    }

    /** The methods and constructors declared a second time in one type, each by its name and parameter types. */
    List<String> twice() {
        return twice;
    }

    private void declare(String name, List<String> parameterTypes) {
        if (scopes.isEmpty() || !scopes.get(scopes.size() - 1).type()) {
            throw new IllegalStateException(name + " is declared where no type's body is open");
        }
        // as Java compares two members: by the types without their type arguments
        String key = name + "(" + String.join(", ", parameterTypes.stream().map(Src::erased).toList()) + ")";
        if (!scopes.get(scopes.size() - 1).members().add(key)) {
            twice.add(key.startsWith("new(") ? "a constructor " + key.substring(3) : key);
        }
    }

    private static String erased(String type) {
        int from = type.indexOf('<');
        return from < 0 ? type : type.substring(0, from) + type.substring(type.lastIndexOf('>') + 1);
    }

    /** Whether a field or a parameter of the file has the name, and so hides a package of it wherever a call is
     *  made. */
    boolean hides(String name) {
        return variables.contains(name);
    }

    /** {@code head(parameters) tail}, on one line where it fits, else a parameter a line. */
    Src signature(String head, List<String> parameters, String tail) {
        return signature(head, parameters, tail, false);
    }

    /** A record's header, whose components stand where a signature's parameters do. */
    Src typeSignature(String head, List<String> parameters, String tail) {
        return signature(head, parameters, tail, true);
    }

    private Src signature(String head, List<String> parameters, String tail, boolean type) {
        String one = head + "(" + String.join(", ", parameters) + ")" + tail;
        if (tail.endsWith("{")) {
            scopes.add(new Scope(type, type ? new TreeSet<>() : Set.of()));
        }
        if (one.length() + unit.length() * depth <= 110 || parameters.size() < 2) {
            return line(one);
        }
        line(head + "(");
        depth += 2;
        for (int i = 0; i < parameters.size(); i++) {
            line(parameters.get(i) + (i < parameters.size() - 1 ? "," : ")" + tail));
        }
        depth -= 2;
        return this;
    }

    /** A Javadoc comment of {@code lines}, each already safe inside one; nothing where there is none. */
    Src javadoc(List<String> lines) {
        if (lines.isEmpty()) {
            return this;
        }
        if (lines.size() == 1) {
            return line("/** " + lines.get(0) + " */");
        }
        line("/**");
        lines.forEach(l -> line(l.isEmpty() ? " *" : " * " + l));
        return line(" */");
    }

    String text(String header, String marker) {
        StringBuilder out = new StringBuilder();
        if (!header.isEmpty()) {
            out.append("/*\n");
            for (String l : header.split("\\R")) {
                out.append(l.isEmpty() ? " *" : " * " + l.replace("*/", "* /")).append('\n');
            }
            out.append(" */\n");
        }
        out.append(marker).append("\n\npackage ").append(packageName).append(";\n\n");
        imports.forEach(i -> out.append("import ").append(i).append(";\n"));
        if (!imports.isEmpty()) {
            out.append('\n');
        }
        return out.append(body).toString();
    }
}

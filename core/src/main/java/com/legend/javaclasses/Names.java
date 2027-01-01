// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import java.util.Set;

/** How a name of the model is written in Java: an identifier, a string literal, the text of a comment. */
final class Names {

    private Names() {
    }

    private static final Set<String> RESERVED = Set.of("abstract", "assert", "boolean", "break", "byte", "case",
            "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends",
            "final", "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface",
            "long", "native", "new", "package", "private", "protected", "public", "return", "short", "static",
            "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
            "volatile", "while", "true", "false", "null", "_", "var", "yield", "record", "sealed", "permits",
            "non-sealed");

    /** {@code name} as a Java identifier: itself where it is one, else each character Java forbids made {@code _},
     *  and {@code _} put before a word Java keeps or a leading digit. */
    static String identifier(String name) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            out.append(Character.isJavaIdentifierPart(c) && c != '$' ? c : '_');
        }
        if (out.length() == 0 || !Character.isJavaIdentifierStart(out.charAt(0)) || RESERVED.contains(out.toString())) {
            out.insert(0, '_');
        }
        return out.toString();
    }

    static String capitalized(String name) {
        return name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /** {@code name} as a constant: {@code darkBlue} and {@code dark blue} are {@code DARK_BLUE}. */
    static String upperSnake(String name) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean word = Character.isLetterOrDigit(c);
            if (i > 0 && word && Character.isUpperCase(c) && Character.isLowerCase(name.charAt(i - 1))) {
                out.append('_');
            }
            out.append(word ? Character.toUpperCase(c) : '_');
        }
        return identifier(out.toString());
    }

    /** {@code text} as a Java string literal, in ASCII. */
    static String literal(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c > 0x7e) {
                        out.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /** {@code text} inside a Javadoc comment: nothing in it ends the comment, starts a tag or an element, or reads as
     *  a unicode escape. */
    static String comment(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\\", "&#92;")
                .replace("*/", "*&#47;").replace("@", "&#64;").replace("{", "&#123;").replace("}", "&#125;");
    }

    /** A model path's segments: its packages, then its own name. A Java package is made of them. */
    static java.util.List<String> segments(String path) {
        return java.util.List.of(path.split("::"));
    }

    /** The last segment of a model path. */
    static String simple(String path) {
        java.util.List<String> segments = segments(path);
        return segments.get(segments.size() - 1);
    }

    /** The package of a model path; empty for an element of the root. */
    static String packageOf(String path) {
        java.util.List<String> segments = segments(path);
        return String.join("::", segments.subList(0, segments.size() - 1));
    }
}

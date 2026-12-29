// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The overlay's two generators that read main's Java as text (the Rust port's stage O): SeamMirJsonGen over main's
 * MirJson as it stands in the tree, and RustTables' refusals. What they write for main's real files is held elsewhere
 * (SeamMirJson compiles and //core_rust:seam_tests reads it back; each crate's update_generated diff test).
 */
class GeneratorsTest {

    private static final String MEMBERS = "    static void tagged() {\n    }\n";

    @Test
    void theSeamWriterIsMainsWithItsFourDifferences() throws IOException {
        String main = Files.readString(Path.of(System.getProperty("core.mir_json")), StandardCharsets.UTF_8);
        String seam = SeamMirJsonGen.generate(main, MEMBERS);
        assertTrue(seam.contains("public final class SeamMirJson {"));
        // (the two header lines name main's file; below them main's name is gone)
        String body = seam.substring(seam.indexOf("\n", seam.indexOf("\n") + 1));
        assertFalse(body.matches("(?s).*\\bMirJson\\b.*"), "main's name is left in the seam's writer");
        // main refuses the two tagged nodes, in its own words; the seam writes them
        assertTrue(main.contains("case SqlExpr.Tagged t -> throw new IllegalStateException("));
        assertTrue(main.contains("case SqlExpr.TaggedList tl -> throw new IllegalStateException("));
        assertTrue(seam.contains("case SqlExpr.Tagged t -> tagged(o, t);"));
        assertTrue(seam.contains("case SqlExpr.TaggedList tl -> taggedList(o, tl);"));
        assertFalse(seam.contains("is resolved at its query's root before a plan is written"));
        // the reader tries the seam's tags first
        assertTrue(seam.contains("    public static SqlExpr readExpr(Json.Obj o) {\n        SeamTag st = seamTag(o);\n"));
        // main's writer of a type is the writer of a type in place (the seam's own `type` is a member), and the
        // reader takes a reference to the open type table's entry first
        assertTrue(main.contains("    public static Map<String, Object> type(SqlType t) {\n"));
        assertFalse(seam.contains("    public static Map<String, Object> type(SqlType t) {\n"));
        assertTrue(seam.contains("    private static Map<String, Object> typeInPlace(SqlType t) {\n"));
        assertTrue(seam.contains("    public static SqlType readType(Json.Obj o) {\n"
                + "        SqlType referred = typeReferred(o);\n"));
        // the members sit before the class's last brace, and nothing else of main's text moved: taking the three
        // differences back gives main's line count
        assertTrue(seam.endsWith(MEMBERS.stripTrailing() + "\n}\n"));
        long mainLines = main.lines().count();
        long seamLines = seam.lines().count();
        long refusals = lines(main, "case SqlExpr.Tagged t -> throw") + lines(main, "case SqlExpr.TaggedList tl -> throw");
        // + 2 header lines, + 1 import, + 4 reader lines, + 4 type reader lines, + a blank and the members; the
        // refusals shrink to 2 lines
        assertEquals(mainLines + 2 + 1 + 4 + 4 + 1 + MEMBERS.lines().count() - refusals + 2, seamLines);
    }

    /** The lines of the statement that starts with {@code start} (to its {@code ;}). */
    private static long lines(String text, String start) {
        int at = text.indexOf(start);
        return text.substring(at, text.indexOf(';', at)).lines().count();
    }

    @Test
    void aMovedAnchorFailsByName() {
        IllegalStateException none = assertThrows(IllegalStateException.class,
                () -> SeamMirJsonGen.generate("public final class MirJson {\n}\n", MEMBERS));
        assertTrue(none.getMessage().contains("anchor found 0 times, not once: the writer's arm refusing SqlExpr.Tagged"),
                none.getMessage());
        String twice = "import com.legend.sql.SqlDdl;\npublic final class MirJson {\n"
                + "case SqlExpr.Tagged t -> throw new IllegalStateException(\"a\");\n"
                + "case SqlExpr.Tagged t -> throw new IllegalStateException(\"b\");\n}\n";
        IllegalStateException two = assertThrows(IllegalStateException.class,
                () -> SeamMirJsonGen.generate(twice, MEMBERS));
        assertTrue(two.getMessage().contains("anchor found 2 times"), two.getMessage());
    }

    @Test
    void aTwinIsMainsTextUnderAnotherNameAndNothingElse() {
        String main = "package p;\n\npublic final class SpecParser implements X {\n"
                + "    private SpecParser(int a) {\n    }\n\n"
                + "    static SpecParser of() {\n        return new SpecParser(1); // NotSpecParser, SpecParsers\n    }\n}\n";
        String twin = JavaTwinGen.generate(main, "SpecParser", "JavaSpecParser");
        String body = twin.substring(twin.indexOf("package p;"));
        String expected = "package p;\n\npublic final class JavaSpecParser implements X {\n"
                + "    private JavaSpecParser(int a) {\n    }\n\n"
                + "    static JavaSpecParser of() {\n        return new JavaSpecParser(1); // NotSpecParser, SpecParsers\n    }\n}\n";
        assertEquals(expected, body, "the name, at a word's bounds, and nothing else");
        assertTrue(body.contains("NotSpecParser, SpecParsers"), "a longer name is not the class's");
        // a file that no longer declares the class once fails by name
        IllegalStateException moved = assertThrows(IllegalStateException.class,
                () -> JavaTwinGen.generate("package p;\ninterface SpecParser {}\n", "SpecParser", "JavaSpecParser"));
        assertTrue(moved.getMessage().contains("top-level class SpecParser declared 0 times"), moved.getMessage());
    }

    @Test
    void theRustTablesRefuseAShapeTheyDoNotKnow() {
        assertThrows(IllegalStateException.class, () -> RustTables.imports(List.of("class CoreImports {}")));
        assertThrows(IllegalStateException.class, () -> RustTables.dynaFn(List.of("enum DynaFn {}")));
        assertThrows(IllegalStateException.class, () -> RustTables.natives(List.of("class Pure {}")));
        assertThrows(IllegalStateException.class, () -> RustTables.natives(List.of(
                "    public static final NativeFunctionDefinition X = signature(\"native function a\\\\b():Any[1];\");")));
        assertEquals("    \"a::b\",", RustTables.imports(List.of(
                "    public static final List<String> SEQUENCE = List.of(", "            \"a::b\");")).lines()
                .filter(l -> l.startsWith("    \"")).findFirst().orElseThrow());
        assertTrue(RustTables.dynaFn(List.of("    ABS(\"abs\", Inference.MAPPED),", "    ZED(\"zed\", Inference.NONE);"))
                .contains("pub const ROWS: [(DynaFn, &str, Inference); 2] = [\n    (DynaFn::ABS, \"abs\", Inference::MAPPED),\n"
                        + "    (DynaFn::ZED, \"zed\", Inference::NONE),\n];"));
    }
}

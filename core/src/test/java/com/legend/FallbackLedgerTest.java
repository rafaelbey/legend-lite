// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend;

import com.legend.testing.SourceFiles;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;

/**
 * THE FALLBACK LEDGER (audit 2026-09-15 P5-6). AGENTS.md invariant 4 — NO
 * FALLBACKS — was {@code [CONVENTION]}: nothing checked it, and the
 * normalizer's own "every empty answer is censused" claim lived in a
 * javadoc, so the zero could regrow silently.
 *
 * <p>Two mechanical pins, both shrink-only:
 *
 * <ul>
 *   <li>a BARE {@code orElse(null)} anywhere in the package is ZERO. An
 *       empty answer either funnels through {@link MissProbe} (a censused
 *       "the miss IS the answer" site) or is loud;</li>
 *   <li>the funnel itself is a REGISTER: how many censused empty-answer
 *       sites each file carries. Growth is a NEW silent default and needs a
 *       row bump with the batch's name; shrinkage means a site went loud —
 *       ratchet the row down in the same commit.</li>
 * </ul>
 *
 * <p>NOT covered, on purpose: the lenient NAME-RESOLUTION fallbacks Phase E
 * still carries (a wildcard association end, an unqualified store ref, the
 * signature-mangle path). Those are Phase-D debt — making Phase D total for
 * mapping bodies and deleting them is FIXLIST P7-3, which is not scheduled
 * work; they are not silent (each is commented at its site) and they are not
 * in this package's empty-answer funnel.
 */
@Tag("guardrail")
class FallbackLedgerTest {

    private static final String PACKAGE = "core/src/main/java/com/legend/normalizer";

    /** file &rarr; censused empty-answer sites ({@code MissProbe::miss},
     * {@code MissProbe.miss()}, {@code MissProbe.knownMiss(}). Measured
     * 2026-09-15 (audit fix A10b). */
    private static final Map<String, Integer> FUNNEL = new TreeMap<>(Map.ofEntries(
            Map.entry("AssociationSynthesis.java", 1),
            // 2026-12-25, a mapping's names resolved once at load (docs/designs/
            // 2026-12-25-a-mapping-is-resolved-once-at-load.md, item 1.11 of the mapping compile's plan): what a
            // class declares of a run of mapping lines is found once and read by every later step (Declared). The
            // class the lines are written under, which the model lacks (refused by its name elsewhere, so there is
            // nothing to read beneath it), is met there, once for a set's lines and once for a block's, no longer
            // by each reader: the walk's two sites went (SetWalk.java, 2 -> 0), the chain walk's two
            // (JoinChainEmission.java, 2 -> 0) and one of the coercions' (DeclaredCoercions.java, 2 -> 1). The
            // package's total went from 34 to 31
            Map.entry("Declared.java", 2),
            // 2026-12-25, the same design, item 1.13: a join's terminal column is found as its set is resolved and
            // the coercions read it, so their own lookup of it by name went with its empty answer
            // (DeclaredCoercions.java, 1 -> 0). The lookup that remains is the resolution's, and only for a terminal
            // column read in a view: the table's column of that name beside the view, which there is almost never
            // (ResolvedSet.java, 0 -> 1). The package's total stays 30
            // 2026-12-27, the same design, item 1.17: a set's main relation and a chain's end are found once at load
            // with what they hold (StoreRelation: a table, a view, or what the model lacks of it), so nothing asks by
            // a table's name whether it is a view and takes the miss as "a table": a chain's terminal
            // (ResolvedSet.java, 1 -> 0), a union member's key columns (UnionSynthesis.java, 2 -> 0) and a set's rows
            // (ViewRelation.java, 5 -> 3). A chain's landings are found there too, and whether a table a join names is
            // a view is asked in that one place (Landing.java, 0 -> 3), where the miss is the answer: it is a table
            Map.entry("Landing.java", 3),
            // 2026-12-27, a property with no line is its source's (docs/records/parity-program-2026-12-23/
            // MODEL-TO-MODEL-PLAN.md, step 2a): what a Pure set takes of its source class is found where its lines are
            // resolved. That class, which the model may lack or which may be none (refused by its name where a query
            // reaches the set, so there is nothing to take), is met there (1 -> 2). The package's total goes from 26 to 27
            Map.entry("ResolvedPure.java", 2),
            // 2026-12-24, a filter through joins reads the table its joins end at: a view's filter refused by the
            // table its joins end at takes no empty answer now (4 -> 3)
            // 2026-12-25, the single walk of a relational set (PR #628): the build's two steps that emitted a
            // structural line's and an Otherwise's chain are the walk's (SetWalk.structural, otherwise), and the
            // class an Otherwise is written under is looked up there once, no longer here as well (3 -> 2)
            // 2026-12-25, item 1.11 (Declared.java's note above): JoinChainEmission.java, 2 -> 0, its row gone
            // 2026-12-20, legend-engine's checks on its edition, the M2M property rule (M2mTypings): a set's class the
            // model lacks is refused by its name elsewhere, so there is nothing to type beneath it -- the miss the
            // expansion's walk takes as its answer; and a ModelJoin's association the model lacks, refused by its name
            // elsewhere; and a relation-function set's class the model lacks (2 -> 3, 2026-12-20, the record's programs
            // of a relation-function set's properties, moved from the type-checker into the normalizer: refused by
            // its name elsewhere, nothing to type beneath it)
            // 2026-12-29, the mapping compile's plan, item 2.11: a model join's function is its condition over the two
            // classes, and is typed once, so the record looks up no association for it (3 -> 2). The package's total
            // goes from 23 to 22
            // 2026-12-29, the same plan, item 2.10: a relation-function set's line is held to its property where the
            // set's function is written, so no program of the record's looks up the set's class for it (2 -> 1). The
            // package's total goes from 22 to 21
            Map.entry("M2mTypings.java", 1),
            // 2026-12-25, the single walk of a relational set (PR #628): the build's embedded and inline
            // materializers are the walk's line step (SetWalk.embedded, inline), which refuses a class the model
            // lacks where they took the miss behind a guard (9 -> 7)
            // 2026-12-26, the same design, item 1.15: a Pure set's lines are resolved once, where the mapping's
            // record is written (ResolvedPure.of), and the set's function is written from them. The set's class,
            // which the model may lack (refused by its name elsewhere, so no line beneath it is a property's),
            // is met there and no longer in the build's walk: the site moved (7 -> 6 here, ResolvedPure.java
            // 0 -> 1). The package's total stays 29
            // 2026-12-26, the same design, item 1.15: a Relation set's lines are resolved once, where the mapping's
            // record is written (ResolvedRelation.of), and the set's function is written from them. The class of
            // a run of its lines, which the model may lack, is met there by the record's own site
            // (MappingReferences.linesClass) and no longer where an instance of it is written: that site went with
            // the instance builder that read the model (6 -> 5). The package's total goes from 29 to 28
            // 2026-12-27, the same design, item 1.16: whether a set's main table is a view is found where its record
            // is written (ResolvedSet.view), so the build no longer asks by the table's name and takes the miss as
            // "a table" (5 -> 4). The package's total goes from 28 to 27
            // 2026-12-27, the same design, item 2.1b: whether a call is a navigation is asked where a set's lines are
            // built (compiler.spec.BodyBuilder), as a yes or no, and no longer takes a name that is no form's for an
            // answer (4 -> 3). The package's total goes from 27 to 26
            Map.entry("MappingNormalizer.java", 3),
            // 2026-12-16, PR #323, the normalizer on demand: the mapping's record walks the sets as the expansion does
            // (MappingReferences), and where the expansion's walk takes a miss as its answer -- a class the target or
            // owner is not, so nothing to walk beneath it; a direct ~filter the database lacks, refused by name just
            // after -- the record's does too (MappingNormalizer's own censused sites, mirrored); every other empty
            // answer in it is loud
            // 2026-12-18, the normalizer on demand, the compile route checks what legend-pure checks: the record's
            // shape rules (MappingReferences.shapes) walk a set's property mappings beneath its class, and a class the
            // model lacks is refused by its name elsewhere, so there is nothing to walk beneath it -- the same miss
            // the structural walk beside it takes as its answer (5 -> 6)
            // 2026-12-19, PR #336's seventh audit, a nit: that one site (linesClass) also answers whether a property
            // is a data type's (MappingReferences.dataTypeProperty), for the extends merge and the expansion's second
            // binding: a class the model lacks is no data type's property there, and is refused by its name
            // elsewhere. The count does not move
            // 2026-12-20, engine parity (testAssociationAndComplexPropertyCompilerErrors): legend-pure's rule of an
            // association line's chain from its source set's table (associationChainsFromTheirTables) walks the
            // mapping's association mappings, and an association the model lacks is refused by its name where the
            // model is built, so there is no line to walk beneath it (6 -> 7)
            // 2026-12-25, the single walk of a relational set (PR #628): the record's walk of a relational set moved
            // out of this file into SetWalk, which the expansion runs too, and the record's copies of a Pure set's
            // and a Relation set's walks went (the expansion's functions decide for both). Three of its sites moved
            // with the walk to SetWalk.java's row below, two went with the copies (7 -> 2)
            // 2026-12-25, a mapping's names resolved once at load (docs/designs/
            // 2026-12-25-a-mapping-is-resolved-once-at-load.md, item 1.15 of the mapping compile's plan): 2 -> 1.
            // An association mapping's association is found once, where the mapping's record is made
            // (AssociationSynthesis.associations, that file's one site), and the structure rules read it from the
            // record; their own lookup of it by name, with its empty answer, is gone. The package's total went from
            // 30 to 29
            Map.entry("MappingReferences.java", 1),
            Map.entry("MappingValidation.java", 2),
            Map.entry("MissProbe.java", 1),
            Map.entry("RelOpTranslator.java", 1),
            // 2026-12-25, the single walk of a relational set (PR #628): no new empty answer. The three sites the
            // record's walk held in MappingReferences.java, moved here with it: a direct ~filter the database lacks
            // (refused by its name just after), and the class a line or an Inline splice is written under, which
            // the model lacks (refused by its name elsewhere, so there is nothing to walk beneath it). The package's
            // total went from 40 to 35.
            // 2026-12-25, a mapping's names resolved once at load (docs/designs/
            // 2026-12-25-a-mapping-is-resolved-once-at-load.md, item 1.9 of the mapping compile's plan): 3 -> 2.
            // The direct ~filter is looked up where the set is resolved (ResolvedSet, which holds the filter or
            // that the database lacks it), no longer in the walk. The package's total went from 35 to 34
            // 2026-12-25, item 1.11 (Declared.java's note above): SetWalk.java, 2 -> 0, its row gone
            Map.entry("StoreSubstitutionRewrite.java", 1),
            // 2026-12-25, a mapping's names resolved once at load (docs/designs/
            // 2026-12-25-a-mapping-is-resolved-once-at-load.md, item 1.12 of the mapping compile's plan): 4 -> 3.
            // The class a routed property holds is read from what the set's class declares of its lines, where
            // the set's routes are gathered as it is resolved (ResolvedSet); the routes' classifier no longer
            // looks the property's owner up by name, so its empty answer for an owner the model lacks is gone.
            // The package's total went from 31 to 30
            // 2026-12-26, the same design, item 1.15: 3 -> 2, and ImplicitInheritance.java 1 -> 0. The inheritance
            // sets a mapping's lines imply are read off what the sets' classes declare of them, found before; the
            // step's own collection of the routes looked each line's class and property up by name again, with an
            // empty answer for a class the model lacks. The package's total went from 30 to 28
            // 2026-12-27, the same design, item 1.17: UnionSynthesis.java, 2 -> 0, its row gone (Landing.java's note)
            Map.entry("ViewRelation.java", 3)));

    /** Loud "this default never fired" sites. Growth is GOOD (a silent
     * default went loud); a drop means one went quiet again.
     * 12 -> 10 (views stage 3, 2026-09-22): ViewRelation#6/#7 guarded the
     * normalizer's copy of the view main-table rule; the rule's one home is
     * now ModelBuilder.viewMainTable, whose miss (a navigated join its
     * database does not declare) is a ModelException — still loud, in the
     * kernel's own vocabulary.
     * 10 -> 6 (2026-10-21, the reference checks after leg 8, ReferenceIntegrityTest): MappingClosures#1-#4 fired on a
     * user's model -- an include of a mapping it has not, an association mapping of an association it has not -- so
     * each is that model's error now, a ModelException in legend-engine's words ("Can't find mapping 'x'", "Can't find
     * association 'x'"): still loud, and the user's, not an internal state. */
    // 6 -> 5 (2026-10-21, the independent audit of the reference checks): ImplicitInheritance#1, an association
    // mapping of an association the model has not, reached from a user's text (ReferenceIntegrityTest
    // anAssociationMappingsAssociationExists): "Can't find association 'x'" now
    // 5 -> 4 (2026-12-26, the mapping compile's plan, item 1.15): ModelJoinNesting#1, a model join's hop through a
    // property that is neither a column nor an association's end, reached from a user's text (AssociationConditionTest
    // aHopThatLeadsToNoEndOfRowsIsRefusedByName): refused by name now, as every gap of lite's is
    // 4 -> 3 (2026-12-26, the mapping compile's plan, item 1.15): AssociationSynthesis#1, an included mapping's
    // association mapping of an association the model has not, reached from a user's text by a tolerant build
    // (MappingRecordTest includedUndeclaredAssociation): the error of the mapping that writes it, alone
    // 3 -> 1 (2026-12-27, the mapping compile's plan, item 1.17): JoinChainEmission#3 and #4, the table a chain ends at
    // and a set's main table, looked up by name for their columns. Both are found at load (StoreRelation), and one the
    // model lacks is still loud where its columns are asked: that refusal is raised (StoreRelation.has, columns)
    private static final int NEVER_FIRED_FLOOR = 1;

    @org.junit.jupiter.api.Test
    void noBareEmptyAnswerOutsideTheFunnel() throws IOException {
        List<String> strays = new ArrayList<>();
        for (Path p : sources()) {
            if (p.getFileName().toString().equals("MissProbe.java")) {
                continue;   // the funnel itself IS the orElse(null)
            }
            if (Pattern.compile("orElse\\(null\\)").matcher(Files.readString(p)).find()) {
                strays.add(p.getFileName().toString());
            }
        }
        assertEquals(List.of(), strays,
                "a BARE orElse(null) is a silent default (AGENTS.md invariant 4): funnel it"
                + " through MissProbe with a census entry, or make the empty answer loud");
    }

    @org.junit.jupiter.api.Test
    void theEmptyAnswerFunnelIsPinned() throws IOException {
        Pattern site = Pattern.compile(
                "MissProbe::miss|MissProbe\\.miss\\(\\)|MissProbe\\.knownMiss\\(");
        Pattern neverFired = Pattern.compile("MissProbe\\.neverFired\\(");
        Map<String, Integer> actual = new TreeMap<>();
        int loud = 0;
        for (Path p : sources()) {
            String code = Files.readString(p);
            int n = 0;
            Matcher m = site.matcher(code);
            while (m.find()) {
                n++;
            }
            if (n > 0) {
                actual.put(p.getFileName().toString(), n);
            }
            Matcher l = neverFired.matcher(code);
            while (l.find()) {
                loud++;
            }
        }
        assertEquals(FUNNEL, actual,
                "the censused empty-answer sites moved: GROWTH is a new silent default — funnel"
                + " it only with a written census entry; SHRINKAGE means a site went loud, so"
                + " ratchet the row down in the same commit");
        assertTrue(loud >= NEVER_FIRED_FLOOR,
                "loud never-fired guards dropped to " + loud + " (floor " + NEVER_FIRED_FLOOR
                + "): a default that used to be loud went quiet");
    }

    private static List<Path> sources() throws IOException {
        try (Stream<Path> s = SourceFiles.under(PACKAGE).stream()) {
            List<Path> out = s.filter(p -> p.toString().endsWith(".java")).toList();
            GuardCoverage.assertFloor("FallbackLedgerTest", out.size(), 20);
            return out;
        }
    }
}

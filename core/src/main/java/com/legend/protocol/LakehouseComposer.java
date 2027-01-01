// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import java.util.ArrayList;
import java.util.List;

import static com.legend.protocol.Composing.TAB;

/**
 * {@code ###Lakehouse}'s Ingest printed as lite's grammar reads it ({@code LakehouseSectionGrammar}; the declared
 * extension LITE-DESIGN-lakehouse) -- over the record, {@link Protocol.PIngest}. Legend's own printer is closed, so
 * this is lite's: the form Studio shows, each other field by that form's conventions, a column's multiplicity
 * printed only where it is not the relation type's {@code [0..1]}.
 */
final class LakehouseComposer {

    private LakehouseComposer() {
    }

    /** A {@code ###Lakehouse} element: an Ingest or a Deployment. */
    static String element(Protocol.Element e, PureComposer.Style style) {
        return switch (e) {
            case Protocol.PIngest g -> ingest(g, style);
            case Protocol.PDeployment d -> deployment(d);
            default -> throw Composing.refused("no Lakehouse printer for a " + e.getClass().getSimpleName());
        };
    }

    /** {@code Deployment qn { deploys: [...]; sources: [...]; live: conn keep [...]; history: ...; }}. */
    static String deployment(Protocol.PDeployment d) {
        StringBuilder b = new StringBuilder("Deployment ")
                .append(DomainComposer.annotations(d.stereotypes(), d.taggedValues()))
                .append(Composing.elementPath(d.pkg(), d.name())).append("\n{\n");
        b.append(TAB).append("deploys: [ ").append(String.join(", ", d.deploys())).append(" ];\n");
        if (!d.sources().isEmpty()) {
            List<String> sources = new ArrayList<>();
            for (Protocol.PDeploymentSource s : d.sources()) {
                sources.add(s.connection() + ": [ " + String.join(", ", s.stores()) + " ]");
            }
            b.append(TAB).append("sources: [ ").append(String.join(", ", sources)).append(" ];\n");
        }
        if (d.live() != null) {
            b.append(TAB).append("live: ").append(target(d.live())).append(";\n");
        }
        if (d.history() != null) {
            b.append(TAB).append("history: ").append(target(d.history())).append(";\n");
        }
        return b.append('}').toString();
    }

    private static String target(Protocol.PDeploymentTarget t) {
        String on = t.connection() + (t.format() == null ? "" : " as " + t.format().word()) + (t.catalog() == null ? ""
                : "(catalog=" + t.catalog().connection() + ", namespace=" + quoted(t.catalog().namespace()) + ")");
        if (t.keep().isEmpty()) {
            return on;
        }
        List<String> keep = new ArrayList<>();
        for (Protocol.PKeep k : t.keep()) {
            keep.add(k.scope() + ": " + switch (k.rule()) {
                case Protocol.PKeepRows r -> "LastRows(" + r.rows() + ")";
                case Protocol.PKeepFor f -> "Last(" + quoted(f.duration()) + ")";
                case Protocol.PKeepAll a -> "all";
                case Protocol.PKeepCurrent c -> "current";
                case Protocol.PKeepVersions v -> "versions";
            });
        }
        return on + " keep [ " + String.join(", ", keep) + " ]";
    }

    static String ingest(Protocol.PIngest g, PureComposer.Style style) {
        StringBuilder b = new StringBuilder("Ingest ")
                .append(DomainComposer.annotations(g.stereotypes(), g.taggedValues()))
                .append(Composing.elementPath(g.pkg(), g.name()));
        if (g.readMode() != null) {
            b.append(' ').append(g.readMode().kind());
            if (g.readMode().format() != null) {
                b.append('<').append(format(g.readMode().format())).append('>');
            }
        }
        if (g.owner() != null) {
            b.append(" owner=AppDir(production='").append(g.owner().production()).append('\'');
            if (g.owner().prodParallel() != null) {
                b.append(", prodParallel='").append(g.owner().prodParallel()).append('\'');
            }
            b.append(')');
        }
        if (g.datasetGroup() != null) {
            b.append(" datasetGroup=").append(g.datasetGroup());
        }
        if (g.writeMode() != null) {
            b.append(" writeMode=").append(writeMode(g.writeMode()));
        }
        b.append(businessTime(g.businessTime(), style));
        if (g.readMode() != null && g.readMode().deleteIndicator() != null) {
            Protocol.PIngestDeleteIndicator d = g.readMode().deleteIndicator();
            List<String> values = new ArrayList<>();
            for (String v : d.deleteValues()) {
                values.add(quoted(v));
            }
            b.append(" deleteIndicator=DeleteIndicator(deleteField=").append(quoted(d.deleteField()))
                    .append(", deleteValues=[").append(String.join(", ", values)).append("])");
        }
        if (g.schedule() != null) {
            b.append(" schedule=").append(switch (g.schedule()) {
                case Protocol.PIngestDaily d -> "Daily(" + quoted(d.time()) + ", " + quoted(d.zone()) + ")";
                case Protocol.PIngestEvery e -> "Every(" + quoted(e.period()) + ")";
            });
        }
        if (g.autoTrigger() != null) {
            b.append(" autoTrigger=").append(g.autoTrigger());
        }
        if (g.barrier() != null) {
            String barrier = PureComposer.lambda(g.barrier(), style);
            b.append(" barrier=").append(barrier.startsWith("{") ? barrier : "{" + barrier + "}");
        }
        if (g.batchAttributesType() != null) {
            b.append(" batchAttributesType=").append(g.batchAttributesType());
        }
        b.append("\n[\n");
        for (Protocol.PIngestDataset d : g.datasets()) {
            b.append(TAB).append(dataset(d, style)).append('\n');
        }
        return b.append(']').toString();
    }

    private static String format(Protocol.PIngestFormat f) {
        List<String> said = layout(f.layout());
        said.addAll(times(f.times()));
        if (f.scanned().useVectorizedScanner() != null) {
            said.add("useVectorizedScanner=" + f.scanned().useVectorizedScanner());
        }
        if (f.scanned().replaceInvalidCharacters() != null) {
            said.add("replaceInvalidCharacters=" + f.scanned().replaceInvalidCharacters());
        }
        if (!f.columnOverrides().isEmpty()) {
            List<String> overrides = new ArrayList<>();
            for (Protocol.PIngestColumnOverride o : f.columnOverrides()) {
                List<String> its = times(o.times());
                its.addFirst("column=" + quoted(o.column()));
                overrides.add("ColumnOverride(" + String.join(", ", its) + ")");
            }
            said.add("columnOverrides=[" + String.join(", ", overrides) + "]");
        }
        return f.type() + (said.isEmpty() ? "" : "(" + String.join(", ", said) + ")");
    }

    private static List<String> layout(Protocol.PIngestLayout l) {
        List<String> said = new ArrayList<>();
        if (l.fieldDelimiter() != null) {
            said.add("fieldDelimiter=" + quoted(l.fieldDelimiter()));
        }
        if (l.recordDelimiter() != null) {
            said.add("recordDelimiter=" + quoted(l.recordDelimiter()));
        }
        if (l.headerRowsToSkipCount() != null) {
            said.add("headerRowsToSkipCount=" + l.headerRowsToSkipCount());
        }
        if (l.parseHeader() != null) {
            said.add("parseHeader=" + l.parseHeader());
        }
        if (l.quoteCharacter() != null) {
            said.add("quoteCharacter=" + quoted(l.quoteCharacter()));
        }
        if (l.escapeCharacter() != null) {
            said.add("escapeCharacter=" + quoted(l.escapeCharacter()));
        }
        if (l.replaceInvalidCharacters() != null) {
            said.add("replaceInvalidCharacters=" + l.replaceInvalidCharacters());
        }
        return said;
    }

    private static List<String> times(Protocol.PIngestTimes t) {
        List<String> said = new ArrayList<>();
        if (t.dateFormat() != null) {
            said.add("dateFormat=" + quoted(t.dateFormat()));
        }
        if (t.timestampFormat() != null) {
            said.add("timestampFormat=" + quoted(t.timestampFormat()));
        }
        if (t.timeZone() != null) {
            said.add("timeZone=" + quoted(t.timeZone()));
        }
        return said;
    }

    private static String dataset(Protocol.PIngestDataset d, PureComposer.Style style) {
        StringBuilder b = new StringBuilder(Composing.convertIdentifier(d.name())).append("( ");
        switch (d.source()) {
            case Protocol.PIngestColumns cols -> {
                List<String> cs = new ArrayList<>();
                for (TypeExpression.Column c : cols.columns()) {
                    boolean optional = c.multiplicity().equals(Multiplicity.range(0, 1));
                    cs.add(Composing.convertIdentifier(c.name()) + ": " + Composing.genericType(c.type())
                            + (optional ? "" : "[" + Composing.multiplicity(c.multiplicity()) + "]"));
                }
                b.append(String.join(", ", cs));
            }
            case Protocol.PIngestFunction f -> b.append(PureComposer.lambda(f.function(), style));
        }
        b.append(" )");
        if (!d.primaryKey().isEmpty()) {
            b.append(" pk=").append(names(d.primaryKey()));
        }
        if (d.writeMode() != null) {
            b.append(" writeMode=").append(writeMode(d.writeMode()));
        }
        b.append(businessTime(d.businessTime(), style));
        if (d.retention() != null) {
            b.append(" retention=").append(switch (d.retention()) {
                case Protocol.PIngestLast l -> "Last(" + quoted(l.duration()) + ")";
                case Protocol.PIngestLastRows r -> "LastRows(" + r.rows() + ")";
            });
        }
        if (d.privacyClassification() != null) {
            b.append(" privacyClassification=").append(d.privacyClassification());
        }
        if (!d.ingestPartitionColumns().isEmpty()) {
            b.append(" ingestPartitionColumns=").append(names(d.ingestPartitionColumns()));
        }
        if (!d.storageLayoutPartitionColumns().isEmpty()) {
            b.append(" storageLayoutPartitionColumns=").append(names(d.storageLayoutPartitionColumns()));
        }
        if (!d.storageLayoutClusterColumns().isEmpty()) {
            b.append(" storageLayoutClusterColumns=").append(names(d.storageLayoutClusterColumns()));
        }
        if (!d.preprocessors().isEmpty()) {
            b.append(" preprocessors=").append(columns(d.preprocessors().stream().map(LakehouseComposer::preprocessor)
                    .toList()));
        }
        return b.append(';').toString();
    }

    /** A preprocessor as it is written: its word, and what the one that takes the highest version says of it. */
    private static String preprocessor(Protocol.PIngestPreprocessor p) {
        if (!(p instanceof Protocol.PIngestTakeMaxVersionFieldRecord highest)) {
            return IngestWords.wordOf(p);
        }
        List<String> said = new ArrayList<>();
        if (highest.versionField() != null) {
            said.add("versionField=" + quoted(highest.versionField()));
        }
        if (highest.requireIncreasingVersion()) {
            said.add("requireIncreasingVersion=true");
        }
        return IngestWords.wordOf(p) + (said.isEmpty() ? "" : "(" + String.join(", ", said) + ")");
    }

    private static String writeMode(String wire) {
        String word = IngestWords.writeModeWord(wire);
        if (word == null) {
            throw Composing.refused("an ingest's write mode '" + wire + "'");
        }
        return word;
    }

    private static String businessTime(Protocol.@com.legend.base.Nullable PIngestBusinessTime t, PureComposer.Style style) {
        if (t == null) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        if (t.field() != null) {
            b.append(" businessTemporalField=").append(Composing.convertIdentifier(t.field()));
        }
        Protocol.PIngestPassThrough both = t.passThrough();
        if (both != null) {
            b.append(" temporalPassThrough=TemporalPassThrough(lakeFrom=").append(quoted(both.lakeFrom()))
                    .append(", lakeThru=").append(quoted(both.lakeThru()));
            if (both.disableBusinessTimelineValidation()) {
                b.append(", disableBusinessTimelineValidation=true");
            }
            if (both.infinityDate() != null) {
                b.append(", infinityDate=").append(PureComposer.valueSpecification(both.infinityDate(), style));
            }
            if (both.lakeThruInfinityCutoff() != null) {
                b.append(", lakeThruInfinityCutoff=").append(quoted(both.lakeThruInfinityCutoff()));
            }
            b.append(')');
        }
        if (t.coalesceTimelineMode() != null) {
            b.append(" coalesceTimelineMode=").append(t.coalesceTimelineMode());
        }
        return b.toString();
    }

    private static String names(List<String> columns) {
        return columns(columns.stream().map(Composing::convertIdentifier).toList());
    }

    private static String columns(List<String> names) {
        return "[ " + String.join(", ", names) + " ]";
    }

    private static String quoted(String s) {
        return Composing.convertString(s, true);
    }
}

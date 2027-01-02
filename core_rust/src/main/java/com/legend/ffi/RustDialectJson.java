// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.sql.dialect.HostOperation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A host operation as the seam reads one (rust/lite-dialect/SEAM.md §4): the encoding the browser's planner reads
 * (wasm/src/main/java/planner/HostOperationsJson.java), written -- one operation object, its fields by that reader's
 * names, a source by the first of its keys. Since main's merge at {@code 4dfbb5b76} (2026-11-23) it follows main's
 * {@link HostOperation} there: a copy's {@code convert} (its source's catalog columns, never SQL), a synthesized table,
 * a secret's field names, a held variable, a host's file and a remote location (a URL or a held variable).
 */
final class RustDialectJson {

    private RustDialectJson() {
    }

    static Map<String, Object> operation(HostOperation op) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (op) {
            case HostOperation.MakeRelation r -> {
                o.put("op", "relation");
                o.put("kind", kind(r.kind()));
                o.put("target", name(r.target()));
                o.put("replace", r.replace());
                List<Object> convert = new ArrayList<>();
                for (com.legend.sql.dialect.CatalogModel.Column c : r.convert()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", c.name());
                    m.put("dataType", c.dataType());
                    m.put("logicalType", c.logicalType());
                    m.put("precision", c.precision());
                    m.put("scale", c.scale());
                    m.put("notNull", c.notNull());
                    convert.add(m);
                }
                o.put("convert", convert);
                o.put("from", source(r.from()));
            }
            case HostOperation.Insert i -> {
                o.put("op", "insert");
                o.put("target", name(i.target()));
                List<Object> columns = new ArrayList<>();
                for (HostOperation.Column c : i.columns()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("target", c.target());
                    m.put("from", c.from());
                    columns.add(m);
                }
                o.put("columns", columns);
                o.put("from", source(i.from()));
            }
            case HostOperation.Synthesize y -> {
                o.put("op", "synthesize");
                o.put("target", name(y.target()));
                o.put("count", y.count());
                List<Object> columns = new ArrayList<>();
                for (HostOperation.Formula f : y.columns()) {
                    columns.add(formula(f));
                }
                o.put("columns", columns);
            }
            case HostOperation.Drop d -> {
                o.put("op", "drop");
                o.put("kind", kind(d.kind()));
                o.put("target", name(d.target()));
            }
            case HostOperation.MakeSchema s -> {
                o.put("op", "schema");
                o.put("database", s.database());
                o.put("name", s.name());
            }
            case HostOperation.DropSchema s -> {
                o.put("op", "dropSchema");
                o.put("database", s.database());
                o.put("name", s.name());
            }
            case HostOperation.Count c -> {
                o.put("op", "count");
                o.put("from", source(c.from()));
            }
            case HostOperation.Secret s -> {
                o.put("op", "secret");
                o.put("name", s.name());
                o.put("scope", s.scope());
                o.put("fields", s.fields());
            }
            case HostOperation.SetVariable v -> {
                o.put("op", "setVariable");
                o.put("held", v.held());
            }
            case HostOperation.ResetVariable v -> {
                o.put("op", "resetVariable");
                o.put("held", v.held());
            }
            case HostOperation.DropSecret d -> {
                o.put("op", "dropSecret");
                o.put("name", d.name());
            }
            case HostOperation.Extensions e -> {
                o.put("op", "extensions");
                o.put("names", e.names());
            }
            case HostOperation.ExtensionRepository r -> {
                o.put("op", "extensionRepository");
                o.put("url", r.url());
            }
            case HostOperation.ExtensionDirectory d -> {
                o.put("op", "extensionDirectory");
                o.put("folder", d.folder());
            }
            case HostOperation.FileSearchPath p -> {
                o.put("op", "fileSearchPath");
                o.put("folder", p.folder());
            }
            case HostOperation.Transaction t -> {
                o.put("op", "transaction");
                o.put("step", switch (t.step()) {
                    case BEGIN -> "begin";
                    case COMMIT -> "commit";
                    case ROLLBACK -> "rollback";
                });
            }
            case HostOperation.NameTaken n -> {
                o.put("op", "nameTaken");
                o.put("name", n.name());
            }
            case HostOperation.RelationExists r -> {
                o.put("op", "relationExists");
                o.put("name", name(r.name()));
            }
            case HostOperation.TablesIn t -> {
                o.put("op", "tablesIn");
                o.put("database", t.database());
                o.put("schema", t.schema());
            }
            case HostOperation.SchemaExists s -> {
                o.put("op", "schemaExists");
                o.put("database", s.database());
                o.put("schema", s.schema());
            }
            case HostOperation.CurrentDatabase c -> o.put("op", "currentDatabase");
            case HostOperation.Platform p -> o.put("op", "platform");
            case HostOperation.IcebergManifestLists l -> {
                o.put("op", "icebergManifestLists");
                o.put("url", l.url());
            }
            case HostOperation.IcebergManifests m -> {
                o.put("op", "icebergManifests");
                o.put("lists", m.lists());
            }
            case HostOperation.IcebergDataFiles f -> {
                o.put("op", "icebergDataFiles");
                o.put("url", f.url());
            }
            // main's seven operations of e1ec68ff6f (stage R, step R3: replayed in rust/lite-dialect's host_ops). None
            // is built only behind a member refused under the swap: an ingest's landing on a live target
            // (planner.IngestPlanner.plans :144, :149, :182: Clear, Upsert, Bound) asks HostOperations.of(dialect) with
            // no refused member before it -- no host sends those three, so they are written by their records'
            // components -- and the four of a host's own database are written as the browser's planner reads them
            // (wasm planner/HostOperationsJson: ownDatabase, databaseSetup, databaseSetupHeld, attachedDatabases)
            case HostOperation.Clear c -> {
                o.put("op", "clear");
                o.put("target", name(c.target()));
                o.put("whole", whole(c.whole()));
                o.put("from", source(c.from()));
            }
            case HostOperation.Upsert u -> {
                o.put("op", "upsert");
                o.put("target", name(u.target()));
                List<Object> columns = new ArrayList<>();
                for (HostOperation.Column c : u.columns()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("target", c.target());
                    m.put("from", c.from());
                    columns.add(m);
                }
                o.put("columns", columns);
                o.put("key", u.key());
                o.put("from", source(u.from()));
                Map<String, Object> milestones = new LinkedHashMap<>();
                milestones.put("digest", u.milestones().digest());
                milestones.put("batchIn", u.milestones().batchIn());
                milestones.put("batchOut", u.milestones().batchOut());
                milestones.put("openBatch", u.milestones().openBatch());
                o.put("milestones", milestones);
                HostOperation.DeleteWhen delete = u.delete();
                if (delete == null) {
                    o.put("delete", null);
                } else {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("field", delete.field());
                    d.put("values", delete.values());
                    o.put("delete", d);
                }
                HostOperation.Whole whole = u.whole();
                o.put("whole", whole == null ? null : whole(whole));
            }
            case HostOperation.Bound b -> {
                o.put("op", "bound");
                o.put("target", name(b.target()));
                o.put("rows", b.rows());
            }
            case HostOperation.OwnDatabase d -> {
                o.put("op", "ownDatabase");
                o.put("step", switch (d.step()) {
                    case OPEN -> "open";
                    case USE -> "use";
                    case CLOSE -> "close";
                });
                o.put("name", d.name());
            }
            case HostOperation.DatabaseSetup s -> o.put("op", "databaseSetup");
            case HostOperation.DatabaseSetupHeld h -> o.put("op", "databaseSetupHeld");
            case HostOperation.AttachedDatabases a -> o.put("op", "attachedDatabases");
        }
        return o;
    }

    private static Map<String, Object> whole(HostOperation.Whole w) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("partitions", w.partitions());
        return o;
    }

    private static String kind(HostOperation.Kind k) {
        return switch (k) {
            case TABLE -> "table";
            case VIEW -> "view";
        };
    }

    private static Map<String, Object> name(HostOperation.Name n) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("database", n.database());
        o.put("schema", n.schema());
        o.put("name", n.name());
        o.put("declared", n.declared());
        return o;
    }

    private static Map<String, Object> source(HostOperation.Source s) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (s) {
            case HostOperation.Source.Relation r -> o.put("relation", name(r.name()));
            case HostOperation.Source.HostFile f -> {
                Map<String, Object> file = new LinkedHashMap<>();
                file.put("format", switch (f.format()) {
                    case CSV -> "csv";
                    case CSV_TEXT -> "csvText";
                    case PARQUET -> "parquet";
                    case JSON -> "json";
                });
                o.put("hostFile", file);
            }
            case HostOperation.Source.Remote r -> {
                Map<String, Object> remote = new LinkedHashMap<>();
                remote.put("location", switch (r.location()) {
                    case HostOperation.Location.Url u -> Map.of("url", u.url());
                    case HostOperation.Location.Variable v -> Map.of("variable", v.held());
                });
                remote.put("format", switch (r.format()) {
                    case CSV -> "csv";
                    case PARQUET -> "parquet";
                    case ICEBERG -> "iceberg";
                });
                o.put("remote", remote);
            }
        }
        return o;
    }

    private static Map<String, Object> formula(HostOperation.Formula f) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (f) {
            case HostOperation.Formula.Cycle c -> {
                o.put("_type", "cycle");
                o.put("column", c.column());
                List<Object> values = new ArrayList<>();
                for (HostOperation.Literal l : c.values()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("text", l.text());
                    m.put("number", l.number());
                    values.add(m);
                }
                o.put("values", values);
                o.put("every", c.every());
            }
            case HostOperation.Formula.Numbered n -> {
                o.put("_type", "numbered");
                o.put("column", n.column());
                o.put("prefix", n.prefix());
                o.put("k", n.k());
                o.put("every", n.every());
            }
            case HostOperation.Formula.Spread s -> {
                o.put("_type", "spread");
                o.put("column", s.column());
                o.put("lo", s.lo().toPlainString());
                o.put("hi", s.hi().toPlainString());
                o.put("scale", s.scale());
                o.put("multiplier", s.multiplier());
            }
            case HostOperation.Formula.Days d -> {
                o.put("_type", "days");
                o.put("column", d.column());
                o.put("from", d.from());
                o.put("to", d.to());
                o.put("seconds", d.seconds());
                o.put("multiplier", d.multiplier());
            }
            case HostOperation.Formula.Alternate a -> {
                o.put("_type", "alternate");
                o.put("column", a.column());
                o.put("every", a.every());
            }
        }
        return o;
    }
}

package com.legend.compiler.spec;

import com.legend.error.TypeInferenceException;

import com.legend.platform.CoreFn;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.PackageableElementPtr;

import java.util.List;

/**
 * A relational table reference {@code #>{db.TABLE}#} (engine
 * {@code TableReferenceChecker}). The parser desugars it to
 * {@code tableReference(PackageableElementPtr(db), CString(table))}; the table's
 * column schema resolves through {@code ModelContext.findTable} and types as a
 * bare {@code RelationType[1]} (the G-&alpha; relation source).
 *
 * <p><strong>The args are non-value syntactic forms</strong> (a store reference +
 * a physical table identifier), so they cannot be synthesized through the generic
 * value path &mdash; but a special form still <strong>must not bypass the
 * registered signature</strong>: the call is validated against
 * {@code tableReference(String[1], String[1]):Relation<Any>[1]} before extracting,
 * and the result MULTIPLICITY is sourced from the resolved return. Only the TYPE
 * is bespoke (the generic {@code Relation<Any>} cannot carry the resolved columns).
 */
final class TableReferenceChecker {

    private TableReferenceChecker() {
    }

    /** A table reference's names as written: its {@code database}; the table's name as the model keeps it,
     *  {@code resolved} with its schema and {@code bare} without; whether the schema is the default one, spelled
     *  ({@code strictDefault}); and whether it is the island form ({@code accessor}) or the native's call. */
    record Named(String database, String resolved, String bare, boolean strictDefault, boolean accessor) {

        /** The name a scan carries, and a view is found by: the default schema's tables by their bare names. */
        String carried() {
            return strictDefault ? bare : resolved;
        }
    }

    /** The names {@code af} is written with; a call that is not a table reference's refused. */
    static Named named(AppliedFunction af) {
        int n = af.parameters().size();
        // Two spellings: the #>{db.TABLE}# desugar (db, 'TABLE') and the
        // REAL engine 3-arg form (db, 'SCHEMA', 'TABLE') —
        // storeContract.pure tableReference_Database_1__String_1__String_1__Table_1_.
        // A 'default' schema collapses to the bare name; any other schema
        // qualifies dotted (the ~mainTable convention findTableDef matches).
        if ((n != 2 && n != 3)
                || !(af.parameters().get(0) instanceof PackageableElementPtr dbRef)
                || !(af.parameters().get(n - 1) instanceof CString tableName)
                || (n == 3 && !(af.parameters().get(1) instanceof CString))) {
            throw new TypeInferenceException(
                    "tableReference expects (database, ['SCHEMA',] 'TABLE'); got "
                    + af.parameters());
        }
        return named(dbRef.fullPath(), n == 3 ? ((CString) af.parameters().get(1)).value() : null, tableName.value());
    }

    /** The names of a reference to the table {@code tableName} of {@code database}, in the schema {@code schema},
     *  or where {@code schema} is null in the one its name says (the island form). */
    static Named named(String database, @com.legend.base.Nullable String schema, String tableName) {
        // The names as the MODEL keeps them: bare, the quotes a spelling. The #>{db."my s"."my t"}#
        // desugar carries its parts as written (upstream keeps them quoted and compares the text);
        // they are read here as relational identifiers, as the Database declared them.
        // (a name with no quote in it is its own parts, each bare as written)
        String tableBare = schema != null ? com.legend.model.RelationalIdentifier.bare(tableName)
                : tableName.indexOf('"') < 0 ? tableName
                : String.join(".", com.legend.model.RelationalIdentifier.parts(tableName).stream()
                        .map(com.legend.model.RelationalIdentifier::bare).toList());
        String name = tableBare;
        boolean strictDefault = false;
        if (schema != null) {
            String schemaName = com.legend.model.RelationalIdentifier.bare(schema);
            if (schemaName.isEmpty() || "default".equals(schemaName)) {
                // ENGINE: schema('default') = TOP-LEVEL tables only
                // (audit 22b F4 — the bare-name lookup fell back to ANY
                // schema, resolving what the engine rejects). Validate
                // through the strict 'default.' spelling; the CARRIED
                // name stays bare (the top-level SQL spelling).
                name = "default." + name;
                strictDefault = true;
            } else {
                name = schemaName + "." + name;
            }
        }
        return new Named(database, name, tableBare, strictDefault, schema == null);
    }

    /** The materialized view of an ingest that {@code named} reads, which has no table in the model since its columns
     *  are its function's ({@link ViewReads}): found where a table of its ingest would be, in the one order a read's
     *  name is looked up in ({@code StoreLookups.findDatasetOwner}). Null where the name is a table's, a relational
     *  view's, or nothing the model has. */
    static com.legend.model.IngestDefinition.@com.legend.base.Nullable View view(
            com.legend.compiler.element.ModelContext model, Named named) {
        return model.findIngestView(named.database(), named.resolved()).orElse(null);
    }

    /** {@code named} typed as a read of the table, or of the relational view, the model has by that name. */
    static TypedSpec check(Typer t, Named named) {
        String database = named.database();
        final String resolvedName = named.resolved();
        java.util.Optional<com.legend.compiler.element.TypedTable> table =
                t.model().findTable(database, resolvedName);
        if (table.isEmpty()) {
            // #>{db.View}# — a VIEW is a lifted zero-arg relation function
            // (E.5, docs/VIEWS_COMPILED_ONCE_HOMEWORK_2026_09_22.md §7): its
            // body IS the relation, typed here the way the ~func mapping
            // route consumes a relation function (FromChecker's zero-arg
            // user-call splice) — every user call inlines, a view's too.
            // Reached through the include closure like a table (the lifted
            // function is named by the OWNING database).
            java.util.Optional<com.legend.compiler.element.TypedFunction> lifted =
                    t.model().findViewFunction(database, named.carried());
            if (lifted.isPresent()) {
                // a CALL to the lifted function, typed from its DECLARED
                // signature like every call (the view's relation type, read
                // off store facts by the lift — ViewSignatures; the compiler
                // checks the body against it once). Every lowering path
                // inlines user calls, and the inliner keeps a view's name on
                // the inlined body (TypedViewRelation).
                return new com.legend.compiler.spec.typed.TypedUserCall(
                        lifted.get(), List.of(), new ExprType(
                                lifted.get().returnType(), lifted.get().returnMultiplicity()));
            }
            if (!t.model().isDatabase(database)) {
                // the database itself is missing: said so, not as one of its tables. legend-engine words a mapping's
                // table reference so (HelperRelationalBuilder.getDatabase: "Can't find database"), but a query's
                // accessor #>{db.T}# as a missing STORE (PureModel.getStore, PureModel.java:1241; its REPL's
                // TestCompleter.java:77). Both reach this one checker, which cannot tell them apart: the accessor's
                // words stay a known difference (stage B's B1 audit, 2026-11-20; register S391, PROPOSED), to fix where the
                // reference's origin is known
                throw new TypeInferenceException(com.legend.error.CompileKind.MISSING, java.util.List.of("database", database));
            }
            throw new TypeInferenceException(
                    "unknown table '" + resolvedName + "' in database '" + database + "'");
        }
        return reference(t, named, table.get());
    }

    private static TypedSpec reference(Typer t, Named named, com.legend.compiler.element.TypedTable typed) {
        // Validate the call against the registered native signature — never
        // ignored: upstream's tableReference(database:Database[1],
        // schemaName:String[1], tableName:String[1]) — the #>{db.T}# desugar
        // is the 'default' schema spelled once
        // the island form carries two arguments and the native three (the default schema spelled once below),
        // so the signature is the FORM's at arity 3, not the call's own record
        InferenceKernel.Resolution sig = t.tableReferenceSignature();
        String database = named.database();
        return new TypedTableReference(database, named.carried(),
                // the literal IS the store accessor (upstream: RelationStoreAccessor<T>
                // extends Relation<T>) — every Relation<T> formal admits it through the
                // declared hierarchy, and write's RelationElementAccessor<T> demands it
                new ExprType(new Type.GenericType(
                        com.legend.compiler.element.type.PlatformTypes.RELATION_STORE_ACCESSOR,
                        java.util.List.of(typed.rows())), sig.output().multiplicity()),
                // a TABULAR FUNCTION is read as a call; the table's and its schema's names declared quoted are
                // carried to the scan as data (NameQuoting); its declared primary key (KeyedCounts)
                named.accessor(), null, typed.quotedColumns(), typed.function(), typed.storedTypes(), typed.quoted(),
                typed.schemaQuoted(), typed.key(), database);
    }

    /**
     * {@code tableToTDS(table)} — the engine's Table&rarr;TDS wrapper
     * (tableToTDS.pure:22). Over OUR carrier the table reference already
     * IS the relation value: validated against the registered signature,
     * emitted as IDENTITY (the source, schema preserved — downstream
     * project/rows reads keep the resolved columns). A non-relation
     * argument is loud.
     */
    static TypedSpec checkTableToTds(Typer t, AppliedFunction af, Env env) {
        if (af.parameters().size() != 1) {
            throw new TypeInferenceException(
                    "tableToTDS expects one table argument; got " + af.parameters().size());
        }
        TypedSpec table = t.synth(af.parameters().get(0), env);
        if (!Type.isRelation(table.info().type())) {
            throw new TypeInferenceException(
                    "tableToTDS expects a table reference; got "
                    + table.info().type().typeName());
        }
        // ENGINE: tableToTDS(table:Table[1]) — a relation EXPRESSION is
        // not a Table (audit 22b F5: the leniency accepted
        // tableToTDS(#>{db.T}#->filter(...)) that the engine refuses to
        // compile). Loud beats silently-wider.
        if (!(table instanceof com.legend.compiler.spec.typed
                .TypedTableReference)) {
            throw new TypeInferenceException(
                    "tableToTDS expects a TABLE reference (engine"
                    + " Table[1]); a derived relation expression is not a"
                    + " Table");
        }
        // Validate against the registered native signature — never ignored:
        // upstream's tableToTDS(table:Table[1]) takes the TABLE the accessor
        // denotes (RelationStoreAccessor.sourceElement), proven just above
        // to be a table reference — so the signature sees a Table[1]
        InferenceKernel.Resolution chosen = t.kernel().resolveOverload(
                t.formCandidates(CoreFn.TABLE_TO_TDS, 1),
                List.of(ExprType.one(new Type.ClassType(
                        com.legend.compiler.element.type.PlatformTypes.RELATIONAL_TABLE))));
        // it returns its declared TableTDS, a TabularDataSet: a legacy TDS, whose columns a legacy call names by strings
        return LegacyTdsColumns.asDeclared(t.ctx(), chosen.chosen(), table);
    }
}

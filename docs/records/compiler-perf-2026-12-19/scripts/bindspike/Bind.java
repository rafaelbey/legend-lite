package bindspike;

import com.legend.model.AssociationDefinition;
import com.legend.model.AssociationMapping;
import com.legend.model.AssociationPropertyMapping;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.DatabaseDefinition;
import com.legend.model.EnumDefinition;
import com.legend.model.EnumerationMapping;
import com.legend.model.FilterMapping;
import com.legend.model.FilterPointer;
import com.legend.model.JoinChainElement;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingInclude;
import com.legend.model.PackageableElement;
import com.legend.model.PropertyMapping;
import com.legend.model.RelationalOperation;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.TypeExpression;

import java.util.ArrayList;
import java.util.List;

/**
 * SCRATCH, never committed (2026-12-20): the bound-model sizing spike. One declare pass gives every element a dense
 * id (the FQN-to-id table is the only string-keyed table of elements); one bind pass binds every name in every
 * declaration once and builds each symbol's own tables: a class's members (own, its association ends, inherited, in
 * KnowledgeLayer.propertyType's precedence), a database's scopes (tables, views, joins, filters; includes as ids), a
 * table's columns, a mapping's sets. After binding nothing is looked up by an element's name.
 */
public final class Bind {

    // ------------------------------------------------------------------ small open-addressing tables
    static int mix(int h) {
        return h ^ (h >>> 16);
    }

    /** String to int (-1 absent). */
    static final class IntNames {
        String[] keys;
        int[] vals;
        int size;
        int mask;

        IntNames(int expected) {
            int cap = 4;
            while (cap < expected * 2) {
                cap <<= 1;
            }
            keys = new String[cap];
            vals = new int[cap];
            mask = cap - 1;
        }

        int get(String k) {
            int h = mix(k.hashCode()) & mask;
            while (true) {
                String x = keys[h];
                if (x == null) {
                    return -1;
                }
                if (x == k || x.equals(k)) {
                    return vals[h];
                }
                h = (h + 1) & mask;
            }
        }

        /** First wins; false if present. */
        boolean putIfAbsent(String k, int v) {
            if ((size + 1) * 2 > keys.length) {
                grow();
            }
            int h = mix(k.hashCode()) & mask;
            while (true) {
                String x = keys[h];
                if (x == null) {
                    keys[h] = k;
                    vals[h] = v;
                    size++;
                    return true;
                }
                if (x == k || x.equals(k)) {
                    return false;
                }
                h = (h + 1) & mask;
            }
        }

        void grow() {
            String[] ok = keys;
            int[] ov = vals;
            keys = new String[ok.length * 2];
            vals = new int[ok.length * 2];
            mask = keys.length - 1;
            size = 0;
            for (int i = 0; i < ok.length; i++) {
                if (ok[i] != null) {
                    putIfAbsent(ok[i], ov[i]);
                }
            }
        }
    }

    /** String to V. */
    static final class Names<V> {
        String[] keys;
        Object[] vals;
        int size;
        int mask;

        Names(int expected) {
            int cap = 4;
            while (cap < expected * 2) {
                cap <<= 1;
            }
            keys = new String[cap];
            vals = new Object[cap];
            mask = cap - 1;
        }

        @SuppressWarnings("unchecked")
        V get(String k) {
            int h = mix(k.hashCode()) & mask;
            while (true) {
                String x = keys[h];
                if (x == null) {
                    return null;
                }
                if (x == k || x.equals(k)) {
                    return (V) vals[h];
                }
                h = (h + 1) & mask;
            }
        }

        boolean putIfAbsent(String k, V v) {
            return put(k, v, false);
        }

        /** Last wins. */
        void put(String k, V v) {
            put(k, v, true);
        }

        private boolean put(String k, V v, boolean overwrite) {
            if ((size + 1) * 2 > keys.length) {
                grow();
            }
            int h = mix(k.hashCode()) & mask;
            while (true) {
                String x = keys[h];
                if (x == null) {
                    keys[h] = k;
                    vals[h] = v;
                    size++;
                    return true;
                }
                if (x == k || x.equals(k)) {
                    if (overwrite) {
                        vals[h] = v;
                    }
                    return false;
                }
                h = (h + 1) & mask;
            }
        }

        @SuppressWarnings("unchecked")
        void grow() {
            String[] ok = keys;
            Object[] ov = vals;
            keys = new String[ok.length * 2];
            vals = new Object[ok.length * 2];
            mask = keys.length - 1;
            size = 0;
            for (int i = 0; i < ok.length; i++) {
                if (ok[i] != null) {
                    put(ok[i], (V) ov[i], false);
                }
            }
        }
    }

    // ------------------------------------------------------------------ symbols
    static final byte K_CLASS = 1, K_ENUM = 2, K_ASSOC = 3, K_DB = 4, K_MAPPING = 5, K_FUNCTION = 6, K_OTHER = 7,
            K_NATIVE_CLASS = 8;

    /** A member as a class sees it: its name, its type bound once (id), the type as written, its multiplicity. */
    static final class Member {
        final String name;
        final int type;
        final TypeExpression written;
        final Multiplicity multiplicity;
        final boolean associationEnd;
        final int declaredOn;

        Member(String name, int type, TypeExpression written, Multiplicity multiplicity, boolean associationEnd,
                int declaredOn) {
            this.name = name;
            this.type = type;
            this.written = written;
            this.multiplicity = multiplicity;
            this.associationEnd = associationEnd;
            this.declaredOn = declaredOn;
        }
    }

    /** A database's scopes, by TableIndex's spelling rules; includes as ids. */
    static final class DbScope {
        final IntNames bare;
        final IntNames top;
        final Names<IntNames> bySchema;
        final Names<Names<DatabaseDefinition.ViewDefinition.ViewColumnMapping>> views;
        final Names<DatabaseDefinition.JoinDefinition> joins;
        final Names<DatabaseDefinition.FilterDefinition> filters;
        int[] includes;

        DbScope(DatabaseDefinition db) {
            bare = new IntNames(db.tables().size() + db.tabularFunctions().size());
            top = new IntNames(db.tables().size());
            bySchema = new Names<>(db.schemas().size());
            views = new Names<>(db.views().size() + 1);
            joins = new Names<>(db.joins().size());
            filters = new Names<>(db.filters().size() + 1);
        }
    }

    /** A class mapping's set, bound. */
    static final class SetSym {
        final ClassMapping mapping;
        final int classId;

        SetSym(ClassMapping mapping, int classId) {
            this.mapping = mapping;
            this.classId = classId;
        }
    }

    static final IntNames PRIMS = new IntNames(32);

    static {
        String[] p = {"String", "Integer", "Float", "Decimal", "Boolean", "Date", "StrictDate", "DateTime", "Number",
                "StrictTime", "Byte", "Varchar", "Any", "Nil"};
        for (int i = 0; i < p.length; i++) {
            PRIMS.putIfAbsent(p[i], -2 - i);
        }
    }

    static final String ANY = "meta::pure::metamodel::type::Any";

    // the universe of elements
    IntNames ids;
    int n;
    String[] fqn;
    byte[] kind;
    Object[] decl;
    int duplicates;
    int functions;

    // classes
    int[][] supers;
    Names<Member>[] members;
    Names<AssociationDefinition.AssociationEndDefinition>[] endsByOwner;
    byte[] state;

    // stores
    DbScope[] scopes;
    DatabaseDefinition.TableDefinition[] tables;
    Names<DatabaseDefinition.ColumnDefinition>[] columns;
    int nTables;
    int[] dbStamp;
    int stamp;

    // mappings
    Names<SetSym>[] sets;
    int[][] mappingIncludes;

    // counts
    final java.util.HashMap<String, int[]> counts = new java.util.HashMap<>();
    /** The verification hook: null when timing. */
    Check check;

    interface Check {
        void property(int ownerClass, String property, Member bound);

        void column(String db, String table, String column, DatabaseDefinition.ColumnDefinition bound);
    }

    void count(String k) {
        if (check == null) {
            return;
        }
        int[] c = counts.get(k);
        if (c == null) {
            counts.put(k, c = new int[1]);
        }
        c[0]++;
    }

    // ------------------------------------------------------------------ declare
    @SuppressWarnings("unchecked")
    void declare(List<PackageableElement> els) {
        int cap = els.size() + 512;
        ids = new IntNames(cap);
        fqn = new String[cap];
        kind = new byte[cap];
        decl = new Object[cap];
        for (int i = 0, size = els.size(); i < size; i++) {
            PackageableElement e = els.get(i);
            byte k = e instanceof ClassDefinition ? K_CLASS
                    : e instanceof EnumDefinition ? K_ENUM
                    : e instanceof AssociationDefinition ? K_ASSOC
                    : e instanceof DatabaseDefinition ? K_DB
                    : e instanceof LegacyMappingDefinition ? K_MAPPING
                    : e instanceof com.legend.model.FunctionDefinition ? K_FUNCTION
                    : K_OTHER;
            if (k == K_FUNCTION) {
                functions++;   // overloads: identified by signature, not entered by name here
                continue;
            }
            add(e.qualifiedName(), k, e);
        }
    }

    int add(String name, byte k, Object d) {
        if (n == fqn.length) {
            int c = fqn.length * 2;
            fqn = java.util.Arrays.copyOf(fqn, c);
            kind = java.util.Arrays.copyOf(kind, c);
            decl = java.util.Arrays.copyOf(decl, c);
            if (supers != null) {
                supers = java.util.Arrays.copyOf(supers, c);
                members = java.util.Arrays.copyOf(members, c);
                endsByOwner = java.util.Arrays.copyOf(endsByOwner, c);
                state = java.util.Arrays.copyOf(state, c);
            }
        }
        if (!ids.putIfAbsent(name, n)) {
            duplicates++;
            return ids.get(name);
        }
        fqn[n] = name;
        kind[n] = k;
        decl[n] = d;
        return n++;
    }

    static String raw(TypeExpression t) {
        if (t instanceof TypeExpression.NameRef nr) {
            return nr.name();
        }
        if (t instanceof TypeExpression.Generic g) {
            return g.name();
        }
        return null;
    }

    static final String PRIM_PKG = "meta::pure::metamodel::type::";

    /** The primitive's one name, spelled bare or qualified (name resolution qualifies them; the door leaves them bare). */
    static String canonical(String name) {
        return name != null && name.startsWith(PRIM_PKG) && PRIMS.get(name.substring(PRIM_PKG.length())) != -1
                ? name.substring(PRIM_PKG.length()) : name;
    }

    /** A class for the hierarchy, native-first as KnowledgeLayer.hierarchyClass reads it. */
    int hierarchyClass(String name) {
        if (PRIMS.get(name) != -1) {
            return -1;
        }
        int id = ids.get(name);
        if (id >= 0 && kind[id] == K_NATIVE_CLASS) {
            return id;
        }
        java.util.Optional<ClassDefinition> nat = com.legend.builtin.Pure.findNativeClass(name);
        if (nat.isPresent()) {
            if (id >= 0) {
                count("hierarchy: model class shadowed by the catalog's");
                return id;   // the spike keeps the model's (none in the benchmark)
            }
            return add(name, K_NATIVE_CLASS, nat.get());
        }
        return id >= 0 && kind[id] == K_CLASS ? id : -1;
    }

    int classId(String name) {
        int id = ids.get(name);
        return id >= 0 && (kind[id] == K_CLASS || kind[id] == K_NATIVE_CLASS) ? id : -1;
    }

    /** A type bound once: a primitive (below -1), an element's id, or -1. */
    int typeId(TypeExpression t) {
        String r = raw(t);
        if (r == null) {
            count("type: not a name (function, relation type)");
            return -1;
        }
        int p = PRIMS.get(canonical(r));
        if (p != -1) {
            return p;
        }
        int id = ids.get(r);
        if (id >= 0) {
            return id;
        }
        java.util.Optional<ClassDefinition> nat = com.legend.builtin.Pure.findNativeClass(r);
        if (nat.isPresent()) {
            return add(r, K_NATIVE_CLASS, nat.get());
        }
        count("type: unresolved " + r);
        return -1;
    }

    // ------------------------------------------------------------------ bind: classes
    @SuppressWarnings("unchecked")
    void bindClasses() {
        int cap = fqn.length;
        supers = new int[cap][];
        members = new Names[cap];
        endsByOwner = new Names[cap];
        state = new byte[cap];
        // association ends onto the class the opposite end targets; the last wins (ModelBuilder.findAssociationEnd)
        for (int i = 0; i < n; i++) {
            if (kind[i] == K_ASSOC) {
                AssociationDefinition ad = (AssociationDefinition) decl[i];
                enterEnd(ad.property2().targetClass(), ad.property1());
                enterEnd(ad.property1().targetClass(), ad.property2());
            }
        }
        for (int i = 0; i < n; i++) {
            if (kind[i] == K_CLASS) {
                build(i);
            }
        }
    }

    void enterEnd(TypeExpression ownerRef, AssociationDefinition.AssociationEndDefinition end) {
        if (!(ownerRef instanceof TypeExpression.NameRef nr)) {
            count("association end: owner not a name");
            return;
        }
        int owner = classId(nr.name());
        if (owner < 0) {
            owner = hierarchyClass(nr.name());
        }
        if (owner < 0) {
            count("association end: owner unresolved");
            return;
        }
        Names<AssociationDefinition.AssociationEndDefinition> ends = endsByOwner[owner];
        if (ends == null) {
            endsByOwner[owner] = ends = new Names<>(4);
        }
        ends.put(end.propertyName(), end);
        count("association ends entered");
    }

    void build(int c) {
        if (state[c] == 2) {
            return;
        }
        if (state[c] == 1) {
            count("class: hierarchy cycle");
            return;
        }
        state[c] = 1;
        ClassDefinition cd = (ClassDefinition) decl[c];
        List<TypeExpression> sups = cd.superClasses();
        int[] s = new int[sups.size()];
        int k = 0;
        for (int i = 0, size = sups.size(); i < size; i++) {
            String f = raw(sups.get(i));
            if (f == null || ANY.equals(f)) {
                continue;
            }
            int sid = hierarchyClass(f);
            if (sid < 0) {
                count("class: superclass unresolved");
                continue;
            }
            s[k++] = sid;
            count("class: superclass bound");
        }
        if (k < s.length) {
            s = java.util.Arrays.copyOf(s, k);
        }
        supers[c] = s;
        int inherited = 0;
        for (int sid : s) {
            build(sid);
            if (members[sid] != null) {
                inherited += members[sid].size;
            }
        }
        List<ClassDefinition.PropertyDefinition> own = cd.properties();
        Names<AssociationDefinition.AssociationEndDefinition> ends = endsByOwner[c];
        Names<Member> m = new Names<>(own.size() + (ends == null ? 0 : ends.size) + inherited);
        for (int i = 0, size = own.size(); i < size; i++) {
            ClassDefinition.PropertyDefinition p = own.get(i);
            if (!m.putIfAbsent(p.name(), new Member(p.name(), typeId(p.type()), p.type(), p.multiplicity(), false, c))) {
                count("class: own property name repeated");
            }
        }
        if (ends != null) {
            for (int i = 0; i < ends.keys.length; i++) {
                if (ends.keys[i] != null) {
                    @SuppressWarnings("unchecked")
                    AssociationDefinition.AssociationEndDefinition e =
                            (AssociationDefinition.AssociationEndDefinition) ends.vals[i];
                    m.putIfAbsent(e.propertyName(), new Member(e.propertyName(), typeId(e.targetClass()),
                            e.targetClass(), e.multiplicity(), true, c));
                }
            }
        }
        for (int sid : s) {
            Names<Member> sm = members[sid];
            if (sm == null) {
                continue;
            }
            for (int i = 0; i < sm.keys.length; i++) {
                if (sm.keys[i] != null) {
                    m.putIfAbsent(sm.keys[i], (Member) sm.vals[i]);
                }
            }
        }
        // derived properties' signatures: return and parameter types bound once (bodies are typed when asked)
        List<com.legend.protocol.DerivedPropertyDefinition> dps = cd.derivedProperties();
        for (int i = 0, size = dps.size(); i < size; i++) {
            com.legend.protocol.DerivedPropertyDefinition dp = dps.get(i);
            sig(dp.type());
            List<com.legend.protocol.ParameterDefinition> ps = dp.parameters();
            for (int j = 0, pn = ps.size(); j < pn; j++) {
                sig(ps.get(j).type());
            }
        }
        members[c] = m;
        state[c] = 2;
    }

    void sig(TypeExpression t) {
        count(typeId(t) == -1 ? "signature type: unbound" : "signature type: bound");
    }

    /** Every function's signature: parameter and return types bound once. */
    void bindSignatures(List<PackageableElement> els) {
        for (int i = 0, size = els.size(); i < size; i++) {
            if (els.get(i) instanceof com.legend.model.FunctionDefinition fd) {
                sig(fd.returnType());
                List<com.legend.model.FunctionDefinition.ParameterDefinition> ps = fd.parameters();
                for (int j = 0, pn = ps.size(); j < pn; j++) {
                    sig(ps.get(j).type());
                }
            }
        }
    }

    /** A native class reached as a super or a type: its members built from the catalog's record when first met. */
    void buildNatives() {
        for (int i = 0; i < n; i++) {
            if (kind[i] == K_NATIVE_CLASS && state[i] == 0) {
                build(i);
            }
        }
    }

    // ------------------------------------------------------------------ bind: stores
    @SuppressWarnings("unchecked")
    void bindStores() {
        scopes = new DbScope[fqn.length];
        int tableCap = 64;
        tables = new DatabaseDefinition.TableDefinition[tableCap];
        columns = new Names[tableCap];
        for (int d = 0; d < n; d++) {
            if (kind[d] != K_DB) {
                continue;
            }
            DatabaseDefinition db = (DatabaseDefinition) decl[d];
            DbScope sc = new DbScope(db);
            List<DatabaseDefinition.TableDefinition> all = db.tables();
            int[] allIds = new int[all.size()];
            for (int i = 0, size = all.size(); i < size; i++) {
                allIds[i] = table(all.get(i));
                sc.bare.putIfAbsent(all.get(i).name(), allIds[i]);
            }
            // the top level: the tables no schema owns, a subsequence of db.tables() (matched by identity, in order)
            List<DatabaseDefinition.TableDefinition> dst = db.defaultSchemaTables();
            for (int i = 0, j = 0, size = all.size(); i < size && j < dst.size(); i++) {
                if (all.get(i) == dst.get(j)) {
                    sc.top.putIfAbsent(all.get(i).name(), allIds[i]);
                    j++;
                }
            }
            for (DatabaseDefinition.SchemaDefinition s : db.schemas()) {
                IntNames own = sc.bySchema.get(s.name());
                if (own == null) {
                    sc.bySchema.put(s.name(), own = new IntNames(s.tables().size() + s.tabularFunctions().size()));
                }
                int from = 0;
                for (DatabaseDefinition.TableDefinition t : s.tables()) {
                    int at = indexOf(all, t, from);
                    int i = at < 0 ? table(t) : allIds[at];
                    if (at >= 0) {
                        from = at + 1;
                    }
                    own.putIfAbsent(t.name(), i);
                    sc.bare.putIfAbsent(t.name(), i);
                }
                for (DatabaseDefinition.TableDefinition f : s.tabularFunctions()) {
                    own.putIfAbsent(f.name(), table(f));
                }
                for (DatabaseDefinition.ViewDefinition v : s.views()) {
                    sc.views.putIfAbsent(s.name() + "." + v.name(), viewColumns(v));
                }
            }
            for (DatabaseDefinition.TableDefinition f : db.tabularFunctions()) {
                int i = table(f);
                sc.bare.putIfAbsent(f.name(), i);
                sc.top.putIfAbsent(f.name(), i);
            }
            for (DatabaseDefinition.ViewDefinition v : db.views()) {
                sc.views.putIfAbsent(v.name(), viewColumns(v));
            }
            for (DatabaseDefinition.JoinDefinition j : db.joins()) {
                sc.joins.putIfAbsent(j.name(), j);
                count("store: joins");
            }
            for (DatabaseDefinition.FilterDefinition f : db.filters()) {
                sc.filters.putIfAbsent(f.name(), f);
            }
            scopes[d] = sc;
        }
        // includes as ids, once every database has its scope
        for (int d = 0; d < n; d++) {
            if (kind[d] != K_DB) {
                continue;
            }
            List<String> inc = ((DatabaseDefinition) decl[d]).includes();
            int[] out = new int[inc.size()];
            int k = 0;
            for (int i = 0, size = inc.size(); i < size; i++) {
                int id = ids.get(inc.get(i));
                if (id >= 0 && kind[id] == K_DB) {
                    out[k++] = id;
                    count("store: include bound");
                } else {
                    count("store: include unresolved");
                }
            }
            scopes[d].includes = k == out.length ? out : java.util.Arrays.copyOf(out, k);
        }
        dbStamp = new int[fqn.length];
        // each join's, filter's and view's columns, bound once against the tables
        for (int d = 0; d < n; d++) {
            if (kind[d] != K_DB) {
                continue;
            }
            DatabaseDefinition db = (DatabaseDefinition) decl[d];
            for (DatabaseDefinition.JoinDefinition j : db.joins()) {
                bindOperation(d, j.operation());
            }
            for (DatabaseDefinition.FilterDefinition f : db.filters()) {
                bindOperation(d, f.condition());
            }
            for (DatabaseDefinition.ViewDefinition v : db.views()) {
                for (DatabaseDefinition.ViewDefinition.ViewColumnMapping cm : v.columnMappings()) {
                    bindOperation(d, cm.expression());
                }
            }
            for (DatabaseDefinition.SchemaDefinition sch : db.schemas()) {
                for (DatabaseDefinition.ViewDefinition v : sch.views()) {
                    for (DatabaseDefinition.ViewDefinition.ViewColumnMapping cm : v.columnMappings()) {
                        bindOperation(d, cm.expression());
                    }
                }
            }
        }
    }

    /** {@code t}'s place in {@code all} by identity, searched from {@code from} round to it (schemas keep order). */
    static int indexOf(List<DatabaseDefinition.TableDefinition> all, DatabaseDefinition.TableDefinition t, int from) {
        int size = all.size();
        for (int k = 0; k < size; k++) {
            int i = (from + k) % size;
            if (all.get(i) == t) {
                return i;
            }
        }
        return -1;
    }

    Names<DatabaseDefinition.ViewDefinition.ViewColumnMapping> viewColumns(DatabaseDefinition.ViewDefinition v) {
        List<DatabaseDefinition.ViewDefinition.ViewColumnMapping> cols = v.columnMappings();
        Names<DatabaseDefinition.ViewDefinition.ViewColumnMapping> c = new Names<>(cols.size());
        for (int i = 0, size = cols.size(); i < size; i++) {
            c.putIfAbsent(cols.get(i).name(), cols.get(i));
        }
        count("store: views");
        return c;
    }

    /** A view reached from {@code db} through the include closure, own first. */
    Names<DatabaseDefinition.ViewDefinition.ViewColumnMapping> resolveView(int db, String name) {
        stamp++;
        return resolveView(db, name, stamp);
    }

    private Names<DatabaseDefinition.ViewDefinition.ViewColumnMapping> resolveView(int db, String name, int st) {
        if (dbStamp[db] == st) {
            return null;
        }
        dbStamp[db] = st;
        DbScope sc = scopes[db];
        Names<DatabaseDefinition.ViewDefinition.ViewColumnMapping> own = sc.views.get(name);
        if (own == null && name.startsWith("default.")) {
            own = sc.views.get(name.substring("default.".length()));
        }
        if (own != null) {
            return own;
        }
        for (int inc : sc.includes) {
            Names<DatabaseDefinition.ViewDefinition.ViewColumnMapping> hit = resolveView(inc, name, st);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    int table(DatabaseDefinition.TableDefinition t) {
        if (nTables == tables.length) {
            tables = java.util.Arrays.copyOf(tables, nTables * 2);
            columns = java.util.Arrays.copyOf(columns, nTables * 2);
        }
        List<DatabaseDefinition.ColumnDefinition> cols = t.columns();
        Names<DatabaseDefinition.ColumnDefinition> c = new Names<>(cols.size());
        for (int i = 0, size = cols.size(); i < size; i++) {
            c.putIfAbsent(cols.get(i).name(), cols.get(i));
        }
        tables[nTables] = t;
        columns[nTables] = c;
        count("store: tables");
        return nTables++;
    }

    /** TableIndex.find over one database's own scope. */
    int ownTable(DbScope sc, String name) {
        int dot = name.indexOf('.');
        if (dot <= 0) {
            return sc.bare.get(name);
        }
        String schema = name.substring(0, dot);
        String t = name.substring(dot + 1);
        if (schema.equals("default")) {
            int hit = sc.top.get(t);
            if (hit >= 0) {
                return hit;
            }
        }
        IntNames own = sc.bySchema.get(schema);
        return own == null ? -1 : own.get(t);
    }

    /** ModelBuilder.findTableDefinition: own first, then the includes depth-first, each database once. */
    int resolveTable(int db, String name) {
        stamp++;
        return resolveTable(db, name, stamp);
    }

    private int resolveTable(int db, String name, int st) {
        if (dbStamp[db] == st) {
            return -1;
        }
        dbStamp[db] = st;
        DbScope sc = scopes[db];
        int own = ownTable(sc, name);
        if (own >= 0) {
            return own;
        }
        for (int inc : sc.includes) {
            int hit = resolveTable(inc, name, st);
            if (hit >= 0) {
                return hit;
            }
        }
        return -1;
    }

    DatabaseDefinition.JoinDefinition resolveJoin(int db, String name) {
        stamp++;
        return resolveJoin(db, name, stamp);
    }

    private DatabaseDefinition.JoinDefinition resolveJoin(int db, String name, int st) {
        if (dbStamp[db] == st) {
            return null;
        }
        dbStamp[db] = st;
        DbScope sc = scopes[db];
        DatabaseDefinition.JoinDefinition own = sc.joins.get(name);
        if (own != null) {
            return own;
        }
        for (int inc : sc.includes) {
            DatabaseDefinition.JoinDefinition hit = resolveJoin(inc, name, st);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    int dbId(String name) {
        if (name == null) {
            return -1;
        }
        int id = ids.get(name);
        return id >= 0 && kind[id] == K_DB ? id : -1;
    }

    // ------------------------------------------------------------------ bind: mappings
    @SuppressWarnings("unchecked")
    void bindMappings() {
        sets = new Names[fqn.length];
        mappingIncludes = new int[fqn.length][];
        // declare each mapping's sets first, then bind (a set reference may point at a later set)
        for (int m = 0; m < n; m++) {
            if (kind[m] != K_MAPPING) {
                continue;
            }
            LegacyMappingDefinition md = (LegacyMappingDefinition) decl[m];
            Names<SetSym> own = new Names<>(md.classMappings().size());
            for (ClassMapping cm : md.classMappings()) {
                int cls = classId(cm.className());
                if (cls < 0) {
                    count("mapping: set's class unresolved");
                } else {
                    count("mapping: set's class bound");
                }
                own.putIfAbsent(com.legend.model.SetId.of(cm.setId(), cm.className()), new SetSym(cm, cls));
            }
            sets[m] = own;
            List<MappingInclude> inc = md.includes();
            int[] out = new int[inc.size()];
            int k = 0;
            for (MappingInclude mi : inc) {
                int id = ids.get(mi.mappingPath());
                if (id >= 0 && kind[id] == K_MAPPING) {
                    out[k++] = id;
                    count("mapping: include bound");
                } else {
                    count("mapping: include unresolved");
                }
            }
            mappingIncludes[m] = k == out.length ? out : java.util.Arrays.copyOf(out, k);
        }
        for (int m = 0; m < n; m++) {
            if (kind[m] != K_MAPPING) {
                continue;
            }
            LegacyMappingDefinition md = (LegacyMappingDefinition) decl[m];
            for (ClassMapping cm : md.classMappings()) {
                bindSet(m, cm);
            }
            for (AssociationMapping am : md.associationMappings()) {
                if (am instanceof AssociationMapping.Relational r) {
                    int a = ids.get(r.associationName());
                    count(a >= 0 && kind[a] == K_ASSOC ? "mapping: association bound" : "mapping: association unresolved");
                    for (AssociationPropertyMapping apm : r.propertyMappings()) {
                        SetSym src = apm.sourceSetId() == null ? null : resolveSet(m, apm.sourceSetId());
                        if (apm.sourceSetId() != null) {
                            count(src != null ? "mapping: association set bound" : "mapping: association set unresolved");
                        }
                        if (apm.targetSetId() != null) {
                            count(resolveSet(m, apm.targetSetId()) != null ? "mapping: association set bound"
                                    : "mapping: association set unresolved");
                        }
                        bindProperty(m, src == null ? -1 : src.classId, apm.body(), null, -1);
                    }
                } else {
                    count("mapping: association mapping, other kind");
                }
            }
            for (EnumerationMapping em : md.enumerationMappings()) {
                int e = ids.get(em.enumName());
                if (e >= 0 && kind[e] == K_ENUM) {
                    count("mapping: enumeration bound");
                    EnumDefinition ed = (EnumDefinition) decl[e];
                    for (EnumerationMapping.EnumValueMapping v : em.valueMappings()) {
                        count(ed.values().contains(v.enumValue()) ? "mapping: enum value bound"
                                : "mapping: enum value unresolved");
                    }
                } else {
                    count("mapping: enumeration unresolved");
                }
            }
        }
    }

    SetSym resolveSet(int m, String setId) {
        stamp++;
        return resolveSet(m, setId, stamp);
    }

    private SetSym resolveSet(int m, String setId, int st) {
        if (dbStamp[m] == st) {
            return null;
        }
        dbStamp[m] = st;
        SetSym own = sets[m].get(setId);
        if (own != null) {
            return own;
        }
        for (int inc : mappingIncludes[m]) {
            SetSym hit = resolveSet(inc, setId, st);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    void bindSet(int m, ClassMapping cm) {
        int cls = classId(cm.className());
        if (cm instanceof ClassMapping.Relational r) {
            count("mapping: relational sets");
            int mainDb = -1;
            if (r.mainTable() != null) {
                mainDb = dbId(r.mainTable().database());
                if (mainDb < 0) {
                    count("mapping: main table's database unresolved");
                } else if (resolveTable(mainDb, r.mainTable().table()) >= 0) {
                    count("mapping: main table bound");
                } else if (resolveView(mainDb, r.mainTable().table()) != null) {
                    count("mapping: main table bound (a view)");
                } else {
                    count("mapping: main table unresolved");
                }
            }
            if (r.extendsSetId() != null) {
                count(resolveSet(m, r.extendsSetId()) != null ? "mapping: extends bound" : "mapping: extends unresolved");
            }
            if (r.filter() != null) {
                bindFilter(mainDb, r.filter());
            }
            for (RelationalOperation op : r.primaryKey()) {
                bindOperation(mainDb, op);
            }
            for (RelationalOperation op : r.groupBy()) {
                bindOperation(mainDb, op);
            }
            List<PropertyMapping> pms = r.propertyMappings();
            for (int i = 0, size = pms.size(); i < size; i++) {
                bindProperty(m, cls, pms.get(i), null, mainDb);
            }
        } else if (cm instanceof ClassMapping.Union u) {
            count("mapping: union sets");
            for (String s : u.memberSetIds()) {
                count(resolveSet(m, s) != null ? "mapping: union member bound" : "mapping: union member unresolved");
            }
        } else {
            count("mapping: other sets (" + cm.getClass().getSimpleName() + ")");
        }
    }

    void bindFilter(int mainDb, FilterMapping f) {
        FilterPointer p = f instanceof FilterMapping.Direct d ? d.filter() : ((FilterMapping.JoinMediated) f).filter();
        int db = p instanceof FilterPointer.Cross c ? dbId(c.db()) : mainDb;
        if (f instanceof FilterMapping.JoinMediated jm) {
            bindJoins(jm.sourceDb() == null ? mainDb : dbId(jm.sourceDb()), jm.joins());
        }
        count(db >= 0 && scopes[db].filters.get(p.name()) != null ? "mapping: filter bound" : "mapping: filter unresolved");
    }

    void bindJoins(int db, List<JoinChainElement> joins) {
        for (int i = 0, size = joins.size(); i < size; i++) {
            JoinChainElement j = joins.get(i);
            int d = j.databaseName() == null ? db : dbId(j.databaseName());
            count(d >= 0 && resolveJoin(d, j.joinName()) != null ? "mapping: join bound" : "mapping: join unresolved");
        }
    }

    /** A property mapping on class {@code cls}: its property through the class's members, its columns through the
     *  tables' columns, its joins by name; an embedded mapping's lines on the property's class. */
    void bindProperty(int m, int cls, PropertyMapping pm, String unused, int mainDb) {
        Member member = null;
        if (!(pm instanceof PropertyMapping.LocalProperty)) {
            if (cls < 0) {
                count("property: owner unresolved");
            } else {
                member = members[cls] == null ? null : members[cls].get(pm.propertyName());
                count(member != null ? "property: bound" : "property: unbound");
                if (check != null) {
                    check.property(cls, pm.propertyName(), member);
                }
            }
        }
        switch (pm) {
            case PropertyMapping.Column c -> bindColumn(c.database(), c.table(), c.column());
            case PropertyMapping.EnumeratedColumn c -> bindColumn(c.database(), c.table(), c.column());
            case PropertyMapping.Join j -> {
                bindJoins(dbId(j.database()), j.joins());
                if (j.targetSetId() != null) {
                    count(resolveSet(m, j.targetSetId()) != null ? "mapping: target set bound"
                            : "mapping: target set unresolved");
                }
            }
            case PropertyMapping.JoinTerminalColumn j -> {
                int db = dbId(j.database());
                bindJoins(db, j.joins());
                bindOperation(db, j.terminalColumn());
            }
            case PropertyMapping.Expression e -> bindOperation(mainDb, e.expression());
            case PropertyMapping.EnumeratedExpression e -> bindOperation(mainDb, e.expression());
            case PropertyMapping.Embedded e -> {
                int inner = member == null || member.type < 0 ? -1 : member.type;
                if (inner >= 0 && kind[inner] != K_CLASS && kind[inner] != K_NATIVE_CLASS) {
                    inner = -1;
                }
                for (PropertyMapping sub : e.propertyMappings()) {
                    bindProperty(m, inner, sub, null, mainDb);
                }
                for (RelationalOperation op : e.primaryKey()) {
                    bindOperation(mainDb, op);
                }
            }
            case PropertyMapping.OtherwiseEmbedded o -> {
                int inner = member == null || member.type < 0 ? -1 : member.type;
                for (PropertyMapping sub : o.embedded()) {
                    bindProperty(m, inner, sub, null, mainDb);
                }
                count(resolveSet(m, o.fallbackSetId()) != null ? "mapping: otherwise set bound"
                        : "mapping: otherwise set unresolved");
                if (o.fallback() instanceof PropertyMapping.Join j) {
                    bindJoins(dbId(j.database()), j.joins());
                }
            }
            case PropertyMapping.InlineEmbedded ie ->
                    count(resolveSet(m, ie.setId()) != null ? "mapping: inline set bound" : "mapping: inline set unresolved");
            case PropertyMapping.LocalProperty lp -> {
                typeId(lp.type());
                count("property: local");
                bindProperty(m, -1, lp.body(), null, mainDb);
            }
        }
    }

    void bindColumn(String dbName, String tableName, String column) {
        int db = dbId(dbName);
        DatabaseDefinition.ColumnDefinition bound = null;
        if (db < 0) {
            count("column: database unresolved");
        } else {
            int t = resolveTable(db, tableName);
            if (t < 0) {
                Names<DatabaseDefinition.ViewDefinition.ViewColumnMapping> view = resolveView(db, tableName);
                if (view == null) {
                    count("column: table unresolved");
                } else {
                    count(view.get(column) != null ? "column: bound (a view's)" : "column: unbound (a view's)");
                }
            } else {
                bound = columns[t].get(column);
                count(bound != null ? "column: bound" : "column: unbound");
            }
        }
        if (check != null) {
            check.column(dbName, tableName, column, bound);
        }
    }

    void bindOperation(int db, RelationalOperation op) {
        if (op == null) {
            return;
        }
        switch (op) {
            case RelationalOperation.ColumnRef c -> {
                String dbName = c.databaseName() != null ? c.databaseName() : db >= 0 ? fqn[db] : null;
                bindColumn(dbName, c.table(), c.column());
            }
            case RelationalOperation.TargetColumnRef t -> count("column: a join's target column (not bound here)");
            case RelationalOperation.FunctionCall f -> {
                for (RelationalOperation a : f.args()) {
                    bindOperation(db, a);
                }
            }
            case RelationalOperation.Comparison c -> {
                bindOperation(db, c.left());
                bindOperation(db, c.right());
            }
            case RelationalOperation.BooleanOp b -> {
                bindOperation(db, b.left());
                bindOperation(db, b.right());
            }
            case RelationalOperation.IsNull x -> bindOperation(db, x.operand());
            case RelationalOperation.IsNotNull x -> bindOperation(db, x.operand());
            case RelationalOperation.Group g -> bindOperation(db, g.inner());
            case RelationalOperation.ArrayLiteral a -> {
                for (RelationalOperation e : a.elements()) {
                    bindOperation(db, e);
                }
            }
            case RelationalOperation.JoinNavigation j -> {
                bindJoins(j.databaseName() == null ? db : dbId(j.databaseName()), j.chain());
                if (j.terminal() != null) {
                    bindOperation(db, j.terminal());
                }
            }
            default -> count("operation: other (" + op.getClass().getSimpleName() + ")");
        }
    }

    // ------------------------------------------------------------------ the whole bind
    void bindAll(List<PackageableElement> els) {
        declare(els);
        bindClasses();
        buildNatives();
        bindSignatures(els);
        bindStores();
        bindMappings();
    }

    /** Totals for the report. */
    String census() {
        int classes = 0, natives = 0, enums = 0, assocs = 0, dbs = 0, mappings = 0, own = 0, memberEntries = 0;
        for (int i = 0; i < n; i++) {
            switch (kind[i]) {
                case K_CLASS -> {
                    classes++;
                    own += ((ClassDefinition) decl[i]).properties().size();
                    memberEntries += members[i] == null ? 0 : members[i].size;
                }
                case K_NATIVE_CLASS -> natives++;
                case K_ENUM -> enums++;
                case K_ASSOC -> assocs++;
                case K_DB -> dbs++;
                case K_MAPPING -> mappings++;
                default -> {
                }
            }
        }
        int cols = 0;
        for (int t = 0; t < nTables; t++) {
            cols += columns[t].size;
        }
        return "ids " + n + " (classes " + classes + ", catalog classes reached " + natives + ", enumerations " + enums
                + ", associations " + assocs + ", databases " + dbs + ", mappings " + mappings + "; functions not entered by name "
                + functions + "; duplicates " + duplicates + ")\n  own properties " + own + ", member-table entries "
                + memberEntries + " (own + association ends + inherited)\n  tables " + nTables + ", columns " + cols;
    }

}

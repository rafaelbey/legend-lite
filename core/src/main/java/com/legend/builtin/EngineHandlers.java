// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.builtin;

import com.legend.model.Function;
import com.legend.model.FunctionId;
import com.legend.model.NativeFunctionDefinition;
import com.legend.model.PackageableElement;
import com.legend.model.SignatureMangle;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * THE ENGINE SURFACE BY BARE NAME (untangle step 4b): legend-engine resolves a
 * query's function by its bare name against its handler registry first, then
 * through the import group. This is that registry: {@code engine-handlers.tsv},
 * generated from the pinned engine's {@code Handlers.java} and the compiler
 * extensions that add handlers to it (each bare name, its signature ids and the
 * file that registers each), joined here, when the class loads, with the platform's
 * declarations (the catalog's native or the prelude's function of each id), plus
 * the platform's own surface as its declared extension. A bare name the registry
 * holds qualifies to the FQNs the platform declares for the engine's signature
 * ids; a bare name it does not hold is the import group's business, or nobody's.
 */
public final class EngineHandlers {

    private EngineHandlers() {
    }

    /** The source column of Handlers.java's own rows (the generator's {@code EngineHandlersGenerator.CORE}). */
    private static final String CORE = "Handlers";

    /** name → the FQNs the platform declares for the engine's ids under that name. */
    private static final Map<String, List<String>> FQNS;
    /** name → every engine id under that name, declared here or not. */
    private static final Map<String, List<String>> IDS;
    /** Handlers.java's ids the platform declares nowhere — the census of what it does not carry. */
    private static final List<String> UNDECLARED;
    /** The compiler extensions' ids the platform declares nowhere: their own census, beside Handlers.java's. */
    private static final List<String> UNDECLARED_BY_EXTENSIONS;
    /** The platform's surface function ids no declaration carries (EngineHandlersTest holds this empty). */
    private static final List<String> UNMATCHED_SURFACE;
    /** The packages the registry's functions are declared in ({@link #lastNameReadAt}). */
    private static final java.util.Set<String> PACKAGES;
    /** The overloads the platform declares nowhere (both censuses), each with its qualified name and parameters read
     *  off its id, under each way a call may write its function: the registry's bare name, and the qualified name
     *  (what {@link #undeclaredAt} answers, by the name as written: no name is cut to find them). */
    private static final Map<String, List<Undeclared>> UNDECLARED_BY_WRITTEN;

    /** An overload legend-engine registers and the platform declares nowhere: its id, its qualified name, and its
     *  parameters as the id writes them ({@link #parametersOf}). */
    public record Undeclared(String id, String fqn, List<Parameter> parameters) {
    }

    /**
     * A parameter as an id writes it: its type's raw simple name ({@code Integer}, {@code Pair}, a type parameter's
     * letter {@code T}), and its multiplicity's bounds, {@code upper} null where it is unbounded ({@code MANY}), or a
     * multiplicity parameter ({@code m}), which takes any.
     */
    public record Parameter(String type, int lower, @com.legend.base.Nullable Integer upper, boolean anyMultiplicity) {
    }

    static {
        // the platform's declaration of each signature id: the catalog's natives, then the prelude's functions
        Map<String, Function> declared = new LinkedHashMap<>();
        for (NativeFunctionDefinition n : Pure.all()) {
            declared.put(SignatureMangle.mangle(n), n);
        }
        for (PackageableElement el : Prelude.elements()) {
            if (el instanceof Function f) {
                declared.putIfAbsent(SignatureMangle.mangle(f), f);
            }
        }
        Map<String, List<String>> fqns = new LinkedHashMap<>();
        Map<String, List<String>> ids = new LinkedHashMap<>();
        List<String> undeclared = new ArrayList<>();
        List<String> undeclaredByExtensions = new ArrayList<>();
        Map<String, List<Undeclared>> undeclaredByWritten = new LinkedHashMap<>();
        java.util.Set<String> packages = new java.util.LinkedHashSet<>();
        for (String line : read().split("\n")) {
            if (line.strip().isEmpty() || line.startsWith("#") || line.equals("name\tid\tsource")) {
                continue;
            }
            String[] c = line.split("\t", -1);
            if (c.length != 3) {
                throw new IllegalStateException("engine-handlers.tsv: expected 3 columns (name, id, source): " + line);
            }
            Function f = declared.get(c[1]);
            add(ids, fqns, c[0], c[1], f == null ? null : f.qualifiedName());
            String path = f == null ? undeclared(c[0], c[1]).fqn() : f.qualifiedName();
            packages.add(path.substring(0, nameStart(path)));
            if (f == null) {
                (c[2].equals(CORE) ? undeclared : undeclaredByExtensions).add(c[1]);
                Undeclared u = undeclared(c[0], c[1]);
                undeclaredByWritten.computeIfAbsent(c[0], k -> new ArrayList<>()).add(u);
                undeclaredByWritten.computeIfAbsent(u.fqn(), k -> new ArrayList<>()).add(u);
            }
        }
        // the platform's own surface, its declared extension (the engine's
        // getExtraFunctionHandlerDispatchBuilderInfoCollectors hook, mirrored): each surface name and the lite
        // overloads it stands for, by function id (Pure.liteSurfaceFunctions), joined like the engine's rows
        List<String> unmatched = new ArrayList<>();
        for (Map.Entry<String, List<FunctionId>> e : new TreeMap<>(Pure.liteSurfaceFunctions()).entrySet()) {
            for (FunctionId id : e.getValue()) {
                Function f = declared.get(id.qualified());
                if (f == null) {
                    unmatched.add(id.qualified());
                } else {
                    add(ids, fqns, e.getKey(), id.qualified(), f.qualifiedName());
                }
            }
        }
        fqns.replaceAll((k, v) -> List.copyOf(v));
        ids.replaceAll((k, v) -> List.copyOf(v));
        FQNS = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(fqns));
        IDS = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(ids));
        UNDECLARED = List.copyOf(undeclared);
        UNDECLARED_BY_EXTENSIONS = List.copyOf(undeclaredByExtensions);
        UNMATCHED_SURFACE = List.copyOf(unmatched);
        undeclaredByWritten.replaceAll((k, v) -> List.copyOf(v));
        UNDECLARED_BY_WRITTEN = java.util.Collections.unmodifiableMap(undeclaredByWritten);
        PACKAGES = java.util.Collections.unmodifiableSet(packages);
    }

    /** Where {@code path}'s last name starts, past its package's {@code ::}; 0 for a bare name. */
    private static int nameStart(String path) {
        int end = path.lastIndexOf("::");
        return end < 0 ? 0 : end + 2;
    }

    /** The name legend-engine reads {@code path} as, which the platform declares nothing at: its last name, where its
     *  package is one a platform function is registered in, whatever the function; else null. Null too where
     *  legend-engine registers a function at {@code path} itself, which lite does not carry: that is lite's gap, never
     *  another function of the same name. */
    public static @com.legend.base.Nullable String lastNameReadAt(String path) {
        int start = nameStart(path);
        return start > 0 && PACKAGES.contains(path.substring(0, start)) && !UNDECLARED_BY_WRITTEN.containsKey(path)
                ? path.substring(start) : null;
    }

    /** The overload {@code id} the registry holds under {@code name}, which the platform declares nowhere: its
     *  qualified name, the id's text through {@code name} (the registry registers each id under its function's own
     *  name), and its {@link #arityOf arity}. */
    private static Undeclared undeclared(String name, String id) {
        return new Undeclared(id, id.substring(0, tailOf(name, id)), parametersOf(name, id));
    }

    /** Where the signature tail of {@code id}, an overload of the function {@code name}, starts. */
    private static int tailOf(String name, String id) {
        int at = id.lastIndexOf("::" + name + "_");
        if (at < 0) {
            throw new IllegalStateException("engine-handlers.tsv: the id " + id + " is not of a function named "
                    + name);
        }
        return at + 2 + name.length();
    }

    /** The parameters' count of {@code id}, an overload of the function {@code name} ({@link #parametersOf}). */
    static int arityOf(String name, String id) {
        return parametersOf(name, id).size();
    }

    /** The parameters of {@code id}, an overload of the function {@code name}, read off the id's tail by the grammar
     *  legend-pure's {@code FunctionDescriptor} writes it in ({@link SignatureMangle}): one {@code _Type_mult_}
     *  segment per parameter and one for the return, a lone {@code _} before the return's where there is no
     *  parameter. A type is its raw simple name, which may itself start with {@code _} ({@code _Window},
     *  {@code _Range}); a multiplicity is {@code 1}, {@code MANY}, a range {@code $lo_hi$} or a multiplicity
     *  parameter's name. An id off that grammar is refused, never guessed (EngineHandlersTest reads every row). */
    static List<Parameter> parametersOf(String name, String id) {
        int tail = tailOf(name, id);
        // no parameter and a return type named _X: the lone '_' and the return's segment "__X_m_" make three
        int i = id.startsWith("___", tail) ? tail + 1 : tail;
        List<Parameter> segments = new ArrayList<>();
        while (i < id.length()) {
            int typeEnd = id.charAt(i) != '_' || i + 1 >= id.length() ? -1
                    : id.indexOf('_', id.charAt(i + 1) == '_' ? i + 2 : i + 1);
            int mult = typeEnd + 1;
            int multEnd = typeEnd < 0 || mult >= id.length() ? -1
                    : id.charAt(mult) == '$' ? id.indexOf('$', mult + 1) + 1 : id.indexOf('_', mult);
            if (multEnd <= mult || multEnd >= id.length() || id.charAt(multEnd) != '_') {
                throw new IllegalStateException("engine-handlers.tsv: the id " + id
                        + " is off legend-pure's FunctionDescriptor grammar at " + i);
            }
            segments.add(parameter(id, id.substring(i + 1, typeEnd), id.substring(mult, multEnd)));
            i = multEnd + 1;
        }
        if (segments.isEmpty()) {
            throw new IllegalStateException("engine-handlers.tsv: the id " + id + " spells no return type");
        }
        // with no parameter, the lone '_' and the return's '_' read as one segment of a type named _Ret: one segment
        return List.copyOf(segments.subList(0, segments.size() - 1));
    }

    /** One {@code _Type_mult_} segment of {@code id}: its type, its multiplicity ({@code 1}, {@code MANY}, a range
     *  {@code $lo_hi$} whose bound may be {@code MANY}, or a multiplicity parameter's name). */
    private static Parameter parameter(String id, String type, String multiplicity) {
        if (multiplicity.equals("1")) {
            return new Parameter(type, 1, 1, false);
        }
        if (multiplicity.equals("MANY")) {
            return new Parameter(type, 0, null, false);
        }
        if (multiplicity.startsWith("$") && multiplicity.endsWith("$")) {
            String[] bounds = multiplicity.substring(1, multiplicity.length() - 1).split("_", -1);
            if (bounds.length != 2 || !bounds[0].chars().allMatch(Character::isDigit) || bounds[0].isEmpty()) {
                throw new IllegalStateException("engine-handlers.tsv: the id " + id + " writes the multiplicity "
                        + multiplicity);
            }
            Integer upper = bounds[1].equals("MANY") ? null : Integer.valueOf(bounds[1]);
            return new Parameter(type, Integer.parseInt(bounds[0]), upper, false);
        }
        if (!multiplicity.isEmpty() && multiplicity.chars().allMatch(Character::isLetter)) {
            return new Parameter(type, 0, null, true);
        }
        throw new IllegalStateException("engine-handlers.tsv: the id " + id + " writes the multiplicity "
                + multiplicity);
    }

    /** legend-engine's overloads of the function a call names, {@code written} (a bare name, or qualified as the
     *  call writes it), at {@code arity} arguments, which the platform declares nowhere. A call to one of them that its
     *  arguments fit is one lite cannot type because it does not carry the function yet: lite's gap, never the model's
     *  error (the ruling {@code docs/decisions/check-what-is-asked.md}: lite's own gaps fail no compile, and the first
     *  query that reaches one is refused); the compiler matches the arguments ({@code UpstreamOverloads}). Empty: no
     *  such overload. */
    public static List<Undeclared> undeclaredAt(String written, int arity) {
        List<Undeclared> out = new ArrayList<>();
        for (Undeclared u : UNDECLARED_BY_WRITTEN.getOrDefault(written, List.of())) {
            if (u.parameters().size() == arity) {
                out.add(u);
            }
        }
        return out;
    }

    private static void add(Map<String, List<String>> ids, Map<String, List<String>> fqns, String name, String id,
            @com.legend.base.Nullable String fqn) {
        ids.computeIfAbsent(name, k -> new ArrayList<>()).add(id);
        if (fqn != null) {
            List<String> at = fqns.computeIfAbsent(name, k -> new ArrayList<>());
            if (!at.contains(fqn)) {
                at.add(fqn);
            }
        }
    }

    /** The platform's surface function ids ({@link Pure#liteSurfaceFunctions}) no declaration carries: a broken
     *  surface entry. */
    public static List<String> unmatchedSurface() {
        return UNMATCHED_SURFACE;
    }

    /** Handlers.java's signature ids the platform declares nowhere (shrink-only, pinned). */
    public static List<String> undeclaredIds() {
        return UNDECLARED;
    }

    /** The compiler extensions' signature ids the platform declares nowhere (shrink-only, pinned). */
    public static List<String> undeclaredExtensionIds() {
        return UNDECLARED_BY_EXTENSIONS;
    }

    private static String read() {
        try (InputStream in = EngineHandlers.class.getResourceAsStream("/com/legend/builtin/engine-handlers.tsv")) {
            if (in == null) {
                throw new IllegalStateException("engine-handlers.tsv missing from the classpath");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("engine-handlers.tsv unreadable", e);
        }
    }

    /** The FQNs a bare {@code name} denotes on the engine surface (empty: not a handler name). */
    public static List<String> fqnsOf(String name) {
        return FQNS.getOrDefault(name, List.of());
    }

    /** The engine's signature ids under a bare {@code name}, declared here or not. */
    public static List<String> idsOf(String name) {
        return IDS.getOrDefault(name, List.of());
    }

    /** Every bare name the engine registers a handler for. */
    public static Set<String> names() {
        return IDS.keySet();
    }
}

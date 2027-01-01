// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.Property;
import com.legend.compiler.element.TypedClass;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.model.AssociationDefinition;
import com.legend.model.ClassDefinition;
import com.legend.model.EnumDefinition;
import com.legend.model.StereotypeApplication;
import com.legend.model.TaggedValue;
import com.legend.protocol.spec.ValueSpecification;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A model's classes and enumerations as the generator writes them: each type's Java name, its supertypes, and its
 * properties with their Java types. Reads types and names, never data. What it cannot write is a refusal that names
 * the class and the property, and any refusal stops the run.
 */
final class JavaModel {

    static final String ANY = com.legend.compiler.element.type.PlatformTypes.ANY;

    /** A property as a class holds it: a stored property, or the end of an association that leads from the class. */
    record Prop(String owner, String pureName, String javaName, String elementType, @Nullable String primitive,
            int lower, @Nullable Integer upper, @Nullable String association, boolean backEnd, boolean key,
            @Nullable ValueSpecification defaultValue, List<String> doc, boolean deprecated, String pureType,
            boolean modelType) {

        boolean many() {
            return upper == null || upper != 1;
        }

        boolean required() {
            return !many() && lower >= 1;
        }

        boolean nullable() {
            return !many() && lower == 0;
        }

        Prop named(String name) {
            return new Prop(owner, pureName, name, elementType, primitive, lower, upper, association, backEnd, key,
                    defaultValue, doc, deprecated, pureType, modelType);
        }

        String multiplicity() {
            return upper == null ? lower == 0 ? "[*]" : "[" + lower + "..*]"
                    : lower == upper ? "[" + lower + "]" : "[" + lower + ".." + upper + "]";
        }
    }

    /** An enumeration's value: the model's name and the Java constant's. */
    record Constant(String pureName, String javaName, List<String> doc, boolean deprecated) {
    }

    /** A class or an enumeration of the model. {@code notes}: what the model says of it that is not written. */
    record Shape(String path, boolean enumeration, String javaPackage, String javaName, List<String> supers,
            List<Prop> own, boolean isAbstract, List<String> doc, List<String> notes, boolean deprecated,
            List<Constant> constants) {

        String javaType() {
            return javaPackage + "." + javaName;
        }
    }

    private final JavaClassOptions options;
    private final Map<String, Shape> shapes = new TreeMap<>();
    private final Map<String, List<String>> subs = new HashMap<>();
    private final Map<String, List<Prop>> all = new HashMap<>();
    private final Map<String, List<Prop>> declared = new HashMap<>();
    private final Map<String, List<String>> families = new HashMap<>();
    private final Set<String> refusals = new TreeSet<>();

    private JavaModel(JavaClassOptions options) {
        this.options = options;
    }

    static JavaModel read(ModelContext ctx, JavaClassOptions options) {
        JavaModel model = new JavaModel(options);
        new Reader(ctx, options, model).read();
        for (Shape shape : model.shapes.values()) {
            for (String parent : shape.supers()) {
                model.subs.computeIfAbsent(parent, p -> new ArrayList<>()).add(shape.path());
            }
        }
        for (Shape shape : model.shapes.values()) {
            if (!shape.enumeration()) {
                model.all(shape.path());
            }
        }
        model.refuseSharedNames();
        model.refuseSharedConstructors();
        return model;
    }

    /** A bean whose one property is of its own type: the constructor that takes every property and the one that
     *  copies another would be the same constructor, and Java has one of a signature. */
    private void refuseSharedConstructors() {
        if (!options.is(Knob.STYLE, "bean") || !options.on(Knob.ALL_ARGS) || !options.on(Knob.COPY_CONSTRUCTOR)) {
            return;
        }
        for (Shape shape : shapes.values()) {
            if (shape.enumeration() || split(shape.path())) {
                continue;
            }
            List<Prop> props = all(shape.path());
            if (props.size() == 1 && !props.get(0).many() && props.get(0).elementType().equals(shape.javaType())) {
                refusals.add(shape.path() + ": its one property is of its own type, so the constructor that takes"
                        + " every property and the one that copies another would be one constructor (turn off"
                        + " all-args-constructor or copy-constructor, or exclude the class)");
            }
        }
    }

    /** The classes joined to {@code path} by supertypes, above, below and beside it, itself among them, in the
     *  order of their paths. A name the writer makes up for a property is chosen for all of them at once. */
    List<String> family(String path) {
        List<String> known = families.get(path);
        if (known != null) {
            return known;
        }
        Set<String> family = new TreeSet<>();
        grow(path, family);
        List<String> ordered = List.copyOf(family);
        ordered.forEach(each -> families.put(each, ordered));
        return ordered;
    }

    private void grow(String path, Set<String> family) {
        Shape shape = shapes.get(path);
        if (shape != null && !shape.enumeration() && family.add(path)) {
            shape.supers().forEach(up -> grow(up, family));
            subs(path).forEach(down -> grow(down, family));
        }
    }

    /** The name of the class's implementation, where it is written as an interface and one. */
    String implementation(Shape shape) {
        return shape.javaName() + options.get(Knob.IMPL_SUFFIX);
    }

    /** Every file written has a name of its own, on a disk that tells names apart by case or not; and no type is
     *  named as a package is, which Java refuses. */
    private void refuseSharedNames() {
        // every Java type written, an implementation as much as the class it implements: the one list both checks
        // read, since a name is shared with whatever is written, whichever way it came to be
        Map<String, String> files = new HashMap<>();
        Map<String, String> types = new HashMap<>();
        for (Shape shape : shapes.values()) {
            List<String> written = new ArrayList<>(List.of(shape.javaType()));
            if (!shape.enumeration() && split(shape.path()) && !shape.isAbstract()) {
                written.add(shape.javaPackage() + "." + implementation(shape));
            }
            for (String type : written) {
                String other = files.put(type.toLowerCase(java.util.Locale.ROOT), shape.path());
                if (other != null) {
                    refusals.add(shape.path() + ": its Java type " + type + " is also written for " + other
                            + " (rename one with class-prefix, class-suffix, impl-suffix or a package of its own)");
                }
                types.putIfAbsent(type, shape.path());
            }
        }
        // a type and a package of one name: Java tells the two apart by case, as a file and a folder are
        Set<String> told = new HashSet<>();
        for (Shape shape : shapes.values()) {
            String inside = shape.javaPackage();
            for (int dot = inside.length(); dot > 0; dot = inside.lastIndexOf('.', dot - 1)) {
                String named = inside.substring(0, dot);
                String type = types.get(named);
                if (type != null && told.add(named)) {
                    refusals.add(type + ": its Java type " + named + " is named as the Java package that holds "
                            + shape.path() + " (a type and a package cannot share a name: give one a package of its"
                            + " own, or the implementations another impl-suffix)");
                }
            }
        }
    }

    Map<String, Shape> shapes() {
        return shapes;
    }

    Set<String> refusals() {
        return refusals;
    }

    Shape shape(String path) {
        return java.util.Objects.requireNonNull(shapes.get(path), path);
    }

    /** The classes that name {@code path} a supertype, in the model's order of paths. */
    List<String> subs(String path) {
        return subs.getOrDefault(path, List.of());
    }

    /** Whether the class is written as an interface and an implementation. */
    boolean split(String path) {
        if (options.is(Knob.INHERITANCE, "interfaces")) {
            return true;
        }
        return options.is(Knob.STYLE, "record") && (!shape(path).supers().isEmpty() || !subs(path).isEmpty());
    }

    /** The class {@code path}'s Java class extends; null where it extends none. */
    @Nullable String javaSuper(String path) {
        return split(path) || shape(path).supers().isEmpty() ? null : shape(path).supers().get(0);
    }

    /** The classes whose Java type extends {@code path}'s. */
    List<String> javaSubs(String path) {
        return split(path) ? subs(path)
                : subs(path).stream().filter(sub -> path.equals(javaSuper(sub))).toList();
    }

    /** Every property of the class, its supertypes' first. */
    List<Prop> all(String path) {
        List<Prop> known = all.get(path);
        if (known != null) {
            return known;
        }
        Shape shape = shape(path);
        String parent = javaSuper(path);
        List<Prop> inherited = parent == null ? List.of() : all(parent);
        List<Prop> mine = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        inherited.forEach(p -> seen.add(p.owner() + "." + p.pureName()));
        for (String other : shape.supers()) {
            if (!other.equals(parent)) {
                for (Prop p : all(other)) {
                    if (seen.add(p.owner() + "." + p.pureName())) {
                        mine.add(p);
                    }
                }
            }
        }
        mine.addAll(shape.own());
        // a stored property hides an association's end of its name, as it does in the model
        Set<String> storedNames = new LinkedHashSet<>();
        inherited.stream().filter(p -> p.association() == null).forEach(p -> storedNames.add(p.pureName()));
        mine.stream().filter(p -> p.association() == null).forEach(p -> storedNames.add(p.pureName()));
        if (split(path)) {
            // an interface is also each of its supertypes, whose end's getter it inherits and cannot hide
            mine.stream().filter(p -> p.association() != null && storedNames.contains(p.pureName())
                    && !p.owner().equals(path)).forEach(p -> refusals.add(path + "." + p.pureName()
                            + ": a property of that name hides the end of the association " + p.association()
                            + " that " + p.owner() + " holds, and as an interface " + path + " is also a "
                            + p.owner() + ", whose getter it cannot change (rename the property, exclude the class,"
                            + " or set associations=false)"));
        }
        mine.removeIf(p -> p.association() != null && storedNames.contains(p.pureName()));
        List<Prop> named = named(path, inherited, mine);
        List<Prop> out = new ArrayList<>(inherited);
        out.addAll(named);
        declared.put(path, named);
        all.put(path, out);
        return out;
    }

    /** The properties the class's own Java type holds fields for: all of them but those its Java superclass holds. */
    List<Prop> declared(String path) {
        all(path);
        return java.util.Objects.requireNonNull(declared.get(path));
    }

    /** {@code mine} with each Java name one no property before it has, or the class refused. */
    private List<Prop> named(String path, List<Prop> inherited, List<Prop> mine) {
        Set<String> taken = new LinkedHashSet<>();
        inherited.forEach(p -> taken.add(Names.capitalized(p.javaName())));
        List<Prop> out = new ArrayList<>();
        for (Prop p : mine) {
            String name = p.javaName();
            if (!taken.add(Names.capitalized(name))) {
                if (options.is(Knob.NAME_CLASH, "refuse") || split(path)) {
                    refusals.add(path + "." + p.pureName() + ": its Java name '" + name + "' is another property's"
                            + " (set name-clash=suffix, or exclude the class)");
                }
                while (!taken.add(Names.capitalized(name))) {
                    name += "_";
                }
            }
            out.add(name.equals(p.javaName()) ? p : p.named(name));
        }
        return out;
    }

    /** The reading of one model: its classes, enumerations and associations into {@link Shape}s. */
    private static final class Reader {
        /** The dates a temporal class is read as of, by its stereotype. */
        private static final String TEMPORAL = "temporal";

        private static final Map<String, List<String>> TEMPORAL_DATES = Map.of(
                "businesstemporal", List.of("businessDate"), "processingtemporal", List.of("processingDate"),
                "bitemporal", List.of("processingDate", "businessDate"));

        /** Names a field cannot take: the serialization's own, and the root of the packages the source names in full. */
        private static final Set<String> KEPT_NAMES = Set.of("serialVersionUID", "java");

        private static final Set<String> OBJECT_METHODS = Set.of("hashCode", "toString", "getClass", "clone",
                "finalize", "notify", "notifyAll", "wait", "equals", "builder", "toBuilder");

        private final ModelContext ctx;
        private final ModelBuilder index;
        private final JavaClassOptions options;
        private final JavaModel model;
        private final Map<String, String> javaTypes = new HashMap<>();
        private final Set<String> classes = new TreeSet<>();
        private final Set<String> enums = new TreeSet<>();

        Reader(ModelContext ctx, JavaClassOptions options, JavaModel model) {
            this.ctx = ctx;
            this.index = ctx.index().orElseThrow(() -> new IllegalArgumentException(
                    "Java classes are written from a model compiled from its text"));
            this.options = options;
            this.model = model;
        }

        void read() {
            select();
            for (String path : classes) {
                javaTypes.put(path, javaPackage(path) + "." + javaName(path));
            }
            for (String path : enums) {
                javaTypes.put(path, javaPackage(path) + "." + javaName(path));
            }
            Map<String, List<String>> unwritten = new HashMap<>();
            Map<String, List<Prop>> ends = associationEnds(unwritten);
            for (String path : classes) {
                model.shapes.put(path, classShape(path, ends.getOrDefault(path, List.of()),
                        unwritten.getOrDefault(path, List.of())));
            }
            for (String path : enums) {
                model.shapes.put(path, enumShape(path));
            }
        }

        /** The classes and enumerations to write: the model's own, less the excluded and those given a Java type;
         *  with {@code only}, those it names and every type they name. */
        private void select() {
            // the platform's own elements are in every model: they are no part of the one being written
            Set<String> platform = new java.util.HashSet<>(com.legend.compiler.NameResolver.platformFqns());
            platform.addAll(com.legend.builtin.SystemMetamodel.elementFqns());
            platform.addAll(com.legend.builtin.Prelude.elementFqns());
            List<String> excluded = listed(Knob.EXCLUDE);
            for (String path : new TreeSet<>(ctx.elementFqns())) {
                if (platform.contains(path) || matches(path, excluded) || options.types().containsKey(path)) {
                    continue;
                }
                if (ctx.findClassDefinition(path).isPresent()) {
                    classes.add(path);
                } else if (index.findEnum(path).isPresent()) {
                    enums.add(path);
                }
            }
            List<String> only = listed(Knob.ONLY);
            if (only.isEmpty()) {
                return;
            }
            Set<String> kept = new TreeSet<>();
            List<String> work = new ArrayList<>();
            for (String path : classes) {
                if (matches(path, only)) {
                    work.add(path);
                }
            }
            for (String path : enums) {
                if (matches(path, only)) {
                    kept.add(path);
                }
            }
            if (work.isEmpty() && kept.isEmpty()) {
                throw new IllegalArgumentException("only=" + options.get(Knob.ONLY) + " names no class of the model");
            }
            while (!work.isEmpty()) {
                String path = work.remove(work.size() - 1);
                if (!kept.add(path)) {
                    continue;
                }
                TypedClass typed = ctx.findClass(path).orElseThrow();
                work.addAll(typed.superClassFqns().stream().filter(classes::contains).toList());
                for (Property p : typed.properties()) {
                    if (p instanceof Property.Stored s && s.type() instanceof Type.ClassType c
                            && classes.contains(c.fqn())) {
                        work.add(c.fqn());
                    } else if (p instanceof Property.Stored s && s.type() instanceof Type.EnumType e
                            && enums.contains(e.fqn())) {
                        kept.add(e.fqn());
                    }
                }
            }
            classes.retainAll(kept);
            enums.retainAll(kept);
        }

        private List<String> listed(Knob knob) {
            List<String> out = new ArrayList<>();
            for (String entry : options.get(knob).split(",")) {
                if (!entry.strip().isEmpty()) {
                    out.add(entry.trim());
                }
            }
            return out;
        }

        private static boolean matches(String path, List<String> entries) {
            for (String entry : entries) {
                if (path.equals(entry) || path.startsWith(entry + "::")) {
                    return true;
                }
            }
            return false;
        }

        private String javaPackage(String path) {
            String pure = Names.packageOf(path);
            String mapped = null;
            String rest = pure;
            for (Map.Entry<String, String> e : options.packages().entrySet()) {
                String key = e.getKey();
                if ((pure.equals(key) || pure.startsWith(key + "::")) && (mapped == null || key.length() > 0)) {
                    String tail = pure.equals(key) ? "" : pure.substring(key.length() + 2);
                    if (mapped == null || tail.length() < rest.length()) {
                        mapped = e.getValue();
                        rest = tail;
                    }
                }
            }
            List<String> segments = new ArrayList<>();
            if (mapped != null) {
                segments.add(mapped);
            } else if (!options.get(Knob.PACKAGE_PREFIX).isEmpty()) {
                segments.add(options.get(Knob.PACKAGE_PREFIX));
            }
            for (String segment : Names.segments(rest)) {
                if (!segment.isEmpty()) {
                    segments.add(Names.identifier(segment));
                }
            }
            if (segments.isEmpty()) {
                model.refusals.add(path + ": it is in the model's root package, and a Java class needs a package (set"
                        + " package-prefix)");
                return "root";
            }
            return String.join(".", segments);
        }

        private String javaName(String path) {
            return options.get(Knob.CLASS_PREFIX) + Names.identifier(Names.simple(path))
                    + options.get(Knob.CLASS_SUFFIX);
        }

        private Shape classShape(String path, List<Prop> ends, List<String> unwrittenEnds) {
            ClassDefinition written = ctx.findClassDefinition(path).orElseThrow();
            TypedClass typed = ctx.findClass(path).orElseThrow();
            if (!typed.typeParameters().isEmpty() || !typed.multiplicityParameters().isEmpty()) {
                model.refusals.add(path + ": a class with type parameters is not written");
            }
            List<String> supers = new ArrayList<>();
            for (String parent : typed.superClassFqns()) {
                if (classes.contains(parent)) {
                    supers.add(parent);
                } else if (!parent.equals(ANY)) {
                    model.refusals.add(path + ": its supertype " + parent + " is not written");
                }
            }
            if (supers.size() > 1 && options.is(Knob.SEVERAL_SUPERTYPES, "refuse")
                    && options.is(Knob.INHERITANCE, "classes") && !options.is(Knob.STYLE, "record")) {
                model.refusals.add(path + ": it has " + supers.size() + " supertypes (several-supertypes=refuse)");
            }
            Map<String, Property.Stored> stored = new LinkedHashMap<>();
            List<String> notes = new ArrayList<>();
            for (Property p : typed.properties()) {
                if (p instanceof Property.Stored s) {
                    stored.put(s.name(), s);
                } else if (p instanceof Property.Derived d && !d.name().contains("$")) {
                    notes.add("Derived property " + d.name() + "(" + String.join(", ", d.parameters().stream()
                            .map(x -> x.name()).toList()) + "): " + d.type().typeName() + text(d.multiplicity())
                            + " is computed by the model and is not written here.");
                }
            }
            List<Prop> own = new ArrayList<>();
            for (ClassDefinition.PropertyDefinition p : written.properties()) {
                Property.Stored s = stored.get(p.name());
                if (s == null) {
                    model.refusals.add(path + "." + p.name() + ": the compiled class has no such property");
                    continue;
                }
                Prop prop = prop(path, s, docOf(p.taggedValues()), deprecated(p.stereotypes()));
                if (prop != null) {
                    own.add(prop);
                }
            }
            if (options.is(Knob.MILESTONING, "fields")) {
                own.addAll(milestoningDates(path, own));
            }
            own.addAll(ends);
            notes.addAll(unwrittenEnds);
            written.constraints().forEach(c -> notes.add("Constraint " + (c.name().isEmpty() ? "(unnamed)" : c.name())
                    + " is checked by the model and is not written here."));
            for (StereotypeApplication s : written.stereotypes()) {
                notes.add("Stereotype " + Names.simple(s.profileName()) + "." + s.stereotypeName() + ".");
            }
            for (TaggedValue t : written.taggedValues()) {
                if (!isDoc(t)) {
                    notes.add("Tagged value " + Names.simple(t.profileName()) + "." + t.tagName() + ": " + t.value());
                }
            }
            boolean isAbstract = written.stereotypes().stream().anyMatch(s ->
                    Names.simple(s.profileName()).equals("typemodifiers") && s.stereotypeName().equals("abstract"));
            return new Shape(path, false, javaPackage(path), javaName(path), supers, own, isAbstract,
                    docOf(written.taggedValues()), notes, deprecated(written.stereotypes()), List.of());
        }

        /** The dates {@code path}'s temporal stereotypes name. */
        private List<String> temporalDates(String path) {
            List<String> names = new ArrayList<>();
            for (StereotypeApplication s : ctx.findClassDefinition(path).map(ClassDefinition::stereotypes)
                    .orElse(List.of())) {
                if (Names.simple(s.profileName()).equals("temporal")) {
                    names.addAll(TEMPORAL_DATES.getOrDefault(s.stereotypeName(), List.of()));
                }
            }
            return names;
        }

        /** The dates the classes above {@code path} hold already. */
        private void datesAbove(String path, Set<String> held, Set<String> seen) {
            for (String parent : ctx.findClass(path).map(TypedClass::superClassFqns).orElse(List.of())) {
                if (seen.add(parent)) {
                    held.addAll(temporalDates(parent));
                    datesAbove(parent, held, seen);
                }
            }
        }

        private List<Prop> milestoningDates(String path, List<Prop> own) {
            List<String> names = temporalDates(path);
            Set<String> above = new LinkedHashSet<>();
            datesAbove(path, above, new LinkedHashSet<>());
            names.removeAll(above);
            List<Prop> out = new ArrayList<>();
            String[] date = javaType(Type.Primitive.DATE);
            for (String name : names) {
                if (date != null && own.stream().noneMatch(p -> p.pureName().equals(name))) {
                    // the date is the stereotype's, not the class's: two supertypes that bring it bring one property
                    out.add(new Prop(TEMPORAL, name, name, date[0], null, 0, 1, null, false, false, null,
                            List.of("The date the instance is read as of."), false, "Date", false));
                }
            }
            return out;
        }

        private @Nullable Prop prop(String path, Property.Stored s, List<String> doc, boolean deprecated) {
            String[] java = javaType(s.type());
            if (java == null) {
                model.refusals.add(path + "." + s.name() + ": its type " + s.type().typeName() + " has no Java type"
                        + " here (give it one with type." + s.type().typeName() + ", or exclude the class)");
                return null;
            }
            if (!(s.multiplicity() instanceof Multiplicity.Bounded bounds)) {
                model.refusals.add(path + "." + s.name() + ": its multiplicity is a parameter");
                return null;
            }
            boolean ofModel = s.type() instanceof Type.ClassType c && classes.contains(c.fqn());
            return new Prop(path, s.name(), fieldName(s.name()), java[0], java[1], bounds.lower(), bounds.upper(),
                    null, false, s.equalityKey(), options.on(Knob.DEFAULTS) ? s.defaultValue() : null, doc,
                    deprecated, s.type().typeName(), ofModel);
        }

        private String fieldName(String name) {
            String java = Names.identifier(name);
            boolean asMethod = options.is(Knob.ACCESSORS, "fluent") || options.is(Knob.STYLE, "record");
            return KEPT_NAMES.contains(java) || asMethod && OBJECT_METHODS.contains(java) ? java + "_" : java;
        }

        /** Each association's two ends, by the class each leads from; none where associations are not written. An
         *  end that leads to a class not written is not written either, and {@code unwritten} says so of the class
         *  it leads from. */
        private Map<String, List<Prop>> associationEnds(Map<String, List<String>> unwritten) {
            Map<String, List<Prop>> out = new HashMap<>();
            if (options.is(Knob.ASSOCIATIONS, "false")
                    || options.is(Knob.ASSOCIATIONS, "auto") && !options.is(Knob.STYLE, "bean")) {
                return out;
            }
            for (String path : new TreeSet<>(ctx.elementFqns())) {
                AssociationDefinition a = ctx.findAssociation(path).orElse(null);
                if (a == null || !a.property1().isConcrete() || !a.property2().isConcrete()) {
                    continue;
                }
                String first = a.property1().targetClassFqn();
                String second = a.property2().targetClassFqn();
                boolean secondIsBack = a.property1().isToOne() == a.property2().isToOne() || a.property2().isToOne();
                if (classes.contains(second)) {
                    endOf(second, path, a.property1(), first, !secondIsBack, out, unwritten);
                }
                if (classes.contains(first)) {
                    endOf(first, path, a.property2(), second, secondIsBack, out, unwritten);
                }
            }
            return out;
        }

        private void endOf(String holder, String association, AssociationDefinition.AssociationEndDefinition end,
                String target, boolean back, Map<String, List<Prop>> ends, Map<String, List<String>> unwritten) {
            String java = javaTypes.getOrDefault(target, options.types().get(target));
            if (java == null) {
                unwritten.computeIfAbsent(holder, c -> new ArrayList<>()).add("The association " + association
                        + "'s end " + end.propertyName() + " leads to " + target + ", which is not written, so it is"
                        + " not written here.");
                return;
            }
            com.legend.protocol.Multiplicity.Concrete m = (com.legend.protocol.Multiplicity.Concrete) end.multiplicity();
            ends.computeIfAbsent(holder, c -> new ArrayList<>()).add(new Prop(holder, end.propertyName(),
                    fieldName(end.propertyName()), java, null, m.lowerBound(), m.upperBound(), association, back,
                    false, null, docOf(end.taggedValues()), deprecated(end.stereotypes()), target,
                    classes.contains(target)));
        }

        private Shape enumShape(String path) {
            EnumDefinition written = index.findEnum(path).orElseThrow();
            Map<String, EnumDefinition.ValueAnnotations> annotated = new HashMap<>();
            written.valueAnnotations().forEach(v -> annotated.put(v.value(), v));
            List<Constant> constants = new ArrayList<>();
            Set<String> taken = new LinkedHashSet<>();
            for (String value : written.values()) {
                String name = options.is(Knob.ENUM_CONSTANTS, "upperSnake") ? Names.upperSnake(value)
                        : Names.identifier(value);
                if (!taken.add(name)) {
                    if (options.is(Knob.NAME_CLASH, "refuse")) {
                        model.refusals.add(path + "." + value + ": its Java name '" + name + "' is another value's (set"
                                + " name-clash=suffix)");
                    }
                    while (!taken.add(name)) {
                        name += "_";
                    }
                }
                EnumDefinition.ValueAnnotations a = annotated.get(value);
                constants.add(new Constant(value, name, a == null ? List.of() : docOf(a.taggedValues()),
                        a != null && deprecated(a.stereotypes())));
            }
            return new Shape(path, true, javaPackage(path), javaName(path), List.of(), List.of(), false,
                    docOf(written.taggedValues()), List.of(), deprecated(written.stereotypes()), constants);
        }

        /** The Java type of {@code type}, and its primitive where it has one; null where it has none. */
        private String @Nullable [] javaType(Type type) {
            String given = options.types().get(type instanceof Type.Primitive p ? Names.simple(p.qualifiedName())
                    : type.typeName());
            if (given != null) {
                return new String[] {given, null};
            }
            if (type instanceof Type.Primitive p) {
                return primitive(p);
            }
            if (type instanceof Type.PrecisionDecimal) {
                return primitive(Type.Primitive.DECIMAL);
            }
            if (type instanceof Type.ClassType c) {
                String java = javaTypes.get(c.fqn());
                return java != null ? new String[] {java, null}
                        : com.legend.compiler.element.type.PlatformTypes.isAny(c)
                                ? new String[] {"java.lang.Object", null} : null;
            }
            if (type instanceof Type.EnumType e) {
                String java = javaTypes.get(e.fqn());
                return java == null ? null : new String[] {java, null};
            }
            return null;
        }

        private String @Nullable [] primitive(Type.Primitive p) {
            return switch (p) {
                case STRING -> new String[] {"java.lang.String", null};
                case BOOLEAN -> new String[] {"java.lang.Boolean", "boolean"};
                case BYTE -> new String[] {"java.lang.Byte", "byte"};
                case INTEGER -> options.is(Knob.INTEGER, "Integer") ? new String[] {"java.lang.Integer", "int"}
                        : options.is(Knob.INTEGER, "BigInteger") ? new String[] {"java.math.BigInteger", null}
                        : new String[] {"java.lang.Long", "long"};
                case FLOAT -> options.is(Knob.FLOAT, "Float") ? new String[] {"java.lang.Float", "float"}
                        : options.is(Knob.FLOAT, "BigDecimal") ? new String[] {"java.math.BigDecimal", null}
                        : new String[] {"java.lang.Double", "double"};
                case DECIMAL -> options.is(Knob.DECIMAL, "Double") ? new String[] {"java.lang.Double", "double"}
                        : new String[] {"java.math.BigDecimal", null};
                case NUMBER -> new String[] {options.is(Knob.NUMBER, "BigDecimal") ? "java.math.BigDecimal"
                        : "java.lang.Number", null};
                case DATE -> new String[] {options.is(Knob.DATE, "Temporal") ? "java.time.temporal.Temporal"
                        : "java.time." + options.get(Knob.DATE), null};
                case STRICT_DATE -> new String[] {"java.time.LocalDate", null};
                case DATE_TIME -> new String[] {"java.time." + options.get(Knob.DATE_TIME), null};
                case STRICT_TIME -> new String[] {"java.time.LocalTime", null};
                case LATEST_DATE -> null;
            };
        }

        private static String text(Multiplicity m) {
            return m instanceof Multiplicity.Bounded b ? b.text() : "[" + m + "]";
        }

        private static boolean isDoc(TaggedValue t) {
            return Names.simple(t.profileName()).equals("doc") && t.tagName().equals("doc");
        }

        private static List<String> docOf(List<TaggedValue> tagged) {
            List<String> out = new ArrayList<>();
            for (TaggedValue t : tagged) {
                if (isDoc(t)) {
                    out.addAll(List.of(t.value().split("\\R")));
                }
            }
            return out;
        }

        private static boolean deprecated(List<StereotypeApplication> stereotypes) {
            return stereotypes.stream().anyMatch(s -> Names.simple(s.profileName()).equals("doc")
                    && s.stereotypeName().equals("deprecated"));
        }
    }
}

// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.model.ClassDefinition;
import com.legend.model.PropertyMapping;
import com.legend.protocol.TypeExpression;

import java.util.List;
import java.util.Objects;

/**
 * What a class declares of the property each of a run of mapping lines names: found once, where the lines' names
 * are first checked, and read by every later step. For each line, the property's declared type (a stored property's,
 * or an association end's), null where the class declares no property of the name; what a property of that type
 * holds; the stored property of the name, null where there is none; and, for a line that holds lines, what their
 * class declares of them ({@link #block}).
 */
final class Declared {
    private final ClassDefinition owner;
    private final List<PropertyMapping> lines;
    private final com.legend.protocol.@Nullable TypeExpression[] types;
    private final Held[] held;
    private final ClassDefinition.@Nullable PropertyDefinition[] stored;
    private final com.legend.normalizer.@Nullable Declared[] blocks;
    private static final com.legend.normalizer.@Nullable Declared[] NO_BLOCKS = new Declared[0];

    private Declared(ClassDefinition owner, List<PropertyMapping> lines,
            com.legend.protocol.@Nullable TypeExpression[] types, Held[] held,
            ClassDefinition.@Nullable PropertyDefinition[] stored,
            com.legend.normalizer.@Nullable Declared[] blocks) {
        this.owner = owner;
        this.lines = lines;
        this.types = types;
        this.held = held;
        this.stored = stored;
        this.blocks = blocks;
    }

    /** {@code lines} of a set or a block of {@code owner}, none resolved yet ({@link #resolve}). */
    Declared(ClassDefinition owner, List<PropertyMapping> lines) {
        this(owner, lines, new TypeExpression[lines.size()], new Held[lines.size()],
                new ClassDefinition.PropertyDefinition[lines.size()], blocks(lines));
    }

    /** Where the blocks of {@code lines} are kept: a place for each line, or none where no line holds lines. */
    private static com.legend.normalizer.@Nullable Declared[] blocks(List<PropertyMapping> lines) {
        for (PropertyMapping line : lines) {
            if (line instanceof PropertyMapping.Embedded || line instanceof PropertyMapping.OtherwiseEmbedded
                    || line instanceof PropertyMapping.LocalProperty) {
                return new Declared[lines.size()];
            }
        }
        return NO_BLOCKS;
    }

    /** Every line of {@code lines} resolved against {@code owner}. */
    static Declared of(ClassDefinition owner, List<PropertyMapping> lines, ModelBuilder model) {
        Declared declared = new Declared(owner, lines);
        int at = 0;
        for (PropertyMapping line : lines) {
            declared.resolve(at++, line, model);
        }
        return declared;
    }

    /**
     * What {@code owner} declares of {@code lines}, taken from what the class of the set it extends declares of
     * them ({@code parent}): the two sets hold the same lines, and {@code owner} is the parent's class or extends
     * it alone, so each property is the parent's but one {@code owner} declares itself. Null where that does not
     * hold.
     */
    static @Nullable Declared extending(ClassDefinition owner, List<PropertyMapping> lines, Declared parent,
            ModelBuilder model) {
        if (!ResolvedSet.sameLines(lines, parent.lines)) {
            return null;
        }
        if (owner == parent.owner) {
            return new Declared(owner, lines, parent.types, parent.held, parent.stored, parent.blocks);
        }
        if (!model.knowledge().extendsOnly(owner, parent.owner)) {
            return null;
        }
        Declared own = null;
        int at = 0;
        for (PropertyMapping line : lines) {
            if (model.knowledge().declaresItself(owner, line.propertyName())) {
                if (own == null) {
                    own = new Declared(owner, lines, parent.types.clone(), parent.held.clone(),
                            parent.stored.clone(), parent.blocks.clone());
                }
                own.types[at] = null;
                own.stored[at] = null;
                own.resolve(at, line, model);
            }
            at++;
        }
        return own != null ? own
                : new Declared(owner, lines, parent.types, parent.held, parent.stored, parent.blocks);
    }

    /** Whether line {@code at}'s property is the one {@code parent}'s class has of the name. */
    boolean inherits(Declared parent, int at) {
        return inherits(at, parent, at);
    }

    /** Whether line {@code at}'s property is that of line {@code there} of {@code parent}, one line of the two sets. */
    boolean inherits(int at, Declared parent, int there) {
        return types[at] == parent.types[there] && stored[at] == parent.stored[there];
    }

    /** What {@code set}'s class declares of its lines: {@code found} where it is of these lines, else found now;
     *  null where the model has no class of the set's. */
    static @Nullable Declared ofSet(com.legend.model.ClassMapping.Relational set, @Nullable Declared found,
            ModelBuilder model) {
        if (found != null && found.lines == set.propertyMappings()) {
            return found;
        }
        ClassDefinition owner = MissProbe.knownMiss(model.knowledge().hierarchyClass(set.className()));
        return owner == null ? null : of(owner, set.propertyMappings(), model);
    }

    /** The property of {@code line}, line {@code at} of these, resolved, and the lines it holds with it; its
     *  declared type. */
    @Nullable TypeExpression resolve(int at, PropertyMapping line, ModelBuilder model) {
        model.knowledge().declared(owner, line.propertyName(), types, stored, at);
        held[at] = Held.of(types[at], model);
        switch (line) {
            case PropertyMapping.Embedded emb -> blocks[at] = block(types[at], emb.propertyMappings(), model);
            case PropertyMapping.OtherwiseEmbedded oe -> blocks[at] = block(types[at], oe.embedded(), model);
            case PropertyMapping.LocalProperty lp -> blocks[at] = of(owner, List.of(lp.body()), model);
            default -> {
            }
        }
        return types[at];
    }

    private static @Nullable Declared block(@Nullable TypeExpression type, List<PropertyMapping> inside,
            ModelBuilder model) {
        if (!(type instanceof TypeExpression.NameRef named)) {
            return null;
        }
        ClassDefinition inner = MissProbe.knownMiss(model.knowledge().hierarchyClass(named.name()));
        return inner == null ? null : of(inner, inside, model);
    }

    /** The class whose properties the lines name. */
    ClassDefinition owner() {
        return owner;
    }

    /** The lines these are the declarations of. */
    List<PropertyMapping> lines() {
        return lines;
    }

    /** The declared type of line {@code at}'s property; null where the class declares none of the name. */
    @Nullable TypeExpression type(int at) {
        return types[at];
    }

    /** What line {@code at}'s property holds. */
    Held held(int at) {
        return held[at];
    }

    /** The first of these lines that names the property {@code line} does, a line of the set they are of. */
    int first(PropertyMapping line) {
        for (int i = 0; i < types.length; i++) {
            if (lines.get(i).propertyName().equals(line.propertyName())) {
                return i;
            }
        }
        throw new IllegalStateException("a line of '" + line.propertyName() + "' of '" + owner.qualifiedName()
                + "' among lines that do not name it");
    }

    /** The stored property line {@code at} names; null where there is none of the name. */
    ClassDefinition.@Nullable PropertyDefinition stored(int at) {
        return stored[at];
    }

    /**
     * What the lines line {@code at} holds are declared as: an embedded block's, by the class its property is
     * declared to hold; a local property's one line, by this class. Null for a line that holds none, and for a
     * block whose property is of no class of the model.
     */
    @Nullable Declared block(int at) {
        return blocks.length == 0 ? null : blocks[at];
    }

    /** Whether {@code other}'s class declares the property of each line as this one's does: the same type, and the
     *  same stored property where it is one. Both are of the same lines. */
    boolean alike(Declared other) {
        if (owner == other.owner || types == other.types && stored == other.stored) {
            return true;
        }
        for (int i = 0; i < types.length; i++) {
            if (!Objects.equals(types[i], other.types[i]) || stored[i] != other.stored[i]) {
                return false;
            }
        }
        return true;
    }

    /** These declarations of the lines {@code kept} alone, {@code read} the lines as they are read;
     *  {@code readBlocks}: of each that holds lines, what those it reads are declared as. */
    Declared select(int[] kept, List<PropertyMapping> read, List<@Nullable Declared> readBlocks) {
        com.legend.protocol.@Nullable TypeExpression[] keptTypes = new TypeExpression[kept.length];
        Held[] keptHeld = new Held[kept.length];
        ClassDefinition.@Nullable PropertyDefinition[] keptStored =
                new ClassDefinition.PropertyDefinition[kept.length];
        com.legend.normalizer.@Nullable Declared[] keptBlocks = blocks(read);
        for (int i = 0; i < kept.length; i++) {
            keptTypes[i] = types[kept[i]];
            keptHeld[i] = held[kept[i]];
            keptStored[i] = stored[kept[i]];
            if (keptBlocks.length != 0) {
                keptBlocks[i] = readBlocks.get(i);
            }
        }
        return new Declared(owner, read, keptTypes, keptHeld, keptStored, keptBlocks);
    }
}

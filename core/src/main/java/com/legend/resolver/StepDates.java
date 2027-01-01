// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.compiler.spec.typed.TypedFilter;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedMilestonedAccess;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.compiler.spec.typed.TypedSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The dates a class query states, those of the steps it takes and those of what it reads of the objects between them,
 * each by its chain from the query's root. A step joins what is read of the objects further on too, so all are known
 * before the first is taken.
 */
final class StepDates {

    private final TemporalFrame root;
    /** The dates in force at the objects reached so far, and the chain that leads to them. */
    private final TemporalFrame here;
    private final String chain;
    private final Map<String, TemporalFrame.TemporalSpec> stated;
    private final Map<String, String> undated;

    StepDates(TemporalFrame root) {
        this(root, root, "", new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    private StepDates(TemporalFrame root, TemporalFrame here, String chain,
            Map<String, TemporalFrame.TemporalSpec> stated, Map<String, String> undated) {
        this.root = root;
        this.here = here;
        this.chain = chain;
        this.stated = stated;
        this.undated = undated;
    }

    /** The dates in force at the objects reached so far. */
    TemporalFrame here() {
        return here;
    }

    /** What {@code ops} read of the objects reached so far. */
    void read(List<TypedSpec> ops) {
        for (TypedSpec op : ops) {
            if (op instanceof TypedFilter f) {
                read(f.predicate());
            }
            if (op instanceof TypedSortBy sb) {
                read(sb.key());
            }
        }
    }

    /** What {@code of}, a function of each of them, reads. */
    void read(TypedLambda of) {
        Map<String, TemporalFrame.TemporalSpec> dated = new LinkedHashMap<>();
        Map<String, String> plain = new LinkedHashMap<>();
        here.collectTemporalSpecs(of, dated, plain);
        dated.forEach((hop, dates) -> TemporalFrame.state(chain + hop, dates, stated));
        plain.forEach((hop, classFqn) -> undated.put(chain + hop, classFqn));
    }

    /** These, at the objects {@code step}, a read of those reached so far, leads to. */
    StepDates after(TypedSpec step) {
        String hop = Questions.propertyOf(step);
        String to = Objects.requireNonNull(TemporalFrame.classOf(step));
        Map<String, TemporalFrame.TemporalSpec> own = step instanceof TypedMilestonedAccess dated
                ? Map.of(hop, here.statedBy(dated)) : Map.of();
        own.forEach((h, dates) -> TemporalFrame.state(chain + h, dates, stated));
        if (own.isEmpty()) {
            undated.put(chain + hop, to);
        }
        return new StepDates(root, here.withSpecs(own).nestedFrame(to, hop), chain + hop + ".", stated, undated);
    }

    /** The root's dates, with all of these. */
    TemporalFrame all() {
        root.requireOneDateAHop(stated, undated);
        return root.withSpecs(stated);
    }
}

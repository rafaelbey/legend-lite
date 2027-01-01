// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.model;

import com.legend.error.CatalogFeature;

/** Why a mapping's binding is withheld: the {@code reason} a query of it is refused with, and the {@code feature} lite
 *  does not have, where the refusal that withheld it names one. */
public record Withheld(String reason, @com.legend.base.Nullable CatalogFeature feature) {

    /** What {@code refusal} withholds a binding for. */
    public static Withheld by(RuntimeException refusal) {
        return new Withheld(String.valueOf(refusal.getMessage()), com.legend.error.NotImplementedException.featureOf(refusal));
    }

    /** Both reasons, each once; of two features, the first. */
    public Withheld and(Withheld other) {
        return reason.equals(other.reason) ? this
                : new Withheld(reason + "; " + other.reason, feature != null ? feature : other.feature);
    }

    /** {@code refused}, whose words say why {@code withheld} is, with the feature it is of as its cause's; as it is
     *  where nothing is withheld, or for no feature. */
    public static <E extends RuntimeException> E refusing(E refused, @com.legend.base.Nullable Withheld withheld) {
        if (withheld != null && withheld.feature() != null) {
            refused.initCause(new com.legend.error.NotImplementedException(withheld.feature(), withheld.reason()));
        }
        return refused;
    }
}

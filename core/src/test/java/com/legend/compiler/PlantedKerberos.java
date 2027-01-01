// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import java.util.List;

/** Classes PLANTED in the compiler's package that name Kerberos, one a package of it, for {@code ArchitectureTest}'s bite
 *  alone. */
public final class PlantedKerberos {

    private PlantedKerberos() {
    }

    /** One for each package of Java's Kerberos. */
    public static final List<Class<?>> EACH = List.of(NamesAContext.class, NamesASubject.class, NamesASignIn.class);

    /** The ticket's own. */
    public static final class NamesAContext {
        static Object planted() {
            return org.ietf.jgss.GSSManager.getInstance();
        }
    }

    /** Whoever is signed in. */
    public static final class NamesASubject {
        static Object planted() {
            return new javax.security.auth.Subject();
        }
    }

    /** A sign-in. */
    public static final class NamesASignIn {
        static Object planted() {
            return new com.sun.security.auth.UserPrincipal("planted");
        }
    }

    /** The tests' login server, by a class of its package planted beside. */
    public static final class NamesKerby {
        static Object planted() {
            return new org.apache.kerby.PlantedKerby();
        }
    }
}

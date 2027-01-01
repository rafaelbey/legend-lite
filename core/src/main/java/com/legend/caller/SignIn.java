// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.caller;

import java.util.Map;

/** WHO A RUN'S DATABASE IS OPENED AS. */
public sealed interface SignIn {

    /** Whoever its connection says, each secret it names one of {@code values} by that name, as the environment of the
     *  program that runs it holds them. */
    record Environment(Map<String, String> values) implements SignIn {
        @Override
        public String toString() {
            return "Environment";
        }
    }

    /** The person who asks for it and nobody else, so that a server never does for them what they may not do themselves. */
    record Asking(Caller who) implements SignIn {
    }
}

/*
 *  Copyright 2017 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.teavm.classlib.java.util.stream.impl;

/*
 *  Modified 2026 by Legend Contributors (legend-lite, third_party/teavm_classlib): what the stream has seen is the
 *  stream's own, where each call of next began again with nothing, so that a repeat was let through wherever its
 *  elements come in more than one call: after a flatMap or a concat, and before a flatMap. This is TeaVM's own change,
 *  released in 0.17.0, ported onto 0.15.0's file; the file is deleted at the bump to it.
 */
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

public class TDistinctStreamImpl<T> extends TWrappingStreamImpl<T, T> {
    private final Set<T> visited = new HashSet<>();

    public TDistinctStreamImpl(TSimpleStreamImpl<T> innerStream) {
        super(innerStream);
    }

    @Override
    protected Predicate<T> wrap(Predicate<? super T> consumer) {
        return e -> {
            if (!visited.add(e)) {
                return true;
            }
            return consumer.test(e);
        };
    }
}

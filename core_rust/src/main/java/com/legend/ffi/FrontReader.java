// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.parser.PmcdParser;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;
import java.util.List;

/**
 * The Rust parser's answers read into the protocol records (docs/rust-port/PHASE2.md §3): one reader per door, over
 * the lossless codec's JSON ({@link FrontRecords}, generated), pulled through a cursor in the order the writer wrote
 * it, so no tree of the answer is built beside the records. Each door's declared type decides the form: a
 * {@code ValueSpecification} and a block's elements carry their record's tag, a {@code LambdaFunction} and a
 * {@code PmcdParser.Parsed} do not. The whole answer is read, from {@code start} of the string that holds it: text after
 * it is refused.
 */
public final class FrontReader {

    private FrontReader() {
    }

    /** The stack a deep answer is read on, per character of the answer left to read. Measured 2026-12-21
     *  (docs/rust-port/PARSER_FUZZ.md), chains of 1,000 to 4,000,000 comparisons and property accesses (the deepest
     *  trees per character the codec writes): 1 byte per character reads every answer the compiled readers reach;
     *  the interpreted readers' frames (a cold JVM, answers of some megabytes) needed more than 3, and those answers
     *  are under {@link #DEEP_STACK_FLOOR}. */
    private static final long STACK_PER_CHARACTER = 4;

    /** The least stack a deep answer is read on. */
    private static final long DEEP_STACK_FLOOR = 64L << 20;

    /**
     * {@code read}'s value. The generated readers recurse once per level of the records' tree, and main's parser
     * builds some trees in a loop (a chain of operators or of property accesses is as deep as it is long: main
     * answers a chain of millions on a default thread stack), so an answer too deep for the caller's stack is read
     * again on a thread whose stack is sized to the answer: the caller sees the records, or the reader's own refusal,
     * never a {@link StackOverflowError} the answer's depth alone caused. Reserved address space, committed only as
     * deep as the answer goes; the thread ends with the read.
     */
    private static <T> T onStackEnough(String answer, int start, java.util.function.Supplier<T> read) {
        try {
            return read.get();
        } catch (StackOverflowError tooDeepForThisThread) {
            long stack = Math.max(DEEP_STACK_FLOOR, STACK_PER_CHARACTER * (answer.length() - (long) start));
            // a stack that still overflows (frames larger than measured: another JVM, a cold one) is doubled, three
            // times; the fourth overflow is the caller's to see
            for (int doubled = 0;; doubled++) {
                try {
                    return onStack(stack, read);
                } catch (StackOverflowError stillTooDeep) {
                    if (doubled == 3) {
                        throw stillTooDeep;
                    }
                    stack *= 2;
                }
            }
        }
    }

    /** {@code read}'s value, or what it throws, on a thread of {@code stack} bytes of stack, waited for. */
    private static <T> T onStack(long stack, java.util.function.Supplier<T> read) {
        Object[] out = new Object[2];
        Thread reader = new Thread(null, () -> {
            try {
                out[0] = read.get();
            } catch (Throwable t) {
                out[1] = t;
            }
        }, "lite-front-read", stack);
        reader.setDaemon(true);
        reader.start();
        boolean interrupted = false;
        while (true) {
            try {
                reader.join();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        if (out[1] instanceof RuntimeException e) {
            throw e;
        }
        if (out[1] instanceof Error e) {
            throw e;
        }
        if (out[1] != null) {
            throw new IllegalStateException((Throwable) out[1]);
        }
        @SuppressWarnings("unchecked")
        T value = (T) out[0];
        return value;
    }

    /** {@code SpecParser.parse}'s answer. */
    public static ValueSpecification spec(String answer, int start) {
        return onStackEnough(answer, start, () -> {
            FrontRead.Cursor r = new FrontRead.Cursor(answer, start);
            ValueSpecification v = FrontRecords.readValueSpecification(r);
            r.end();
            return v;
        });
    }

    /** {@code SpecParser.parseLambda}'s answer. */
    public static LambdaFunction lambda(String answer, int start) {
        return onStackEnough(answer, start, () -> {
            FrontRead.Cursor r = new FrontRead.Cursor(answer, start);
            LambdaFunction v = FrontRecords.readLambdaFunction(r, false);
            r.end();
            return v;
        });
    }

    /** {@code SpecParser.parseCodeBlock}'s answer. */
    public static List<ValueSpecification> block(String answer, int start) {
        return onStackEnough(answer, start, () -> {
            FrontRead.Cursor r = new FrontRead.Cursor(answer, start);
            List<ValueSpecification> v = FrontRead.list(r, FrontRecords::readValueSpecification);
            r.end();
            return v;
        });
    }

    /** {@code PmcdParser.parse}'s answer to the text {@code source}: its records, and what main's {@code Parsed}
     *  holds that is a function of that text alone and so does not cross ({@code lineStart}, computed here:
     *  {@link FrontRead#lineStart}). */
    public static PmcdParser.Parsed pmcd(String answer, int start, String source) {
        java.util.Objects.requireNonNull(source, "source");
        return onStackEnough(answer, start, () -> {
            FrontRead.Cursor r = new FrontRead.Cursor(answer, start, source);
            PmcdParser.Parsed v = FrontRecords.readPmcdParserParsed(r, false);
            r.end();
            return v;
        });
    }
}

// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package org.teavm.classlib.impl.text;

import java.math.BigInteger;

/**
 * Exact conversions between IEEE 754 binary floating point and decimal text, as the Java SE specification defines
 * them: {@code Double.toString}/{@code Float.toString} (which decimal is written) and {@code Double.valueOf}/
 * {@code Float.valueOf} (the text read, rounded to the nearest value, a tie to the even significand).
 *
 * <p>PROVENANCE (the clean-room rule, docs/WEB_IMAGE_SPIKE_2026_10_10.md): written from the Java SE 25 API
 * specification of those four methods, from IEEE 754's round-to-nearest-even, from Giulietti, "The Schubfach way to
 * render doubles" (2020) for the formulation of the interval that rounds to a value (in units of 2^(q-2), 4c-2 to
 * 4c+2, 4c-1 below a power of two), and from Clinger, "How to read floating point numbers accurately" (PLDI 1990) for
 * the one fast case of reading (an integer and a power of ten, each exactly a double, combined by one correctly rounded
 * operation). No implementation's code was read or used. The error messages are the JDK's as observed from outside (its
 * behaviour, not its source). The scaled route (2026-12-15) is this file's own arithmetic over the same interval: it
 * uses no table and no bound from the paper or from any implementation -- its powers of ten are computed here, and it
 * proves nothing about how many bits suffice: it checks, value by value, that the bits it dropped cannot matter, and
 * hands the value to the exact route where they could.
 *
 * <p>WRITING. The specification's choice: of the decimals that round to v, those of the least length n (n &gt;= 2), or
 * of length 1 or 2 when the least is 1; of these the one closest to v; on a tie, the one whose least significant
 * digit is even. Two routes: a scaled one in constant time ({@link #scaled}: the interval's ends and the value
 * multiplied by a power of ten held to 127 bits, taken only where the bits dropped cannot change an answer), and an
 * exact one over big integers for what the scaled one cannot say.
 *
 * <p>READING. The text's digits and exponent, then the nearest value by integer arithmetic (a quotient with three
 * guard bits and a sticky remainder), or Clinger's fast case.
 */
public final class ExactDecimal {

    private ExactDecimal() {
    }

    /** A decimal: {@code digits x 10^exponent}, digits without trailing zeros, {@code length} of them. */
    public static final class Decimal {
        public long digits;
        public int exponent;
        public int length;
    }

    private static final double[] POW10 = {1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12,
        1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22};

    private static final float[] POW10F = {1e0f, 1e1f, 1e2f, 1e3f, 1e4f, 1e5f, 1e6f, 1e7f, 1e8f, 1e9f, 1e10f};

    private static final double LOG10_2 = 0.30102999566398120;

    /** log10(3/4): with q x log10(2), the scale of the narrowest interval a value c x 2^q can have. */
    private static final double LOG10_3_4 = -0.12493873660829995;

    /** Below this significand (a subnormal's alone) the least length can be 1 with a decimal of two digits nearer
     *  the value (the least double is 4.9E-324): the exact route's. From 128 up the interval is narrower than 0.4% of
     *  the value either side, and a decimal of two digits other than the one-digit one is at least 1% away. */
    static final long SMALL = 128;

    // ================================================================ writing

    /** The decimal {@code Double.toString} writes for {@code v}, finite and positive. */
    public static void shortest(double v, Decimal out) {
        long bits = Double.doubleToRawLongBits(v);
        int biased = (int) (bits >>> 52) & 0x7FF;
        long fraction = bits & 0xFFFFFFFFFFFFFL;
        long c = biased == 0 ? fraction : fraction | (1L << 52);
        int q = biased == 0 ? -1074 : biased - 1075;
        boolean irregular = biased > 1 && fraction == 0;
        if (!scaled(c, q, irregular, out)) {
            exact(c, q, irregular, out);
        }
    }

    /** The decimal {@code Float.toString} writes for {@code v}, finite and positive. */
    public static void shortest(float v, Decimal out) {
        int bits = Float.floatToRawIntBits(v);
        int biased = (bits >>> 23) & 0xFF;
        int fraction = bits & 0x7FFFFF;
        long c = biased == 0 ? fraction : fraction | (1 << 23);
        int q = biased == 0 ? -149 : biased - 150;
        boolean irregular = biased > 1 && fraction == 0;
        if (!scaled(c, q, irregular, out)) {
            exact(c, q, irregular, out);
        }
    }

    /**
     * 10^-e for every scale e the scaled route asks for, as {@code m x 2^b} with m of 127 bits (2^126 &lt;= m &lt; 2^127),
     * the bits below dropped: m's two words, b, and whether nothing was dropped. Computed here, once, from big
     * integers (the first value written by the scaled route makes them; a module that writes none never does).
     */
    private static final class Powers {
        static final int LOW = -330;
        static final int HIGH = 300;
        static final long[] HIGH_WORD = new long[HIGH - LOW + 1];
        static final long[] LOW_WORD = new long[HIGH - LOW + 1];
        static final int[] EXPONENT = new int[HIGH - LOW + 1];
        static final boolean[] EXACT = new boolean[HIGH - LOW + 1];

        static {
            BigInteger power = BigInteger.ONE;
            for (int e = 0; e >= LOW; e--) {
                // 10^-e is the integer `power`
                int b = power.bitLength() - 127;
                put(e, b <= 0 ? power.shiftLeft(-b) : power.shiftRight(b), b, b <= 0 || power.getLowestSetBit() >= b);
                power = power.multiply(BigInteger.TEN);
            }
            power = BigInteger.TEN;
            for (int e = 1; e <= HIGH; e++) {
                // 10^-e is 1 / `power`: never exactly m x 2^b (its denominator holds a 5)
                int b = -(126 + power.bitLength());
                put(e, BigInteger.ONE.shiftLeft(-b).divide(power), b, false);
                power = power.multiply(BigInteger.TEN);
            }
        }

        private static void put(int e, BigInteger m, int b, boolean exact) {
            HIGH_WORD[e - LOW] = m.shiftRight(64).longValue();
            LOW_WORD[e - LOW] = m.longValue();
            EXPONENT[e - LOW] = b;
            EXACT[e - LOW] = exact;
        }
    }

    /**
     * A value {@code c x 2^q} in constant time, or false where this route cannot say (the exact route's then). The
     * interval is {@link #exact}'s: in units of 2^(q-2), from 4c-2 (4c-1 when irregular) to 4c+2, the ends included
     * when c is even.
     *
     * <p>THE SCALE. e is the greatest scale with 10^e at most 3/4 x 2^q, the interval's least width, so a multiple of
     * 10^e lies in it (the estimate is a double's; were it one off, the shift below or the empty range refuses and the
     * exact route answers). The two ends and the value are each multiplied by 2^(q-2) / 10^e, giving a whole part
     * (below 2^62) and a fraction of 128 bits: the multiples of 10^e in the interval are the integers from the low
     * end's ceiling to the high end's floor. A coarser scale is tried by dividing that range by ten, while it still
     * holds an integer: the greatest scale with a multiple in the interval is the least length.
     *
     * <p>THE BITS DROPPED. 10^-e is held as m x 2^b with m of 127 bits, so a product n x m stands for a true product
     * in [n x m, n x m + n): where m is exact that is n x m itself; where it is not, the true product is strictly
     * above n x m, and the whole part is certain, and the product certainly no integer, exactly when the fraction
     * plus n stays below 1 ({@link #spills} says where it does not: refused). The comparison of the value with the
     * half-way point between two candidates is made the same way ({@link #half}).
     *
     * <p>ONE DIGIT. Where the least length is 1 the specification also takes the decimals of two digits; from
     * {@link #SMALL} up none but the one-digit decimal itself lies in the interval (see SMALL), and below it this
     * route refuses.
     */
    static boolean scaled(long c, int q, boolean irregular, Decimal out) {
        if (c < SMALL) {
            return false;
        }
        int e = (int) Math.floor(q * LOG10_2 + LOG10_3_4);
        if (e < Powers.LOW || e > Powers.HIGH) {
            return false;
        }
        int at = e - Powers.LOW;
        boolean exactPower = Powers.EXACT[at];
        // n x 2^(q-2) x m x 2^b as (n << shift) x m / 2^128: the product's third word is the whole part
        int shift = 126 + q + Powers.EXPONENT[at];
        if (shift < 0 || shift > 6) {
            return false;
        }
        long mh = Powers.HIGH_WORD[at];
        long ml = Powers.LOW_WORD[at];
        long nLow = (irregular ? 4 * c - 1 : 4 * c - 2) << shift;
        long nMid = (4 * c) << shift;
        long nHigh = (4 * c + 2) << shift;
        // each product's three words: w0 = n x ml's low word; w1 = its high word + n x mh's low word; w2 = n x mh's
        // high word + the carry
        long low0 = nLow * ml;
        long lowCarried = multiplyHigh(nLow, ml);
        long low1 = lowCarried + nLow * mh;
        long low2 = multiplyHigh(nLow, mh) + (below(low1, lowCarried) ? 1 : 0);
        long mid0 = nMid * ml;
        long midCarried = multiplyHigh(nMid, ml);
        long mid1 = midCarried + nMid * mh;
        long mid2 = multiplyHigh(nMid, mh) + (below(mid1, midCarried) ? 1 : 0);
        long high0 = nHigh * ml;
        long highCarried = multiplyHigh(nHigh, ml);
        long high1 = highCarried + nHigh * mh;
        long high2 = multiplyHigh(nHigh, mh) + (below(high1, highCarried) ? 1 : 0);
        boolean lowWhole;
        boolean midWhole;
        boolean highWhole;
        if (exactPower) {
            lowWhole = (low1 | low0) == 0;
            midWhole = (mid1 | mid0) == 0;
            highWhole = (high1 | high0) == 0;
        } else {
            // the true product is strictly above the one computed, by less than n. It is an integer exactly where
            // 10^e divides n x 2^(q-2) (a large value that is a round number): the one computed is then just under
            // that integer, and spills; a product that spills and is no integer is the one this route cannot say
            lowWhole = divides(irregular ? 4 * c - 1 : 4 * c - 2, q - 2, e);
            midWhole = divides(4 * c, q - 2, e);
            highWhole = divides(4 * c + 2, q - 2, e);
            if (spills(low1, low0, nLow) != lowWhole || spills(mid1, mid0, nMid) != midWhole
                    || spills(high1, high0, nHigh) != highWhole) {
                return false;
            }
            if (lowWhole) {
                low2++;
            }
            if (midWhole) {
                mid2++;
                mid1 = 0;
                mid0 = 0;
            }
            if (highWhole) {
                high2++;
            }
        }
        boolean ends = (c & 1) == 0;
        long dlo = lowWhole && ends ? low2 : low2 + 1;
        long dhi = highWhole && !ends ? high2 - 1 : high2;
        if (dlo > dhi) {
            return false;
        }
        long step = 1;
        while (true) {
            long coarserLow = (dlo + 9) / 10;
            long coarserHigh = dhi / 10;
            if (coarserLow > coarserHigh) {
                break;
            }
            dlo = coarserLow;
            dhi = coarserHigh;
            step *= 10;
            e++;
        }
        // of dlo..dhi (in steps of `step` at the first scale), the one nearest the value, a tie to the even one
        long under = mid2 / step;
        long over = under + 1;
        long d;
        if (under < dlo) {
            d = over;
        } else if (over > dhi) {
            d = under;
        } else {
            int side;
            if (step == 1) {
                side = half(mid1, mid0, nMid, exactPower || midWhole);
                if (side == UNSURE) {
                    return false;
                }
            } else {
                long rest = mid2 - under * step;
                long halfStep = step / 2;
                // at the half-way point exactly only where the value's product is an integer
                side = rest < halfStep ? -1 : rest > halfStep ? 1 : midWhole ? 0 : 1;
            }
            d = side < 0 ? under : side > 0 ? over : (under & 1) == 0 ? under : over;
        }
        if (d < dlo || d > dhi) {
            return false;
        }
        set(out, d, e);
        return true;
    }

    private static final int UNSURE = 2;

    /** 5^0 to 5^27, the powers of five a long holds. */
    private static final long[] FIVES = new long[28];

    static {
        FIVES[0] = 1;
        for (int i = 1; i < FIVES.length; i++) {
            FIVES[i] = FIVES[i - 1] * 5;
        }
    }

    /** Whether 10^e divides n x 2^a, for a scale e above zero (a is then above zero too): 5^e divides n, and n x 2^a
     *  holds e twos. A power of five past a long's divides no n. */
    private static boolean divides(long n, int a, int e) {
        return e > 0 && e < FIVES.length && n % FIVES[e] == 0 && Long.numberOfTrailingZeros(n) + a >= e;
    }

    /** The high word of the unsigned product of {@code x} and {@code y}, by halves (no wider multiply is assumed of
     *  the machine). */
    private static long multiplyHigh(long x, long y) {
        long x0 = x & 0xFFFFFFFFL;
        long x1 = x >>> 32;
        long y0 = y & 0xFFFFFFFFL;
        long y1 = y >>> 32;
        long p01 = x0 * y1;
        long middle = x1 * y0 + ((x0 * y0) >>> 32) + (p01 & 0xFFFFFFFFL);
        return x1 * y1 + (middle >>> 32) + (p01 >>> 32);
    }

    /** {@code x < y}, both unsigned. */
    private static boolean below(long x, long y) {
        return (x ^ Long.MIN_VALUE) < (y ^ Long.MIN_VALUE);
    }

    /** Whether the fraction {@code (f1, f0)} of 128 bits plus {@code n} reaches 1: the true product, anywhere up to
     *  n above the one computed, could then have another whole part, or be an integer. */
    private static boolean spills(long f1, long f0, long n) {
        return f1 == -1L && below(f0 + n, f0);
    }

    /** The true fraction against one half: -1 below, 0 at it, 1 above, or {@link #UNSURE}. */
    private static int half(long f1, long f0, long n, boolean exactPower) {
        if (exactPower) {
            return f1 >= 0 ? -1 : f1 == Long.MIN_VALUE && f0 == 0 ? 0 : 1;
        }
        if (f1 < 0) {
            // the fraction computed is a half or more, and the true one strictly above it
            return 1;
        }
        long sum0 = f0 + n;
        long sum1 = f1 + (below(sum0, f0) ? 1 : 0);
        // the true fraction is strictly below the computed one plus n
        return sum1 >= 0 || sum1 == Long.MIN_VALUE && sum0 == 0 ? -1 : UNSURE;
    }

    /**
     * Every finite positive value {@code c x 2^q}. The decimals that round to it lie between the midpoints to its
     * neighbours: in units of 2^(q-2), from 4c-2 (4c-1 when c is a power of two above the least exponent, the
     * neighbour below being half as far) to 4c+2, the ends included when c is even (a midpoint rounds to the even
     * significand). The least length is found as the greatest E with a multiple of 10^E in that interval (if a
     * multiple of 10^(E+1) lies there, so does one of 10^E: searched by halving between a scale that surely has one
     * and one that surely has none).
     */
    static void exact(long c, int q, boolean irregular, Decimal out) {
        BigInteger lo = BigInteger.valueOf(irregular ? 4 * c - 1 : 4 * c - 2);
        BigInteger mid = BigInteger.valueOf(4 * c);
        BigInteger hi = BigInteger.valueOf(4 * c + 2);
        boolean ends = (c & 1) == 0;
        int a = q - 2;
        int has = (int) Math.floor(Math.log10(irregular ? 3 : 4) + a * LOG10_2) - 2;
        int hasNot = (int) Math.floor(Math.log10(4.0 * c + 2) + a * LOG10_2) + 2;
        while (hasNot - has > 1) {
            int e = Math.floorDiv(has + hasNot, 2);
            if (candidates(lo, hi, ends, a, e) != null) {
                has = e;
            } else {
                hasNot = e;
            }
        }
        BigInteger[] at = candidates(lo, hi, ends, a, has);
        long d = nearest(at[0], at[1], mid.multiply(at[2]), at[3]);
        if (d >= 10) {
            set(out, d, has);
            return;
        }
        // the least length is 1: the specification takes the decimals of length 1 or 2 -- at two scales finer every
        // one of them is an integer of at most two significant digits (the interval spans less than a factor of 3,
        // so none lies a further decade down)
        BigInteger[] fine = candidates(lo, hi, ends, a, has - 2);
        long best = -1;
        BigInteger bestGap = null;
        BigInteger target = mid.multiply(fine[2]);
        for (long k = fine[0].longValue(); k <= fine[1].longValue(); k++) {
            if (significant(k) > 2) {
                continue;
            }
            BigInteger gap = BigInteger.valueOf(k).multiply(fine[3]).subtract(target).abs();
            int cmp = bestGap == null ? -1 : gap.compareTo(bestGap);
            if (cmp < 0 || cmp == 0 && lastDigit(k) % 2 == 0) {
                best = k;
                bestGap = gap;
            }
        }
        set(out, best, has - 2);
    }

    /**
     * The integers d with d x 10^e in the interval [lo, hi] x 2^a (ends as said), with the factor 2^a / 10^e as
     * num/den: {dlo, dhi, num, den}, or null when there is none.
     */
    private static BigInteger[] candidates(BigInteger lo, BigInteger hi, boolean ends, int a, int e) {
        BigInteger num = BigInteger.ONE;
        BigInteger den = BigInteger.ONE;
        if (a >= 0) {
            num = num.shiftLeft(a);
        } else {
            den = den.shiftLeft(-a);
        }
        if (e >= 0) {
            den = den.multiply(BigInteger.TEN.pow(e));
        } else {
            num = num.multiply(BigInteger.TEN.pow(-e));
        }
        BigInteger[] low = lo.multiply(num).divideAndRemainder(den);
        BigInteger dlo = low[1].signum() == 0 && ends ? low[0] : low[0].add(BigInteger.ONE);
        BigInteger[] high = hi.multiply(num).divideAndRemainder(den);
        BigInteger dhi = high[1].signum() == 0 && !ends ? high[0].subtract(BigInteger.ONE) : high[0];
        return dlo.compareTo(dhi) <= 0 ? new BigInteger[] {dlo, dhi, num, den} : null;
    }

    /** Of the integers dlo..dhi, the one nearest scaled/den (a tie to the even one). */
    private static long nearest(BigInteger dlo, BigInteger dhi, BigInteger scaled, BigInteger den) {
        BigInteger[] fr = scaled.divideAndRemainder(den);
        BigInteger below = fr[0];
        BigInteger above = below.add(BigInteger.ONE);
        boolean belowIn = below.compareTo(dlo) >= 0 && below.compareTo(dhi) <= 0;
        boolean aboveIn = above.compareTo(dlo) >= 0 && above.compareTo(dhi) <= 0;
        if (!belowIn) {
            return above.longValue();
        }
        if (!aboveIn) {
            return below.longValue();
        }
        int cmp = fr[1].shiftLeft(1).compareTo(den);
        if (cmp < 0) {
            return below.longValue();
        }
        if (cmp > 0) {
            return above.longValue();
        }
        return below.testBit(0) ? above.longValue() : below.longValue();
    }

    private static int significant(long k) {
        while (k % 10 == 0) {
            k /= 10;
        }
        return digitsOf(k);
    }

    private static long lastDigit(long k) {
        while (k % 10 == 0) {
            k /= 10;
        }
        return k % 10;
    }

    private static void set(Decimal out, long digits, int exponent) {
        while (digits % 10 == 0) {
            digits /= 10;
            exponent++;
        }
        out.digits = digits;
        out.exponent = exponent;
        out.length = digitsOf(digits);
    }

    /** The decimal digits of {@code x}, not negative -- or Long.MIN_VALUE, the one value Math.abs leaves negative, whose
     *  magnitude (2^63) has 19. */
    public static int digitsOf(long x) {
        if (x == Long.MIN_VALUE) {
            return 19;
        }
        int n = 1;
        while (x >= 10) {
            x /= 10;
            n++;
        }
        return n;
    }

    // ================================================================ reading

    /** {@code Double.parseDouble}: the specification's grammar, the nearest double. */
    public static double parseDouble(String text) {
        return Double.longBitsToDouble(parse(text, false));
    }

    /** {@code Float.parseFloat}: the specification's grammar, the nearest float (rounded once, from the text). */
    public static float parseFloat(String text) {
        return Float.intBitsToFloat((int) parse(text, true));
    }

    /** The nearest double to {@code (negative ? -1 : 1) x digits x 10^e10}: {@code BigDecimal.doubleValue}. */
    public static double toDouble(boolean negative, String digits, long e10) {
        long bits = decimal(digits, e10, false);
        return Double.longBitsToDouble(negative ? bits | Long.MIN_VALUE : bits);
    }

    /** The nearest float to {@code (negative ? -1 : 1) x digits x 10^e10}: {@code BigDecimal.floatValue}. */
    public static float toFloat(boolean negative, String digits, long e10) {
        int bits = (int) decimal(digits, e10, true);
        return Float.intBitsToFloat(negative ? bits | Integer.MIN_VALUE : bits);
    }

    private static NumberFormatException invalid(String text) {
        return new NumberFormatException("For input string: \"" + text + "\"");
    }

    /** IEEE bits of the value {@code text} reads as: the Java SE grammar (FloatValue). */
    private static long parse(String text, boolean single) {
        String s = text.trim();
        if (s.isEmpty()) {
            throw new NumberFormatException("empty String");
        }
        int i = 0;
        int n = s.length();
        boolean negative = false;
        if (s.charAt(0) == '+' || s.charAt(0) == '-') {
            negative = s.charAt(0) == '-';
            i = 1;
        }
        long sign = negative ? (single ? 0x80000000L : Long.MIN_VALUE) : 0;
        if (n - i == 3 && s.startsWith("NaN", i)) {
            return single ? 0x7FC00000L : 0x7FF8000000000000L;
        }
        if (n - i == 8 && s.startsWith("Infinity", i)) {
            return sign | (single ? 0x7F800000L : 0x7FF0000000000000L);
        }
        if (n - i > 1 && s.charAt(i) == '0' && (s.charAt(i + 1) == 'x' || s.charAt(i + 1) == 'X')) {
            return sign | hex(text, s, i + 2, single);
        }
        // Digits [. Digits] or . Digits, then [e [+-] Digits], then [fFdD]
        StringBuilder digits = new StringBuilder();
        long e10 = 0;
        boolean point = false;
        boolean any = false;
        while (i < n) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                any = true;
                if (digits.length() > 0 || c != '0') {
                    digits.append(c);
                }
                if (point) {
                    e10--;
                }
            } else if (c == '.') {
                if (point) {
                    throw new NumberFormatException("multiple points");
                }
                point = true;
            } else {
                break;
            }
            i++;
        }
        if (!any) {
            throw invalid(text);
        }
        if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            i++;
            boolean down = false;
            if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                down = s.charAt(i) == '-';
                i++;
            }
            long exponent = 0;
            boolean expDigits = false;
            while (i < n && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                if (exponent < 1_000_000_000_000L) {   // beyond any finite or nonzero result: saturate
                    exponent = exponent * 10 + (s.charAt(i) - '0');
                }
                expDigits = true;
                i++;
            }
            if (!expDigits) {
                throw invalid(text);
            }
            e10 += down ? -exponent : exponent;
        }
        if (i < n && "fFdD".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        if (i != n) {
            throw invalid(text);
        }
        if (digits.length() == 0) {
            return sign;   // a zero, of the sign written
        }
        return sign | decimal(digits.toString(), e10, single);
    }

    /** 0x HexDigits [. HexDigits] p [+-] Digits [fFdD], from just after the "0x". */
    private static long hex(String text, String s, int i, boolean single) {
        int n = s.length();
        StringBuilder digits = new StringBuilder();
        long fractionDigits = 0;
        boolean point = false;
        boolean any = false;
        while (i < n) {
            char c = s.charAt(i);
            if (Character.digit(c, 16) >= 0 && c < 128) {
                any = true;
                digits.append(c);
                if (point) {
                    fractionDigits++;
                }
            } else if (c == '.' && !point) {
                point = true;
            } else {
                break;
            }
            i++;
        }
        if (!any || i >= n || (s.charAt(i) != 'p' && s.charAt(i) != 'P')) {
            throw invalid(text);
        }
        i++;
        boolean down = false;
        if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
            down = s.charAt(i) == '-';
            i++;
        }
        long exponent = 0;
        boolean expDigits = false;
        while (i < n && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
            if (exponent < 1_000_000_000_000L) {
                exponent = exponent * 10 + (s.charAt(i) - '0');
            }
            expDigits = true;
            i++;
        }
        if (!expDigits) {
            throw invalid(text);
        }
        if (i < n && "fFdD".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        if (i != n) {
            throw invalid(text);
        }
        BigInteger m = new BigInteger(digits.toString(), 16);
        if (m.signum() == 0) {
            return 0;
        }
        return round(m, (down ? -exponent : exponent) - 4 * fractionDigits, false, single);
    }

    /** IEEE bits (positive) of the value nearest {@code digits x 10^e10}, digits a positive decimal integer's text. */
    private static long decimal(String digits, long e10, boolean single) {
        int start = 0;
        while (start < digits.length() - 1 && digits.charAt(start) == '0') {
            start++;
        }
        int end = digits.length();
        while (end > start + 1 && digits.charAt(end - 1) == '0') {
            end--;
            e10++;
        }
        String d = digits.substring(start, end);
        if (d.equals("0")) {
            return 0;
        }
        long magnitude = d.length() + e10;   // the value lies in [10^(magnitude-1), 10^magnitude)
        if (magnitude - 1 >= (single ? 39 : 309)) {
            return single ? 0x7F800000L : 0x7FF0000000000000L;   // at least 10^39 / 10^309: past the largest
        }
        if (magnitude <= (single ? -46 : -324)) {
            return 0;   // below 10^-46 / 10^-324: under half the least
        }
        if (!single && d.length() <= 15 && Math.abs(e10) <= 22) {
            double v = Long.parseLong(d);
            return Double.doubleToRawLongBits(e10 >= 0 ? v * POW10[(int) e10] : v / POW10[(int) -e10]);
        }
        if (single && d.length() <= 7 && Math.abs(e10) <= 10) {
            float v = Integer.parseInt(d);
            return Float.floatToRawIntBits(e10 >= 0 ? v * POW10F[(int) e10] : v / POW10F[(int) -e10]) & 0xFFFFFFFFL;
        }
        BigInteger m = new BigInteger(d);
        if (e10 >= 0) {
            return round(m.multiply(BigInteger.TEN.pow((int) e10)), 0, false, single);
        }
        BigInteger den = BigInteger.TEN.pow((int) -e10);
        int precision = single ? 24 : 53;
        // a quotient of at least precision + 3 bits: the rounding reads two guard bits and the sticky remainder
        int shift = Math.max(0, precision + 4 - (m.bitLength() - den.bitLength()));
        BigInteger[] qr = m.shiftLeft(shift).divideAndRemainder(den);
        return round(qr[0], -shift, qr[1].signum() != 0, single);
    }

    /**
     * IEEE bits (positive) of the value nearest {@code (m + f) x 2^e2}, m positive and f, when {@code sticky}, a
     * fraction strictly between 0 and 1 (m then carries at least three bits below the result's last).
     */
    private static long round(BigInteger m, long e2, boolean sticky, boolean single) {
        int precision = single ? 24 : 53;
        int leastBit = single ? -149 : -1074;   // the exponent of the least subnormal's bit
        int bias = single ? 127 : 1023;
        int infinity = single ? 255 : 2047;
        long top = m.bitLength() - 1 + e2;   // the value lies in [2^top, 2^(top+1))
        if (top > bias) {
            return (long) infinity << (single ? 23 : 52);
        }
        if (top < leastBit - 1) {
            return 0;   // under 2^(leastBit-1): below half the least subnormal
        }
        long last = Math.max(top - (precision - 1), leastBit);   // the exponent of the result's last bit
        long drop = last - e2;
        BigInteger kept;
        if (drop <= 0) {
            kept = m.shiftLeft((int) -drop);
        } else {
            kept = m.shiftRight((int) drop);
            boolean half = m.testBit((int) drop - 1);
            boolean rest = sticky || m.getLowestSetBit() < drop - 1;
            if (half && (rest || kept.testBit(0))) {
                kept = kept.add(BigInteger.ONE);
            }
        }
        long significand = kept.longValue();
        if (significand >= 1L << precision) {   // rounding carried into a new bit
            significand >>= 1;
            last++;
        }
        if (significand == 0) {
            return 0;
        }
        long biased;
        long fraction;
        if (significand < 1L << (precision - 1)) {
            biased = 0;   // subnormal: last is the least exponent
            fraction = significand;
        } else {
            biased = last + (precision - 1) + bias;
            fraction = significand - (1L << (precision - 1));
        }
        if (biased >= infinity) {
            return (long) infinity << (single ? 23 : 52);
        }
        return biased << (single ? 23 : 52) | fraction;
    }
}

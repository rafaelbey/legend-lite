package com.legend.lexer;

/**
 * The names of one source: one {@code String}, as a rule, for each distinct run of characters short enough to be a
 * name. A model writes each of its names many times, and everything after the parser looks names up by their text: two
 * that are one object compare without reading a character, and hash once. It lives as long as the source's tokens,
 * whose slices all share it.
 */
final class Names {

    /** The longest run of characters shared: a name's, never a long text's. */
    private static final int LONGEST = 120;

    /** How many places a name may be held at: one that finds them all taken is not shared. */
    private static final int PLACES = 8;

    /** The strings, each at its hash's place or one of the next. Two threads that write one place at once each keep
     *  a right string: what is lost is that they share it. */
    private final String[] held;
    private final int shift;

    Names(String source) {
        held = new String[Math.max(64, Integer.highestOneBit(source.length() >> 3))];
        shift = Integer.numberOfLeadingZeros(held.length) + 1;
    }

    /** The characters of {@code source} from {@code start} to {@code end}. */
    String of(String source, int start, int end) {
        int length = end - start;
        if (length == 0 || length > LONGEST) {
            return source.substring(start, end);
        }
        int hash = 0;
        for (int i = start; i < end; i++) {
            hash = 31 * hash + source.charAt(i);
        }
        // names that differ in their last letters alone have hashes in a row: the product spreads them
        int at = (hash * 0x9E3779B9) >>> shift;
        for (int i = 0; i < PLACES; i++) {
            String name = held[at];
            if (name == null) {
                name = source.substring(start, end);
                held[at] = name;
                return name;
            }
            if (name.length() == length && source.startsWith(name, start)) {
                return name;
            }
            at = (at + 1) & (held.length - 1);
        }
        return source.substring(start, end);
    }
}

package conformance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The ordering family: the order a HashMap and a HashSet iterate in, which a program can come to depend on unseen
 * (lite's code iterates maps behind the Map interface), the hash codes that order comes from, a TreeMap over Unicode
 * keys, and a stable sort. Set.of and Map.of are left out: the JVM itself varies their order from run to run.
 */
final class Ordering {

    private Ordering() {
    }

    /**
     * A list's iterator (TeaVM's own corrected in third_party/teavm_classlib, 2026-12-25: an ArrayList and an immutable
     * list of more than two elements each give an iterator over their array): the elements in order for lists of
     * every size to 40, mutable and immutable; an ArrayList's elements removed through the iterator; and what each
     * refuses, by the exception's class.
     */
    static String listIterators() {
        Out out = new Out();
        Rng r = new Rng(31);
        for (int size = 0; size <= 40; size++) {
            List<String> words = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                words.add(r.word());
            }
            for (List<String> list : List.of(words, List.copyOf(words), words.stream().toList())) {
                StringBuilder read = new StringBuilder(list.isEmpty() ? "empty" : "some");
                java.util.Iterator<String> it = list.iterator();
                while (it.hasNext()) {
                    read.append(' ').append(it.next());
                }
                read.append(" | ").append(thrown(it::next));
                for (String w : list) {
                    read.append(' ').append(w.length());
                }
                out.add("read size " + size, read.toString());
            }
            for (int step = 1; step <= 3; step++) {
                List<String> list = new ArrayList<>(words);
                java.util.Iterator<String> it = list.iterator();
                StringBuilder removed = new StringBuilder();
                for (int i = 0; it.hasNext(); i++) {
                    String w = it.next();
                    if (i % step == 0) {
                        it.remove();
                        removed.append(w).append(' ');
                    }
                }
                out.add("remove size " + size + " step " + step, removed + "| " + String.join(",", list));
            }
        }
        // a loop over five elements that removes from the front after one of them: where it ends, and how
        for (int after = 1; after <= 5; after++) {
            for (int remove = 1; remove <= 5; remove++) {
                List<String> list = new ArrayList<>(List.of("a", "b", "c", "d", "e"));
                int read = 0;
                String end = "ended";
                try {
                    for (java.util.Iterator<String> it = list.iterator(); it.hasNext();) {
                        it.next();
                        if (++read == after) {
                            for (int i = 0; i < remove && !list.isEmpty(); i++) {
                                list.remove(0);
                            }
                        }
                    }
                } catch (RuntimeException e) {
                    end = e.getClass().getName();
                }
                out.add("shrink after " + after + " remove " + remove, read + " " + end);
            }
        }
        List<String> mutable = new ArrayList<>(List.of("a", "b", "c"));
        java.util.Iterator<String> fresh = mutable.iterator();
        out.add("remove before the first", thrown(fresh::remove));
        fresh.next();
        fresh.remove();
        out.add("remove twice", thrown(fresh::remove));
        mutable.add("late");
        out.add("next after an add", thrown(fresh::next));
        java.util.Iterator<String> removing = mutable.iterator();
        removing.next();
        mutable.remove(0);
        out.add("remove after a remove", thrown(removing::remove));
        java.util.Iterator<String> fixed = List.of("a", "b", "c").iterator();
        out.add("immutable remove before the first", thrown(fixed::remove));
        fixed.next();
        out.add("immutable remove", thrown(fixed::remove));
        return out.toString();
    }

    /** The class of what {@code action} throws, or "none". */
    private static String thrown(Runnable action) {
        try {
            action.run();
            return "none";
        } catch (RuntimeException e) {
            return e.getClass().getName();
        }
    }

    static String hashOrders() {
        Out out = new Out();
        Rng r = new Rng(12);
        for (int size : new int[] {1, 2, 3, 5, 8, 12, 13, 20, 50, 100, 300}) {
            for (int round = 0; round < 15; round++) {
                List<String> words = new ArrayList<>();
                for (int i = 0; i < size; i++) {
                    words.add(r.word());
                }
                Map<String, Integer> map = new HashMap<>();
                for (int i = 0; i < words.size(); i++) {
                    map.put(words.get(i), i);
                }
                Set<String> set = new HashSet<>(words);
                Set<String> collected = words.stream().collect(Collectors.toSet());
                Map<String, Integer> toMap = words.stream().distinct()
                        .collect(Collectors.toMap(w -> w, String::length));
                for (int i = 0; i < words.size(); i += 3) {
                    map.remove(words.get(i));
                }
                Set<Long> longs = new HashSet<>();
                Set<Integer> ints = new HashSet<>();
                for (int i = 0; i < size; i++) {
                    longs.add(r.next() >> r.below(64));
                    ints.add((int) r.next() >> r.below(32));
                }
                out.add("size " + size + " round " + round + " " + String.join(",", words),
                        String.join(",", map.keySet()) + " | " + String.join(",", set) + " | "
                                + String.join(",", collected) + " | " + String.join(",", toMap.keySet()) + " | "
                                + longs + " | " + ints);
            }
        }
        // keys whose hash codes collide ("Aa" and "BB" hash alike)
        Map<String, Integer> colliding = new HashMap<>();
        String[] parts = {"Aa", "BB"};
        for (int i = 0; i < 64; i++) {
            StringBuilder k = new StringBuilder();
            for (int j = 0; j < 6; j++) {
                k.append(parts[(i >> j) & 1]);
            }
            colliding.put(k.toString(), i);
        }
        out.add("colliding", String.join(",", colliding.keySet()));
        return out.toString();
    }

    static String hashCodes() {
        Out out = new Out();
        for (String s : Text.CORPUS) {
            out.add("hash " + s, s.hashCode() + " " + Objects.hash(s, 1, 2L) + " " + List.of(s, "x").hashCode());
        }
        Rng r = new Rng(13);
        for (int i = 0; i < 2_000; i++) {
            long l = r.next();
            double d = Double.longBitsToDouble(r.next());
            out.add(Out.hex(l) + " " + Out.hex(Double.doubleToRawLongBits(d)), Long.valueOf(l).hashCode() + " "
                    + Double.valueOf(d).hashCode() + " " + Boolean.valueOf((l & 1) == 0).hashCode() + " "
                    + r.word().hashCode());
        }
        TreeMap<String, Integer> tree = new TreeMap<>();
        for (int i = 0; i < Text.CORPUS.length; i++) {
            tree.put(Text.CORPUS[i], i);
        }
        out.add("treemap", tree.values().toString());
        List<String> words = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            words.add(r.word());
        }
        words.sort(Comparator.comparingInt(String::length));
        out.add("stable sort by length", String.join(",", words));
        words.sort(Comparator.comparing((String w) -> w.charAt(0)).thenComparing(String::length));
        out.add("thenComparing", String.join(",", words));
        return out.toString();
    }
}

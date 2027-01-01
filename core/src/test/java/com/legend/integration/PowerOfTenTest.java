package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.exec.Sessions;
import com.legend.testbackend.StorelessRuntime;
import com.legend.testbackend.TestBackend;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Ten to a whole number is the number its text says, on every database and whatever machine it runs on. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class PowerOfTenTest {

    @Test
    void tenToAWholeNumberIsTheNumberItsTextSays() throws Exception {
        TestBackend backend = LaneFloor.backend();
        String rows = IntStream.rangeClosed(-306, 308).mapToObj(String::valueOf).collect(Collectors.joining("\n", "#TDS\nn:Integer\n", "\n#"));
        List<String> wrong = new ArrayList<>();
        try (Sessions.Session session = backend.openSession()) {
            // of a whole number as it is, worked out and summed, and of ten as each kind of number
            Lean.Result read = Lean.run(backend.withStorelessRuntime(""), "|" + rows + "->groupBy(~n, ~total: r|$r.n : y|$y->sum())"
                    + "->extend(~[here: r|10->pow($r.n->toOne()), before: r|10.0->pow($r.n->toOne() - 1), summed: r|10D->pow($r.total->toOne())])"
                    + "->select(~[n, here, before, summed])", StorelessRuntime.RUNTIME, session);
            assertEquals(615, read.rows().size());
            for (List<Object> row : read.rows()) {
                int n = ((Number) row.get(0)).intValue();
                int[] powers = {n, n - 1, n};
                for (int i = 0; i < powers.length; i++) {
                    if (((Number) row.get(i + 1)).doubleValue() != Double.parseDouble("1e" + powers[i])) {
                        wrong.add(read.columns().get(i + 1).name() + " 1e" + powers[i] + " read " + row.get(i + 1));
                    }
                }
            }
        }
        assertEquals(List.of(), wrong, backend.name());
    }
}

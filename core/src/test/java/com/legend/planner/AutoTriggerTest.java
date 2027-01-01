// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.json.Json;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** What a load, a refresh and a deploy go on to: the marked ingests, in their order, from the model alone. What a run of
 *  them does is each runner's (engine-client/test/fixtures/deployment-cases.json). */
class AutoTriggerTest {

    /** An ingest of a view for each of {@code reads}, a dataset or a view of another ingest, or an expression of one. */
    private static String views(String name, String mark, String... reads) {
        StringBuilder out = new StringBuilder("Ingest t::" + name + " " + mark + "\n[\n");
        for (int i = 0; i < reads.length; i++) {
            String read = reads[i].contains("(") || reads[i].startsWith("#") ? reads[i] : "#I{t::" + reads[i] + "}#";
            out.append("  V").append(i).append("( |").append(read).append("->select(~[ID, N])->filter(r|$r.N > 0) )")
                    .append(" pk=[ ID ] writeMode=BatchMilestoned;\n");
        }
        return out.append("]\n").toString();
    }

    /** A function {@code named}, of a value of the type {@code of}, that reads {@code reads}. */
    private static String function(String named, String of, String reads) {
        return "function " + named + "(x: " + of + "[1]): meta::pure::metamodel::relation::Relation<(ID: Integer[1], N:"
                + " Integer)>[1] { #I{t::" + reads + "}#->select(~[ID, N]) }\n";
    }

    private static ModelContext model(String deploys, String... ingests) {
        return calling("", deploys, ingests);
    }

    /** A model whose views may call {@code functions}, those of {@code one} and of {@code two} by their bare names. */
    private static ModelContext calling(String functions, String deploys, String... ingests) {
        return Compiler.compileModel("""
                ###Pure
                %s
                ###Lakehouse
                import one::*;
                import two::*;
                Ingest t::Feed Delta<CSV> writeMode=AppendOnly
                [ D( ID: BigInt[1], N: BigInt ); ]
                Ingest t::Other Delta<CSV> writeMode=AppendOnly
                [ D( ID: BigInt[1], N: BigInt ); ]
                %s
                Deployment t::On { deploys: [ t::Feed, t::Other, %s ]; history: t::History; }

                ###DataProduct
                DataProduct t::Desk
                {
                  title: 'Desk'
                  accessPoints: [ all ('All') [ first ('The first') : LH(|#I{t::First.V0}#) ] ]
                }

                ###Relational
                Database t::Lake ( include Ingest t::Feed )
                Database t::DB ( )

                ###Connection
                RelationalDatabaseConnection t::History
                { store: t::DB; type: DuckDB; specification: DuckDB { path: '/tmp/x.duckdb'; }; auth: Test; }
                """.formatted(functions, String.join("", ingests), deploys));
    }

    private static final String MARKED = "autoTrigger=true";
    private static final DeploymentCommand.AtItsBarrier HAND = DeploymentCommand.AtItsBarrier.REFUSED;

    /** Named out of their order, so that what orders them is what they read. */
    private static final ModelContext CHAIN = model("t::Fourth, t::Third, t::Second, t::First, t::Beside, t::Both, t::Off,"
            + " t::Apart",
            views("First", MARKED, "Feed.D"),
            views("Second", MARKED, "First.V0", "Feed.D"),
            views("Third", "", "Second.V0"),
            views("Fourth", MARKED, "Third.V0"),
            """
            Ingest t::Both Delta<CSV> writeMode=AppendOnly autoTrigger=true
            [
              D( ID: BigInt[1], N: BigInt );
              V0( |#I{t::Both.D}#->select(~[ID, N])->filter(r|$r.N > 0) ) pk=[ ID ] writeMode=BatchMilestoned;
              V1( |#I{t::Both.V0}#->select(~[ID, N]) ) pk=[ ID ] writeMode=BatchMilestoned;
            ]
            """,
            views("Beside", MARKED, "Both.D"),
            views("Off", "autoTrigger=false", "Feed.D"),
            views("Apart", MARKED, "Other.D"),
            views("Undeployed", MARKED, "Feed.D"));

    private static DeploymentCommand load(String ingest) {
        return new DeploymentCommand.Load("t::" + ingest, Map.of(), Map.of(), Set.of(), null, null);
    }

    private static DeploymentCommand refresh(String ingest) {
        return new DeploymentCommand.Refresh("t::" + ingest, Set.of(), null, HAND);
    }

    /** What follows {@code command}, each as its name and what it is after. */
    private static List<String> next(ModelContext ctx, DeploymentCommand command) {
        DeploymentCommand.Next next = DeploymentCommand.next(ctx, "t::On", command);
        assertNull(next.refused());
        return next.commands().stream().map(f -> {
            assertEquals(new DeploymentCommand.Refresh(f.name(), Set.of(), null, HAND), f.command());
            return f.name().substring(3) + " " + f.after().stream().map(a -> a.substring(3)).toList();
        }).toList();
    }

    @Test
    void aLoadGoesOnToTheMarkedIngestsWhoseViewsReadIt() {
        // the fourth through a view of the third, which is not marked: refreshed by hand, and so passed over
        assertEquals(List.of("Fourth []", "First []", "Second [First]"), next(CHAIN, load("Feed")));
        assertEquals(List.of("Apart []"), next(CHAIN, load("Other")));
        // views beside the files their ingest is fed: what reads the files alone is refreshed after them, being behind
        // once their ingest has another batch, but does not wait for them
        assertEquals(List.of("Both []", "Beside []"), next(CHAIN, load("Both")));
        assertEquals(List.of(), next(CHAIN, new DeploymentCommand.Deploy()));
    }

    @Test
    void aRefreshGoesOnToWhatReadsItsViewsAndIsNotRepeated() {
        assertEquals(List.of("Fourth []", "Second []"), next(CHAIN, refresh("First")));
        assertEquals(List.of("Fourth []"), next(CHAIN, refresh("Second")));
        assertEquals(List.of("Fourth []"), next(CHAIN, refresh("Third")));
        assertEquals(List.of(), next(CHAIN, refresh("Fourth")));
        assertEquals(List.of("Beside []"), next(CHAIN, refresh("Both")));
    }

    /** Ingests whose views read each other's have no order, though no view reads itself: named, those alone. */
    @Test
    void markedIngestsThatReadEachOtherAreRefusedByName() {
        String[] ingests = {views("Ahead", MARKED, "Feed.D"), views("Left", MARKED, "Ahead.V0", "Right.V0"),
            views("Right", MARKED, "Left.V0"), views("Behind", MARKED, "Right.V0"), views("Aside", MARKED, "Feed.D")};
        String deploys = "t::Ahead, t::Left, t::Right, t::Behind, t::Aside";
        ModelContext loop = model(deploys, ingests);
        for (DeploymentCommand reaches : List.of(load("Feed"), refresh("Ahead"), refresh("Left"), refresh("Right"))) {
            DeploymentCommand.Next next = DeploymentCommand.next(loop, "t::On", reaches);
            assertEquals(List.of(), next.commands());
            assertEquals("the ingests t::Left and t::Right are marked autoTrigger=true and read each other, so each one's"
                    + " refresh puts another behind: nothing that follows is refreshed. Take the mark off one of them,"
                    + " and refresh that one by hand", Objects.requireNonNull(next.refused()));
        }
        assertEquals(List.of(), next(loop, refresh("Behind")));
        assertEquals(List.of(), next(loop, load("Other")));

        // one of them not marked is refreshed by hand: the rest have an order
        ingests[2] = views("Right", "", "Left.V0");
        ModelContext open = model(deploys, ingests);
        assertEquals(List.of("Ahead []", "Behind []", "Aside []", "Left [Ahead]"), next(open, load("Feed")));
        assertEquals(List.of("Behind []"), next(open, refresh("Left")));
        // of two loops, one is named: taking a mark off opens it
        DeploymentCommand.Next two = DeploymentCommand.next(model("t::Into, t::One, t::Two, t::Three, t::Four",
                views("Into", MARKED, "Four.V0"), views("One", MARKED, "Feed.D", "Two.V0"), views("Two", MARKED, "One.V0"),
                views("Three", MARKED, "Two.V0", "Four.V0"), views("Four", MARKED, "Three.V0")), "t::On", load("Feed"));
        assertEquals("the ingests t::One and t::Two are marked autoTrigger=true and read each other",
                Objects.requireNonNull(two.refused()).split(",")[0]);
        // a refresh is repeated where one that follows puts it behind
        ModelContext again = model("t::One, t::Two, t::Hand", views("One", MARKED, "Feed.D", "Two.V0"),
                views("Two", MARKED, "Hand.V0"), views("Hand", "", "One.V0"));
        assertEquals(List.of("Two []", "One [Two]"), next(again, refresh("One")));
    }

    /** What the command's batch says of itself goes with each refresh whose ingest names the same class, whatever is
     *  between them, and with no other. */
    @Test
    void whatABatchSaysOfItselfGoesOnToTheIngestsOfItsClass() {
        String said = " batchAttributesType=t::Info";
        ModelContext ctx = Compiler.compileModel("""
                ###Pure
                Class t::Info { day: StrictDate[1]; }
                Class t::Else { day: StrictDate[1]; }
                ###Lakehouse
                Ingest t::Feed Delta<CSV> writeMode=AppendOnly%s
                [ D( ID: BigInt[1], N: BigInt ); ]
                %s
                Deployment t::On { deploys: [ t::Feed, t::Same, t::None, t::Other, t::Last ]; history: t::History; }
                ###Relational
                Database t::DB ( )
                ###Connection
                RelationalDatabaseConnection t::History
                { store: t::DB; type: DuckDB; specification: DuckDB { path: '/tmp/x.duckdb'; }; auth: Test; }
                """.formatted(said, views("Same", MARKED + said, "Feed.D") + views("None", MARKED, "Same.V0")
                        + views("Other", MARKED + " batchAttributesType=t::Else", "Feed.D")
                        + views("Last", MARKED + said, "None.V0")));
        Json.Obj day = Json.parseObject("{\"day\": \"2026-12-24\"}");
        for (DeploymentCommand command : List.of(new DeploymentCommand.Load("t::Feed", Map.of(), Map.of(), Set.of(), null, day),
                new DeploymentCommand.Refresh("t::Same", Set.of(), day, HAND))) {
            for (DeploymentCommand.Follower f : DeploymentCommand.next(ctx, "t::On", command).commands()) {
                assertEquals(f.name().equals("t::Same") || f.name().equals("t::Last") ? day : null,
                        f.command().attributes(), f.name());
            }
        }
    }

    /** A refresh a run goes on to waits where its ingest has a barrier: its author said when its views are refreshed. */
    @Test
    void aRefreshThatFollowsWaitsAtItsBarrier() {
        ModelContext ctx = model("t::First, t::Apart", views("First", MARKED + " barrier={latest | $latest->filter(r|"
                + "!$r.is_new)->size() == 0}", "Feed.D"), views("Apart", MARKED, "Feed.D"));
        assertEquals(List.of(new DeploymentCommand.Refresh("t::First", Set.of(), null, DeploymentCommand.AtItsBarrier.WAITS),
                new DeploymentCommand.Refresh("t::Apart", Set.of(), null, HAND)), DeploymentCommand.next(ctx, "t::On",
                        load("Feed")).commands().stream().map(DeploymentCommand.Follower::command).toList());
    }

    /** What a view reads is found wherever its function reads it: through a store, an access point and a function. */
    @Test
    void whatAViewReadsIsFoundWhereverItIsRead() {
        ModelContext ctx = model("t::First, t::Point, t::Called, t::Desk",
                views("First", MARKED, "#>{t::Lake.D}#"),
                views("Point", MARKED, "#P{t::Desk.first}#"),
                views("Called", MARKED, "#I{t::Other.D|metadata}#->extend(~[ID: r|$r.table_batch_id, N: r|1])"));
        assertEquals(List.of("First []", "Point [First]"), next(ctx, load("Feed")));
        assertEquals(List.of("Called []"), next(ctx, load("Other")));
    }

    /** A view reads what the function that each call is of reads, however it is named, and not what another of its name
     *  does: neither an ingest it waits for nor a loop is made of that one's. */
    @Test
    void aCallReadsWhatItsOwnFunctionReads() {
        String functions = function("one::pick", "Integer", "Feed.D") + function("one::pick", "String", "Other.D")
                + function("one::far", "Integer", "Feed.D") + function("two::far", "String", "Other.D");
        for (String call : List.of("one::pick(1)", "far(1)", "one::pick_Integer_1__Relation_1_(1)",
                "one::pick_Integer_1__Relation_1_->eval(1)", "one::pick('a')->filter(x|false)->concatenate(far(1))")) {
            ModelContext ctx = calling(functions, "t::Calls", views("Calls", MARKED, call));
            assertEquals(List.of("Calls []"), next(ctx, load("Feed")), call);
            assertEquals(call.contains("'a'") ? List.of("Calls []") : List.of(), next(ctx, load("Other")), call);
        }
        // the function of the same name reads what reads this view's ingest
        ModelContext ctx = calling(function("one::pick", "Integer", "Feed.D") + function("one::pick", "String",
                "Reader.V0"), "t::Reader, t::Calls", views("Calls", MARKED, "one::pick(1)"), views("Reader", MARKED,
                        "Calls.V0"));
        assertEquals(List.of("Calls []", "Reader [Calls]"), next(ctx, load("Feed")));
        assertEquals(List.of(), next(ctx, refresh("Reader")));
    }

    /** A view whose typing is refused is gone on to from what its text names: its refresh says why. It lands nothing, so
     *  what it would read is not waited for, nor makes a loop. */
    @Test
    void aViewThatIsRefusedIsGoneOnTo() {
        for (String refused : List.of("#I{t::Feed.D}#->select(~[NOPE])", "one::pick(1)->select(~[NOPE])")) {
            ModelContext ctx = calling(function("one::pick", "Integer", "Feed.D"), "t::Reader, t::Refused, t::Apart",
                    views("Refused", MARKED, refused, "#I{t::Reader.V0}#->select(~[NOPE])", "Feed.D"),
                    views("Reader", MARKED, "Refused.V2"), views("Apart", MARKED, "Other.D"));
            assertEquals(List.of("Refused []", "Reader [Refused]"), next(ctx, load("Feed")), refused);
            assertEquals(List.of("Apart []"), next(ctx, load("Other")), refused);
        }
    }
}

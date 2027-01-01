// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.javaclasses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** With json=jackson, Jackson itself reads the model's names into the generated classes and writes them back: the
 *  class of an object by its path, a name Java cannot spell, an enumeration's value as the model has it. */
class JacksonRoundTripTest {

    private static final String PUPPY = """
            {"@type":"zoo::Puppy","id":1,"name":"rex","tags":["a","b"],"color":"dark blue","label":"L","weight":2.5,
             "good":true,"legs":4,"toys":[{"label":"ball","squeaks":true}],"pair":[1,2],"upTo":[],"kind":"RED",
             "odd name":"x","class":"c","int":3,"ageWeeks":9}""";

    private static void roundTrips(Map<String, String> settings, String expectedClass) throws Exception {
        Map<String, String> asked = new LinkedHashMap<>(settings);
        asked.putAll(Map.of("json", "jackson", "json-include", "non-null", "equality", "all"));
        // java.time needs Jackson's own module for it, which is not on this class path: dates are read as text
        asked.putAll(Map.of("type.StrictDate", "java.lang.String", "type.DateTime", "java.lang.String",
                "type.Date", "java.lang.String"));
        Map<String, String> sources = new TreeMap<>(Javac.STUBS);
        sources.putAll(Zoo.generate(asked));
        var out = Files.createTempDirectory("javaclasses-json");
        assertEquals(List.of(), Javac.compile(sources, 17, out));
        ClassLoader zoo = Javac.loader(out);
        ObjectMapper mapper = new ObjectMapper();
        Object read = mapper.readValue(PUPPY, zoo.loadClass("zoo.Animal"));
        assertEquals(expectedClass, read.getClass().getName(), "the class the JSON names, read as its supertype");
        String written = mapper.writeValueAsString(read);
        JsonNode tree = mapper.readTree(written);
        assertEquals("zoo::Puppy", tree.get("@type").asText(), written);
        assertEquals("x", tree.get("odd name").asText(), written);
        assertEquals("c", tree.get("class").asText(), written);
        assertEquals("dark blue", tree.get("color").asText(), written);
        assertEquals("ball", tree.get("toys").get(0).get("label").asText(), written);
        assertEquals(9, tree.get("ageWeeks").asInt(), written);
        assertTrue(!tree.has("nickname"), "a value that is absent is not written: " + written);
        assertEquals(read, mapper.readValue(written, zoo.loadClass("zoo.Animal")), "what is written reads back equal");
        // an object read as its own class needs no class named in the JSON
        Object toy = mapper.readValue("{\"label\":\"bone\"}", zoo.loadClass("zoo.Toy"));
        assertEquals("{\"label\":\"bone\"}", mapper.writeValueAsString(toy).replace(",\"friends\":[]", "")
                .replace(",\"pets\":[]", ""));
    }

    @Test
    void aBeanRoundTrips() throws Exception {
        roundTrips(Map.of(), "zoo.Puppy");
    }

    @Test
    void anImmutableClassRoundTrips() throws Exception {
        roundTrips(Map.of("preset", "immutable", "validate", "multiplicity"), "zoo.Puppy");
    }

    @Test
    void aRecordBehindItsInterfaceRoundTrips() throws Exception {
        roundTrips(Map.of("preset", "record"), "zoo.PuppyImpl");
    }

    @Test
    void anImplementationBehindItsInterfaceRoundTrips() throws Exception {
        roundTrips(Map.of("style", "immutable", "inheritance", "interfaces", "primitives", "true"), "zoo.PuppyImpl");
        roundTrips(Map.of("style", "bean", "inheritance", "interfaces", "accessors", "fluent"), "zoo.PuppyImpl");
        roundTrips(Map.of("preset", "record", "accessors", "bean", "inheritance", "interfaces"), "zoo.PuppyImpl");
    }
}

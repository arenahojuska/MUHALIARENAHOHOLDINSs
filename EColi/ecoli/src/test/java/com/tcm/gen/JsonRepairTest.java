package com.tcm.gen;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** JsonRepair only cuts and closes – it never invents data. */
class JsonRepairTest {

    @Test
    void fencesTextAroundAndTrailingCommasAreRemoved() {
        JsonNode n = JsonRepair.repair("Here you go:\n```json\n{\"requirements\": [{\"title\": \"A\"},], \"questions\": [],}\n```\nThanks!");
        assertNotNull(n);
        assertEquals("A", n.path("requirements").path(0).path("title").asText());
        assertEquals(1, n.path("requirements").size());
    }

    @Test
    void aCutOffAnswerKeepsOnlyTheFinishedItems() {
        String cut = "{\"testCases\": [{\"title\": \"Valid file uploads\", \"steps\": [{\"action\": \"Upload\", \"expected\": \"Uploaded\"}]},"
                + " {\"title\": \"Big file is rejected\", \"steps\": [{\"action\": \"Choose big.xlsx\", \"expected\": \"Sel";
        JsonNode n = JsonRepair.repair(cut);
        assertNotNull(n);
        assertEquals(1, n.path("testCases").size(), "the half-written test case is dropped whole");
        assertEquals("Valid file uploads", n.path("testCases").path(0).path("title").asText());
        assertFalse(n.toString().contains("Big file"), "nothing of the unfinished item is kept");
    }

    @Test
    void cutInsideASecondListKeepsTheFirstListAndClosesTheSecond() {
        JsonNode n = JsonRepair.repair("{\"requirements\": [{\"title\": \"A\"}, {\"title\": \"B\"}], \"questions\": [\"Is it 5 MB?\", \"Wha");
        assertNotNull(n);
        assertEquals(2, n.path("requirements").size());
        assertEquals(1, n.path("questions").size());
        assertEquals("Is it 5 MB?", n.path("questions").path(0).asText());
    }

    @Test
    void nothingIsInvented() {
        // cut right after an opening item: no empty {} item is added
        JsonNode n = JsonRepair.repair("{\"testCases\": [{\"title\": \"A\"}, {");
        assertEquals("{\"testCases\":[{\"title\":\"A\"}]}", n.toString());
        // cut right at the start of the list: the list is closed empty
        assertEquals("{\"testCases\":[]}", JsonRepair.repair("{\"testCases\": [").toString());
    }

    @Test
    void validJsonIsReturnedAsItIs_andHopelessTextGivesNull() {
        assertEquals("{\"a\":[1,2]}", JsonRepair.repair("{\"a\": [1, 2]} trailing words").toString());
        assertNull(JsonRepair.repair(""));
        assertNull(JsonRepair.repair("Sorry, I can't help with that."));
        assertNull(JsonRepair.repair(null));
    }

    @Test
    void quotesAndBracketsInsideStringsDontConfuseIt() {
        JsonNode n = JsonRepair.repair("{\"steps\": [{\"action\": \"Type \\\"a, b]\\\" into Name\"}, {\"action\": \"Click {Save");
        assertNotNull(n);
        assertEquals(1, n.path("steps").size());
        assertEquals("Type \"a, b]\" into Name", n.path("steps").path(0).path("action").asText());
    }
}

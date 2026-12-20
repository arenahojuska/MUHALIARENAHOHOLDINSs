package com.tcm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tcm.excel.SheetData;
import com.tcm.excel.TestCaseExtractor;
import com.tcm.model.Status;
import com.tcm.model.Suite;
import com.tcm.model.User;
import com.tcm.service.AuthException;
import com.tcm.service.SessionService;
import com.tcm.service.SuiteService;
import com.tcm.service.UserService;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Accounts, sessions and per-user suites. Run with: mvn test */
class AccountsTest {

    private static final String TEMP = "Welcome@TestFlow1";

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static <T extends Throwable> T expect(Class<T> type, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t);
        }
        throw new AssertionError("expected " + type.getSimpleName());
    }

    private static TestCaseExtractor.Result twoTests() {
        List<List<String>> rows = List.of(
                List.of("ID", "Title", "Expected Result"),
                List.of("TC-1", "Login works", "Dashboard opens"),
                List.of("TC-2", "Logout works", "Login page opens"));
        return new TestCaseExtractor().extract(List.of(new SheetData("S", rows)));
    }

    @Test
    void fiveAccountsAreCreated_withArenahoFirst_andMustChangePassword() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        UserService users = new UserService(mapper, dir.toString(), TEMP);
        assertEquals(5, users.all().size());
        User first = users.all().get(0);
        assertEquals("Arenaho Muhali", first.getName());
        assertEquals("arenaho.muhali@testflow.local", first.getEmail());
        assertEquals("AM", first.initials());
        assertTrue(first.isMustChangePassword());
        String json = Files.readString(dir.resolve("users.json"));
        assertFalse(json.contains(TEMP), "the temporary password must not be stored as text");
    }

    @Test
    void signIn_wrongPassword_lockout_andPasswordChange() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        UserService users = new UserService(mapper, dir.toString(), TEMP);

        User u = users.authenticate("Maria.Doe@testflow.local", TEMP); // email is not case-sensitive
        assertEquals("Maria Doe", u.getName());

        AuthException wrong = expect(AuthException.class, () -> users.authenticate("maria.doe@testflow.local", "nope"));
        assertEquals(401, wrong.getStatus());

        expect(IllegalArgumentException.class, () -> users.changePassword(u.getId(), TEMP, "short1"));
        expect(IllegalArgumentException.class, () -> users.changePassword(u.getId(), TEMP, "onlyletters"));
        expect(IllegalArgumentException.class, () -> users.changePassword(u.getId(), TEMP, TEMP));
        expect(IllegalArgumentException.class, () -> users.changePassword(u.getId(), "wrong-current", "Testing123"));
        users.changePassword(u.getId(), TEMP, "Testing123");
        assertFalse(users.byId(u.getId()).get().isMustChangePassword());
        expect(AuthException.class, () -> users.authenticate("maria.doe@testflow.local", TEMP));
        assertEquals("Maria Doe", users.authenticate("maria.doe@testflow.local", "Testing123").getName());

        // The new password survives a restart
        UserService again = new UserService(mapper, dir.toString(), TEMP);
        assertEquals("Maria Doe", again.authenticate("maria.doe@testflow.local", "Testing123").getName());

        // Five wrong passwords lock the account for a few minutes, even with the right password
        for (int i = 0; i < 5; i++) expect(AuthException.class, () -> again.authenticate("maria.doe@testflow.local", "bad"));
        AuthException locked = expect(AuthException.class, () -> again.authenticate("maria.doe@testflow.local", "Testing123"));
        assertEquals(429, locked.getStatus());
    }

    @Test
    void sessions_resolve_endAndEndOthers() {
        SessionService sessions = new SessionService();
        String a = sessions.create("u1");
        String b = sessions.create("u1");
        assertNotEquals(a, b);
        assertEquals("u1", sessions.resolve(a));
        assertNull(sessions.resolve("made-up-token"));
        sessions.endOthers("u1", a);
        assertEquals("u1", sessions.resolve(a));
        assertNull(sessions.resolve(b));
        sessions.end(a);
        assertNull(sessions.resolve(a));
    }

    @Test
    void eachUserOnlySeesAndChangesTheirOwnSuites() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        SuiteService suites = new SuiteService(mapper, dir.toString(), "u1");
        Suite mine = suites.importParsed("u1", "Mine.xlsx", twoTests());
        Suite theirs = suites.importParsed("u2", "Theirs.xlsx", twoTests());

        assertEquals(List.of(mine.getId()), suites.all("u1").stream().map(Suite::getId).toList());
        assertEquals(List.of(theirs.getId()), suites.all("u2").stream().map(Suite::getId).toList());
        assertTrue(suites.get(theirs.getId(), "u1").isEmpty());

        // u1 can't change, rename, reset or delete u2's suite
        expect(java.util.NoSuchElementException.class,
                () -> suites.markOutcome("u1", theirs.getId(), List.of(1), Status.PASS, "Arenaho Muhali"));
        expect(java.util.NoSuchElementException.class, () -> suites.rename("u1", theirs.getId(), "Hacked"));
        expect(java.util.NoSuchElementException.class, () -> suites.resetResults("u1", theirs.getId()));
        assertEquals(0, suites.deleteMany("u1", List.of(theirs.getId())));
        assertTrue(suites.get(theirs.getId(), "u2").isPresent());

        // "Tested by" is the signed-in user's name
        suites.markOutcome("u1", mine.getId(), List.of(1), Status.PASS, "Arenaho Muhali");
        assertEquals("Arenaho Muhali", suites.get(mine.getId(), "u1").get().getTestCases().get(0).getExecutedBy());
        SuiteService.Stats st = suites.stats("u1", "Arenaho Muhali");
        assertEquals(1, st.suites());
        assertEquals(2, st.testPoints());
        assertEquals(1, st.passed());
        assertEquals(1, st.executedByMe());
    }

    @Test
    void suitesFromBeforeAccounts_goToTheFirstUser() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        Files.writeString(dir.resolve("suites.json"),
                "[{\"id\":\"old1\",\"name\":\"Old suite\",\"fileName\":\"old.xlsx\",\"testCases\":[]}]");
        SuiteService suites = new SuiteService(mapper, dir.toString(), "u1");
        assertTrue(suites.get("old1", "u1").isPresent());
        assertTrue(suites.get("old1", "u2").isEmpty());
        assertTrue(Files.readString(dir.resolve("suites.json")).contains("\"ownerId\" : \"u1\""));
    }

    @Test
    void accountsFromTheQisVersion_getTheNewEmailsAndTemporaryPassword_butKeepTheirOwnPasswords() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        // Start as the old version did: @qis.local emails and the old temporary password
        UserService old = new UserService(mapper, dir.toString(), "Welcome@QIS1");
        String json = Files.readString(dir.resolve("users.json")).replace("@testflow.local", "@qis.local");
        Files.writeString(dir.resolve("users.json"), json);
        old = new UserService(mapper, dir.toString(), "Welcome@QIS1");
        old.changePassword("u2", "Welcome@QIS1", "JohnOwn123"); // John already chose his own

        UserService now = new UserService(mapper, dir.toString(), TEMP);
        assertEquals("maria.doe@testflow.local", now.byId("u3").get().getEmail());
        assertEquals("Maria Doe", now.authenticate("maria.doe@testflow.local", TEMP).getName(), "new temporary password");
        expect(AuthException.class, () -> now.authenticate("thabo.nkosi@testflow.local", "Welcome@QIS1"));
        assertEquals("John Smith", now.authenticate("john.smith@testflow.local", "JohnOwn123").getName(), "own password kept");
        assertEquals("John Smith", now.authenticate("john.smith@qis.local", "JohnOwn123").getName(), "old email still works");
        assertFalse(Files.readString(dir.resolve("users.json")).contains("@qis.local"));
    }
}

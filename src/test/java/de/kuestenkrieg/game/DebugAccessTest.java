package de.kuestenkrieg.game;

import dev.meak.UserContext;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DebugAccessTest {
    private static UserContext user(boolean authenticated, Set<String> roles) {
        return new UserContext() {
            public Locale getLocale() { return Locale.GERMAN; }
            public ZoneId getZoneId() { return ZoneId.of("Europe/Berlin"); }
            public String getClientId() { return "client"; }
            public String getUserId() { return authenticated ? "someone" : null; }
            public Set<String> getRoles() { return roles; }
            public boolean isAuthenticated() { return authenticated; }
        };
    }

    @Test void onlyALoggedInAdministratorCounts() {
        assertFalse(DebugAccess.isAdmin(null), "no user");
        assertFalse(DebugAccess.isAdmin(user(false, Set.of())), "player");
        assertFalse(DebugAccess.isAdmin(user(false, Set.of("ADMIN"))), "role without login");
        assertFalse(DebugAccess.isAdmin(user(true, Set.of("USER"))), "other role");
        assertTrue(DebugAccess.isAdmin(user(true, Set.of("ADMIN"))), "administrator");
    }

    @Test void theCheckAnswers204OnlyForTheAdministrator() {
        assertEquals(403, new DebugAccess().check(null).getStatusCode());
        assertEquals(403, new DebugAccess().check(user(false, Set.of())).getStatusCode());
        assertEquals(204, new DebugAccess().check(user(true, Set.of("ADMIN"))).getStatusCode());
    }

    @Test void playersGetNoDebugData() {
        var controller = new SeaBattleClientController(null, null, null, null, null, null, null, null, null);
        assertEquals(403, controller.getBotNavigationDebug(user(false, Set.of())).getStatusCode(), "bot plans");
        assertEquals(403, controller.getWaterPoints(user(false, Set.of())).getStatusCode(), "water points");
        assertEquals(403, controller.getSpawnWaterPoints(user(false, Set.of())).getStatusCode(), "spawn points");
        assertEquals(403, controller.getRespawnCandidates(user(false, Set.of())).getStatusCode(), "respawn candidates");
    }
}

package de.kuestenkrieg.game;

import dev.meak.UserContext;
import dev.meak.http.*;

/**
 * The debug map and its teleport belong to the administrator only: the browser must carry a valid
 * admin login (the MEAK login cookie of /admin). Players without it get no debug map, and a debug
 * teleport from them counts as an ordinary move, so the plausibility check stays on.
 * The user comes in as the request's UserContext parameter (MEAK 0.8.0), never from UserContext.getInstance():
 * with MEAK 0.7.1 that static call returned an earlier request's user in plain controllers.
 */
@Controller
public class DebugAccess {
    static final String PATH = "/game/debug-access";

    /** 204 for the administrator, 403 for everyone else: the client opens the debug map only on 204. */
    @Get(PATH)
    public ResponseEntity<?> check(UserContext user) {
        return isAdmin(user) ? ResponseEntity.noContent() : ResponseEntity.status(403, "Admin only");
    }

    static boolean isAdmin(UserContext user) {
        return user != null && user.isAuthenticated() && user.getRoles() != null && user.getRoles().contains("ADMIN");
    }
}

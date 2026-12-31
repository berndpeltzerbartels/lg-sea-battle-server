package de.kuestenkrieg.game;

import dev.meak.http.*;
import de.kuestenkrieg.webapp.account.Account;
import de.kuestenkrieg.webapp.account.AccountService;
import de.kuestenkrieg.webapp.game.GameService;
import de.kuestenkrieg.webapp.playsession.PlaySessionService;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.Logger;

@Controller
@PublicResources("/sea-battle-client")
public class SeaBattleClientController {

    private static final Logger LOGGER = Logger.getLogger(SeaBattleClientController.class.getName());
    private static final int MAX_CLIENT_ERRORS = 50;
    private static final String CLIENT_INDEX_RESOURCE = "/sea-battle-client/index.html";
    private static final List<ClientErrorReport> RECENT_CLIENT_ERRORS = new ArrayList<>();

    private final GameStateService gameStateService;
    private final SseEndpoint sseEndpoint;
    private final SeaBattleEventService eventService;
    private final SeaBattlePlayerRegistry playerRegistry;
    private final AccountService accountService;
    private final GameService gameService;
    private final PlaySessionService playSessionService;
    private final SeaBattleDiagnosticsService diagnosticsService;
    private final CrewService crew;

    public SeaBattleClientController(GameStateService gameStateService,
                                     SseEndpoint sseEndpoint, SeaBattleEventService eventService,
                                     SeaBattlePlayerRegistry playerRegistry,
                                     AccountService accountService,
                                     GameService gameService,
                                     PlaySessionService playSessionService,
                                     SeaBattleDiagnosticsService diagnosticsService, CrewService crew) {
        this.gameStateService = gameStateService;
        this.sseEndpoint = sseEndpoint;
        this.eventService = eventService;
        this.playerRegistry = playerRegistry;
        this.accountService = accountService;
        this.gameService = gameService;
        this.playSessionService = playSessionService;
        this.diagnosticsService = diagnosticsService;
        this.crew = crew;
    }

    @Get("/")
    public ResponseEntity<?> redirectToStartPage() {
        return ResponseEntity.redirect("/portal.html");
    }

    @Get("/index.html")
    public ResponseEntity<?> redirectLegacyIndexPage() {
        return ResponseEntity.redirect("/portal.html");
    }

    @Get("/sea-battle")
    public ResponseEntity<?> redirectToClientApp() {
        return ResponseEntity.redirect("/app");
    }

    @Get("/start.htm")
    public ResponseEntity<?> redirectLegacyStartPage() {
        return ResponseEntity.redirect("/start.html");
    }

    @Get("/app")
    @Produces(ContentType.TEXT_HTML_UTF8)
    public ResponseEntity<String> getClientApp() {
        try (InputStream input = SeaBattleClientController.class.getResourceAsStream(CLIENT_INDEX_RESOURCE)) {
            if (input == null) {
                return ResponseEntity.notFound();
            }
            return ResponseEntity.ok(new String(input.readAllBytes(), StandardCharsets.UTF_8))
                    .addHeader("Cache-Control", "no-store");
        } catch (IOException e) {
            LOGGER.warning(() -> "Could not load Sea Battle client resource " + CLIENT_INDEX_RESOURCE + ": " + e.getMessage());
            return ResponseEntity.status(500, "Could not load Sea Battle client resource.");
        }
    }

    @Get("/game/world")
    @Produces(ContentType.JSON_UTF8)
    public WorldMap getWorld() {
        return gameStateService.worldMap();
    }

    @Get("/game/config")
    @Produces(ContentType.JSON_UTF8)
    public SeaBattleGameConfig getGameConfig() {
        return SeaBattleGameConfig.current();
    }

    // The debug map's data (bot plans, water and spawn points) is for the administrator only, see DebugAccess.
    @Get("/game/debug/bot-navigation")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> getBotNavigationDebug(dev.meak.UserContext user) { return adminOnly(user, () -> gameStateService.botNavigationDebug()); }

    @Get("/game/debug/spawn-water-points")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> getSpawnWaterPoints(dev.meak.UserContext user) { return adminOnly(user, () -> gameStateService.spawnWaterPoints()); }

    @Get("/game/debug/water-points")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> getWaterPoints(dev.meak.UserContext user) { return adminOnly(user, () -> gameStateService.waterPoints()); }

    @Get("/game/debug/respawn-candidates")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> getRespawnCandidates(dev.meak.UserContext user) { return adminOnly(user, () -> gameStateService.respawnCandidates()); }

    private static ResponseEntity<?> adminOnly(dev.meak.UserContext user, java.util.function.Supplier<?> body) {
        return DebugAccess.isAdmin(user) ? ResponseEntity.ok(body.get()) : ResponseEntity.status(403, "Admin only");
    }

    @Get("/game/state")
    @Produces(ContentType.JSON_UTF8)
    public GameSnapshot getGameState() {
        return gameStateService.snapshot();
    }

    @Get("/game/session/{playerId}")
    public ResponseEntity<?> getPlayerSession(@PathVariable("playerId") String playerId) {
        return isRegistered(playerId)
                ? ResponseEntity.noContent()
                : ResponseEntity.status(403, "Player is not registered");
    }

    @Get("/game/session/account/{accountId}")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> getPlayerSessionByAccount(@PathVariable("accountId") String accountId) {
        return accountService.findAccountById(accountId)
                .<ResponseEntity<?>>map(this::activeSession)
                .orElseGet(() -> ResponseEntity.status(403, "Account is not registered"));
    }

    @Post("/game/start")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> startGame(@RequestBody StartGameRequest request) {
        String accountId = request.accountId() == null || request.accountId().isBlank()
                ? UUID.randomUUID().toString()
                : request.accountId();
        Account account = new Account(
                accountId,
                normalizeName(request.nickname()),
                request.alias() == null ? "" : request.alias().trim().toUpperCase(Locale.ROOT),
                request.team() == null ? "" : request.team().trim().toLowerCase(Locale.ROOT),
                request.email() == null || request.email().isBlank() ? null : request.email().trim()
        );
        String vehicleType = normalizeVehicleType(request.vehicleType());
        if (account.nickname().length() < 2 || account.alias().isBlank() || account.alias().length() > 5
                || (!"light".equals(account.team()) && !"dark".equals(account.team()))) {
            return ResponseEntity.status(400, "Invalid player registration");
        }
        if (playerRegistry.isAliasRegisteredForOtherAccount(account.alias(), accountId)
                || playSessionService.isAliasActiveForOtherAccount(gameService.activeGameId(), account.alias(), accountId)) {
            return ResponseEntity.status(409, "Alias is already active");
        }
        accountService.saveAccount(account);
        String playerId;
        try {
            playerId = crew.startOwnShip(account, vehicleType);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(409, e.getMessage());
        }
        PlayerLogin player = new PlayerLogin(playerId, account.alias(), account.team());
        return ResponseEntity.ok(new StartGameResponse(accountId, player));
    }

    @Post("/game/player-state")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> updatePlayerState(@RequestBody PlayerStateUpdate update, dev.meak.UserContext user) {
        if (crew.managed(update.playerId())) return ResponseEntity.status(409, "Use crew motion or aim endpoint");
        String teamId = teamIdFor(update.playerId());
        if (teamId == null) {
            diagnosticsService.logRejectedRequest("player-state", update.playerId(), "not-registered");
            return ResponseEntity.status(403, "Player is not registered");
        }
        return ResponseEntity.ok(gameStateService.updatePlayerState(new PlayerStateUpdate(
                update.playerId(),
                teamId,
                update.x(),
                update.z(),
                update.heading(),
                update.speed(),
                update.turnVelocity(),
                update.engineOrder(),
                update.rudderDegrees(),
                update.clientTime(),
                update.debugTeleport() && DebugAccess.isAdmin(user),
                update.vehicleType(),
                update.y(),
                update.verticalSpeed(),
                update.flakYaw(),
                update.flakPitch(),
                update.cannonYaw(),
                update.cannonPitch(),
                update.depthState()
        )));
    }

    @Post("/game/fire-torpedo")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> fireTorpedo(@RequestBody FireTorpedoRequest request) {
        if (crew.managed(request.playerId())) return ResponseEntity.status(409, "Use crew torpedo endpoint");
        String teamId = teamIdFor(request.playerId());
        if (teamId == null) {
            diagnosticsService.logRejectedRequest("fire", request.playerId(), "not-registered");
            return ResponseEntity.status(403, "Player is not registered");
        }
        GameSnapshot before = gameStateService.snapshot();
        GameSnapshot after = gameStateService.fireTorpedo(new FireTorpedoRequest(
                request.playerId(),
                teamId,
                request.vehicleType(),
                request.x(),
                request.z(),
                request.heading(),
                request.speed(),
                request.turnVelocity(),
                request.engineOrder(),
                request.rudderDegrees(),
                request.y(),
                request.verticalSpeed(),
                request.tubeSide(),
                request.clientTime(),
                request.depthState()
        ));
        diagnosticsService.logFireRequest(request.playerId(), teamId, before, after, "ok");
        return ResponseEntity.ok(after);
    }

    @Post("/game/drop-bomb")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> dropBomb(@RequestBody BombDropRequest request) {
        if (crew.managed(request.playerId())) return ResponseEntity.status(409, "Vehicle crew cannot drop aircraft bombs");
        String teamId = teamIdFor(request.playerId());
        if (teamId == null) {
            diagnosticsService.logRejectedRequest("drop-bomb", request.playerId(), "not-registered");
            return ResponseEntity.status(403, "Player is not registered");
        }
        return ResponseEntity.ok(gameStateService.dropBomb(new BombDropRequest(
                request.playerId(),
                teamId,
                request.x(),
                request.y(),
                request.z(),
                request.heading(),
                request.speed(),
                request.turnVelocity(),
                request.verticalSpeed(),
                request.vehicleType()
        )));
    }

    @Post("/game/fire-flak")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> fireFlak(@RequestBody FlakFireRequest request) {
        if (crew.managed(request.playerId())) return ResponseEntity.status(409, "Use crew flak endpoint");
        String teamId = teamIdFor(request.playerId());
        if (teamId == null) {
            diagnosticsService.logRejectedRequest("fire-flak", request.playerId(), "not-registered");
            return ResponseEntity.status(403, "Player is not registered");
        }
        return ResponseEntity.ok(gameStateService.fireFlak(new FlakFireRequest(
                request.playerId(),
                teamId,
                request.shipId(),
                request.x(),
                request.y(),
                request.z(),
                request.vx(),
                request.vy(),
                request.vz(),
                request.weaponYaw(),
                request.weaponPitch()
        )));
    }

    @Post("/game/fire-cannon")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> fireCannon(@RequestBody FlakFireRequest request) {
        if (crew.managed(request.playerId())) return ResponseEntity.status(409, "Use crew cannon endpoint");
        String teamId = teamIdFor(request.playerId());
        if (teamId == null) {
            diagnosticsService.logRejectedRequest("fire-cannon", request.playerId(), "not-registered");
            return ResponseEntity.status(403, "Player is not registered");
        }
        return ResponseEntity.ok(gameStateService.fireCannon(new FlakFireRequest(
                request.playerId(),
                teamId,
                request.shipId(),
                request.x(),
                request.y(),
                request.z(),
                request.vx(),
                request.vy(),
                request.vz(),
                request.weaponYaw(),
                request.weaponPitch()
        )));
    }

    @Post("/game/report-plane-hit")
    @Produces(ContentType.JSON_UTF8)
    public ResponseEntity<?> reportPlaneHit(@RequestBody ClientPlaneHitRequest request) {
        if (crew.managed(request.playerId())) return ResponseEntity.status(409, "Use crew hit endpoint");
        String teamId = teamIdFor(request.playerId());
        if (teamId == null) {
            diagnosticsService.logRejectedRequest("report-plane-hit", request.playerId(), "not-registered");
            return ResponseEntity.status(403, "Player is not registered");
        }
        return ResponseEntity.ok(gameStateService.reportClientPlaneHit(new ClientPlaneHitRequest(
                request.playerId(),
                teamId,
                request.shipId(),
                request.targetShipId(),
                request.weaponType(),
                request.x(),
                request.y(),
                request.z()
        )));
    }

    @Post("/game/reset")
    @Produces(ContentType.JSON_UTF8)
    public GameSnapshot resetGame(@RequestBody ResetGameRequest request) {
        return gameStateService.reset(request);
    }

    @Post("/game/test-scenario")
    @Produces(ContentType.JSON_UTF8)
    public GameSnapshot resetToTestScenario(@RequestBody ScenarioGameRequest request) {
        return gameStateService.resetToScenario(request);
    }

    @Get("/game/version")
    @Produces(ContentType.JSON_UTF8)
    public BuildInfo getBuildInfo() {
        return loadBuildInfo();
    }

    @Post("/game/client-error")
    public ResponseEntity<?> reportClientError(@RequestBody ClientErrorReport report) {
        if (report == null) {
            LOGGER.warning("Sea Battle client error report was empty");
            return ResponseEntity.noContent();
        }
        rememberClientError(report);
        LOGGER.warning(() -> "Sea Battle client error"
                + " type=" + safe(report.type())
                + " message=" + safe(report.message())
                + " source=" + safe(report.source())
                + " line=" + report.line()
                + " column=" + report.column()
                + " screen=" + safe(report.screen())
                + " viewport=" + safe(report.viewport())
                + " url=" + safe(report.url())
                + " userAgent=" + safe(report.userAgent())
                + " stack=" + safe(report.stack()));
        return ResponseEntity.noContent();
    }

    @Post("/game/client-performance")
    public ResponseEntity<?> reportClientPerformance(@RequestBody ClientDiagnosticsReport report) {
        diagnosticsService.logClientDiagnostics(report);
        return ResponseEntity.noContent();
    }

    @Post("/game/client-event")
    public ResponseEntity<?> reportClientEvent(@RequestBody ClientGameEventReport report) {
        diagnosticsService.logClientGameEvent(report);
        return ResponseEntity.noContent();
    }

    @Get("/game/client-errors")
    @Produces(ContentType.JSON_UTF8)
    public List<ClientErrorReport> getClientErrors() {
        synchronized (RECENT_CLIENT_ERRORS) {
            return List.copyOf(RECENT_CLIENT_ERRORS);
        }
    }

    @Get("/game/events/{playerId}")
    public void subscribeToGameEvents(@PathVariable("playerId") String playerId,
                                      HttpRequest request,
                                      HttpResponse response) {
        if (playerId == null || playerId.isBlank()) {
            response.setStatusCode(400);
            response.setBody("Missing playerId");
            return;
        }
        if (!isRegistered(playerId)) {
            response.setStatusCode(403);
            response.setBody("Player is not registered");
            return;
        }

        sseEndpoint.open(request, response, emitter -> {
            eventService.register(playerId, emitter);
            emitter.send(": connected\n\n").whenComplete((ignored, throwable) -> {
                if (throwable != null) {
                    eventService.unregister(playerId, emitter);
                }
            });
        }, emitter -> eventService.unregister(playerId, emitter));
    }

    private boolean isRegistered(String playerId) {
        return playerRegistry.isRegisteredPlayer(playerId);
    }

    private ResponseEntity<?> startOrFindSession(Account account) {
        String initials = account.alias() == null ? "" : account.alias().trim().toUpperCase(Locale.ROOT);
        String teamId = account.team() == null ? "" : account.team().trim().toLowerCase(Locale.ROOT);
        if (initials.isBlank() || teamId.isBlank()) {
            return ResponseEntity.status(403, "Account is incomplete");
        }
        if (playerRegistry.isAliasRegisteredForOtherAccount(initials, account.id())) {
            return ResponseEntity.status(409, "Alias is already active");
        }
        if (playSessionService.isAliasActiveForOtherAccount(gameService.activeGameId(), initials, account.id())) {
            return ResponseEntity.status(409, "Alias is already active");
        }

        String playerId = playerRegistry.activePlayerIdForAccountAlias(account.id(), initials);
        if (playerId == null || playerId.isBlank()) {
            playerId = createPlayerId(initials);
        }
        boolean gameIsEmpty = playerRegistry.players().isEmpty();
        gameStateService.registerPlayer(playerId, initials, normalizeName(account.nickname()), teamId, account.id());
        if (gameIsEmpty) {
            gameStateService.resetCurrentSetup();
        }
        gameStateService.activateTeam(teamId);
        return ResponseEntity.ok(new PlayerLogin(playerId, initials, teamId));
    }

    private ResponseEntity<?> activeSession(Account account) {
        String initials = account.alias() == null ? "" : account.alias().trim().toUpperCase(Locale.ROOT);
        String teamId = account.team() == null ? "" : account.team().trim().toLowerCase(Locale.ROOT);
        if (initials.isBlank() || teamId.isBlank()) {
            return ResponseEntity.status(403, "Account is incomplete");
        }

        String playerId = playerRegistry.activePlayerIdForAccountAlias(account.id(), initials);
        if (playerId == null || playerId.isBlank() || !playerRegistry.isRegisteredPlayer(playerId)) {
            return ResponseEntity.status(403, "Player is not active");
        }
        return ResponseEntity.ok(new PlayerLogin(playerId, initials, teamId));
    }

    private String teamIdFor(String playerId) {
        if (!isRegistered(playerId)) {
            return null;
        }
        String teamId = playerRegistry.teamIdForPlayer(playerId);
        return teamId == null || teamId.isBlank() ? null : teamId;
    }

    private String createPlayerId(String initials) {
        return "player-" + initials + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private String normalizeName(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }

    private String normalizeVehicleType(String vehicleType) {
        if ("scout-plane".equals(vehicleType)) {
            return "scout-plane";
        }
        if ("submarine".equals(vehicleType) || Destroyer.TYPE.equals(vehicleType)) {
            return vehicleType;
        }
        return "torpedo-boat";
    }

    private static String safe(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return value.replace('\n', ' ').replace('\r', ' ');
    }

    private static void rememberClientError(ClientErrorReport report) {
        synchronized (RECENT_CLIENT_ERRORS) {
            RECENT_CLIENT_ERRORS.add(report);
            while (RECENT_CLIENT_ERRORS.size() > MAX_CLIENT_ERRORS) {
                RECENT_CLIENT_ERRORS.remove(0);
            }
        }
    }

    private static BuildInfo loadBuildInfo() {
        Properties properties = new Properties();
        try (var input = SeaBattleClientController.class.getResourceAsStream("/sea-battle-build.properties")) {
            if (input != null) {
                properties.load(input);
            }
        } catch (Exception e) {
            LOGGER.warning(() -> "Could not read Sea Battle build info: " + e.getMessage());
        }
        return new BuildInfo(
                properties.getProperty("version", "unknown"),
                properties.getProperty("commit", "unknown"),
                properties.getProperty("buildTime", "unknown")
        );
    }

    public record PlayerLogin(String playerId, String initials, String teamId) {
    }

    public record StartGameRequest(String accountId, String nickname, String alias, String team, String email,
                                   String vehicleType) {
    }

    public record StartGameResponse(String accountId, PlayerLogin player) {
    }
}

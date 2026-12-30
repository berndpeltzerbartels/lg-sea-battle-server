package de.kuestenkrieg.game;

import dev.meak.context.Inject;
import dev.meak.context.Service;
import de.kuestenkrieg.webapp.gameconfig.GameConfigProfile;
import de.kuestenkrieg.webapp.gameconfig.GameConfigProfileService;
import de.kuestenkrieg.webapp.gameconfig.GameConfigService;
import de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig;
import java.util.function.Supplier;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

@Service
public class GameStateService {

    private static final Logger LOGGER = Logger.getLogger(GameStateService.class.getName());
    private static final long TICK_MILLIS = 100;
    private static final double TICK_SECONDS = TICK_MILLIS / 1000.0;
    private static final boolean TICK_METRICS_ENABLED = Boolean.getBoolean("seaBattle.tickMetrics.enabled");
    private static final boolean SLOW_TICK_LOGGING_ENABLED = Boolean.parseBoolean(System.getProperty("seaBattle.slowTickLogging.enabled", "true"));
    private static final double SLOW_TICK_LOG_THRESHOLD_MS = Double.parseDouble(System.getProperty("seaBattle.slowTickThresholdMs", "45.0"));
    private static final long SLOW_TICK_LOG_MIN_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(Long.getLong("seaBattle.slowTickLogMinSeconds", 10));
    private static final long TICK_METRICS_LOG_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(1);

    private volatile GameSession session;
    private final Supplier<GameRuntimeConfig> runtimeConfigSource;
    private final GameConfigService configuration;
    private final DefaultGameSetupFactory setupFactory;
    private final RadarService radarService;
    private final NavigationService navigationService;
    private final Set<String> requestedTeamIds = new LinkedHashSet<>();
    private final Set<String> connectedPlayerIds = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "sea-battle-game-state");
        thread.setDaemon(true);
        return thread;
    });
    private volatile PublishedGameModel publishedModel;
    private String setupId = "default";
    private GameMode mode = GameMode.ENDLESS;
    @dev.meak.context.Inject
    private SeaBattlePlayerRegistry playerRegistry = new SeaBattlePlayerRegistry();

    @Inject
    private GameConfigProfileService profiles;

    synchronized boolean restartAfterFinishedBurnDown() {
        if (mode != GameMode.BURN_DOWN || !"finished".equals(session.snapshot().state())) return false;
        var profile = profiles == null ? java.util.Optional.<GameConfigProfile>empty()
                : profiles.findDefault();
        if (profile.isPresent()) {
            var settings = profile.get();
            GameMode nextMode = GameMode.valueOf(settings.mode());
            configuration.applyProfile(settings);
            configuration.refresh();
            startRound(settings.setupId(), nextMode);
        } else {
            startRound(scenarioSetupActive ? "default" : setupId, GameMode.ENDLESS);
        }
        return true;
    }

    synchronized void usePlayerRegistry(SeaBattlePlayerRegistry registry) { this.playerRegistry = registry; }
    public synchronized GameMode gameMode() { return mode; }
    synchronized java.util.Optional<VehicleSnapshot> reenter(String player, String team, String preferred) {
        var result = session.reenter(player, team, preferred);
        publishedModel = publishCurrentModel();
        return result;
    }

    public synchronized void registerPlayer(String player, String alias, String name, String team, String account) {
        if (mode == GameMode.BURN_DOWN && !playerRegistry.isRegisteredPlayer(player)) {
            int existing = playerRegistry.teamCounts().getOrDefault(team, 0);
            boolean replacing = playerRegistry.players().stream().anyMatch(p -> account.equals(playerRegistry.accountIdForPlayer(p.playerId())) && team.equals(p.teamId()));
            if (!"running".equals(session.snapshot().state()) || session.torpedoBoatCapacity(team) < existing + (replacing ? 0 : 1))
                throw new RoundAdmissionException();
        }
        playerRegistry.register(player, alias, name, team, account);
    }

    public synchronized GameSnapshot startRound(String setup, GameMode mode) {
        GameMode previous = this.mode;
        this.mode = java.util.Objects.requireNonNull(mode);
        try { return resetToSetup(setup); }
        catch (RuntimeException failure) { this.mode = previous; throw failure; }
    }

    private GameSession newSession(GameSetup setup) {
        var next = new GameSession(setup, runtimeConfigSource);
        next.configureRound(mode, () -> playerRegistry.teamCounts(), configuration.forNewRound());
        return next;
    }

    private long tickMetricsStartedAtNanos = System.nanoTime();
    private long measuredTicks;
    private double measuredTickMillisTotal;
    private double measuredTickMillisMax;
    private long measuredSlowTicks;
    private long lastSlowTickLoggedAtNanos;
    private long suppressedSlowTickLogs;
    private boolean scenarioSetupActive;
    private GameSetup scenarioSetup;

    public GameStateService(DefaultGameSetupFactory setupFactory, RadarService radarService,
                            NavigationService navigationService, GameConfigService configuration) {
        this.runtimeConfigSource = configuration::current;
        this.configuration = configuration;
        this.setupFactory = setupFactory;
        this.radarService = radarService;
        this.navigationService = navigationService;
        this.session = new GameSession(setupFactory.defaultSetup(), runtimeConfigSource);
        this.publishedModel = publishCurrentModel();
        executor.execute(this::runTickLoop);
    }

    private WorldMap instrumentSource;
    private WorldMap instrumentWorld;

    public synchronized WorldMap worldMap() {
        WorldMap current = session.worldMap();
        if (instrumentSource != current) {
            instrumentWorld = new WorldMap(current.version(), current.landmasses(), InstrumentMap.prepare(current));
            instrumentSource = current;
        }
        return instrumentWorld;
    }

    public BotNavigationDebug botNavigationDebug() { return session.botNavigationDebug(); }

    public List<Vector2> spawnWaterPoints() { return session.spawnWaterPoints(); }

    public List<Vector2> waterPoints() { return session.waterPoints(); }

    public List<Vector2> respawnCandidates() {
        return session.respawnCandidates();
    }

    public GameSnapshot snapshot() {
        return publishedModel.state();
    }

    Object recruitmentRoundIdentity() {
        return session;
    }

    public GameSnapshot tick(double deltaSeconds) {
        SessionView view;
        synchronized (this) {
            if (connectedPlayerIds.isEmpty()) {
                return snapshot();
            }
            if (session.hasHumanControlledShip(connectedPlayerIds)) {
                session.update(deltaSeconds, radarService, navigationService, session.worldMap());
            } else {
                session.updateIdle(deltaSeconds, radarService, navigationService, session.worldMap());
            }
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot updatePlayerState(PlayerStateUpdate update) {
        activateTeam(update.teamId());
        SessionView view;
        synchronized (this) {
            session.applyPlayerState(update, navigationService, session.worldMap());
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot assignPlayerVehicle(String playerId, String teamId, String vehicleType) {
        SessionView view;
        activateTeam(teamId);
        synchronized (this) {
            session.assignPlayerVehicle(playerId, teamId, vehicleType);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot dropDepthCharges(String controller, String actor, String shipId) {
        SessionView view;
        synchronized (this) {
            session.dropDepthCharges(controller, actor, shipId);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot fireTorpedo(FireTorpedoRequest request) {
        SessionView view;
        activateTeam(request.teamId());
        synchronized (this) {
            if (request.includesPlayerState()) {
                session.applyPlayerState(new PlayerStateUpdate(
                        request.playerId(),
                        request.teamId(),
                        request.x(),
                        request.z(),
                        request.heading(),
                        request.speed(),
                        request.turnVelocity(),
                        request.engineOrder(),
                        (int) Math.round(request.rudderDegrees()),
                        request.clientTime(),
                        false,
                        request.vehicleType(),
                        request.y(),
                        request.verticalSpeed(),
                        null,
                        null,
                        null,
                        null,
                        request.depthState()
                ), navigationService, session.worldMap());
            }
            session.applyFireTorpedo(request);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot dropBomb(BombDropRequest request) {
        SessionView view;
        activateTeam(request.teamId());
        synchronized (this) {
            session.applyDropBomb(request);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot fireFlak(FlakFireRequest request) {
        return fireFlak(request, request.playerId());
    }

    public GameSnapshot fireFlak(FlakFireRequest request, String shooterPlayerId) {
        return fireFlak(request, shooterPlayerId, "flak");
    }

    public GameSnapshot fireFlak(FlakFireRequest request, String shooterPlayerId, String mount) {
        SessionView view;
        activateTeam(request.teamId());
        synchronized (this) {
            session.applyFireFlak(request, shooterPlayerId, mount);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot fireCannon(FlakFireRequest request) {
        return fireCannon(request, request.playerId());
    }

    public GameSnapshot fireCannon(FlakFireRequest request, String shooterPlayerId) {
        return fireCannon(request, shooterPlayerId, "cannon");
    }

    public GameSnapshot fireCannon(FlakFireRequest request, String shooterPlayerId, String mount) {
        SessionView view;
        activateTeam(request.teamId());
        synchronized (this) {
            session.applyFireCannon(request, shooterPlayerId, mount);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot reportClientPlaneHit(ClientPlaneHitRequest request) {
        return reportClientPlaneHit(request, request.playerId());
    }

    public GameSnapshot reportClientPlaneHit(ClientPlaneHitRequest request, String shooterPlayerId) {
        SessionView view;
        activateTeam(request.teamId());
        synchronized (this) {
            session.applyClientPlaneHit(request, shooterPlayerId);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public void releasePlayer(String playerId) {
        SessionView view;
        synchronized (this) {
            connectedPlayerIds.remove(playerId);
            session.releasePlayer(playerId);
            view = captureSessionView();
        }
        publishModel(view);
    }

    public synchronized void finishIfNoPlayers() {
        if (connectedPlayerIds.isEmpty()) {
            session.finish();
            publishModel(captureSessionView());
        }
    }

    public synchronized void transferCrewController(String previous, String next, String team) {
        session.transferCrewController(previous, next, team);
        publishModel(captureSessionView());
    }

    public synchronized List<VehicleSnapshot> crewableBotShips() { return session.crewableBotShips(); }
    public synchronized boolean bindBotCrew(String crewKey, String team, String shipId) { return session.bindBotCrew(crewKey, team, shipId); }
    public synchronized void crewedBotGuns(String shipId, java.util.Map<String, String> stationByPlayer) { session.crewedBotGuns(shipId, stationByPlayer); }
    public synchronized void unbindBotCrew(String crewKey, String team) { session.unbindBotCrew(crewKey, team); }

    public synchronized GameSnapshot aimCrewWeapon(String player, String team, String station, double yaw, double pitch) {
        session.aimCrewWeapon(player, team, station, yaw, pitch);
        publishModel(captureSessionView());
        return snapshot();
    }

    public void connectPlayer(String playerId) {
        if (playerId != null && !playerId.isBlank()) {
            connectedPlayerIds.add(playerId);
        }
    }

    public GameSnapshot reset(ResetGameRequest request) {
        if (request == null || !"bernd".equals(request.adminKey())) {
            throw new IllegalArgumentException("Reset is only available to the host.");
        }
        return resetToSetup(request.setupId());
    }

    public GameSnapshot resetToScenario(ScenarioGameRequest request) {
        if (request == null || !"bernd".equals(request.adminKey())) {
            throw new IllegalArgumentException("Scenario reset is only available to the host.");
        }
        GameSetup setup = ScenarioScriptParser.parse(request.scenario());
        SessionView view;
        synchronized (this) {
            setupId = setup.id();
            scenarioSetupActive = true;
            scenarioSetup = setup;
            requestedTeamIds.clear();
            session = newSession(setup);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public GameSnapshot resetToSetup(String nextSetupId) {
        SessionView view;
        synchronized (this) {
            GameSession nextSession = newSession(setupFactory.setup(nextSetupId, List.of()));
            setupId = nextSetupId;
            scenarioSetupActive = false;
            scenarioSetup = null;
            requestedTeamIds.clear();
            session = nextSession;
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public synchronized String currentSetupId() { return setupId; }

    public synchronized GameSnapshot resetCurrentSetup() {
        if (mode == GameMode.BURN_DOWN || scenarioSetupActive && !"finished".equals(session.snapshot().state())) return snapshot();
        return restartCurrentSetup();
    }

    /** Explicit administrator restart also restarts a currently running text scenario. */
    public synchronized GameSnapshot restartCurrentSetup() {
        if (scenarioSetupActive) {
            session = newSession(scenarioSetup);
            publishModel(captureSessionView());
            return snapshot();
        }
        return resetToSetup(setupId);
    }

    public void activateTeam(String teamId) {
        SessionView view;
        synchronized (this) {
            if (scenarioSetupActive || mode == GameMode.BURN_DOWN) {
                return;
            }
            if (!setupFactory.isKnownTeam(teamId) || !setupFactory.isPublicTeam(teamId) || requestedTeamIds.contains(teamId)) {
                return;
            }
            requestedTeamIds.add(teamId);
            session.addTeams(setupFactory.setup(setupId, List.copyOf(requestedTeamIds)));
            view = captureSessionView();
        }
        publishModel(view);
    }

    private SessionView captureSessionView() {
        // Everything published or returned to browsers leaves out the flight positions.
        return new SessionView(session.snapshot().withoutFlightTracks(), session.worldMap());
    }

    public GameSnapshot restorePlayer(String player, String team, String vehicle, VehicleSnapshot previous, int score) {
        activateTeam(team);
        SessionView view;
        synchronized (this) {
            session.restorePlayer(player, team, vehicle, previous, score);
            view = captureSessionView();
        }
        publishModel(view);
        return view.state();
    }

    public synchronized void restorePersonalScore(String player, int score) {
        session.restorePersonalScore(player, score);
        publishedModel = publishCurrentModel();
    }

    private void publishModel(SessionView view) {
        publishedModel = buildPublishedModel(view.state());
    }

    private PublishedGameModel publishCurrentModel() {
        return buildPublishedModel(session.snapshot().withoutFlightTracks());
    }

    /*
     * Keep the published model independent of player-specific radar views. The
     * client already receives the full snapshot and renders its own radar from it;
     * precomputing one radar image per player made publishing scale with clients.
     */
    private PublishedGameModel buildPublishedModel(GameSnapshot state) {
        return new PublishedGameModel(state);
    }

    private record SessionView(GameSnapshot state, WorldMap worldMap) {
    }

    private void runTickLoop() {
        long periodNanos = TimeUnit.MILLISECONDS.toNanos(TICK_MILLIS);
        long nextStart = System.nanoTime() + periodNanos;
        long previousStart = System.nanoTime();
        while (!Thread.currentThread().isInterrupted()) {
            long now = System.nanoTime();
            if (now < nextStart) {
                sleepNanos(nextStart - now);
            }

            long started = System.nanoTime();
            double deltaSeconds = Math.max(TICK_SECONDS, (started - previousStart) / 1_000_000_000.0);
            previousStart = started;
            GameSnapshot tickSnapshot = safeTick(deltaSeconds);

            long completed = System.nanoTime();
            recordTickDuration(started, completed, deltaSeconds, tickSnapshot);
            nextStart += periodNanos;
            while (nextStart < completed) {
                nextStart += periodNanos;
            }
        }
    }

    private GameSnapshot safeTick(double deltaSeconds) {
        try {
            return tick(deltaSeconds);
        } catch (RuntimeException exception) {
            System.err.println("Sea Battle game tick failed: " + exception.getMessage());
            exception.printStackTrace(System.err);
            return null;
        }
    }

    private void sleepNanos(long nanos) {
        if (nanos <= 0) {
            return;
        }
        try {
            TimeUnit.NANOSECONDS.sleep(nanos);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private void recordTickDuration(long startedNanos, long completedNanos, double deltaSeconds, GameSnapshot snapshot) {
        double elapsedMillis = (completedNanos - startedNanos) / 1_000_000.0;
        if (SLOW_TICK_LOGGING_ENABLED && elapsedMillis > SLOW_TICK_LOG_THRESHOLD_MS) {
            logSlowTickIfDue(completedNanos, elapsedMillis, deltaSeconds, snapshot);
        }
        if (!TICK_METRICS_ENABLED) {
            return;
        }
        measuredTicks += 1;
        measuredTickMillisTotal += elapsedMillis;
        measuredTickMillisMax = Math.max(measuredTickMillisMax, elapsedMillis);
        if (elapsedMillis > SLOW_TICK_LOG_THRESHOLD_MS) {
            measuredSlowTicks += 1;
        }
        if (completedNanos - tickMetricsStartedAtNanos >= TICK_METRICS_LOG_INTERVAL_NANOS) {
            logAndResetTickMetrics(completedNanos);
        }
    }

    private void logSlowTickIfDue(long nowNanos, double elapsedMillis, double deltaSeconds, GameSnapshot snapshot) {
        if (lastSlowTickLoggedAtNanos > 0 && nowNanos - lastSlowTickLoggedAtNanos < SLOW_TICK_LOG_MIN_INTERVAL_NANOS) {
            suppressedSlowTickLogs += 1;
            return;
        }
        long suppressed = suppressedSlowTickLogs;
        suppressedSlowTickLogs = 0;
        lastSlowTickLoggedAtNanos = nowNanos;
        LOGGER.warning(() -> String.format(
                Locale.ROOT,
                "sea-battle-slow-tick elapsedMs=%.2f thresholdMs=%.2f deltaSeconds=%.3f setup=%s t=%.2f ships=%d torpedoes=%d bombs=%d suppressed=%d",
                elapsedMillis,
                SLOW_TICK_LOG_THRESHOLD_MS,
                deltaSeconds,
                setupId,
                snapshot == null ? -1 : snapshot.t(),
                snapshot == null || snapshot.ships() == null ? -1 : snapshot.ships().size(),
                snapshot == null || snapshot.torpedoes() == null ? -1 : snapshot.torpedoes().size(),
                snapshot == null || snapshot.bombs() == null ? -1 : snapshot.bombs().size(),
                suppressed
        ));
    }

    private void logAndResetTickMetrics(long nowNanos) {
        if (measuredTicks == 0) {
            tickMetricsStartedAtNanos = nowNanos;
            return;
        }
        double seconds = (nowNanos - tickMetricsStartedAtNanos) / 1_000_000_000.0;
        double averageMillis = measuredTickMillisTotal / measuredTicks;
        String message = String.format(
                Locale.ROOT,
                "Sea Battle game tick metrics: ticks=%d, seconds=%.1f, avg=%.2f ms, max=%.2f ms, slowTicks=%d, threshold=%.0f ms, setup=%s",
                measuredTicks,
                seconds,
                averageMillis,
                measuredTickMillisMax,
                measuredSlowTicks,
                SLOW_TICK_LOG_THRESHOLD_MS,
                setupId
        );
        if (measuredSlowTicks > 0) {
            LOGGER.warning(message);
        } else {
            LOGGER.info(message);
        }
        tickMetricsStartedAtNanos = nowNanos;
        measuredTicks = 0;
        measuredTickMillisTotal = 0;
        measuredTickMillisMax = 0;
        measuredSlowTicks = 0;
    }
}

package de.kuestenkrieg.game;

import com.google.gson.Gson;
import dev.meak.context.Service;
import dev.meak.http.SseConnectionHub;
import dev.meak.http.SseConnectionKey;
import dev.meak.http.SseEmitter;
import de.kuestenkrieg.webapp.game.GameService;
import de.kuestenkrieg.webapp.playsession.PlaySessionService;

import java.util.Set;
import java.util.concurrent.*;

@Service
public final class SeaBattleEventService {

    private static final String PLAYER_SCOPE = "sea-battle-player";
    private static final long TICK_MILLIS = 100;
    private static final long DISCONNECT_GRACE_SECONDS = 10;

    private final SseConnectionHub connections;
    private final GameStateService gameStateService;
    private final SeaBattlePlayerRegistry playerRegistry;
    private final PlaySessionService playSessionService;
    private final GameService gameService;
    private final CrewService crew;
    private final Gson gson = new Gson();
    private final Set<String> players = ConcurrentHashMap.newKeySet();
    private final PlayerActivity activity = new PlayerActivity();
    private final ConcurrentHashMap<String, ScheduledFuture<?>> pendingUnregisters = new ConcurrentHashMap<>();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "sea-battle-events");
        thread.setDaemon(true);
        return thread;
    });

    public SeaBattleEventService(SseConnectionHub connections, GameStateService gameStateService,
                                 SeaBattlePlayerRegistry playerRegistry,
                                 PlaySessionService playSessionService,
                                 GameService gameService, CrewService crew) {
        this.connections = connections;
        this.gameStateService = gameStateService;
        this.playerRegistry = playerRegistry;
        this.playSessionService = playSessionService;
        this.gameService = gameService;
        this.crew = crew;
        executor.scheduleAtFixedRate(this::broadcastTick, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS);
    }

    public synchronized void register(String playerId, SseEmitter emitter) {
        if (!playerRegistry.isRegisteredPlayer(playerId)) {
            emitter.close();
            return;
        }
        cancelPendingUnregister(playerId);
        crew.connected(playerId);
        String replacedPlayerId = playerRegistry.registerPlayer(
                playerId,
                playerRegistry.playerName(initialsFromPlayerId(playerId)),
                playerRegistry.teamIdForPlayer(playerId));
        if (replacedPlayerId != null) {
            unregisterPlayer(replacedPlayerId);
        }
        playSessionService.beginSession(
                playerId,
                playerRegistry.accountIdForPlayer(playerId),
                gameService.activeGameId(),
                playerRegistry.aliasForPlayer(playerId),
                playerRegistry.teamIdForPlayer(playerId));
        players.add(playerId);
        activity.connected(playerId, System.currentTimeMillis());
        gameStateService.connectPlayer(playerId);
        connections.register(PLAYER_SCOPE, playerId, emitter);
        GameSnapshot current = gameStateService.snapshot();
        send(playerId, new GameStreamMessage("game-stream", current, crew.view(playerId), crew.roster(current)));
    }

    public synchronized void unregister(String playerId, SseEmitter emitter) {
        connections.unregister(PLAYER_SCOPE, playerId, emitter);
        if (connections.connectionCount(SseConnectionKey.of(PLAYER_SCOPE, playerId)) == 0) {
            scheduleUnregister(playerId);
        }
    }

    public synchronized void unregisterPlayer(String playerId) {
        cancelPendingUnregister(playerId);
        int score = gameStateService.snapshot().killsByPlayer().getOrDefault(playerId, 0);
        playSessionService.endSession(playerId, score);
        players.remove(playerId);
        activity.remove(playerId);
        crew.leave(playerId);
        playerRegistry.unregisterPlayer(playerId);
        gameStateService.releasePlayer(playerId);
        if (players.isEmpty() && playerRegistry.players().isEmpty()) {
            gameStateService.finishIfNoPlayers();
            gameService.endActiveGame();
        }
    }

    private void scheduleUnregister(String playerId) {
        pendingUnregisters.computeIfAbsent(playerId, ignored ->
                executor.schedule(() -> {
                    synchronized (SeaBattleEventService.this) {
                        pendingUnregisters.remove(playerId);
                        if (connections.connectionCount(SseConnectionKey.of(PLAYER_SCOPE, playerId)) == 0) {
                            unregisterPlayer(playerId);
                        }
                    }
                }, DISCONNECT_GRACE_SECONDS, TimeUnit.SECONDS));
    }

    private void cancelPendingUnregister(String playerId) {
        ScheduledFuture<?> pending = pendingUnregisters.remove(playerId);
        if (pending != null) {
            pending.cancel(false);
        }
    }

    public synchronized boolean recordActivity(String playerId) {
        return playerRegistry.isRegisteredPlayer(playerId) && activity.input(playerId, System.currentTimeMillis());
    }

    private synchronized void broadcastTick() {
        if (players.isEmpty()) {
            return;
        }

        expireInactivePlayers(System.currentTimeMillis());
        // Failed writes may remove emitters without the endpoint's disconnect callback.
        for (String playerId : players) {
            if (connections.connectionCount(SseConnectionKey.of(PLAYER_SCOPE, playerId)) == 0) {
                scheduleUnregister(playerId);
            }
        }
        GameSnapshot state = gameStateService.snapshot();
        var roster = crew.roster(state);
        players.forEach(playerId -> send(playerId, new GameStreamMessage("game-stream", state, crew.view(playerId), roster)));
    }

    synchronized void expireInactivePlayers(long now) {
        for (String playerId : activity.expired(now)) {
            connections.sendData(PLAYER_SCOPE, playerId, "{\"type\":\"session-expired\",\"reason\":\"inactivity\"}");
            unregisterPlayer(playerId);
        }
    }

    private GameStreamMessage createMessage(GameSnapshot state) {
        return new GameStreamMessage("game-stream", state);
    }

    private void send(String playerId, GameStreamMessage message) {
        connections.sendData(PLAYER_SCOPE, playerId, gson.toJson(message));
    }

    private String initialsFromPlayerId(String playerId) {
        String prefix = "player-";
        if (playerId == null || !playerId.startsWith(prefix)) {
            return "";
        }
        int end = playerId.indexOf('-', prefix.length());
        if (end <= prefix.length()) {
            return playerId.substring(prefix.length()).toUpperCase();
        }
        return playerId.substring(prefix.length(), end).toUpperCase();
    }
}

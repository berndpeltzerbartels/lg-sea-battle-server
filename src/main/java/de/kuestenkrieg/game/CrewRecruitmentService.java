package de.kuestenkrieg.game;

import dev.meak.context.Service;
import dev.meak.context.Scheduled;
import dev.meak.RefreshEventPublisher;
import de.kuestenkrieg.webapp.account.Account;
import de.kuestenkrieg.webapp.account.AccountService;
import java.util.*;

/** Waiting applicants are deliberately not registered as active ship controllers. */
@Service
public class CrewRecruitmentService {
    private static final System.Logger LOG = System.getLogger(CrewRecruitmentService.class.getName());
    public static final String UPDATE_EVENT = "crew-recruitment-updated";
    private final GameStateService game;
    private final SeaBattlePlayerRegistry players;
    private final CrewService crew;
    private final AccountService accounts;
    private final Map<String, Request> requests = new LinkedHashMap<>();
    private final Map<RetryKey, Long> retryAfter = new LinkedHashMap<>();
    private Object round;
    private final RefreshEventPublisher events;
    private List<?> previousView = List.of();

    public CrewRecruitmentService(GameStateService game, SeaBattlePlayerRegistry players, RefreshEventPublisher events, CrewService crew, AccountService accounts) {
        this.game = game;
        this.players = players;
        this.events = events;
        this.crew = crew;
        this.accounts = accounts;
    }

    long nowMillis() { return System.currentTimeMillis(); }

    @Scheduled(fixedDelay = 1, timeUnit = java.util.concurrent.TimeUnit.SECONDS)
    public void publishChanges() {
        boolean changed;
        synchronized (this) {
            var snapshot = refresh();
            var roster = snapshot.ships().stream()
                    .filter(s -> "active".equals(s.state()) && Destroyer.isCrewShipType(s.vehicleType())
                            && players.isRegisteredPlayer(s.controlledBy()))
                    .map(s -> List.of(s.id(), s.teamId(), s.controlledBy(), crewNames(s.controlledBy())))
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            for (var s : game.crewableBotShips()) roster.add(List.of(s.id(), s.teamId(), "bot", botCrewNames(s.id())));
            var view = List.of(roster, List.copyOf(requests.values()), Map.copyOf(retryAfter));
            changed = !view.equals(previousView);
            previousView = view;
        }
        if (changed) events.publishToAll(UPDATE_EVENT);
    }

    public synchronized List<ShipOption> ships(Account account) {
        var snapshot = refresh();
        boolean pending = requests.values().stream().anyMatch(r -> r.accountId().equals(account.id()) && r.pending());
        var botShips = game.crewableBotShips().stream().map(ship -> {
            boolean full = crew.botShipFull(ship.id());
            return new ShipOption(ship.id(), ship.teamId(), botCrewNames(ship.id()), full ? "Voll" : "Verfuegbar",
                    !full && !pending, "Zerstörer (Bot)");
        });
        // Ships with a human captain first, then the bot destroyers.
        return java.util.stream.Stream.concat(snapshot.ships().stream().filter(ship -> eligible(ship, account))
                .map(ship -> {
                    boolean blocked = retryAfter.containsKey(new RetryKey(account.id(), crew.identity(ship.controlledBy())));
                    var previous = requests.get(key(account.id(), crew.identity(ship.controlledBy())));
                    String status = previous != null && previous.pending() ? previous.status()
                            : blocked ? "Wartezeit" : "Verfuegbar";
                    return new ShipOption(ship.id(), ship.teamId(), crewNames(ship.controlledBy()),
                            status, !blocked && !pending,
                            Destroyer.TYPE.equals(ship.vehicleType()) ? "Zerstörer" : "Torpedoboot");
                }), botShips).toList();
    }

    public synchronized List<Request> requests(Account account) {
        refresh();
        return requests.values().stream().filter(r -> r.accountId().equals(account.id())).toList();
    }

    public synchronized void request(Account account, String shipId) {
        var snapshot = refresh();
        if (crew.hasAccount(account.id()) || snapshot.ships().stream().anyMatch(s -> account.id().equals(players.accountIdForPlayer(s.controlledBy())))) {
            throw new IllegalArgumentException("Du bist bereits einem Schiff zugeteilt.");
        }
        if (requests.values().stream().anyMatch(r -> r.accountId().equals(account.id()) && r.pending())) {
            throw new IllegalArgumentException("Es ist bereits eine Anfrage offen.");
        }
        var botShip = game.crewableBotShips().stream().filter(s -> s.id().equals(shipId)).findFirst();
        if (botShip.isPresent()) {
            joinBotShip(account, botShip.get());
            return;
        }
        var ship = snapshot.ships().stream().filter(s -> s.id().equals(shipId) && eligible(s, account))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Dieses Schiff ist nicht mehr verfuegbar."));
        if (retryAfter.containsKey(new RetryKey(account.id(), crew.identity(ship.controlledBy())))) {
            throw new IllegalArgumentException("Die Wartezeit fuer diese Besatzung ist noch nicht abgelaufen.");
        }
        // Reinsert so the latest attempt remains last in the applicant's history.
        requests.remove(key(account.id(), crew.identity(ship.controlledBy())));
        requests.put(key(account.id(), crew.identity(ship.controlledBy())), new Request(account.id(), ship.id(),
                ship.controlledBy(), "Offen", nowMillis() + 120_000,
                UUID.randomUUID().toString(), account.nickname(), account.alias(), crew.identity(ship.controlledBy())));
    }

    public synchronized List<Request> inbox(Account recipient) {
        refresh();
        return requests.values().stream().filter(r -> r.status().equals("Offen")
                && recipient.id().equals(players.accountIdForPlayer(crew.contact(r.crewId())))).toList();
    }

    public synchronized void decide(Account recipient, String requestId, boolean accept) {
        refresh();
        Request request = requests.values().stream().filter(r -> r.id().equals(requestId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Anfrage nicht mehr vorhanden."));
        String contact = crew.contact(request.crewId());
        if (!recipient.id().equals(players.accountIdForPlayer(contact))) {
            throw new IllegalArgumentException("Keine Berechtigung fuer diese Anfrage.");
        }
        String decision = accept ? "Angenommen" : "Abgelehnt";
        if (request.status().equals(decision)) return;
        if (!request.status().equals("Offen")) throw new IllegalArgumentException("Anfrage nicht mehr offen.");
        if (accept) {
            var previous = accounts.findAccountById(request.accountId()).orElse(null);
            var boarded = new Account(request.accountId(), request.nickname(), request.alias(),
                    players.teamIdForPlayer(contact), previous == null ? null : previous.email());
            crew.join(contact, boarded);
            accounts.saveAccount(boarded);
        }
        requests.put(key(request.accountId(), request.crewId()), request.withStatus(decision,
                accept ? nowMillis() + 120_000 : request.expiresAt()));
        LOG.log(System.Logger.Level.INFO, "Anheueranfrage " + request.id() + ": " + decision);
        if (!accept) retryAfter.put(new RetryKey(request.accountId(), request.crewId()), nowMillis() + 300_000);
    }

    /** The bot at the helm accepts everyone while a place is free; the gunner joins the ship's colour. */
    private void joinBotShip(Account account, VehicleSnapshot ship) {
        if (crew.botShipFull(ship.id())) throw new IllegalArgumentException("Alle Positionen sind belegt.");
        var previous = accounts.findAccountById(account.id()).orElse(null);
        var boarded = new Account(account.id(), account.nickname(), account.alias(), ship.teamId(),
                previous == null ? account.email() : previous.email());
        var view = crew.joinBotShip(ship.id(), boarded);
        accounts.saveAccount(boarded);
        requests.remove(key(account.id(), view.id()));
        requests.put(key(account.id(), view.id()), new Request(account.id(), ship.id(), "bot", "Angenommen",
                nowMillis() + 120_000, UUID.randomUUID().toString(), account.nickname(), account.alias(), view.id()));
        LOG.log(System.Logger.Level.INFO, "Anheuern auf Bot-Zerstoerer " + ship.id());
    }

    private String botCrewNames(String shipId) {
        var names = crew.botShipMembers(shipId).stream().map(CrewService.Member::name).toList();
        return names.isEmpty() ? "Bot" : "Bot, " + String.join(", ", names);
    }

    private GameSnapshot refresh() {
        crew.synchronizeWorld();
        var snapshot = game.snapshot();
        Object currentRound = game.recruitmentRoundIdentity();
        if (round != currentRound) {
            requests.clear();
            retryAfter.clear();
            round = currentRound;
        }
        requests.replaceAll((key, request) -> {
            if (request.status().equals("Angenommen") && !crew.hasAccount(request.accountId())) {
                return request.withStatus("Abgelaufen", request.expiresAt());
            }
            String contact = crew.contact(request.crewId());
            boolean unavailable = !crew.exists(request.crewId()) || !players.isRegisteredPlayer(contact);
            if (request.pending() && (nowMillis() >= request.expiresAt() || unavailable)) {
                // Expiry or a lost contact is not an explicit rejection.
                return request.withStatus("Abgelaufen", request.expiresAt());
            }
            if (request.pending()) {
                var currentShip = snapshot.ships().stream().filter(ship -> contact.equals(ship.controlledBy())
                        && "active".equals(ship.state()) && Destroyer.isCrewShipType(ship.vehicleType())).findFirst();
                if (currentShip.isPresent()) return request.withShip(currentShip.get().id(), contact);
            }
            return request;
        });
        // A crew identity survives respawn and replacement of its admission contact.
        retryAfter.entrySet().removeIf(entry -> entry.getValue() <= nowMillis()
                || !crew.exists(entry.getKey().recipientPlayerId()));
        return snapshot;
    }

    private boolean eligible(VehicleSnapshot ship, Account account) {
        return "active".equals(ship.state()) && Destroyer.isCrewShipType(ship.vehicleType())
                && players.isRegisteredPlayer(ship.controlledBy())
                && !account.id().equals(players.accountIdForPlayer(ship.controlledBy()));
    }

    private String key(String accountId, String crewId) { return accountId + ":" + crewId; }
    private String crewNames(String controller) {
        return crew.members(controller).stream().map(CrewService.Member::name)
                .collect(java.util.stream.Collectors.joining(", "));
    }
    private record RetryKey(String accountId, String recipientPlayerId) {}
    public record ShipOption(String id, String team, String crew, String status, boolean available, String kind) {}
    public record Request(String accountId, String shipId, String recipientPlayerId, String status, long expiresAt,
                          String id, String nickname, String alias, String crewId) {
        boolean pending() { return status.equals("Offen"); }
        Request withShip(String shipId, String recipientPlayerId) {
            return new Request(accountId, shipId, recipientPlayerId, status, expiresAt, id, nickname, alias, crewId);
        }
        Request withStatus(String status, long expiresAt) {
            return new Request(accountId, shipId, recipientPlayerId, status, expiresAt, id, nickname, alias, crewId);
        }
    }
}

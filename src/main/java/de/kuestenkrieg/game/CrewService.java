package de.kuestenkrieg.game;

import dev.meak.context.Service;
import de.kuestenkrieg.webapp.account.Account;
import java.util.*;

/** Membership and station changes share a lock with command authorization. */
@Service
public class CrewService {
    private static final List<String> STATIONS = List.of("bridge", "flak", "cannon", "lookout");
    /** The destroyer adds a gunner for each extra gun: up to seven aboard, but one person can still take any post. */
    private static final List<String> DESTROYER_STATIONS = List.of("bridge", "flak", "cannon", "lookout",
            "cannon-aft", "flak-aft", "cannon-mid");

    /** On a bot destroyer the bot keeps the bridge: six places for gunners and the lookout. */
    private static final List<String> BOT_DESTROYER_STATIONS = DESTROYER_STATIONS.subList(1, DESTROYER_STATIONS.size());

    private static List<String> stations(Crew c) {
        if (c.botShip) return BOT_DESTROYER_STATIONS;
        return Destroyer.TYPE.equals(c.vehicleType) ? DESTROYER_STATIONS : STATIONS;
    }

    /** "flak" or "cannon" for a gun station, else null. */
    static String weaponOf(String station) {
        if (station == null) return null;
        if (station.equals("flak") || station.startsWith("flak-")) return "flak";
        if (station.equals("cannon") || station.startsWith("cannon-")) return "cannon";
        return null;
    }

    private static List<String> gunStations(Crew c) {
        return stations(c).stream().filter(s -> weaponOf(s) != null).toList();
    }

    /** The caller's own gun station if it is of {@code weapon}'s type, so the extra guns use the flak and cannon commands. */
    private String mountFor(String playerId, String weapon) {
        Crew c = crew(playerId);
        Member m = c == null ? null : c.members.get(playerId);
        return m != null && weapon.equals(weaponOf(m.station())) ? m.station() : weapon;
    }
    private final GameStateService game;
    private final SeaBattlePlayerRegistry players;
    private final Map<String, Crew> byPlayer = new HashMap<>();
    private final Map<String, Long> awaitingConnection = new HashMap<>();
    private Object round;
    private long revision;
    private static final long PERSONAL_SCORE_RETENTION_MILLIS = 5 * 60_000L;
    private record ReturnState(VehicleSnapshot ship, int score, long departedAt) {}
    private final Map<String, ReturnState> returnsByAccount = new HashMap<>();

    public synchronized String startOwnShip(Account account, String vehicle) {
        // Capture before departure: an active player changing vehicles is continuing the same game.
        boolean restarted = game.restartAfterFinishedBurnDown();
        boolean soloStart = restarted || players.players().isEmpty();
        if (game.gameMode() == GameMode.BURN_DOWN) {
            String player = "player-" + account.alias() + "-" + UUID.randomUUID().toString().substring(0, 12);
            var previousPlayers = players.players().stream().map(SeaBattlePlayerRegistry.RegisteredPlayer::playerId)
                    .filter(p -> account.id().equals(players.accountIdForPlayer(p))).toList();
            // Validate while the old registration still counts as a replacement.
            game.registerPlayer(player, account.alias(), account.nickname(), account.team(), account.id());
            // Release a previous controller without destroying its hull.
            for (String previous : previousPlayers) { leave(previous); game.releasePlayer(previous); }
            game.reenter(player, account.team(), vehicle);
            reconcileReentry(player);
            return player;
        }
        departForSelection(account.id());
        if ("finished".equals(game.snapshot().state())) {
            game.resetCurrentSetup();
        }
        game.activateTeam(account.team());
        String player = "player-" + account.alias() + "-" + UUID.randomUUID().toString().substring(0, 12);
        ReturnState previous = returnsByAccount.get(account.id());
        game.restorePlayer(player, account.team(), vehicle, soloStart || previous == null ? null : previous.ship(),
                retainedScore(previous));
        game.registerPlayer(player, account.alias(), account.nickname(), account.team(), account.id());
        return player;
    }

    public synchronized void departForSelection(String accountId) {
        var active = players.players().stream().map(SeaBattlePlayerRegistry.RegisteredPlayer::playerId)
                .filter(p -> accountId.equals(players.accountIdForPlayer(p))).toList();
        for (String player : active) {
            leave(player);
            players.unregisterPlayer(player);
            game.releasePlayer(player);
        }
    }

    public CrewService(GameStateService game, SeaBattlePlayerRegistry players) {
        this.game = game;
        this.players = players;
        game.usePlayerRegistry(players);
    }

    private static class Crew {
        final String id = UUID.randomUUID().toString();
        final String team;
        String controller;
        String shipId;
        /** Torpedo boat or destroyer; kept across respawns of the same crew. */
        String vehicleType;
        long respawnAt;
        final LinkedHashMap<String, Member> members = new LinkedHashMap<>();
        final Map<String, AimRequest> aimRequests = new LinkedHashMap<>();
        final Map<String, Long> vacantSince = new HashMap<>();
        long lookoutReset;
        /** The bot steers; {@link #controller} is then only the fleet's handle for the crew's weapon commands. */
        boolean botShip;
        /** The ship whose bot gunners were last told which guns people hold. */
        String publishedShipId;
        Crew(String controller, VehicleSnapshot ship) {
            this.controller = controller;
            this.shipId = ship.id();
            this.team = ship.teamId();
            this.vehicleType = Destroyer.isCrewShipType(ship.vehicleType()) ? ship.vehicleType() : "torpedo-boat";
        }
    }
    public record Member(String playerId, String name, String station, long revision) {}
    public record View(String id, String shipId, String controller, String station, long revision, List<Member> members, List<AimRequest> aimRequests, long lookoutReset, VehicleSnapshot ship) {}
    public record AimRequest(String id, String shipId, String requester, long requesterRevision,
                             String recipient, long recipientRevision, String weapon, double yaw, double pitch,
                             long expiresAt, String status) {
        AimRequest decided(String status) {
            return new AimRequest(id, shipId, requester, requesterRevision, recipient, recipientRevision,
                    weapon, yaw, pitch, expiresAt, status);
        }
    }
    public record AimResult(boolean requested, GameSnapshot snapshot) {}

    /**
     * One person in the game, whatever happens to ships: being sunk changes only {@code state}. The ship
     * is the one this person serves on (as captain on the bridge or at a post of the crew), named by its
     * fixed designation. {@code state}: active (aboard a ship at sea), sunk (the ship went down, waiting
     * to go on), waiting (registered, not yet aboard).
     */
    public record RosterEntry(String playerId, String name, String alias, String teamId, String shipId,
                              String designation, String station, String state) {}
    public record AimDecision(String playerId, String shipId, long revision, String requestId, boolean accept) {}
    public record Command(String playerId, String shipId, long revision, String station,
                          PlayerStateUpdate motion, FlakFireRequest shot, Integer tubeSide) {}
    public record HitCommand(String playerId, String shipId, long revision, ClientPlaneHitRequest hit) {}
    public record AlignCommand(String playerId, String shipId, long revision, String mode) {}
    public record LookoutAimCommand(String playerId, String shipId, long revision, String weapon, double yaw, double pitch) {}

    public synchronized AimResult aimFromLookout(LookoutAimCommand command) {
        Crew c = authorized(new Command(command.playerId(), command.shipId(), command.revision(), "lookout", null, null, null), "lookout");
        requireActive(c);
        if (!List.of("flak", "cannon").contains(command.weapon())
                || !Double.isFinite(command.yaw()) || !Double.isFinite(command.pitch()))
            throw new IllegalArgumentException("Ungueltige Ausrichtung.");
        expireAimRequests(c);
        var gunner = c.members.values().stream().filter(m -> m.station().equals(command.weapon())).findFirst().orElse(null);
        if (gunner != null) {
            c.aimRequests.computeIfAbsent(command.weapon(), weapon -> new AimRequest(UUID.randomUUID().toString(), c.shipId,
                    command.playerId(), command.revision(), gunner.playerId(), gunner.revision(), weapon,
                    command.yaw(), command.pitch(), aimNowMillis() + 10_000, "pending"));
            return new AimResult(true, null);
        }
        game.aimCrewWeapon(c.controller, c.team, command.weapon(), command.yaw(), command.pitch());
        c.vacantSince.put(command.weapon(), aimNowMillis());
        return new AimResult(false, game.snapshot());
    }

    public synchronized View decideLookoutAim(AimDecision command) {
        Crew c = authorized(new Command(command.playerId(), command.shipId(), command.revision(), null, null, null, null), null);
        requireActive(c);
        expireAimRequests(c);
        var request = c.aimRequests.values().stream().filter(r -> r.id().equals(command.requestId())
                && r.recipient().equals(command.playerId()) && r.status().equals("pending"))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Anfrage nicht mehr verfuegbar."));
        if (command.accept()) game.aimCrewWeapon(c.controller, c.team, request.weapon(), request.yaw(), request.pitch());
        c.aimRequests.put(request.weapon(), request.decided(command.accept() ? "accepted" : "declined"));
        return view(command.playerId());
    }

    long aimNowMillis() { return System.currentTimeMillis(); }

    private int retainedScore(ReturnState state) {
        return state != null && aimNowMillis() - state.departedAt() < PERSONAL_SCORE_RETENTION_MILLIS
                ? state.score() : 0;
    }

    private void expireAimRequests(Crew c) {
        c.aimRequests.values().removeIf(r -> {
            var from = c.members.get(r.requester());
            var to = c.members.get(r.recipient());
            return r.expiresAt() <= aimNowMillis() || !c.shipId.equals(r.shipId())
                    || from == null || to == null || from.revision() != r.requesterRevision()
                    || to.revision() != r.recipientRevision();
        });
    }

    public synchronized GameSnapshot alignUnoccupiedWeapons(AlignCommand command) {
        Crew c = authorized(new Command(command.playerId(), command.shipId(), command.revision(), "bridge", null, null, null), "bridge");
        requireActive(c);
        if (!List.of("flat", "air-defense").contains(command.mode())) throw new IllegalArgumentException("Unbekannte Ausrichtung.");
        boolean air = command.mode().equals("air-defense");
        for (String station : gunStations(c)) {
            if (botGunners(c)) break; // Bots man the free guns of a destroyer: there is nothing to align.
            if (c.members.values().stream().anyMatch(m -> m.station().equals(station))) continue;
            boolean flak = weaponOf(station).equals("flak");
            double pitch = air ? Math.toRadians(flak ? 18 : 20) : 0;
            game.aimCrewWeapon(c.controller, c.team, station, restYaw(c, station), Math.max(pitch, restPitch(c, station)));
            c.vacantSince.put(station, Long.MAX_VALUE);
        }
        if (c.members.values().stream().noneMatch(m -> m.station().equals("lookout"))) {
            c.lookoutReset++;
            c.vacantSince.put("lookout", Long.MAX_VALUE);
        }
        return game.snapshot();
    }

    private void refreshRound() {
        Object current = game.recruitmentRoundIdentity();
        if (round == current) return;
        var surviving = new HashSet<>(byPlayer.values());
        for (Crew c : surviving) {
            c.aimRequests.clear();
            c.vacantSince.clear();
            c.lookoutReset++;
            c.members.keySet().removeIf(p -> !players.isRegisteredPlayer(p));
            if (!c.botShip && !c.members.isEmpty() && !c.members.containsKey(c.controller)) c.controller = c.members.keySet().iterator().next();
        }
        byPlayer.entrySet().removeIf(e -> !e.getValue().members.containsKey(e.getKey()));
        surviving.removeIf(c -> c.members.isEmpty());
        // Team activation can rebuild the world, so activate all teams before assigning ships.
        for (Crew c : surviving) game.activateTeam(c.team);
        for (Crew c : surviving) {
            if (c.botShip && !boardNewBotShip(c)) becomeOwnShipCrew(c);
            if (!c.botShip) game.assignPlayerVehicle(c.controller, c.team, c.vehicleType);
            c.members.replaceAll((id, m) -> new Member(id, m.name(), m.station(), ++revision));
            publishCrewedGuns(c);
        }
        round = game.recruitmentRoundIdentity();
    }

    synchronized void synchronizeWorld() { refreshRound(); }

    private static String botCrewKey(String shipId) { return "crew-" + shipId; }

    /** A new round brings a new bot destroyer of the same colour; the crew moves over to it. */
    private boolean boardNewBotShip(Crew c) {
        game.unbindBotCrew(c.controller, c.team);
        var ship = game.crewableBotShips().stream().filter(s -> s.teamId().equals(c.team)
                && byPlayer.values().stream().noneMatch(o -> o != c && o.botShip && o.shipId.equals(s.id()))).findFirst();
        if (ship.isEmpty()) return false;
        c.shipId = ship.get().id();
        c.controller = botCrewKey(c.shipId);
        return game.bindBotCrew(c.controller, c.team, c.shipId);
    }

    /** Without a bot destroyer the crew continues like any crew: the first member gets the ship and the bridge. */
    private void becomeOwnShipCrew(Crew c) {
        c.botShip = false;
        c.controller = c.members.keySet().iterator().next();
        Member first = c.members.get(c.controller); // Nobody stood on the bot's bridge.
        c.members.put(first.playerId(), new Member(first.playerId(), first.name(), "bridge", first.revision()));
    }

    private boolean shipActive(Crew c) {
        return game.snapshot().ships().stream().anyMatch(s -> s.id().equals(c.shipId) && "active".equals(s.state())
                && (c.botShip ? "bot".equals(s.controlledBy()) : c.controller.equals(s.controlledBy())));
    }

    /** On a destroyer bots man every gun nobody of the crew stands at: on the bot's and on a player's own. */
    private void publishCrewedGuns(Crew c) {
        if (!botGunners(c)) return;
        if (c.publishedShipId != null && !c.publishedShipId.equals(c.shipId)) game.crewedBotGuns(c.publishedShipId, Map.of());
        var stationByPlayer = new HashMap<String, String>();
        c.members.values().forEach(m -> stationByPlayer.put(m.playerId(), m.station()));
        game.crewedBotGuns(c.shipId, stationByPlayer);
        c.publishedShipId = stationByPlayer.isEmpty() ? null : c.shipId;
    }

    private static boolean botGunners(Crew c) {
        return c.botShip || Destroyer.TYPE.equals(c.vehicleType);
    }

    /** Names of the people aboard a bot destroyer, for the recruitment list. */
    public synchronized List<Member> botShipMembers(String shipId) {
        refreshRound();
        return byPlayer.values().stream().filter(c -> c.botShip && c.shipId.equals(shipId)).findFirst()
                .map(c -> List.copyOf(c.members.values())).orElse(List.of());
    }

    public synchronized boolean botShipFull(String shipId) {
        return botShipMembers(shipId).size() >= BOT_DESTROYER_STATIONS.size();
    }

    /** Joining a bot destroyer needs nobody's consent: the bot keeps the bridge, the newcomer takes a free gun. */
    public synchronized View joinBotShip(String shipId, Account applicant) {
        refreshRound();
        if (players.isAliasRegistered(applicant.alias()) || hasAccount(applicant.id())) throw new IllegalArgumentException("Bereits an Bord.");
        // As with an own ship: whoever comes aboard after everybody left starts a new round.
        if ("finished".equals(game.snapshot().state())) {
            game.resetCurrentSetup();
            refreshRound();
        }
        game.activateTeam(applicant.team());
        var ship = game.crewableBotShips().stream().filter(s -> s.id().equals(shipId) && s.teamId().equals(applicant.team()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Schiff nicht verfuegbar."));
        Crew c = byPlayer.values().stream().filter(o -> o.botShip && o.shipId.equals(shipId)).findFirst().orElse(null);
        if (c == null) {
            c = new Crew(botCrewKey(shipId), ship);
            c.botShip = true;
        }
        Crew crew = c;
        String station = stations(crew).stream().filter(st -> crew.members.values().stream().noneMatch(m -> st.equals(m.station())))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Alle Positionen sind belegt."));
        if (!game.bindBotCrew(crew.controller, crew.team, shipId)) throw new IllegalArgumentException("Schiff nicht aktiv.");
        String player = "player-" + applicant.alias() + "-" + UUID.randomUUID().toString().substring(0, 12);
        game.registerPlayer(player, applicant.alias(), applicant.nickname(), applicant.team(), applicant.id());
        ReturnState previous = returnsByAccount.get(applicant.id());
        if (previous != null) game.restorePersonalScore(player, retainedScore(previous));
        crew.members.put(player, new Member(player, applicant.nickname(), station, ++revision));
        byPlayer.put(player, crew);
        publishCrewedGuns(crew);
        awaitingConnection.put(player, System.currentTimeMillis() + 120_000);
        return view(player);
    }

    private Crew crew(String player) {
        refreshRound();
        if (!players.isRegisteredPlayer(player)) return null;
        if (game.gameMode() == GameMode.BURN_DOWN) reconcileReentry(player);
        Crew crew = byPlayer.get(player);
        if (crew == null) {
            var ship = game.snapshot().ships().stream().filter(s -> player.equals(s.controlledBy())
                    && Destroyer.isCrewShipType(s.vehicleType()) && "active".equals(s.state())).findFirst().orElse(null);
            if (ship == null) return null;
            crew = new Crew(player, ship);
            crew.members.put(player, new Member(player, players.playerName(players.aliasForPlayer(player)), "bridge", ++revision));
            byPlayer.put(player, crew);
            publishCrewedGuns(crew);
        }
        return crew;
    }

    /** Runs only for a player without an active hull. Surviving crews are never rearranged. */
    private void reconcileReentry(String player) {
        if (!"running".equals(game.snapshot().state())) return;
        Crew joined = byPlayer.get(player);
        if (joined != null && joined.botShip) {
            if (shipActive(joined)) return;
            // Burn-down has no replacement for the sunk bot destroyer: each gunner continues on their own.
            joined.members.remove(player);
            byPlayer.remove(player);
            publishCrewedGuns(joined);
            if (joined.members.isEmpty()) game.unbindBotCrew(joined.controller, joined.team);
            joined = null;
        }
        Crew group = joined;
        String controller = group == null ? player : group.controller;
        if (game.snapshot().ships().stream().anyMatch(v -> controller.equals(v.controlledBy()) && "active".equals(v.state()))) return;
        String team = players.teamIdForPlayer(player);
        var replacement = game.reenter(controller, team, group == null ? null : group.vehicleType);
        if (replacement.isPresent()) {
            if (group != null) { group.shipId = replacement.get().id(); group.respawnAt = 0; group.aimRequests.clear(); }
            return;
        }
        // Materialize crews for surviving solo torpedo-boat controllers before counting free seats.
        for (var ship : game.snapshot().ships()) {
            if (!team.equals(ship.teamId()) || !"active".equals(ship.state()) || !Destroyer.isCrewShipType(ship.vehicleType())
                    || !players.isRegisteredPlayer(ship.controlledBy()) || byPlayer.containsKey(ship.controlledBy())) continue;
            Crew existing = new Crew(ship.controlledBy(), ship);
            existing.members.put(existing.controller, new Member(existing.controller, players.playerName(players.aliasForPlayer(existing.controller)), "bridge", ++revision));
            byPlayer.put(existing.controller, existing);
        }
        List<Member> displaced = group == null
                ? List.of(new Member(player, players.playerName(players.aliasForPlayer(player)), "bridge", ++revision))
                : List.copyOf(group.members.values());
        var active = game.snapshot().ships().stream().filter(v -> "active".equals(v.state())).map(VehicleSnapshot::id).collect(java.util.stream.Collectors.toSet());
        var destinations = new HashSet<>(byPlayer.values()).stream()
                .filter(c -> c != group && c.team.equals(team) && active.contains(c.shipId) && c.members.size() < stations(c).size())
                .sorted(Comparator.<Crew>comparingInt(c -> c.members.size()).thenComparing(c -> c.id)).toList();
        if (destinations.stream().mapToInt(c -> stations(c).size() - c.members.size()).sum() < displaced.size()) return;
        Crew together = destinations.stream().filter(c -> stations(c).size() - c.members.size() >= displaced.size()).findFirst().orElse(null);
        for (Member member : displaced) {
            Crew destination = together != null ? together : destinations.stream().filter(c -> c.members.size() < stations(c).size()).findFirst().orElseThrow();
            String station = stations(destination).stream().filter(s -> destination.members.values().stream().noneMatch(m -> s.equals(m.station()))).findFirst().orElseThrow();
            destination.members.put(member.playerId(), new Member(member.playerId(), member.name(), station, ++revision));
            byPlayer.put(member.playerId(), destination);
            publishCrewedGuns(destination);
        }
        if (group != null) { group.members.clear(); group.aimRequests.clear(); publishCrewedGuns(group); }
    }

    public synchronized boolean managed(String player) { return crew(player) != null; }
    public synchronized List<Member> members(String player) {
        var c = crew(player);
        return c == null ? List.of() : List.copyOf(c.members.values());
    }
    public synchronized String identity(String player) { var c = crew(player); return c == null ? player : c.id; }
    public synchronized boolean exists(String identity) {
        refreshRound();
        return byPlayer.values().stream().anyMatch(c -> c.id.equals(identity)
                && c.members.keySet().stream().anyMatch(players::isRegisteredPlayer));
    }
    public synchronized String contact(String identity) {
        refreshRound();
        return byPlayer.values().stream().filter(c -> c.id.equals(identity)).map(c -> c.controller).findFirst().orElse(null);
    }
    public synchronized boolean hasAccount(String accountId) {
        refreshRound();
        return byPlayer.keySet().stream().anyMatch(p -> accountId.equals(players.accountIdForPlayer(p)));
    }

    public synchronized void connected(String player) { awaitingConnection.remove(player); }

    @dev.meak.context.Scheduled(fixedDelay = 1, timeUnit = java.util.concurrent.TimeUnit.SECONDS)
    public synchronized void expireUnclaimedPlaces() {
        refreshRound();
        var expired = awaitingConnection.entrySet().stream().filter(e -> e.getValue() <= System.currentTimeMillis())
                .map(Map.Entry::getKey).toList();
        for (String player : expired) { leave(player); players.unregisterPlayer(player); }
        alignIdlePositions();
    }

    /** Torpedo boat flak rests facing aft; on the destroyer each gun faces away from the superstructure. */
    private static double restPitch(Crew c, String station) {
        return Destroyer.TYPE.equals(c.vehicleType) ? Destroyer.restPitch(station) : 0;
    }

    private static double restYaw(Crew c, String station) {
        if (Destroyer.TYPE.equals(c.vehicleType)) return Destroyer.restYaw(station);
        return station.equals("flak") ? Math.PI : 0;
    }

    synchronized void alignIdlePositions() {
        long now = aimNowMillis();
        for (Crew c : new HashSet<>(byPlayer.values())) {
            if (botGunners(c)) continue; // Bot gunners aim a destroyer's free guns themselves.
            if (game.snapshot().ships().stream().noneMatch(s -> s.id().equals(c.shipId) && "active".equals(s.state()))) continue;
            var idle = new ArrayList<>(gunStations(c));
            idle.add("lookout");
            for (String station : idle) {
                if (c.members.values().stream().anyMatch(m -> station.equals(m.station()))) {
                    c.vacantSince.remove(station);
                    continue;
                }
                long since = c.vacantSince.computeIfAbsent(station, key -> now);
                if (since == Long.MAX_VALUE || now - since < 30_000) continue;
                if (station.equals("lookout")) c.lookoutReset++;
                else game.aimCrewWeapon(c.controller, c.team, station, restYaw(c, station), restPitch(c, station));
                c.vacantSince.put(station, Long.MAX_VALUE);
            }
        }
    }

    /** Everyone registered, read only: no respawn, no round change, no side effects. */
    public synchronized List<RosterEntry> roster(GameSnapshot state) {
        var shipsById = new HashMap<String, VehicleSnapshot>();
        for (VehicleSnapshot ship : state.ships()) shipsById.putIfAbsent(ship.id(), ship);
        var roster = new ArrayList<RosterEntry>();
        for (var player : players.players()) {
            String id = player.playerId();
            if (id == null) continue;
            Crew c = byPlayer.get(id);
            Member member = c == null ? null : c.members.get(id);
            if (c != null && member == null) c = null;
            String shipId = c != null ? c.shipId : state.ships().stream().filter(s -> id.equals(s.controlledBy()))
                    .map(VehicleSnapshot::id).findFirst().orElse(null);
            VehicleSnapshot ship = shipId == null ? null : shipsById.get(shipId);
            Crew crew = c;
            boolean aboard = ship != null && "active".equals(ship.state()) && (crew == null
                    || (crew.botShip ? "bot".equals(ship.controlledBy()) : crew.controller.equals(ship.controlledBy())));
            String status = aboard ? "active" : shipId == null ? "waiting" : "sunk";
            String station = member != null ? member.station() : aboard ? "bridge" : null;
            roster.add(new RosterEntry(id, player.nickname(), player.initials(), c != null ? c.team : player.teamId(),
                    shipId, ship == null ? null : ship.designation(), station, status));
        }
        return roster;
    }

    public synchronized View view(String player) {
        Crew c = crew(player);
        if (c == null) return null;
        var ship = game.snapshot().ships().stream().filter(s -> "active".equals(s.state()) && (c.botShip
                ? s.id().equals(c.shipId) && "bot".equals(s.controlledBy()) : c.controller.equals(s.controlledBy())))
                .findFirst().orElse(null);
        // The bot destroyer comes back under its own id; sinking released the crew's handle.
        if (ship != null && c.botShip) game.bindBotCrew(c.controller, c.team, c.shipId);
        if (ship != null) {
            c.shipId = ship.id();
            c.respawnAt = 0;
            if (!c.shipId.equals(c.publishedShipId)) publishCrewedGuns(c);
        }
        else if (c.respawnAt == 0) c.respawnAt = System.currentTimeMillis() + 6000;
        else if (!c.botShip && game.gameMode() == GameMode.ENDLESS && System.currentTimeMillis() >= c.respawnAt) {
            game.assignPlayerVehicle(c.controller, c.team, c.vehicleType);
            c.respawnAt = System.currentTimeMillis() + 1000;
        }
        Member m = c.members.get(player);
        expireAimRequests(c);
        return new View(c.id, c.shipId, c.controller, m.station(), m.revision(), List.copyOf(c.members.values()),
                c.aimRequests.values().stream().filter(r -> r.requester().equals(player) || r.recipient().equals(player)).toList(), c.lookoutReset, ship);
    }

    public synchronized View join(String recipient, Account applicant) {
        Crew c = crew(recipient);
        if (c == null || !c.team.equals(applicant.team())) throw new IllegalArgumentException("Schiff nicht verfuegbar.");
        // Refresh the crew's ship after respawn before validating admission.
        view(recipient);
        if (players.isAliasRegistered(applicant.alias()) || hasAccount(applicant.id())) throw new IllegalArgumentException("Bereits an Bord.");
        String station = stations(c).stream().filter(s -> c.members.values().stream().noneMatch(m -> s.equals(m.station())))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Alle Positionen sind belegt."));
        if (game.snapshot().ships().stream().noneMatch(s -> s.id().equals(c.shipId) && c.controller.equals(s.controlledBy()) && "active".equals(s.state())))
            throw new IllegalArgumentException("Schiff nicht aktiv.");
        String player = "player-" + applicant.alias() + "-" + UUID.randomUUID().toString().substring(0, 12);
        game.registerPlayer(player, applicant.alias(), applicant.nickname(), applicant.team(), applicant.id());
        ReturnState previous = returnsByAccount.get(applicant.id());
        if (previous != null) game.restorePersonalScore(player, retainedScore(previous));
        c.members.put(player, new Member(player, applicant.nickname(), station, ++revision));
        byPlayer.put(player, c);
        // A joiner takes a free gun from its bot gunner.
        publishCrewedGuns(c);
        awaitingConnection.put(player, System.currentTimeMillis() + 120_000);
        return view(player);
    }

    public synchronized View switchStation(Command command) {
        Crew c = authorized(command, null);
        if (!stations(c).contains(command.station())) throw new IllegalArgumentException("Unbekannte Position.");
        if (c.members.values().stream().anyMatch(m -> m.station().equals(command.station()) && !m.playerId().equals(command.playerId())))
            throw new IllegalArgumentException("Position bereits belegt.");
        Member old = c.members.get(command.playerId());
        if (!old.station().equals(command.station())) {
            c.members.put(old.playerId(), new Member(old.playerId(), old.name(), command.station(), ++revision));
            c.vacantSince.put(old.station(), aimNowMillis());
            c.vacantSince.remove(command.station());
            publishCrewedGuns(c);
        }
        return view(command.playerId());
    }

    private Crew authorized(Command command, String station) {
        Crew c = crew(command.playerId());
        if (c == null) throw new IllegalArgumentException("Nicht an Bord.");
        Member m = c.members.get(command.playerId());
        if (m.revision() != command.revision() || !c.shipId.equals(command.shipId())
                || (station != null && !station.equals(m.station())))
            throw new IllegalArgumentException("Position nicht mehr zugeteilt.");
        return c;
    }

    public synchronized GameSnapshot motion(Command command) {
        return motion(command, false);
    }

    /** debugTeleportAllowed: only the administrator's debug teleport skips the plausibility check. */
    public synchronized GameSnapshot motion(Command command, boolean debugTeleportAllowed) {
        Crew c = authorized(command, "bridge");
        PlayerStateUpdate u = Objects.requireNonNull(command.motion());
        requireActive(c);
        return game.updatePlayerState(new PlayerStateUpdate(c.controller, c.team, u.x(), u.z(), u.heading(), u.speed(),
                u.turnVelocity(), u.engineOrder(), u.rudderDegrees(), u.clientTime(), u.debugTeleport() && debugTeleportAllowed, c.vehicleType,
                0, 0, null, null, null, null, "surface"));
    }

    public synchronized GameSnapshot aim(Command command) {
        Crew c = authorized(command, command.station());
        String weapon = weaponOf(command.station());
        if (weapon == null) throw new IllegalArgumentException("Kein Geschuetz.");
        requireActive(c);
        var u = Objects.requireNonNull(command.motion());
        Double yaw = weapon.equals("flak") ? u.flakYaw() : u.cannonYaw();
        Double pitch = weapon.equals("flak") ? u.flakPitch() : u.cannonPitch();
        if (yaw == null || pitch == null || !Double.isFinite(yaw) || !Double.isFinite(pitch)) throw new IllegalArgumentException("Ungueltige Ausrichtung.");
        return game.aimCrewWeapon(c.controller, c.team, command.station(), yaw, pitch);
    }

    public synchronized GameSnapshot dropDepthCharges(Command command) {
        Crew c = authorized(command, null);
        if (!List.of("bridge", "lookout", "flak", "flak-aft").contains(c.members.get(command.playerId()).station()))
            throw new IllegalArgumentException("Nur Bruecke, Ausguck oder Flak.");
        requireActive(c);
        return game.dropDepthCharges(c.botShip ? "bot" : c.controller, command.playerId(), c.shipId);
    }

    public synchronized GameSnapshot fire(Command command, String station) {
        String mount = station.equals("torpedo") ? "bridge" : mountFor(command.playerId(), station);
        Crew c = authorized(command, mount);
        requireActive(c);
        if (station.equals("torpedo")) {
            return game.fireTorpedo(new FireTorpedoRequest(c.controller, c.team, c.vehicleType, 0, 0, 0, 0, 0, 2, 0,
                    0, 0, command.tubeSide(), 0, "surface"));
        }
        var s = Objects.requireNonNull(command.shot());
        var shot = new FlakFireRequest(c.controller, c.team, c.shipId, s.x(), s.y(), s.z(), s.vx(), s.vy(), s.vz(), s.weaponYaw(), s.weaponPitch());
        return station.equals("flak") ? game.fireFlak(shot, command.playerId(), mount) : game.fireCannon(shot, command.playerId(), mount);
    }

    public synchronized GameSnapshot planeHit(HitCommand command) {
        var hit = Objects.requireNonNull(command.hit());
        if (!List.of("flak", "cannon").contains(hit.weaponType())) throw new IllegalArgumentException("Unbekannte Waffe.");
        Crew c = authorized(new Command(command.playerId(), command.shipId(), command.revision(), null, null, null, null),
                mountFor(command.playerId(), hit.weaponType()));
        requireActive(c);
        return game.reportClientPlaneHit(new ClientPlaneHitRequest(c.controller, c.team, c.shipId, hit.targetShipId(), hit.weaponType(), hit.x(), hit.y(), hit.z()), command.playerId());
    }

    private void requireActive(Crew c) {
        if (!"running".equals(game.snapshot().state())) throw new IllegalArgumentException("Die Runde ist beendet.");
        if (!shipActive(c) || c.botShip && !game.bindBotCrew(c.controller, c.team, c.shipId))
            throw new IllegalArgumentException("Schiff nicht aktiv.");
    }

    public synchronized void leave(String player) {
        refreshRound();
        String accountId = players.accountIdForPlayer(player);
        if (accountId != null) {
            Crew current = byPlayer.get(player);
            var snapshot = game.snapshot();
            var ship = snapshot.ships().stream().filter(s -> current == null
                    ? player.equals(s.controlledBy()) : s.id().equals(current.shipId)).findFirst().orElse(null);
            if (ship != null) returnsByAccount.put(accountId,
                    new ReturnState(ship, snapshot.killsByPlayer().getOrDefault(player, 0), aimNowMillis()));
        }
        awaitingConnection.remove(player);
        Crew c = byPlayer.remove(player);
        if (c == null) return;
        Member departed = c.members.remove(player);
        if (departed != null) c.vacantSince.put(departed.station(), aimNowMillis());
        if (c.botShip) {
            publishCrewedGuns(c);
            if (c.members.isEmpty()) game.unbindBotCrew(c.controller, c.team);
            return;
        }
        if (c.controller.equals(player) && !c.members.isEmpty()) {
            String next = c.members.keySet().iterator().next();
            game.transferCrewController(player, next, c.team);
            c.controller = next;
        }
        // The bot gunner takes the gun back; an empty crew leaves its ship to the fleet.
        publishCrewedGuns(c);
    }
}

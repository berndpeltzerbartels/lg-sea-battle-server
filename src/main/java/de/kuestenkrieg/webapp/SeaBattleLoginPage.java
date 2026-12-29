package de.kuestenkrieg.webapp;

import dev.meak.*;
import de.kuestenkrieg.game.GameSnapshot;
import de.kuestenkrieg.game.GameStateService;
import de.kuestenkrieg.game.SeaBattlePlayerRegistry;
import de.kuestenkrieg.game.VehicleSnapshot;
import de.kuestenkrieg.webapp.account.Account;
import de.kuestenkrieg.webapp.account.AccountService;
import de.kuestenkrieg.webapp.game.GameService;
import de.kuestenkrieg.webapp.playsession.PlaySessionService;
import dev.meak.validation.LabelKey;
import dev.meak.validation.Mandatory;
import dev.meak.validation.RegExpr;
import dev.meak.validation.ValidationFailedException;

import java.util.*;
import java.util.stream.Collectors;

@Page("/start.html")
public class SeaBattleLoginPage {

    private static final List<TeamOption> PUBLIC_TEAMS = List.of(
            new TeamOption("light", "Light"),
            new TeamOption("dark", "Dark")
    );

    private static final List<TeamOption> ALL_TEAMS = List.of(
            new TeamOption("light", "Light"),
            new TeamOption("dark", "Dark"),
            new TeamOption("green", "Green"),
            new TeamOption("sand", "Sand")
    );

    private final GameStateService gameStateService;
    private final SeaBattlePlayerRegistry playerRegistry;
    private final AccountService accountService;
    private final GameService gameService;
    private final PlaySessionService playSessionService;
    private final de.kuestenkrieg.game.CrewService crew;

    public SeaBattleLoginPage(GameStateService gameStateService, SeaBattlePlayerRegistry playerRegistry,
                              AccountService accountService,
                              GameService gameService,
                              PlaySessionService playSessionService, de.kuestenkrieg.game.CrewService crew) {
        this.gameStateService = gameStateService;
        this.playerRegistry = playerRegistry;
        this.accountService = accountService;
        this.gameService = gameService;
        this.playSessionService = playSessionService;
        this.crew = crew;
    }

    @FormData("login")
    LoginForm login(@NullAllowed @LocalStorage("accountId") String accountId,
                    @NullAllowed @LocalStorage("vehicleType") String vehicleType,
                    @NullAllowed @SessionStorage("controllerStartDraft") de.kuestenkrieg.webapp.controller.ControllerStartDraft draft) {
        if (draft != null) return new LoginForm(draft.id(), draft.nickname(), draft.alias(), draft.team(), draft.email(), normalizeVehicleType(draft.vehicleType()));
        Account account = accountService.findAccountById(accountId).orElseGet(this::newAccount);
        return new LoginForm(
                account.id(),
                account.nickname(),
                account.alias(),
                account.team(),
                account.email(),
                normalizeVehicleType(vehicleType)
        );
    }

    @ModelData("vehicleHandbook")
    HandbookLink vehicleHandbook(@NullAllowed @LocalStorage("vehicleType") String vehicleType) {
        String type = normalizeVehicleType(vehicleType);
        boolean submarine = "submarine".equals(type);
        boolean destroyer = "destroyer".equals(type);
        return new HandbookLink("/sea-battle/handbuch/" + (submarine ? "u-boot" : destroyer ? "zerstoerer" : "torpedoboot") + "/index.html",
                submarine ? "U-Boot kennenlernen" : destroyer ? "Zerstörer kennenlernen" : "Torpedoboot kennenlernen");
    }

    public record HandbookLink(String href, String label) {}

    @ModelData("enlisting")
    boolean enlisting(@NullAllowed @QueryParameter("mode") String mode) {
        return "crew".equals(mode);
    }

    @FormData("enlist")
    EnlistForm enlist(@NullAllowed @LocalStorage("accountId") String accountId) {
        Account account = accountService.findAccountById(accountId).orElseGet(this::newAccount);
        return new EnlistForm(account.id(), account.nickname(), account.alias());
    }

    @Action
    PageUrlResponse enlistCrew(@FormData("enlist") EnlistForm form) {
        String alias = form.alias().trim().toUpperCase(Locale.ROOT);
        if (isAliasActive(alias, form.id())) {
            throw new ValidationFailedException("/enlist/alias", "seaBattle.aliasTaken");
        }
        Account previous = accountService.findAccountById(form.id()).orElse(null);
        Account saved = accountService.saveAccount(new Account(
                form.id() == null || form.id().isBlank() ? UUID.randomUUID().toString() : form.id(),
                normalizeName(form.nickname()), alias, previous == null ? null : previous.team(),
                previous == null ? null : previous.email()));
        crew.departForSelection(saved.id());
        return new PageUrlResponse("/crew.html").localStorage("accountId", saved.id());
    }

    public record EnlistForm(String id,
            @Mandatory @RegExpr("[\\p{L}0-9 .'-]{2,40}") @LabelKey("seaBattle.nickname") String nickname,
            @Mandatory @RegExpr("[A-Za-z0-9]{1,5}") @LabelKey("seaBattle.alias") String alias) {}

    @ModelData("teams")
    List<TeamOption> teams() {
        Map<String, List<PlayerEntry>> playersByTeam = players().stream()
                .collect(Collectors.groupingBy(PlayerEntry::teamId, LinkedHashMap::new, Collectors.toList()));

        return PUBLIC_TEAMS.stream()
                .map(team -> team.withPlayers(playersByTeam.getOrDefault(team.id(), List.of())))
                .toList();
    }

    @ModelData("teamOptions")
    List<TeamOption> teamOptions() {
        return PUBLIC_TEAMS;
    }

    @ModelData("players")
    List<PlayerEntry> players() {
        GameSnapshot snapshot = gameStateService.snapshot();
        Map<String, Integer> kills = snapshot.killsByPlayer();
        Map<String, VehicleSnapshot> shipsByPlayer = snapshot.ships().stream()
                .filter(ship -> ship.controlledBy() != null && ship.controlledBy().startsWith("player-"))
                .collect(Collectors.toMap(VehicleSnapshot::controlledBy, ship -> ship, (left, ignored) -> left));

        return playerRegistry.players().stream()
                .map(player -> {
                    VehicleSnapshot ship = player.playerId() == null ? null : shipsByPlayer.get(player.playerId());
                    String teamId = ship == null ? player.teamId() : ship.teamId();
                    String playerId = player.playerId();
                    return new PlayerEntry(
                            displayName(player.nickname()),
                            player.initials(),
                            teamId,
                            teamLabel(teamId),
                            ship == null ? "-" : ship.id().toUpperCase(Locale.ROOT).replace("-", " "),
                            playerId == null ? 0 : kills.getOrDefault(playerId, 0),
                            ship == null ? "-" : mapSector(ship.x(), ship.z()));
                })
                .sorted(Comparator.comparing(PlayerEntry::team).thenComparing(PlayerEntry::initials))
                .toList();
    }

    @Action("configureController")
    PageUrlResponse configureController(@FormData("login") de.kuestenkrieg.webapp.controller.ControllerStartDraft draft) {
        return new PageUrlResponse("/controller.html").sessionStorage("controllerStartDraft", draft);
    }

    @Action
    PageUrlResponse startGame(@FormData("login") LoginForm form) {
        Account account = normalizeAccount(form);
        String initials = account.alias();
        if (isAliasActive(initials, account.id())) {
            throw new ValidationFailedException("/login/alias", "seaBattle.aliasTaken");
        }
        Account savedAccount = accountService.saveAccount(account);
        String vehicleType = normalizeVehicleType(form.vehicleType());
        try {
            crew.startOwnShip(savedAccount, vehicleType);
        } catch (de.kuestenkrieg.game.DuelSlotUnavailableException e) {
            throw new ValidationFailedException("/login/team", "seaBattle.duelColorTaken");
        } catch (de.kuestenkrieg.game.RoundAdmissionException e) {
            throw new ValidationFailedException("/login/team", "seaBattle.roundFull");
        }
        String target = switch (vehicleType) {
            case "submarine" -> "/app?vehicle=submarine";
            case "destroyer" -> "/app?vehicle=destroyer";
            default -> "/app";
        };
        return new PageUrlResponse(target)
                .localStorage("accountId", savedAccount.id())
                .localStorage("vehicleType", vehicleType)
                .sessionStorage("controllerStartDraft", null);
    }

    private void startOrFindSession(Account account, String vehicleType) {
        String initials = account.alias() == null ? "" : account.alias().trim().toUpperCase(Locale.ROOT);
        String teamId = account.team() == null ? "" : account.team().trim().toLowerCase(Locale.ROOT);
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
        gameStateService.assignPlayerVehicle(playerId, teamId, vehicleType);
    }

    private String createPlayerId(String initials) {
        return "player-" + initials + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private Account newAccount() {
        return new Account(UUID.randomUUID().toString(), "", "", "", "");
    }

    private Account normalizeAccount(LoginForm form) {
        return new Account(
                form.id() == null || form.id().isBlank() ? UUID.randomUUID().toString() : form.id(),
                normalizeName(form.nickname()),
                form.alias() == null ? "" : form.alias().trim().toUpperCase(Locale.ROOT),
                form.team(),
                normalizeEmail(form.email()));
    }

    private String normalizeVehicleType(String vehicleType) {
        if ("submarine".equals(vehicleType) || "destroyer".equals(vehicleType)) {
            return vehicleType;
        }
        return "torpedo-boat";
    }

    private boolean isAliasActive(String initials, String accountId) {
        return playerRegistry.isAliasRegisteredForOtherAccount(initials, accountId)
                || playSessionService.isAliasActiveForOtherAccount(gameService.activeGameId(), initials, accountId);
    }

    private String normalizeName(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }

    private String normalizeEmail(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String displayName(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private String teamLabel(String teamId) {
        return ALL_TEAMS.stream()
                .filter(team -> team.id().equals(teamId))
                .map(TeamOption::label)
                .findFirst()
                .orElse(teamId);
    }

    private String mapSector(double x, double z) {
        int sectorSize = 600;
        int origin = 5400;
        int column = Math.max(0, Math.min(25, (int) Math.floor((x + origin) / sectorSize)));
        int row = Math.max(0, Math.min(99, (int) Math.floor((z + origin) / sectorSize)));
        return String.valueOf((char) ('A' + column)) + row;
    }

    public record TeamOption(String id, String label, List<PlayerEntry> players) {
        TeamOption(String id, String label) {
            this(id, label, List.of());
        }

        TeamOption withPlayers(List<PlayerEntry> players) {
            return new TeamOption(id, label, List.copyOf(players));
        }
    }

    public record LoginForm(
            String id,

            @Mandatory
            @RegExpr("[\\p{L}0-9 .'-]{2,40}")
            @LabelKey("seaBattle.nickname")
            String nickname,

            @Mandatory
            @RegExpr("[A-Za-z0-9]{1,5}")
            @LabelKey("seaBattle.alias")
            String alias,

            @Mandatory
            @RegExpr("light|dark")
            @LabelKey("seaBattle.team")
            String team,

            @LabelKey("seaBattle.email")
            String email,

            @Mandatory
            @RegExpr("torpedo-boat|destroyer|submarine")
            String vehicleType
    ) {
    }

    public record PlayerEntry(String name, String initials, String teamId, String team, String ship, int kills,
                              String sector) {
    }
}

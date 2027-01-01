package de.kuestenkrieg.game;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class GameSessionTest {
    @Test
    void shotEventSurvivesProjectileImpactButExpires() {
        assertShotEventSurvivesImpact(false);
    }

    @Test
    void flakShotEventSurvivesProjectileImpactButExpires() {
        assertShotEventSurvivesImpact(true);
    }

    private void assertShotEventSurvivesImpact(boolean flak) {
        GameSession session = new GameSession(new GameSetup(
                "shot-event-test", new WorldMap(99001, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 2, 0, 0)))),
                List.of(new Vector2(0, 0))));
        FlakFireRequest request = new FlakFireRequest("captain", "light", "light-1",
                0, 0.1, 30, 0, -100, 100);
        if (flak) session.applyFireFlak(request, "gunner");
        else session.applyFireCannon(request, "gunner");
        assertEquals(1, session.snapshot().weaponShots().size());
        assertTrue(session.snapshot().weaponShots().get(0).id().startsWith(flak ? "flak-" : "cannon-"));
        session.update(0.3, radarService, navigationService, session.worldMap());
        assertEquals(1, session.snapshot().flakProjectiles().size());
        assertEquals("gunner", session.snapshot().weaponShots().get(0).shooterPlayerId());
        for (int i = 0; i < 30; i++) session.update(0.1, radarService, navigationService, session.worldMap());
        assertTrue(session.snapshot().weaponShots().isEmpty());
        session.update(20, radarService, navigationService, session.worldMap());
        assertTrue(session.snapshot().flakProjectiles().isEmpty());
    }

    private static final double TORPEDO_BOAT_MODEL_SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    private static final double SCOUT_PLANE_START_Y = 220;
    private static final double TORPEDO_BOAT_MODEL_WATERLINE_Y = -0.2;
    private static final double RAM_BOW_OFFSET = 3.68;
    private static final int ENGINE_FULL_ASTERN = 0;
    private static final int ENGINE_STOP = 2;
    private static final int ENGINE_SLOW = 3;
    private static final int ENGINE_ONE_THIRD = 4;
    private static final int ENGINE_HALF = 5;
    private static final int ENGINE_TWO_THIRDS = 6;
    private static final int ENGINE_FULL = 7;
    private static final int ENGINE_FLANK = 8;

    private final RadarService radarService = new RadarService();
    private final NavigationService navigationService = new NavigationService();

    @Test
    void usesInjectedWorldAndFleets() {
        GameSetup setup = new GameSetup(
                "tiny-test",
                new WorldMap(9001, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", -10, 0, 0, 2, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 10, 0, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(-10, 0), new Vector2(10, 0))
        );

        GameSession session = new GameSession(setup);
        GameSnapshot snapshot = session.snapshot();

        assertEquals("tiny-test", snapshot.sessionId());
        assertEquals(9001, session.worldMap().version());
        assertEquals(2, snapshot.ships().size());
        assertEquals("red-1", snapshot.ships().get(0).id());
        assertEquals("blue-1", snapshot.ships().get(1).id());
    }

    @Test
    void firstPlayerCommandMayFireBeforePositionSyncAssignedShip() {
        GameSession session = new GameSession(new GameSetup(
                "first-fire-test",
                new WorldMap(9025, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        GameSnapshot snapshot = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light"));

        VehicleSnapshot ship = findShip(snapshot, "light-1");
        assertNotNull(ship);
        assertEquals("player-BP-test", ship.controlledBy());
        assertEquals(12, ship.torpedoesRemaining());
        assertEquals(1, snapshot.torpedoes().size());
    }

    @Test
    void playerAssignmentSkipsScoutPlanes() {
        GameSession session = new GameSession(new GameSetup(
                "player-assignment-skips-scout-planes-test",
                new WorldMap(90255, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-F1", "light", -20, 0, 0, "bot", 7, 0, 0, "scout-plane"),
                        ship("light-S1", "light", 20, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(20, 0))
        ));

        GameSnapshot snapshot = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light"));

        VehicleSnapshot assignedShip = snapshot.ships().stream()
                .filter(ship -> "player-BP-test".equals(ship.controlledBy()))
                .findFirst()
                .orElseThrow();
        assertEquals("light-S1", assignedShip.id());
        assertEquals("torpedo-boat", assignedShip.vehicleType());
        assertEquals(1, snapshot.torpedoes().size());
    }

    @Test
    void playerCanJoinAsSubmarineWithBoatMovementRules() {
        GameSession session = new GameSession(new GameSetup(
                "player-submarine-assignment-test",
                new WorldMap(90256, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-S1", "light", 0, 0, 0, "bot", ENGINE_STOP, 0, 99)
                ))),
                List.of(new Vector2(0, 0))
        ));

        GameSnapshot snapshot = session.updatePlayerState(new PlayerStateUpdate(
                "player-BP-test", "light", 12, 0, 0, 6, 0, ENGINE_FULL, 0, 0, false, "submarine", 80
        ), navigationService, session.worldMap());

        VehicleSnapshot ship = findShip(snapshot, "light-S1");
        assertEquals("player-BP-test", ship.controlledBy());
        assertEquals("submarine", ship.vehicleType());
        assertEquals(0, ship.y(), 0.001);
        for (double depth : new double[]{-5.58, -12, SeaBattleGameConfig.SUBMARINE_DEEP_Y}) {
            GameSnapshot submerged = session.updatePlayerState(new PlayerStateUpdate(
                    "player-BP-test", "light", 12, 0, 0, 6, 0, ENGINE_FULL, 0, 0, false, "submarine", depth
            ), navigationService, session.worldMap());
            assertEquals(depth, findShip(submerged, "light-S1").y(), .001);
        }
    }

    @Test
    void playerVehicleAssignmentImmediatelyConvertsAvailableBoatSlotToSubmarine() {
        GameSession session = new GameSession(new GameSetup(
                "player-submarine-start-assignment-test",
                new WorldMap(90257, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-S1", "light", 0, 0, 0, "bot", ENGINE_STOP, 0, 99)
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.assignPlayerVehicle("player-BP-test", "light", "submarine");

        VehicleSnapshot ship = findShip(session.snapshot(), "light-S1");
        assertEquals("player-BP-test", ship.controlledBy());
        assertEquals("submarine", ship.vehicleType());
        assertEquals(0, ship.y(), 0.001);
    }

    @Test
    void surfacedSubmarineCanFireTorpedoWithoutTorpedoScope() {
        GameSession session = new GameSession(new GameSetup(
                "surfaced-submarine-fire-test",
                new WorldMap(90258, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-S1", "light", 0, 0, 0, "player-BP-test", ENGINE_STOP, 0, 0, "submarine")
                ))),
                List.of(new Vector2(0, 0))
        ));
        session.updatePlayerState(new PlayerStateUpdate(
                "player-BP-test", "light", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0,
                false, "submarine", 0, 0, null, null, null, null, "surface"
        ), navigationService, session.worldMap());

        GameSnapshot snapshot = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light"));

        assertEquals(1, snapshot.torpedoes().size());
        assertEquals("light-S1", snapshot.torpedoes().get(0).shipId());
    }

    @Test
    void scoutPlanePlayerCanFireAirTorpedo() {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-fire-test",
                new WorldMap(9026, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 7, 0, 0, "scout-plane")
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane", 80),
                navigationService,
                session.worldMap()
        );
        GameSnapshot snapshot = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light", "scout-plane"));

        VehicleSnapshot ship = findShip(snapshot, "light-1");
        assertNotNull(ship);
        assertEquals("scout-plane", ship.vehicleType());
        assertEquals(1, snapshot.torpedoes().size());
        assertEquals("light-1", snapshot.torpedoes().get(0).shipId());
        assertEquals("airborne", snapshot.torpedoes().get(0).state());
        assertTrue(snapshot.torpedoes().get(0).y() > 70);
    }

    @Test
    void scoutPlanePlayerAirTorpedoUsesOneAndHalfSecondCooldown() {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-torpedo-cooldown-test",
                new WorldMap(9028, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 7, 0, 0, "scout-plane")
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane", 80),
                navigationService,
                session.worldMap()
        );

        GameSnapshot first = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light", "scout-plane"));
        GameSnapshot blocked = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light", "scout-plane"));
        session.update(1.49, radarService, navigationService, session.worldMap());
        GameSnapshot stillBlocked = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light", "scout-plane"));
        session.update(0.02, radarService, navigationService, session.worldMap());
        GameSnapshot released = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light", "scout-plane"));

        assertEquals(1, first.torpedoes().size());
        assertEquals(1, blocked.torpedoes().size());
        assertEquals(1, stillBlocked.torpedoes().size());
        assertEquals(2, released.torpedoes().size());
    }

    @Test
    void airborneTorpedoCanHitScoutPlaneBeforeReachingWater() {
        GameSession session = new GameSession(new GameSetup(
                "airborne-torpedo-plane-hit-test",
                new WorldMap(9029, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                new VehicleSetup("light-F1", "light", new Vector2(0, 0), Math.PI / 2,
                                        "bot", 7, 0, 0, "scout-plane", 80)
                        )),
                        new FleetSetup("dark", List.of(
                                new VehicleSetup("dark-F1", "dark", new Vector2(11, 0), Math.PI,
                                        "scenario", 7, 0, 99, "scout-plane", 77.6)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(25, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, Math.PI / 2, 30, 0, 7, 0, 0,
                        false, "scout-plane", 80),
                navigationService,
                session.worldMap()
        );
        session.fireTorpedo(new FireTorpedoRequest(
                "player-BP-test", "light", "scout-plane", 0, 0, Math.PI / 2, 30, 0, 7, 0, 80, 0, null, 1
        ));

        GameSnapshot snapshot = session.snapshot();
        for (int i = 0; i < 20 && "active".equals(findShip(snapshot, "dark-F1").state()); i += 1) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertEquals("sunk", findShip(snapshot, "dark-F1").state());
        assertTrue(snapshot.torpedoImpacts().stream()
                .anyMatch(impact -> "plane-hit".equals(impact.reason()) && "dark-F1".equals(impact.targetShipId())));
    }

    @Test
    void torpedoCannotSinkFullySubmergedSubmarine() {
        GameSession session = new GameSession(new GameSetup(
                "submerged-submarine-torpedo-ignore-test",
                new WorldMap(9031, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-S1", "light", 0, -24, 0, "player-light", ENGINE_STOP, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-U1", "dark", 0, 0, Math.PI, "player-dark", ENGINE_STOP, 0, 99, "submarine")
                        ))
                ),
                List.of(new Vector2(0, -24), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-light", "light", 0, -24, 0, 0, 0, ENGINE_STOP, 0, 0,
                        false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-dark", "dark", 0, 0, Math.PI, 0, 0, ENGINE_STOP, 0, 0,
                        false, "submarine", SeaBattleGameConfig.SUBMARINE_DEEP_Y, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );

        session.fireTorpedo(new FireTorpedoRequest("player-light", "light"));
        for (int i = 0; i < 30; i += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
        }

        assertEquals("active", findShip(session.snapshot(), "dark-U1").state());
    }

    @Test
    void torpedoCanSinkPeriscopeDepthSubmarineOnDirectMastHit() {
        GameSession session = new GameSession(new GameSetup(
                "periscope-submarine-torpedo-ignore-test",
                new WorldMap(9032, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-S1", "light", 0, -24, 0, "player-light", ENGINE_STOP, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-U1", "dark", 0, 0, Math.PI, "player-dark", ENGINE_STOP, 0, 99, "submarine")
                        ))
                ),
                List.of(new Vector2(0, -24), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-light", "light", 0, -24, 0, 0, 0, ENGINE_STOP, 0, 0,
                        false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-dark", "dark", 0, 0, Math.PI, 0, 0, ENGINE_STOP, 0, 0,
                        false, "submarine", -1.86 * SeaBattleGameConfig.TORPEDO_BOAT_SCALE, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.fireTorpedo(new FireTorpedoRequest("player-light", "light"));
        for (int i = 0; i < 30; i += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
        }

        assertEquals("sunk", findShip(session.snapshot(), "dark-U1").state());
        assertTrue(session.snapshot().torpedoImpacts().stream()
                .anyMatch(impact -> "dark-U1".equals(impact.targetShipId()) && "ship-hit".equals(impact.reason())));
    }

    @Test
    void scoutPlaneBombsStartBelowPlaneAndNearReleaseBay() throws Exception {
        double planeHeading = Math.PI / 2;
        double planeY = 140;
        Vector2 planePosition = new Vector2(12, -18);
        GameSession session = new GameSession(new GameSetup(
                "bomb-release-geometry-test",
                new WorldMap(9030, List.of()),
                List.of(new FleetSetup("dark", List.of(
                        new VehicleSetup("dark-F1", "dark", planePosition, planeHeading,
                                "bot", 7, 0, 0, "scout-plane", planeY)
                ))),
                List.of(planePosition)
        ));

        Vehicle plane = shipEntity(session, "dark-F1");
        dropBombsFromScoutPlane(session, plane, 4.5);
        session.updateIdle(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals(1, snapshot.bombs().size());
        BombSnapshot bomb = snapshot.bombs().get(0);
        double dx = bomb.launchX() - planePosition.x();
        double dz = bomb.launchZ() - planePosition.z();
        double forward = dx * Math.sin(planeHeading) + dz * Math.cos(planeHeading);
        double right = dx * Math.cos(planeHeading) - dz * Math.sin(planeHeading);

        assertTrue(bomb.launchY() < planeY, "bomb must be released below the aircraft, not above it");
        assertTrue(bomb.launchY() > planeY - 2.0, "bomb release should stay close to the bay");
        assertEquals(bomb.launchY(), bomb.y(), 0.001, "fresh bomb visual state should start at its launch height");
        assertTrue(forward >= 0.0 && forward <= 1.0, "bomb release should be only slightly ahead of the aircraft");
        assertTrue(Math.abs(right) <= 0.4, "bomb release should stay near the aircraft centerline");
    }

    @Test
    void humanScoutPlaneCanDropBombsForScenarioObservation() {
        GameSession session = new GameSession(new GameSetup(
                "human-bomb-release-test",
                new WorldMap(9032, List.of()),
                List.of(new FleetSetup("light", List.of(
                        new VehicleSetup("light-F1", "light", new Vector2(0, 0), 0,
                                "player-human-bomb", 7, 0, 0, "scout-plane", 150)
                ))),
                List.of(new Vector2(0, 0))
        ));

        GameSnapshot snapshot = session.dropBomb(new BombDropRequest(
                "player-human-bomb",
                "light",
                0,
                150,
                0,
                0,
                30,
                0,
                0,
                "scout-plane"
        ));

        assertEquals(1, snapshot.bombs().size());
        assertEquals("light-F1", snapshot.bombs().get(0).shipId());
    }

    @Test
    void sleepingBotShipAcceleratesHardWhenEnemyAppearsNearby() {
        GameSession session = new GameSession(new GameSetup(
                "sleeping-bot-threat-response-test",
                new WorldMap(9031, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-1", "blue", 0, 180, Math.PI, "player-BP-test", 2, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 180))
        ));

        session.update(0.1, radarService, navigationService, session.worldMap());

        VehicleSnapshot bot = findShip(session.snapshot(), "red-1");
        assertNotNull(bot);
        assertEquals(ENGINE_FULL, bot.engineOrder());
    }

    @Test
    void restingEscortBotShipDoesNotSleepForever() {
        GameSession session = new GameSession(new GameSetup(
                "resting-escort-wake-test",
                new WorldMap(90311, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-escort", "red", 0, 30, 0, "bot", ENGINE_STOP, 0, 99),
                        ship("red-human", "red", 0, 0, 0, "player-BPB", ENGINE_STOP, 0, 99)
                ))),
                List.of(new Vector2(0, 30), new Vector2(0, 0))
        ));

        boolean woke = false;
        for (double elapsed = 0; elapsed < 70; elapsed += 0.25) {
            session.update(0.25, radarService, navigationService, session.worldMap());
            VehicleSnapshot escort = findShip(session.snapshot(), "red-escort");
            if (escort != null && escort.engineOrder() > ENGINE_STOP) {
                woke = true;
                break;
            }
        }

        assertTrue(woke, "resting escort bot should occasionally move instead of sleeping forever");
    }

    @Test
    void botPatrolsInsteadOfUsingAnUnlimitedIdleHumanHunt() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "idle-bot-human-hunt-wake-test",
                new WorldMap(90312, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 99)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", 0, 13000, Math.PI, "player-BPB", ENGINE_STOP, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 13000))
        ));

        boolean patrolled = false;
        for (double elapsed = 0; elapsed < 70; elapsed += 0.25) {
            session.update(0.25, radarService, navigationService, session.worldMap());
            VehicleSnapshot bot = findShip(session.snapshot(), "red-1");
            if (bot != null && bot.engineOrder() >= ENGINE_HALF) {
                patrolled = true;
                break;
            }
        }

        assertTrue(patrolled, "No target beyond acquisition range: keep moving toward the centre");
        assertNull(shipEntity(session, "red-1").surface().botNavigation.target);
    }

    @Test
    void idleBotShipPeriodicallyPatrolsWhenNoHumanPlayerExists() {
        GameSession session = new GameSession(new GameSetup(
                "idle-bot-patrol-wake-test",
                new WorldMap(90313, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-1", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 99)
                ))),
                List.of(new Vector2(0, 0))
        ));

        boolean patrolled = false;
        for (double elapsed = 0; elapsed < 70; elapsed += 0.25) {
            session.update(0.25, radarService, navigationService, session.worldMap());
            VehicleSnapshot bot = findShip(session.snapshot(), "red-1");
            if (bot != null && bot.engineOrder() >= ENGINE_HALF) {
                patrolled = true;
                break;
            }
        }

        assertTrue(patrolled, "idle bot without human targets should periodically patrol");
    }

    @Test
    void centerFallbackStartsWithNormalApproachSpeedInsteadOfWaiting() {
        GameSession session = new GameSession(new GameSetup(
                "idle-bot-calm-patrol-test",
                new WorldMap(90314, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-1", "red", 0, -200, 0, "bot", ENGINE_STOP, 0, 99)
                ))),
                List.of(new Vector2(0, 0))
        ));

        boolean checkedDuringPatrol = false;
        for (double elapsed = 0; elapsed < 70; elapsed += 0.25) {
            session.update(0.25, radarService, navigationService, session.worldMap());
            VehicleSnapshot bot = findShip(session.snapshot(), "red-1");
            if (bot != null && bot.engineOrder() >= ENGINE_HALF) {
                checkedDuringPatrol = true;
                assertEquals(ENGINE_HALF, bot.engineOrder(),
                        "Patrouille soll in Bewegung bleiben, aber nicht staendig die Fahrstufe wechseln.");
                assertTrue(elapsed >= .75, "Half speed follows the first second of gentle acceleration");
                assertTrue(Math.abs(bot.rudderDegrees()) <= 8, "The straight approach to map centre stays calm");
                break;
            }
        }

        assertTrue(checkedDuringPatrol, "Bot should enter a patrol window during the observed interval");
    }

    @Test
    void botKeepsFullSpeedWhenAttackingDistantTargets() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-distant-attack-cruise-test",
                new WorldMap(90315, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", ENGINE_HALF, 0, 99)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-1", "blue", 0, 520, Math.PI, "player-BP-test", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 520))
        ));

        assertEquals(ENGINE_FLANK, botAttackEngineOrder(session, "red-1", "blue-1", 520, 0),
                "Auf Distanz sollen Bots im Angriff weiter Vollgas fahren duerfen.");
    }

    @Test
    void botDoesNotDropToOneThirdSpeedWhenCloseTargetIsAlreadyAhead() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-close-attack-steady-speed-test",
                new WorldMap(90316, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", ENGINE_HALF, 0, 99)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-1", "blue", 0, 100, Math.PI, "bot", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 100))
        ));

        assertEquals(ENGINE_HALF, botAttackEngineOrder(session, "red-1", "blue-1", 100, 0),
                "Im Nahkampf soll ein sauber ausgerichteter Bot nicht ohne Not auf Drittelfahrt fallen.");
    }

    @Test
    void botDoesNotFireTorpedoThroughFriendlyShipOnStaticFiringLine() {
        GameSession session = new GameSession(new GameSetup(
                "bot-friendly-fire-line-test",
                new WorldMap(9033, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-shooter", "red", 0, 0, 0, "bot", ENGINE_HALF, 0, 0),
                                ship("red-screen", "red", 0, 82, 0, "bot", ENGINE_STOP, 0, 99)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-target", "blue", 0, 260, Math.PI, "player-BP-test", ENGINE_STOP, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 82), new Vector2(0, 260))
        ));

        session.update(0.1, radarService, navigationService, session.worldMap());

        assertTrue(session.snapshot().torpedoes().isEmpty());
    }

    @Test
    void botDoesNotFireTorpedoWhenEnemyIsOutsideStaticFiringLine() {
        GameSession session = new GameSession(new GameSetup(
                "bot-empty-torpedo-line-test",
                new WorldMap(9034, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-shooter", "red", 0, 0, 0, "bot", ENGINE_HALF, 0, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-target", "blue", 95, 95, Math.PI, "player-BP-test", ENGINE_STOP, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(95, 95))
        ));

        session.update(0.1, radarService, navigationService, session.worldMap());

        assertTrue(session.snapshot().torpedoes().isEmpty());
    }

    @Test
    void torpedoBoatPlayerCanFireVisibleFlakProjectile() {
        GameSession session = new GameSession(new GameSetup(
                "flak-fire-test",
                new WorldMap(9027, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        GameSnapshot snapshot = session.fireFlak(new FlakFireRequest(
                "player-BP-test", "light", "light-1", 0, 1.5 * TORPEDO_BOAT_MODEL_SCALE, -3 * TORPEDO_BOAT_MODEL_SCALE, 0, 60, 95, 0.7, 0.4
        ));

        assertEquals(1, snapshot.flakProjectiles().size());
        FlakProjectileSnapshot projectile = snapshot.flakProjectiles().get(0);
        assertEquals("light-1", projectile.shipId());
        assertEquals(1.5 * TORPEDO_BOAT_MODEL_SCALE, projectile.y(), 0.01);
        VehicleSnapshot ship = findShip(snapshot, "light-1");
        assertEquals(0.7, ship.flakYaw(), 0.01);
        assertEquals(0.4, ship.flakPitch(), 0.01);
    }

    @Test
    void periscopeDepthSubmarineCannotFireFlak() {
        GameSession session = new GameSession(new GameSetup(
                "periscope-submarine-flak-block-test",
                new WorldMap(9033, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-U1", "light", 0, 0, 0, "player-BP-test", ENGINE_STOP, 0, 99, "submarine")
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0,
                        false, "submarine", 0, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );
        GameSnapshot snapshot = session.fireFlak(new FlakFireRequest(
                "player-BP-test", "light", "light-U1", 0, 1.5 * TORPEDO_BOAT_MODEL_SCALE, -3 * TORPEDO_BOAT_MODEL_SCALE, 0, 60, 95, 0.7, 0.4
        ));

        assertEquals(0, snapshot.flakProjectiles().size());
    }

    @Test
    void cannonFirePublishesWeaponAim() {
        GameSession session = new GameSession(new GameSetup(
                "cannon-aim-test",
                new WorldMap(9045, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        GameSnapshot snapshot = session.fireCannon(new FlakFireRequest(
                "player-BP-test", "light", "light-1", 0, 1.5 * TORPEDO_BOAT_MODEL_SCALE, -3 * TORPEDO_BOAT_MODEL_SCALE, 0, 72, 120, -0.5, 0.32
        ));

        assertEquals(1, snapshot.flakProjectiles().size());
        VehicleSnapshot ship = findShip(snapshot, "light-1");
        assertEquals(-0.5, ship.cannonYaw(), 0.01);
        assertEquals(0.32, ship.cannonPitch(), 0.01);
    }

    @Test
    void flakHitScoutPlaneIsReportedAndSinksIt() {
        GameSession session = new GameSession(new GameSetup(
                "flak-hit-plane-test",
                new WorldMap(9028, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 3, 47, 0, "bot", 5, 0, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(3, 47))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-plane", "dark", 3, 47, 0, 14, 0, 7, 0, 0, false, "scout-plane", 30),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 1.5, 0, 0, 60, 95
        ));

        GameSnapshot snapshot = session.snapshot();
        for (int i = 0; i < 20 && snapshot.flakHits().isEmpty(); i += 1) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertFalse(snapshot.flakHits().isEmpty());
        assertEquals("dark-1", snapshot.flakHits().get(0).targetShipId());
        VehicleSnapshot plane = findShip(snapshot, "dark-1");
        assertNotNull(plane);
        assertEquals("sunk", plane.state());
        assertEquals("scout-plane", plane.vehicleType());
    }

    @Test
    void clientReportedCannonPlaneHitIsAuthoritative() {
        GameSession session = new GameSession(new GameSetup(
                "client-plane-hit-test",
                new WorldMap(9044, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 0, 80, 0, "bot", 7, 0, 0, "scout-plane")
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 80))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        GameSnapshot snapshot = session.reportClientPlaneHit(new ClientPlaneHitRequest(
                "player-gunner", "light", "light-1", "dark-1", "cannon", 0, 32, 80
        ));

        assertEquals("sunk", findShip(snapshot, "dark-1").state());
        assertEquals(1, snapshot.flakHits().size());
        assertTrue(snapshot.flakHits().get(0).id().startsWith("cannon-client-"));
        assertEquals("light-1", snapshot.flakHits().get(0).shipId());
        assertEquals("dark-1", snapshot.flakHits().get(0).targetShipId());
    }

    @Test
    void cannonHitUsesScoutPlaneBankWhenResolvingWingHits() {
        GameSession session = new GameSession(new GameSetup(
                "cannon-hit-banked-plane-test",
                new WorldMap(9043, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 0, 47, 0, "bot", 7, 35, 0, "scout-plane")
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 47))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-plane", "dark", 0, 47, 0, 14, -0.3, 7, 0, 0, false, "scout-plane", 30),
                navigationService,
                session.worldMap()
        );
        session.fireCannon(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 1.5, 0, 0, 65, 95
        ));

        GameSnapshot snapshot = session.snapshot();
        for (int i = 0; i < 20 && snapshot.flakHits().isEmpty(); i += 1) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertFalse(snapshot.flakHits().isEmpty());
        assertEquals("dark-1", snapshot.flakHits().get(0).targetShipId());
        assertEquals("sunk", findShip(snapshot, "dark-1").state());
    }

    @Test
    void scoutPlaneRespawnsAsPlaneAboveWater() {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-respawn-test",
                new WorldMap(9038, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 3, 47, 0, "bot", 5, 0, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(3, 47), new Vector2(1400, 1400))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-plane", "dark", 3, 47, 0, 14, 0, 7, 0, 0, false, "scout-plane", 30),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 1.5, 0, 0, 60, 95
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "dark-1", "sunk", 2);
        assertEquals("scout-plane", findShip(snapshot, "dark-1").vehicleType());

        for (int i = 0; i < 180; i += 1) {
            session.update(0.05, radarService, navigationService, session.worldMap());
        }
        VehicleSnapshot respawned = findShip(session.snapshot(), "dark-1");
        assertEquals("active", respawned.state());
        assertEquals("scout-plane", respawned.vehicleType());
        assertTrue(respawned.y() > 100);
    }

    @Test
    void flakProjectileCreatesWaterImpactWhenItHitsSeaLevel() {
        GameSession session = new GameSession(new GameSetup(
                "flak-water-impact-test",
                new WorldMap(9035, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 2.0, 0, 0, -40, 0
        ));

        session.update(0.1, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals(1, snapshot.flakProjectiles().size());
        assertTrue(snapshot.flakProjectiles().get(0).y() < 0);
        assertEquals(1, snapshot.flakImpacts().size());
        assertEquals("water-hit", snapshot.flakImpacts().get(0).reason());
        assertEquals(0, snapshot.flakImpacts().get(0).y(), 0.001);
        session.update(0.8, radarService, navigationService, session.worldMap());
        assertEquals(1, session.snapshot().flakProjectiles().size());
        assertEquals(1, session.snapshot().flakImpacts().size(), "Only one splash on water entry");
        session.update(8, radarService, navigationService, session.worldMap());
        assertTrue(session.snapshot().flakProjectiles().isEmpty());
    }

    @Test
    void flakProjectileCreatesLandImpactWhenItHitsTerrainHeight() {
        WorldMap worldMap = new WorldMap(9036, List.of(testIsland("impact-island", 0, 0, 60, 60)));
        GameSession session = new GameSession(new GameSetup(
                "flak-land-impact-test",
                worldMap,
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, -90, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, -90))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, -90, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 0, 6.0, 0, 0, -24, 0
        ));

        session.update(0.1, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals(0, snapshot.flakProjectiles().size());
        assertEquals(1, snapshot.flakImpacts().size());
        assertEquals("land-hit", snapshot.flakImpacts().get(0).reason());
        assertTrue(snapshot.flakImpacts().get(0).y() > 0);
    }

    @Test
    void flakProjectileSinksShipWhenItHitsHull() {
        GameSession session = new GameSession(new GameSetup(
                "flak-ship-surface-hit-test",
                new WorldMap(9037, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, -40, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 3, 0, 0, "target", 2, 0, 0)
                        ))
                ),
                List.of(new Vector2(0, -40), new Vector2(3, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, -40, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 0.5, -40, 0, 2.25, 95
        ));

        session.update(0.5, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals("active", findShip(snapshot, "dark-1").state());
        assertEquals(0, snapshot.flakHits().size());
        assertEquals(1, snapshot.flakImpacts().size());
        assertEquals("ship-hit", snapshot.flakImpacts().get(0).reason());
    }

    @Test
    void flakProjectileSinksShipWhenItHitsBridgeOrFunnel() {
        GameSession session = new GameSession(new GameSetup(
                "flak-ship-critical-hit-test",
                new WorldMap(9038, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, -40, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 3, 0, 0, "target", 2, 0, 0)
                        ))
                ),
                List.of(new Vector2(0, -40), new Vector2(3, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, -40, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 1.14, -40, 3, 6.2, 95
        ));

        session.update(0.5, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals("sunk", findShip(snapshot, "dark-1").state());
        assertEquals(1, snapshot.flakHits().size());
        assertEquals(1, snapshot.flakImpacts().size());
        assertEquals("ship-critical-hit", snapshot.flakImpacts().get(0).reason());
    }

    @Test
    void flakShotCrossingOwnShipDoesNotHitShooter() {
        GameSession session = new GameSession(new GameSetup(
                "flak-own-ship-hit-test",
                new WorldMap(9039, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 0, 1.14, -2, 0, 0, 95
        ));

        session.update(0.1, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals("active", findShip(snapshot, "light-1").state());
        assertEquals(1, snapshot.flakProjectiles().size());
        assertEquals(0, snapshot.flakHits().size());
        assertTrue(snapshot.flakImpacts().stream()
                .noneMatch(impact -> "ship-hit".equals(impact.reason()) || "ship-critical-hit".equals(impact.reason())));
    }

    @Test
    void flakShotOverOwnDeckCanLeaveShipBackwardAndForwardOffTheSide() {
        GameSession session = new GameSession(new GameSetup(
                "flak-own-deck-clearance-test",
                new WorldMap(9145, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 0, 0.64 * TORPEDO_BOAT_MODEL_SCALE, -2.92 * TORPEDO_BOAT_MODEL_SCALE, 0, 0, -95
        ));
        session.update(0.08, radarService, navigationService, session.worldMap());
        GameSnapshot backwardSnapshot = session.snapshot();

        assertEquals(1, backwardSnapshot.flakProjectiles().size());
        assertEquals(0, backwardSnapshot.flakImpacts().size());

        session.update(1.0, radarService, navigationService, session.worldMap());
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 0, 0.64 * TORPEDO_BOAT_MODEL_SCALE, -2.92 * TORPEDO_BOAT_MODEL_SCALE, 70, 0, 70
        ));
        session.update(0.08, radarService, navigationService, session.worldMap());
        GameSnapshot forwardSnapshot = session.snapshot();

        assertTrue(forwardSnapshot.flakProjectiles().stream()
                .anyMatch(projectile -> projectile.z() > -2.92 * TORPEDO_BOAT_MODEL_SCALE && projectile.x() > 0));
        assertTrue(forwardSnapshot.flakImpacts().stream()
                .noneMatch(impact -> "ship-hit".equals(impact.reason()) || "ship-critical-hit".equals(impact.reason())));
    }

    @Test
    void flakShotFromSternMountCanLeaveShipDirectlyAstern() {
        GameSession session = new GameSession(new GameSetup(
                "flak-astern-clearance-test",
                new WorldMap(9146, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 15, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 15))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 15, 0, 4, 0, 5, 0, 0,
                        false, "torpedo-boat", 0, 0, Math.PI, -0.07, null, null),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 0, 1.68, 4.25, 0, -82, -1250, Math.PI, -0.07
        ));

        GameSnapshot snapshot = session.snapshot();

        assertEquals(1, snapshot.flakProjectiles().size());
        assertEquals(0, snapshot.flakImpacts().size());
        assertEquals("active", findShip(snapshot, "light-1").state());
    }

    @Test
    void flakProjectileCanSinkFriendlyShip() {
        GameSession session = new GameSession(new GameSetup(
                "flak-friendly-ship-hit-test",
                new WorldMap(9040, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, -40, 0, "bot", 5, 0, 0),
                        ship("light-2", "light", 3, 0, 0, "friendly-target", 2, 0, 0)
                ))),
                List.of(new Vector2(0, -40), new Vector2(3, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, -40, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 1.14, -40, 3, 6.2, 95
        ));

        session.update(0.5, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals("active", findShip(snapshot, "light-1").state());
        assertEquals("sunk", findShip(snapshot, "light-2").state());
        assertEquals(1, snapshot.flakHits().size());
        assertEquals(1, snapshot.flakImpacts().size());
        assertEquals("ship-critical-hit", snapshot.flakImpacts().get(0).reason());
    }

    @Test
    void cannonProjectileSinksShipWhenItHitsHullHeight() {
        GameSession session = cannonShipHitSession("cannon-hull-hit-test");

        session.fireCannon(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 0.32, -40, 0, 2.8, 125
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "dark-1", "sunk", 1);
        assertEquals("sunk", findShip(snapshot, "dark-1").state());
        assertEquals(1, snapshot.flakImpacts().size());
        assertEquals("ship-critical-hit", snapshot.flakImpacts().get(0).reason());
    }

    @Test
    void cannonCloseSideShotHitGridCoversVisibleHullProfile() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "cannon-side-grid-hit-test",
                new WorldMap(9051, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", -18, 0, Math.PI / 2, "player-gunner", 2, 0, 99)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 0, 0, 0, "bot", 2, 0, 99)
                        ))
                ),
                List.of(new Vector2(-18, 0), new Vector2(0, 0))
        ));
        List<String> misses = new java.util.ArrayList<>();

        for (int forwardIndex = 0; forwardIndex < 10; forwardIndex += 1) {
            double forward = -3.75 + forwardIndex * (7.5 / 9.0);
            for (int heightIndex = 0; heightIndex < 10; heightIndex += 1) {
                double y = 0.02 + heightIndex * (0.62 / 9.0);
                FlakProjectile projectile = cannonSideShotProjectile(-0.7, 0.7, y, y, forward);
                Optional<Object> hit = projectileHit(session, "dark-1", projectile);
                if (hit.isEmpty() || !"ship-critical-hit".equals(flakTargetHitReason(hit.get()))) {
                    misses.add("forward=" + MathSupport.round(forward) + " y=" + MathSupport.round(y));
                }
            }
        }

        assertTrue(misses.isEmpty(), String.join("\n", misses));
    }

    @Test
    void cannonCloseSideShotDoesNotSinkWhenItPassesAboveDeck() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "cannon-side-grid-air-test",
                new WorldMap(9052, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", -18, 0, Math.PI / 2, "player-gunner", 2, 0, 99)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 0, 0, 0, "bot", 2, 0, 99)
                        ))
                ),
                List.of(new Vector2(-18, 0), new Vector2(0, 0))
        ));
        List<String> falseHits = new java.util.ArrayList<>();

        for (double forward : List.of(-3.75, -2.917, 2.083, 2.917, 3.75)) {
            FlakProjectile projectile = cannonSideShotProjectile(-0.7, 0.7, 0.96, 0.96, forward);
            Optional<Object> hit = projectileHit(session, "dark-1", projectile);
            if (hit.isPresent() && "ship-critical-hit".equals(flakTargetHitReason(hit.get()))) {
                falseHits.add("forward=" + MathSupport.round(forward));
            }
        }

        assertTrue(falseHits.isEmpty(), String.join("\n", falseHits));
    }

    @Test
    void cannonProjectileDoesNotHitShipFarAboveHullAndSuperstructure() {
        GameSession session = cannonShipHitSession("cannon-high-miss-test");

        session.fireCannon(new FlakFireRequest(
                "player-gunner", "light", "light-1", 3, 3.8 * TORPEDO_BOAT_MODEL_SCALE, -40, 0, 0, 125
        ));

        session.update(0.5, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "dark-1").state());
        assertTrue(snapshot.flakHits().isEmpty());
        assertTrue(snapshot.flakImpacts().stream().noneMatch(impact -> "ship-critical-hit".equals(impact.reason())));
    }

    @Test
    void flakProjectileHullHeightShipHitDoesNotSink() throws Exception {
        GameSession session = cannonShipHitSession("flak-hull-hit-test");
        FlakProjectile projectile = new FlakProjectile("flak-test", "light", "light-1", 3, 0.5 * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0, 0);

        Object hit = projectileHit(session, "dark-1", projectile).orElseThrow();

        assertEquals("ship-hit", flakTargetHitReason(hit));
        assertFalse(flakTargetHitSinks(hit));
    }

    @Test
    void flakProjectileHitsScoutPlaneAtDifferentHeadings() {
        assertProjectileHitsScoutPlaneAtHeading(0);
        assertProjectileHitsScoutPlaneAtHeading(Math.PI / 2);
        assertProjectileHitsScoutPlaneAtHeading(Math.PI);
        assertProjectileHitsScoutPlaneAtHeading(-Math.PI / 2);
    }

    @Test
    void cannonProjectileHitsBankedScoutPlane() {
        GameSession session = planeHitSession(
                "cannon-plane-banked-hit-test",
                Math.PI / 2,
                -0.42
        );

        session.fireCannon(new FlakFireRequest(
                "player-gunner", "light", "light-1", 0, 28, 0, 0, 0, 125
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "dark-1", "sunk", 1);
        assertEquals("sunk", findShip(snapshot, "dark-1").state());
        assertFalse(snapshot.flakHits().isEmpty());
        assertEquals("dark-1", snapshot.flakHits().get(0).targetShipId());
    }

    @Test
    void scoutPlanePlayerCanDropBomb() {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-bomb-test",
                new WorldMap(9031, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane", 80),
                navigationService,
                session.worldMap()
        );
        GameSnapshot snapshot = session.dropBomb(new BombDropRequest(
                "player-BP-test", "light", 0, 80, 0, 0, 14.5, 0, "scout-plane"
        ));

        VehicleSnapshot ship = findShip(snapshot, "light-1");
        assertNotNull(ship);
        assertEquals("scout-plane", ship.vehicleType());
        assertEquals(1, snapshot.bombs().size());
        assertEquals("light-1", snapshot.bombs().get(0).shipId());
    }

    @Test
    void pendingScoutPlaneBombsUseCurrentPlanePosition() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-moving-bomb-test",
                new WorldMap(9035, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0, "scout-plane")
                ))),
                List.of(new Vector2(0, 0))
        ));

        Vehicle plane = shipEntity(session, "light-1");
        plane.applyScoutPlaneWeaponState(new Vector2(0, 0), 80, 0, 14.5, 0);
        dropBombsFromScoutPlane(session, plane, 2.8);

        plane.applyScoutPlaneWeaponState(new Vector2(0, 40), 80, 0, 14.5, 0);
        // Just past the second bomb's release, one interval after the first.
        session.update(GameRules.BOMB_RELEASE_INTERVAL_SECONDS + 0.01, radarService, navigationService, session.worldMap());

        List<BombSnapshot> bombs = session.snapshot().bombs();
        assertTrue(bombs.size() >= 2);
        assertTrue(bombs.get(1).launchZ() > 35,
                "Delayed bombs must leave the current plane position, not the original release point");
        assertEquals(bombs.get(1).launchZ(), bombs.get(1).z(), 0.001,
                "Delayed bombs must not jump forward in the same server tick that releases them");

        session.update(0.2, radarService, navigationService, session.worldMap());
        BombSnapshot movingBomb = session.snapshot().bombs().stream()
                .filter(bomb -> bomb.id().equals(bombs.get(1).id()))
                .findFirst()
                .orElseThrow();
        assertEquals(bombs.get(1).launchZ(), movingBomb.launchZ(),
                "Launch position must stay the backend release point");
    }

    @Test
    void botScoutPlaneDropsBombsDuringStraightAttackRun() {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-bomb-test",
                new WorldMap(9041, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                new VehicleSetup(
                                        "light-plane-1",
                                        "light",
                                        new Vector2(0, -80),
                                        0,
                                        "bot",
                                        ENGINE_FULL,
                                        0,
                                        0,
                                        "scout-plane",
                                        50
                                )
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-1", "dark", 0, 0, Math.PI, "player-dark", ENGINE_HALF, 0, 99, "torpedo-boat")
                        ))
                ),
                List.of(new Vector2(0, -140), new Vector2(0, 140))
        ));

        for (int i = 0; i < 80 && session.snapshot().bombs().isEmpty(); i += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
        }

        assertFalse(session.snapshot().bombs().isEmpty(), "Bot scout plane should drop bombs in a straight attack window");
    }

    @Test
    void botScoutPlaneStartsTorpedoApproachBeforeCloseRange() {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-early-torpedo-approach-test",
                new WorldMap(9044, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-1", "light", 0, -520, 0, "bot", ENGINE_FULL, 0, 0, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-1", "dark", 0, 0, Math.PI, "player-dark", ENGINE_HALF, 0, 99, "torpedo-boat")
                        ))
                ),
                List.of(new Vector2(0, -360), new Vector2(0, 160))
        ));

        session.update(0.5, radarService, navigationService, session.worldMap());

        VehicleSnapshot plane = findShip(session.snapshot(), "light-plane-1");
        assertTrue(plane.y() < SCOUT_PLANE_START_Y,
                "Bot scout plane should already descend into its torpedo approach before the old close release range");
        assertTrue(session.snapshot().torpedoes().isEmpty(),
                "The early approach range must not immediately become a maximum-distance torpedo release");
        assertTrue(session.snapshot().bombs().isEmpty(),
                "The early torpedo approach must not be treated as a bombing run");
    }

    @Test
    void botScoutPlaneDoesNotReleaseTorpedoBeforeDescendingToAttackHeight() {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-high-torpedo-release-test",
                new WorldMap(9046, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-1", "light", 0, -260, 0, "bot", ENGINE_FULL, 0, 0, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-1", "dark", 0, 0, Math.PI, "player-dark", ENGINE_HALF, 0, 99, "torpedo-boat")
                        ))
                ),
                List.of(new Vector2(0, -300), new Vector2(0, 140))
        ));

        session.update(0.1, radarService, navigationService, session.worldMap());

        VehicleSnapshot plane = findShip(session.snapshot(), "light-plane-1");
        assertTrue(plane.y() > 118,
                "Test setup should still have the plane above a credible torpedo-drop height");
        assertTrue(session.snapshot().torpedoes().isEmpty(),
                "Bot scout plane must not release a torpedo while still high above torpedo-attack height");
    }

    @Test
    void botScoutPlanePrefersTorpedoOverBombsInSharedAttackRange() {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-prefers-torpedo-test",
                new WorldMap(9045, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                new VehicleSetup(
                                        "light-plane-1",
                                        "light",
                                        new Vector2(0, -220),
                                        0,
                                        "bot",
                                        ENGINE_FULL,
                                        0,
                                        0,
                                        "scout-plane",
                                        105
                                )
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-1", "dark", 0, 0, Math.PI, "player-dark", ENGINE_HALF, 0, 99, "torpedo-boat")
                        ))
                ),
                List.of(new Vector2(0, -260), new Vector2(0, 140))
        ));

        for (int i = 0; i < 20 && session.snapshot().torpedoes().isEmpty(); i += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
        }

        assertFalse(session.snapshot().torpedoes().isEmpty(),
                "Bot scout plane should use its torpedo in the shared bomb/torpedo attack range");
        assertTrue(session.snapshot().bombs().isEmpty(),
                "Bombing should remain the fallback, not the preferred attack in torpedo range");
    }

    @Test
    void botScoutPlaneIgnoresPeriscopeDepthSubmarineTargets() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-periscope-target-ignore-test",
                new WorldMap(9047, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                new VehicleSetup(
                                        "light-plane-1",
                                        "light",
                                        new Vector2(0, -220),
                                        0,
                                        "bot",
                                        ENGINE_FULL,
                                        0,
                                        0,
                                        "scout-plane",
                                        105
                                )
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-1", "dark", 0, 0, Math.PI, "player-dark", ENGINE_HALF, 0, 99, "submarine")
                        ))
                ),
                List.of(new Vector2(0, -260), new Vector2(0, 140))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-dark", "dark", 0, 0, Math.PI, 0, 0, ENGINE_STOP, 0, 0,
                        true, "submarine", 0, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        for (int i = 0; i < 20; i += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
        }

        assertTrue(session.snapshot().torpedoes().isEmpty(),
                "Bot scout plane should not use air torpedoes against a periscope-depth submarine");
        assertTrue(session.snapshot().bombs().isEmpty(),
                "Bot scout plane should not bomb a periscope-depth submarine it cannot currently see");
        assertTrue(selectBotScoutPlaneTargetId(session, "light-plane-1").isEmpty(),
                "Bot scout plane should not acquire a periscope-depth submarine as target");
    }

    @Test
    void botScoutPlaneThreatensMovingHumanTarget() {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-moving-target-test",
                new WorldMap(9042, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-1", "light", 0, -520, 0, "bot", ENGINE_FULL, 0, 0, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-1", "dark", 0, 0, Math.PI / 2, "player-dark", ENGINE_HALF, 0, 99, "torpedo-boat")
                        ))
                ),
                List.of(new Vector2(0, -540), new Vector2(0, 180))
        ));

        GameSnapshot snapshot = session.snapshot();
        for (int i = 0; i < 700 && "active".equals(findShip(snapshot, "dark-human-1").state()); i += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertEquals("sunk", findShip(snapshot, "dark-human-1").state(), "Moving human target should be sinkable by bot scout-plane attacks");
    }

    @Test
    void botScoutPlaneAvoidsLowAttackCourseAcrossLand() {
        WorldMap worldMap = new WorldMap(9043, List.of(testCoastline("blocking-ridge", 0, -80, 36, 36, 2.0, 80.0)));
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-land-avoidance-test",
                worldMap,
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-1", "light", 0, -170, 0, "bot", ENGINE_FULL, 0, 0, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-1", "dark", 0, 0, Math.PI, "player-dark", ENGINE_HALF, 0, 99, "torpedo-boat")
                        ))
                ),
                List.of(new Vector2(0, -190), new Vector2(0, 190))
        ));

        session.update(0.1, radarService, navigationService, worldMap);

        VehicleSnapshot plane = findShip(session.snapshot(), "light-plane-1");
        assertNotNull(plane);
        assertTrue(Math.abs(plane.rudderDegrees()) > 0, "Bot scout plane should turn away from a land-blocked low attack course");
    }

    @Test
    void botScoutPlaneTargetsCloserBotUntilHumanAttackIsForced() {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-human-target-test",
                new WorldMap(9037, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", 0, 0, 0, "bot", 7, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-player", "dark", 0, 80, Math.PI, "player-BPB", 5, 0, 99),
                                ship("dark-bot", "dark", 45, 40, Math.PI, "bot", 5, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        assertTrue(findShip(session.snapshot(), "light-plane").rudderDegrees() > 0,
                "Bot scout plane should target the closer bot until the forced human attack rule applies");
    }

    @Test
    void botScoutPlaneAvoidsBackToBackHumanAttacksWhenBotTargetsExist() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-human-cooldown-target-test",
                new WorldMap(9041, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", 0, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-player", "dark", 0, 80, Math.PI, "player-BPB", ENGINE_HALF, 0, 99),
                                ship("dark-bot", "dark", 95, 40, Math.PI, "bot", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        assertEquals("dark-bot", selectBotScoutPlaneTargetId(session, "light-plane").orElse(null),
                "Target choice, not the fly-through maneuver's rudder, determines who is attacked");
    }

    @Test
    void botScoutPlaneTargetsNearestHumanWhenNoBotTargetsRemain() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-human-only-target-test",
                new WorldMap(9054, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", 0, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-a", "dark", 620, 0, Math.PI, "player-A", ENGINE_HALF, 0, 99),
                                ship("dark-human-z", "dark", 0, 90, Math.PI, "player-Z", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));
        setBotScoutPlaneNonHumanAttackStreak(session, "light", "dark-human-a", 5);

        assertEquals("dark-human-z", selectBotScoutPlaneTargetId(session, "light-plane").orElse(null));
    }

    @Test
    void botScoutPlaneIgnoresFullySubmergedSubmarineTargets() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-submerged-target-ignore-test",
                new WorldMap(90545, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", 0, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-submerged", "dark", 0, 90, Math.PI, "player-dark", ENGINE_STOP, 0, 99, "submarine")
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-dark", "dark", 0, 90, Math.PI, 0, 0, ENGINE_STOP, 0, 0,
                        false, "submarine", 0, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );

        assertTrue(selectBotScoutPlaneTargetId(session, "light-plane").isEmpty());
    }

    @Test
    void botScoutPlanePrefersCleanApproachOverCloserSideTarget() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-clean-approach-target-test",
                new WorldMap(9055, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", 0, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-side", "dark", 80, 55, Math.PI, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-ahead", "dark", 0, 165, Math.PI, "bot", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        assertEquals("dark-ahead", selectBotScoutPlaneTargetId(session, "light-plane").orElse(null),
                "A bot scout plane should prefer a target already in a useful attack lane over a closer side target");
    }

    @Test
    void botScoutPlaneFliesThroughBeforeTurningOntoCloseSideTarget() {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-close-side-realign-test",
                new WorldMap(9056, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", 0, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-side", "dark", 135, 70, Math.PI, "bot", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        session.update(0.1, radarService, navigationService, session.worldMap());

        assertEquals(0, findShip(session.snapshot(), "light-plane").rudderDegrees(),
                "A close side target should trigger a straight fly-through instead of a tight circling turn");
    }

    @Test
    void onlyOneEnemyBotScoutPlaneAttacksOneHumanPlayer() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-single-attacker-test",
                new WorldMap(9048, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-a", "light", 0, -500, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-b", "light", 90, -520, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-player", "dark", 0, 0, 0, "player-BPB", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        assertEquals("dark-player", scoutPlaneAttackHumanId(session, "light-plane-a").orElse(null));
        assertTrue(scoutPlaneAttackHumanId(session, "light-plane-b").isEmpty());
    }

    @Test
    void botScoutPlaneAttackerIsReassignedWhenAttackerIsSunk() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-attacker-reassigned-test",
                new WorldMap(9049, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-a", "light", 0, -500, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-b", "light", 90, -520, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-player", "dark", 0, 0, 0, "player-BPB", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        sinkShip(session, "light-plane-a");

        assertTrue(scoutPlaneAttackHumanId(session, "light-plane-a").isEmpty());
        assertEquals("dark-player", scoutPlaneAttackHumanId(session, "light-plane-b").orElse(null));
    }

    @Test
    void onlyAssignedBotScoutPlaneCanForceHumanAttack() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-attacker-forced-human-test",
                new WorldMap(9050, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-a", "light", 0, -500, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-b", "light", 90, -520, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-player", "dark", 0, 0, 0, "player-BPB", ENGINE_HALF, 0, 99),
                                ship("dark-bot", "dark", 20, 0, 0, "bot", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));
        setBotScoutPlaneNonHumanAttackStreak(session, "light", "dark-player", 5);

        assertTrue(shouldForceHumanScoutPlaneTarget(session, "light-plane-a"));
        assertFalse(shouldForceHumanScoutPlaneTarget(session, "light-plane-b"));
    }

    @Test
    void botScoutPlaneDoesNotForceHumanAttackAfterOnlyFourNonHumanAttacks() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-two-attacks-no-human-force-test",
                new WorldMap(9052, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", 0, -500, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-player", "dark", 0, 0, 0, "player-BPB", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));
        setBotScoutPlaneNonHumanAttackStreak(session, "light", "dark-player", 4);

        assertFalse(shouldForceHumanScoutPlaneTarget(session, "light-plane"));
    }

    @Test
    void botScoutPlaneForcedHumanTargetIsNotLimitedToAttackRange() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-forced-human-target-test",
                new WorldMap(9038, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", 0, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-bot", "dark", 0, 90, Math.PI, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-player", "dark", 620, 0, Math.PI, "player-BPB", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));
        setBotScoutPlaneNonHumanAttackStreak(session, "light", "dark-player", 5);

        session.update(0.05, radarService, navigationService, session.worldMap());

        assertTrue(findShip(session.snapshot(), "light-plane").rudderDegrees() > 0,
                "Forced human targeting should turn toward a distant human instead of the closer bot");
    }

    @Test
    void nonHumanAttacksByOtherScoutPlanesCountTowardAssignedHumanAttack() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-team-human-attack-counter-test",
                new WorldMap(9053, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-a", "light", 0, -500, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-b", "light", 90, -520, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-c", "light", 180, -540, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-player", "dark", 0, 0, 0, "player-BPB", ENGINE_HALF, 0, 99),
                                ship("dark-bot-1", "dark", 200, 0, 0, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-bot-2", "dark", 260, 0, 0, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-bot-3", "dark", 320, 0, 0, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-bot-4", "dark", 380, 0, 0, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-bot-5", "dark", 440, 0, 0, "bot", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        recordBotScoutPlaneAttack(session, "light-plane-b", "dark-bot-1");
        recordBotScoutPlaneAttack(session, "light-plane-c", "dark-bot-2");
        recordBotScoutPlaneAttack(session, "light-plane-b", "dark-bot-3");
        recordBotScoutPlaneAttack(session, "light-plane-c", "dark-bot-4");
        recordBotScoutPlaneAttack(session, "light-plane-b", "dark-bot-5");

        assertTrue(shouldForceHumanScoutPlaneTarget(session, "light-plane-a"));
    }

    @Test
    void sinkingAssignedScoutPlaneRevertsItsNonHumanAttackCounterContribution() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-sunk-reverts-counter-test",
                new WorldMap(9064, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-a", "light", 0, -500, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-b", "light", 90, -520, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-c", "light", 180, -540, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-player", "dark", 0, 0, 0, "player-BPB", ENGINE_HALF, 0, 99),
                                ship("dark-bot-1", "dark", 200, 0, 0, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-bot-2", "dark", 260, 0, 0, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-bot-3", "dark", 320, 0, 0, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-bot-4", "dark", 380, 0, 0, "bot", ENGINE_HALF, 0, 99),
                                ship("dark-bot-5", "dark", 440, 0, 0, "bot", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        recordBotScoutPlaneAttack(session, "light-plane-a", "dark-bot-1");
        recordBotScoutPlaneAttack(session, "light-plane-b", "dark-bot-2");
        recordBotScoutPlaneAttack(session, "light-plane-b", "dark-bot-3");
        recordBotScoutPlaneAttack(session, "light-plane-b", "dark-bot-4");
        recordBotScoutPlaneAttack(session, "light-plane-b", "dark-bot-5");

        assertTrue(shouldForceHumanScoutPlaneTarget(session, "light-plane-a"));

        sinkShip(session, "light-plane-a");

        assertFalse(shouldForceHumanScoutPlaneTarget(session, "light-plane-b"),
                "Destroying the assigned attacker should also undo its non-human attack counter contribution");
    }

    @Test
    void forcedHumanScoutPlaneAttackThresholdGrowsWithHumanTargets() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-many-human-target-counter-test",
                new WorldMap(9063, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-a", "light", 0, -500, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-b", "light", 90, -520, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-c", "light", 180, -540, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human-a", "dark", 0, 0, 0, "player-A", ENGINE_HALF, 0, 99),
                                ship("dark-human-b", "dark", 70, 0, 0, "player-B", ENGINE_HALF, 0, 99),
                                ship("dark-human-c", "dark", 140, 0, 0, "player-C", ENGINE_HALF, 0, 99),
                                ship("dark-bot", "dark", 240, 0, 0, "bot", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));
        setBotScoutPlaneNonHumanAttackStreak(session, "light", "dark-human-a", 6);

        assertFalse(shouldForceHumanScoutPlaneTarget(session, "light-plane-a"));

        setBotScoutPlaneNonHumanAttackStreak(session, "light", "dark-human-a", 7);

        assertTrue(shouldForceHumanScoutPlaneTarget(session, "light-plane-a"));
    }

    @Test
    void humanScoutPlaneAttackClearsForcedHumanAttackState() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-scout-plane-human-attack-clears-state-test",
                new WorldMap(9039, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-human", "light", 0, 0, 0, "player-BPB", ENGINE_HALF, 0, 99)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-plane", "dark", 3, 47, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane")
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(3, 47))
        ));
        setBotScoutPlaneNonHumanAttackStreak(session, "dark", "light-human", 5);

        recordBotScoutPlaneAttack(session, "dark-plane", "light-human");

        assertFalse(botScoutPlaneNonHumanAttackStreak(session).containsKey("dark>light-human"));
    }

    @Test
    void torpedoBoatCannotDropBomb() {
        GameSession session = new GameSession(new GameSetup(
                "boat-bomb-test",
                new WorldMap(9032, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        GameSnapshot snapshot = session.dropBomb(new BombDropRequest(
                "player-BP-test", "light", 0, 22, 0, 0, 14.5, 0, "torpedo-boat"
        ));

        assertEquals(0, snapshot.bombs().size());
    }

    @Test
    void bombCanSinkShipAtSeaLevelImpact() {
        GameSession session = new GameSession(new GameSetup(
                "bomb-hit-test",
                new WorldMap(9033, List.of()),
                List.of(
                        new FleetSetup("light", List.of(ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0))),
                        new FleetSetup("dark", List.of(ship("dark-1", "dark", 0, 2.6, 0, "bot", 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(20, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane"),
                navigationService,
                session.worldMap()
        );
        session.dropBomb(new BombDropRequest(
                "player-BP-test", "light", 0, 1, 0, 0, 0, 0, "scout-plane"
        ));
        GameSnapshot snapshot = session.snapshot();
        for (int index = 0; index < 12 && snapshot.bombImpacts().isEmpty(); index += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertEquals("sunk", findShip(snapshot, "dark-1").state());
        assertEquals("ship-hit", snapshot.bombImpacts().get(0).reason());
    }

    @Test
    void bombCanStillSinkFullySubmergedSubmarineOnDirectHit() {
        GameSession session = new GameSession(new GameSetup(
                "submerged-submarine-bomb-direct-hit-test",
                new WorldMap(90335, List.of()),
                List.of(
                        new FleetSetup("light", List.of(ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0))),
                        new FleetSetup("dark", List.of(ship("dark-U1", "dark", 0, 2.6, 0, "player-dark", 2, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, 0), new Vector2(20, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-dark", "dark", 0, 2.6, 0, 0, 0, ENGINE_STOP, 0, 0,
                        false, "submarine", 0, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );
        session.dropBomb(new BombDropRequest(
                "player-BP-test", "light", 0, 1, 0, 0, 0, 0, "scout-plane"
        ));
        GameSnapshot snapshot = session.snapshot();
        for (int index = 0; index < 12 && snapshot.bombImpacts().isEmpty(); index += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertEquals("sunk", findShip(snapshot, "dark-U1").state());
        assertEquals("ship-hit", snapshot.bombImpacts().get(0).reason());
    }

    @Test
    void aBombOnTheBowOfADestroyerSinksIt() {
        // Where the first bomb meets the open sea, with the target far away.
        Vector2 landing = firstBombImpact(new GameSession(bombRange(ship("dark-1", "dark", 400, 400, 0, "scenario", ENGINE_STOP, 0, 99, "destroyer"))));
        // The destroyer reaches 7.8 model units forward: its bow, beyond the torpedo boat's length, lies on that spot.
        Vector2 centre = landing.subtract(Vector2.fromHeading(0).scale(7.2 * TORPEDO_BOAT_MODEL_SCALE));
        GameSession session = new GameSession(bombRange(ship("dark-1", "dark", centre.x(), centre.z(), 0, "scenario", ENGINE_STOP, 0, 99, "destroyer")));
        firstBombImpact(session);
        GameSnapshot snapshot = session.snapshot();
        assertEquals("ship-hit", snapshot.bombImpacts().get(0).reason());
        assertEquals("sunk", findShip(snapshot, "dark-1").state());
        // One report says what went down, how, and who did it: the person in the plane, not a ship id.
        ShipLossSnapshot loss = snapshot.shipLosses().get(0);
        assertEquals("dark-1", loss.shipId());
        assertTrue(loss.designation().startsWith("Z "), loss.designation());
        assertEquals("bomb", loss.weapon());
        assertEquals("light-1", loss.causeShipId());
        assertEquals("player-BP-test", loss.shooterId());
        assertEquals("player-BP-test", loss.causeCaptainId());
        assertNull(loss.captainId(), "A bot destroyer has no captain to name");
        assertEquals(List.of(), loss.crew());
    }

    private GameSetup bombRange(VehicleSetup target) {
        return new GameSetup("bomb-bow-test", new WorldMap(9035, List.of()),
                List.of(new FleetSetup("light", List.of(ship("light-1", "light", -300, -300, 0, "bot", 5, 0, 0))),
                        new FleetSetup("dark", List.of(target))),
                List.of(new Vector2(0, 0), new Vector2(20, 0)));
    }

    private Vector2 firstBombImpact(GameSession session) {
        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane"),
                navigationService, session.worldMap());
        session.dropBomb(new BombDropRequest("player-BP-test", "light", 0, 1, 0, 0, 0, 0, "scout-plane"));
        GameSnapshot snapshot = session.snapshot();
        for (int index = 0; index < 30 && snapshot.bombImpacts().isEmpty(); index += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }
        BombImpactSnapshot impact = snapshot.bombImpacts().get(0);
        return new Vector2(impact.x(), impact.z());
    }

    @Test
    void bombNearMissDoesNotSinkShip() {
        GameSession session = new GameSession(new GameSetup(
                "bomb-near-miss-test",
                new WorldMap(9034, List.of()),
                List.of(
                        new FleetSetup("light", List.of(ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0))),
                        new FleetSetup("dark", List.of(ship("dark-1", "dark", 8.0, 8.0, 0, "bot", 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(20, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane"),
                navigationService,
                session.worldMap()
        );
        session.dropBomb(new BombDropRequest(
                "player-BP-test", "light", 0, 1, 0, 0, 0, 0, "scout-plane"
        ));
        GameSnapshot snapshot = session.snapshot();
        for (int index = 0; index < 12 && snapshot.bombImpacts().isEmpty(); index += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertEquals("active", findShip(snapshot, "dark-1").state());
        assertEquals("sea-hit", snapshot.bombImpacts().get(0).reason());
    }

    @Test
    void torpedoesDoNotHitScoutPlanes() {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-torpedo-ignore-test",
                new WorldMap(9027, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, "bot", 5, 0, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 90, Math.PI, "bot", 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 90))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "blue", 0, 90, Math.PI, 8, 0, 7, 0, 0, false, "scout-plane"),
                navigationService,
                session.worldMap()
        );
        GameSnapshot snapshot = session.fireTorpedo(new FireTorpedoRequest("player-red-test", "red"));
        for (int index = 0; index < 90; index += 1) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals("scout-plane", findShip(snapshot, "blue-1").vehicleType());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void playerTorpedoCanSinkFriendlyShip() {
        GameSession session = new GameSession(new GameSetup(
                "player-friendly-torpedo-hit-test",
                new WorldMap(9028, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", ENGINE_HALF, 0, 0),
                        ship("light-2", "light", 0, 90, 0, "friendly-target", ENGINE_STOP, 0, 0)
                ))),
                List.of(new Vector2(0, 0), new Vector2(0, 90))
        ));

        GameSnapshot fired = session.fireTorpedo(new FireTorpedoRequest("player-BP-test", "light"));

        assertEquals(1, fired.torpedoes().size(), "player torpedo launch must not be blocked by friendly fire");
        GameSnapshot snapshot = tickUntilShipState(session, "light-2", "sunk", 2);

        assertEquals("active", findShip(snapshot, "light-1").state());
        assertEquals("sunk", findShip(snapshot, "light-2").state());
        assertTrue(snapshot.torpedoImpacts().stream()
                .anyMatch(impact -> "ship-hit".equals(impact.reason()) && "light-2".equals(impact.targetShipId())));
    }

    @Test
    void submarinePointBlankTorpedoHitSinksTargetAndShooter() {
        double submarineHeading = 0;
        double targetZ = 31.0;
        GameSession session = new GameSession(new GameSetup(
                "submarine-point-blank-torpedo-danger-test",
                new WorldMap(9034, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-U1", "light", 0, 0, submarineHeading, "player-light", ENGINE_STOP, 0, 0, "submarine")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-S1", "dark", 0, targetZ, submarineHeading, "player-dark", ENGINE_STOP, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, targetZ))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-light", "light", 0, 0, submarineHeading, 0, 0, ENGINE_STOP, 0, 0,
                        false, "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );

        session.fireTorpedo(new FireTorpedoRequest("player-light", "light"));
        GameSnapshot snapshot = tickUntilShipState(session, "dark-S1", "sunk", 2);

        assertEquals("sunk", findShip(snapshot, "dark-S1").state());
        assertEquals("sunk", findShip(snapshot, "light-U1").state());
    }

    @Test
    void sinkingSurfaceShipCrushesSubmergedSubmarineUnderHull() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "sinking-surface-ship-crushes-submarine-test",
                new WorldMap(9035, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-S1", "light", 0, -40, 0, "player-light", ENGINE_STOP, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-S1", "dark", 0, 0, 0, "player-dark", ENGINE_STOP, 0, 99),
                                ship("dark-U1", "dark", 0, 0, 0, "player-dark-sub", ENGINE_STOP, 0, 99, "submarine")
                        ))
                ),
                List.of(new Vector2(0, -40), new Vector2(0, 0))
        ));
        shipEntity(session, "dark-U1").applyPlayerState(
                new PlayerStateUpdate("player-dark-sub", "dark", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0,
                        false, "submarine", -19.26, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );

        session.fireTorpedo(new FireTorpedoRequest("player-light", "light"));
        GameSnapshot snapshot = tickUntilShipState(session, "dark-S1", "sunk", 2);

        assertEquals("sunk", findShip(snapshot, "dark-S1").state());
        assertEquals("active", findShip(snapshot, "dark-U1").state(), "Not a magic kill at the instant the surface ship dies");
        snapshot=tickUntilShipState(session,"dark-U1","sunk",15);
        assertEquals("sunk",findShip(snapshot,"dark-U1").state());
        assertTrue(snapshot.ramHits().stream().anyMatch(h -> "wreck-collision".equals(h.reason()) && h.targetShipId().equals("dark-U1")));
    }

    @Test
    void sinkingSurfaceShipDoesNotCrushSubmergedSubmarineBesideHull() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "sinking-surface-ship-misses-beside-submarine-test",
                new WorldMap(9036, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-S1", "light", 0, -40, 0, "player-light", ENGINE_STOP, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-S1", "dark", 0, 0, 0, "player-dark", ENGINE_STOP, 0, 99),
                                ship("dark-U1", "dark", 8.5, 0, 0, "player-dark-sub", ENGINE_STOP, 0, 99, "submarine")
                        ))
                ),
                List.of(new Vector2(0, -40), new Vector2(0, 0))
        ));
        shipEntity(session, "dark-U1").applyPlayerState(
                new PlayerStateUpdate("player-dark-sub", "dark", 8.5, 0, 0, 0, 0, ENGINE_STOP, 0, 0,
                        false, "submarine", 0, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );

        session.fireTorpedo(new FireTorpedoRequest("player-light", "light"));
        GameSnapshot snapshot = tickUntilShipState(session, "dark-S1", "sunk", 2);

        assertEquals("sunk", findShip(snapshot, "dark-S1").state());
        assertEquals("active", findShip(snapshot, "dark-U1").state());
    }

    @Test
    void botDoesNotWasteATorpedoOnAnEnemyBehindAnIslandButCanFirePastAnIsland() throws Exception {
        for (double islandX : new double[]{0, 100}) {
            var map = new WorldMap(9130, List.of(testIsland("obstacle", islandX, 110, 25, 25)));
            var session = new GameSession(new GameSetup("blocked-shot", map,
                    List.of(new FleetSetup("red", List.of(ship("shooter", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 0))),
                            new FleetSetup("blue", List.of(ship("target", "blue", 0, 260, 0, "player-target", ENGINE_STOP, 0, 99)))),
                    List.of(new Vector2(2000, 2000))), () -> new de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig(
                            de.kuestenkrieg.webapp.gameconfig.BotCombatConfig.defaults().withAimErrorAngle(0)));
            // Isolate the safety rule from the separately tested aiming error.
            session.updateIdle(0, radarService, navigationService, session.worldMap());
            assertEquals(islandX != 0, fireTorpedoAtTargetForTest(session, "shooter", "target"));
            if (islandX == 0) assertTrue(shipEntity(session, "shooter").canFire(0), "A withheld shot consumes no reload");
        }
    }

    @Test
    void botWithholdsTorpedoForANearbyFriendCrossingItsFutureTrackButAllowsARecedingFriend() throws Exception {
        for (double heading : new double[]{Math.PI / 2, -Math.PI / 2}) {
            var session = new GameSession(new GameSetup("moving-friend-shot", new WorldMap(9131, List.of()),
                    List.of(new FleetSetup("red", List.of(
                                    ship("shooter", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 0),
                                    ship("friend", "red", -30, 55, heading, "player-friend", ENGINE_STOP, 0, 99))),
                            new FleetSetup("blue", List.of(ship("target", "blue", 0, 260, 0, "player-target", ENGINE_STOP, 0, 99)))),
                    List.of(new Vector2(2000, 2000))), () -> new de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig(
                            de.kuestenkrieg.webapp.gameconfig.BotCombatConfig.defaults().withAimErrorAngle(0)));
            // Isolate the safety rule from the separately tested aiming error.
            session.updateIdle(0, radarService, navigationService, session.worldMap());
            shipEntity(session, "friend").applyPlayerState(new PlayerStateUpdate("player-friend", "red", -30, 55, heading, 17.5, 0,
                    ENGINE_FLANK, 0, 0, true, "torpedo-boat", 0, 0, null, null, null, null, "surface"), navigationService, session.worldMap());
            assertEquals(heading < 0, fireTorpedoAtTargetForTest(session, "shooter", "target"),
                    "Only a friend moving into the nearby firing corridor blocks this shot");
        }
    }

    @Test
    void botDoesNotLaunchWhenItsForwardTubeAlreadyOverlapsAFriendDirectlyAhead() throws Exception {
        for (double speed : new double[]{0, 10, 17.5}) {
            for (double gap : new double[]{8, 10, 12, 14, 15, 20, 30, 50}) {
                var session = new GameSession(new GameSetup("friendly-tube-overlap", new WorldMap(9140, List.of()),
                        List.of(new FleetSetup("red", List.of(
                                        ship("shooter", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 0),
                                        ship("friend", "red", 0, gap, 0, "player-friend", ENGINE_STOP, 0, 99))),
                                new FleetSetup("blue", List.of(ship("target", "blue", 0, 260, 0, "player-target", ENGINE_STOP, 0, 99)))),
                        List.of(new Vector2(2000, 2000))));
                for (String id : List.of("shooter", "friend")) {
                    String player = id.equals("shooter") ? "bot" : "player-friend";
                    shipEntity(session, id).applyPlayerState(new PlayerStateUpdate(player, "red", 0, id.equals("shooter") ? 0 : gap,
                            0, speed, 0, ENGINE_FLANK, 0, 0, true, "torpedo-boat", 0, 0,
                            null, null, null, null, "surface"), navigationService, session.worldMap());
                }
                assertFalse(fireTorpedoAtTargetForTest(session, "shooter", "target"),
                        "Must not shoot into a friend's hull, including when its centre is behind the tube: gap=" + gap);
                assertTrue(session.snapshot().torpedoes().isEmpty());
            }
        }
    }

    @Test
    void botTorpedoStillAvoidsFriendlyShipInLine() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-friendly-torpedo-line-block-test",
                new WorldMap(9029, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", ENGINE_HALF, 0, 0),
                                ship("red-2", "red", 0, 90, 0, "bot", ENGINE_STOP, 0, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-1", "blue", 0, 160, Math.PI, "bot", ENGINE_STOP, 0, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 90), new Vector2(0, 160))
        ));

        boolean fired = fireTorpedoAtTargetForTest(session, "red-1", "blue-1");

        assertFalse(fired, "bot torpedo fire should still avoid shooting through a friendly ship");
        assertTrue(session.snapshot().torpedoes().isEmpty());
    }

    @Test
    void unknownClientTeamRequestsAreIgnored() {
        GameSession session = new GameSession(new GameSetup(
                "unknown-client-team-test",
                new WorldMap(9030, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", ENGINE_HALF, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        assertDoesNotThrow(() -> session.updatePlayerState(
                new PlayerStateUpdate("player-dark-test", "dark", 0, 0, 0, 0, 0, ENGINE_HALF, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        ));
        assertDoesNotThrow(() -> session.fireTorpedo(new FireTorpedoRequest("player-dark-test", "dark")));
        assertDoesNotThrow(() -> session.fireFlak(new FlakFireRequest("player-dark-test", "dark", "dark-1", 0, 0, 0, 0, 0, 1)));
        assertDoesNotThrow(() -> session.fireCannon(new FlakFireRequest("player-dark-test", "dark", "dark-1", 0, 0, 0, 0, 0, 1)));
        assertDoesNotThrow(() -> session.reportClientPlaneHit(new ClientPlaneHitRequest(
                "player-dark-test", "dark", "dark-1", "light-1", "flak", 0, 0, 0
        )));
        assertDoesNotThrow(() -> session.dropBomb(new BombDropRequest(
                "player-dark-test", "dark", 0, 80, 0, 0, 0, 0, "scout-plane"
        )));

        GameSnapshot snapshot = session.snapshot();
        assertEquals(1, snapshot.ships().size());
        assertEquals("active", findShip(snapshot, "light-1").state());
        assertTrue(snapshot.torpedoes().isEmpty());
        assertTrue(snapshot.flakProjectiles().isEmpty());
        assertTrue(snapshot.bombs().isEmpty());
    }

    @Test
    void shipGunRequestsWithoutAvailableShipAreIgnored() {
        GameSession session = new GameSession(new GameSetup(
                "no-ship-for-gun-request-test",
                new WorldMap(90301, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "player-other-1", ENGINE_HALF, 0, 0),
                        ship("light-2", "light", 30, 0, 0, "player-other-2", ENGINE_HALF, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        assertDoesNotThrow(() -> session.fireFlak(new FlakFireRequest(
                "player-new", "light", "light-1", 0, 5, 0, 0, 0, 180, 0, 0
        )));
        assertDoesNotThrow(() -> session.fireCannon(new FlakFireRequest(
                "player-new", "light", "light-1", 0, 5, 0, 0, 0, 260, 0, 0
        )));

        GameSnapshot snapshot = session.snapshot();
        assertTrue(snapshot.flakProjectiles().isEmpty());
        assertEquals("player-other-1", findShip(snapshot, "light-1").controlledBy());
        assertEquals("player-other-2", findShip(snapshot, "light-2").controlledBy());
    }

    @Test
    void friendlyHumanDoesNotCreateAnEscortOrFlankOrder() {
        GameSession session = new GameSession(new GameSetup(
                "escort-speed-test",
                new WorldMap(9013, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, 0, 0, "player-BP", 5, 0),
                                ship("light-2", "light", -560, -80, 0, "bot", 2, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(-560, -80))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        assertEquals(ENGINE_ONE_THIRD, findShip(session.snapshot(), "light-2").engineOrder(), "Ordinary navigation starts gently, without escort or flank orders");
    }

    @Test
    void patrolReturnsTowardIslandsInsteadOfFollowingFriendlyHuman() {
        GameSession session = new GameSession(new GameSetup(
                "escort-priority-test",
                new WorldMap(9014, List.of(testIsland("far-land", 0, 0, 90, 90))),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 1000, 1000, 0, "player-BP", 5, 0),
                                ship("light-2", "light", 600, 940, 0, "bot", 2, 0)
                        ))
                ),
                List.of(new Vector2(1000, 1000), new Vector2(600, 940))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        assertEquals(ENGINE_ONE_THIRD, findShip(session.snapshot(), "light-2").engineOrder(), "Ordinary navigation starts gently, without escort or flank orders");
    }

    @Test
    void botTargetsCloserHumanPlayerEvenWhenAnotherEnemyIsVisible() {
        GameSession session = new GameSession(new GameSetup(
                "bot-human-target-priority-test",
                new WorldMap(9017, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", -80, 0, 0, "player-BP-test", 5, 0),
                                ship("blue-bot", "blue", 300, 0, 0, "bot", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(-80, 0), new Vector2(300, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_FULL, attacker.engineOrder());
        assertTrue(attacker.rudderDegrees() < 0);
    }

    @Test
    void botPrefersHumanTargetUnlessEnemyBotIsInsideRadarRing() {
        GameSession session = new GameSession(new GameSetup(
                "bot-human-wide-radar-priority-test",
                new WorldMap(9022, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", -900, 0, 0, "player-BP-test", 5, 0),
                                ship("blue-bot", "blue", 1000, 0, 0, "bot", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(-900, 0), new Vector2(1000, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_FLANK, attacker.engineOrder());
        assertTrue(attacker.rudderDegrees() < 0);
    }

    @Test
    void botPrefersHumanTargetWhenEnemyBotIsOnlyMidDistance() {
        GameSession session = new GameSession(new GameSetup(
                "bot-mid-distance-enemy-human-priority-test",
                new WorldMap(9023, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", -900, 0, 0, "player-BP-test", 5, 0),
                                ship("blue-bot", "blue", 400, 0, 0, "bot", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(-900, 0), new Vector2(400, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_FLANK, attacker.engineOrder());
        assertTrue(attacker.rudderDegrees() < 0);
    }

    @Test
    void botAttacksVeryCloseEnemyBotBeforeDistantHumanTarget() {
        GameSession session = new GameSession(new GameSetup(
                "bot-very-near-enemy-priority-test",
                new WorldMap(9046, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", -900, 0, 0, "player-BP-test", 5, 0),
                                ship("blue-bot", "blue", 240, 0, 0, "bot", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(-900, 0), new Vector2(240, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_TWO_THIRDS, attacker.engineOrder());
        assertTrue(attacker.rudderDegrees() > 0);
    }

    @Test
    void botShipSelectsNearbyEnemyPeriscopeDepthSubmarineThroughNormalTargetChoice() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-near-periscope-ram-test",
                new WorldMap(9096, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, -180, 0, "bot", ENGINE_STOP, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-sub", "blue", 0, 0, 0, "player-blue", ENGINE_TWO_THIRDS, 0, 99, "submarine")
                        ))
                ),
                List.of(new Vector2(0, -180), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, 0, 0, 10.4, 0, ENGINE_TWO_THIRDS, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        assertEquals("blue-sub", selectBotTargetId(session, "red-1").orElse(null));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_FLANK, attacker.engineOrder());
        assertTrue(session.snapshot().torpedoes().isEmpty());
        for(int i=0;i<50;i++)session.update(.1,radarService,navigationService,session.worldMap());
        assertTrue(findShip(session.snapshot(),"red-1").speed()>EngineOrders.speedFor(ENGINE_FULL),
                "A committed ram attack must accelerate past the former 12-knot limit");
    }

    @Test
    void targetSearchDoesNotTrackHiddenSubmarines() throws Exception {
        GameSession session = new GameSession(new GameSetup("idle-hidden-sub",
                new WorldMap(9096, List.of()), List.of(
                new FleetSetup("red", List.of(ship("observer", "red", 0, 0, 0, "bot", ENGINE_STOP, 0))),
                new FleetSetup("blue", List.of(ship("sub", "blue", 0, 40, 0, "human", ENGINE_TWO_THIRDS, 0, 99, "submarine")))), List.of()));
        for (String depth : List.of("surface", "periscope", "submerged")) {
            session.updatePlayerState(new PlayerStateUpdate("human", "blue", 0, 40, 0, 10.4, 0,
                    ENGINE_TWO_THIRDS, 0, 0, true, "submarine", depth.equals("surface") ? 0 : depth.equals("periscope") ? -5.58 : -19.26,
                    0, null, null, null, null, depth), navigationService, session.worldMap());
            var result = selectBotTargetId(session, "observer");
            assertEquals(!depth.equals("submerged"), result.isPresent(), depth);
        }
    }

    @Test
    void periscopeTargetSelectionDependsOnObserversHeading() throws Exception {
        for (double rotation : new double[]{0, Math.PI / 2, Math.PI, -Math.PI / 2}) {
            for (double[] sample : new double[][]{
                    {0, 180, 1}, {0, 300, 0}, {0, 60, 1},
                    {0, 60, 0, 0}, {0, 10, 1, 0},
                    {Math.PI / 2, 60, 1}, {-Math.PI / 2, 60, 1},
                    {Math.PI / 2, 120, 0}, {Math.PI, 5, 0},
                    {Math.PI * .75, 5, 0}}) {
                double bearing = rotation + sample[0];
                double x = Math.sin(bearing) * sample[1];
                double z = Math.cos(bearing) * sample[1];
                GameSession session = new GameSession(new GameSetup("periscope-direction",
                        new WorldMap(9096, List.of()), List.of(
                        new FleetSetup("red", List.of(ship("observer", "red", 0, 0, rotation, "bot", ENGINE_STOP, 0))),
                        new FleetSetup("blue", List.of(ship("sub", "blue", x, z, 0, "human", ENGINE_TWO_THIRDS, 0, 99, "submarine")))) , List.of()));
                double speed = sample.length > 3 ? sample[3] : 10.4;
                session.updatePlayerState(new PlayerStateUpdate("human", "blue", x, z, 0, speed, 0,
                        ENGINE_TWO_THIRDS, 0, 0, true, "submarine", -5.58, 0,
                        null, null, null, null, "periscope"), navigationService, session.worldMap());
                assertEquals(sample[2] == 1, selectBotTargetId(session, "observer").isPresent(),
                        "rotation=" + rotation + ", bearing=" + sample[0] + ", distance=" + sample[1]);

            }
        }
    }

    @Test
    void botShipIgnoresDistantEnemyPeriscopeDepthSubmarine() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-distant-periscope-ignore-test",
                new WorldMap(9097, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, -320, 0, "bot", ENGINE_STOP, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-sub", "blue", 0, 0, 0, "player-blue", ENGINE_TWO_THIRDS, 0, 99, "submarine")
                        ))
                ),
                List.of(new Vector2(0, -320), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, 0, 0, 10.4, 0, ENGINE_TWO_THIRDS, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        assertTrue(selectBotTargetId(session, "red-1").isEmpty());
    }

    @Test
    void botBoatFiresTorpedoesAcrossScaledCombatDistance() {
        GameSession session = new GameSession(new GameSetup(
                "bot-scaled-torpedo-fire-test",
                new WorldMap(9061, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-1", "blue", 0, 520, Math.PI, "bot", 5, 0, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 520))
        ));

        GameSnapshot snapshot = session.snapshot();
        for (int index = 0; index < 30 && snapshot.torpedoes().isEmpty(); index += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        assertFalse(snapshot.torpedoes().isEmpty());
        assertTrue(findShip(snapshot, "red-1").engineOrder() >= ENGINE_HALF);
        assertTrue(findShip(snapshot, "blue-1").engineOrder() >= ENGINE_HALF);
    }

    @Test
    void botTargetChoiceIsIndependentOfFriendlyHumanArea() {
        GameSession session = new GameSession(new GameSetup(
                "bot-friendly-human-area-target-test",
                new WorldMap(9045, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0),
                                ship("red-human", "red", -500, 0, 0, "player-BP-test", 5, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-close-bot", "blue", 250, 0, 0, "bot", 5, 0),
                                ship("blue-human-area-bot", "blue", -350, 0, 0, "bot", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(-500, 0), new Vector2(250, 0), new Vector2(-350, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertTrue(attacker.engineOrder() >= ENGINE_HALF);
        assertTrue(attacker.rudderDegrees() > 0);
    }

    @Test
    void botIgnoresEnemyBotOutsideRadarRingWhenHumanTargetIsVisible() {
        GameSession session = new GameSession(new GameSetup(
                "bot-human-priority-over-far-bot-test",
                new WorldMap(9044, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", -1200, 0, 0, "player-BP-test", 5, 0),
                                ship("blue-bot", "blue", 1040, 0, 0, "bot", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(-1200, 0), new Vector2(1040, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_FLANK, attacker.engineOrder());
        assertTrue(attacker.rudderDegrees() < 0);
    }

    @Test
    void botTargetsHumanPlayerApproachingFromBehind() {
        GameSession session = new GameSession(new GameSetup(
                "bot-human-behind-test",
                new WorldMap(9018, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", -80, 0, 0, "player-BP-test", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(-80, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_FULL, attacker.engineOrder());
        assertTrue(attacker.rudderDegrees() < 0);
    }

    @Test
    void botTargetsHumanPlayerApproachingFromSide() {
        GameSession session = new GameSession(new GameSetup(
                "bot-human-side-test",
                new WorldMap(9019, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", 80, 0, 0, "player-BP-test", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(80, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_FULL, attacker.engineOrder());
        assertTrue(attacker.rudderDegrees() > 0);
    }

    @Test
    void botEvadesFriendlyTorpedoOnCollisionCourse() {
        GameSession session = new GameSession(new GameSetup(
                "bot-friendly-torpedo-evade-test",
                new WorldMap(9021, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-shooter", "red", 0, 0, 0, "bot", 5, 0, 0),
                                ship("red-friendly", "red", 0, 50, Math.PI, "bot", 5, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-target", "blue", 0, 100, Math.PI, "bot", 2, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 50), new Vector2(0, 100))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot friendly = findShip(session.snapshot(), "red-friendly");
        assertEquals(ENGINE_HALF, friendly.engineOrder());
        assertTrue(Math.abs(friendly.rudderDegrees()) > 0);
    }

    @Test
    void botInterceptsHumanPlayerDetectedByRadarOutsideCloseView() {
        GameSession session = new GameSession(new GameSetup(
                "bot-human-radar-intercept-test",
                new WorldMap(9020, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", 650, 0, 0, "player-BP-test", 5, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(650, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot attacker = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_FLANK, attacker.engineOrder());
        assertTrue(attacker.rudderDegrees() > 0);
    }

    @Test
    void sideRamSinksTargetAndStopsAttacker() {
        GameSession session = new GameSession(new GameSetup(
                "ram-test",
                new WorldMap(9002, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "scenario", 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 56, 0, 0, "scenario", 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(56, 0))
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "blue-1", "sunk", 24);

        VehicleSnapshot attacker = findShip(snapshot, "red-1");
        VehicleSnapshot target = findShip(snapshot, "blue-1");
        assertNotNull(attacker);
        assertNotNull(target);
        assertEquals("active", attacker.state());
        assertEquals(0.0, attacker.speed(), 0.001);
        assertEquals(2, attacker.engineOrder());
        assertEquals("sunk", target.state());
        assertEquals(1, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void ramCollisionsIgnoreScoutPlanes() {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-ram-ignore-test",
                new WorldMap(9028, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 56, 0, 0, "bot", 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(56, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "blue", 56, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane"),
                navigationService,
                session.worldMap()
        );
        GameSnapshot snapshot = tickUntilShipsTouch(session, 24);

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals("scout-plane", findShip(snapshot, "blue-1").vehicleType());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void scoutPlaneCannotRamBoatFromAbove() {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-over-boat-ram-ignore-test",
                new WorldMap(9033, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "bot", 2, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 0, 0, "bot", 2, 0)))
                ),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "red", 0, 0, Math.PI / 2, 8, 0, 7, 0, 0, false, "scout-plane", 40),
                navigationService,
                session.worldMap()
        );
        session.update(0.05, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals("scout-plane", findShip(snapshot, "red-1").vehicleType());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
        assertEquals(0, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void surfaceShipCanRamPeriscopeDepthSubmarineOnlyAtPeriscope() {
        GameSession session = new GameSession(new GameSetup(
                "periscope-ram-test",
                new WorldMap(9075, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11.04, 0, "player-red", ENGINE_FULL, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, -11.04), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, -11.04, 0, 8, 0, ENGINE_FULL, 0, 0, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void slowSurfaceShipCanRamPeriscopeDepthSubmarine() {
        GameSession session = new GameSession(new GameSetup(
                "slow-periscope-ram-test",
                new WorldMap(9079, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11.04, 0, "player-red", ENGINE_SLOW, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, -11.04), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, -11.04, 0, 1.0, 0, ENGINE_SLOW, 0, 0, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void periscopeDepthSubmarineSinksWhenItsPeriscopeHitsSurfaceShip() {
        GameSession session = new GameSession(new GameSetup(
                "periscope-submarine-ram-test",
                new WorldMap(9080, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, "player-red", ENGINE_STOP, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, -1.0, 0, "player-blue", ENGINE_SLOW, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, -1.0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, -1.0, 0, 1.0, 0, ENGINE_SLOW, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void fastPeriscopeDepthSubmarineSinksItselfWhenRammingSurfaceShip() {
        GameSession session = new GameSession(new GameSetup(
                "fast-periscope-submarine-ram-test",
                new WorldMap(9081, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, "player-red", ENGINE_STOP, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, -1.0, 0, "player-blue", ENGINE_FULL, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, -1.0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, -1.0, 0, 9.0, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void periscopeDepthSubmarineSinksWhenItsPeriscopeHitsSurfacedSubmarine() {
        GameSession session = new GameSession(new GameSetup(
                "periscope-submarine-hits-surfaced-submarine-test",
                new WorldMap(9091, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, "player-red", ENGINE_STOP, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, -1.0, 0, "player-blue", ENGINE_SLOW, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, -1.0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, -1.0, 0, 1.0, 0, ENGINE_SLOW, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void periscopeDepthSubmarineHullCannotSideRamSurfaceShip() {
        GameSession session = new GameSession(new GameSetup(
                "periscope-submarine-side-hull-ignore-test",
                new WorldMap(9084, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "player-red", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, Math.PI / 2, 8, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void periscopeDepthSubmarineCanScrapePastSurfaceShipAwayFromPeriscope() {
        GameSession session = new GameSession(new GameSetup(
                "periscope-submarine-scrape-past-surface-ship-test",
                new WorldMap(9092, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 1.05, 0, Math.PI / 2, "player-red", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(1.05, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 1.05, 0, Math.PI / 2, 8, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void surfacedSubmarineSinksPeriscopeDepthSubmarineWhenRammingPeriscope() {
        GameSession session = new GameSession(new GameSetup(
                "surface-submarine-periscope-ram-test",
                new WorldMap(9082, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11.04, 0, "player-red", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, -11.04), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, -11.04, 0, 8, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void botOnlyPeriscopeRamsDoNotSinkShips() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "bot-only-periscope-ram-test",
                new WorldMap(9083, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11.04, 0, "bot", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 0, 0, "bot", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, -11.04), new Vector2(0, 0))
        ));
        shipEntity(session, "red-1").applyPlayerState(
                new PlayerStateUpdate("bot-red", "red", 0, -11.04, 0, 8, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );
        shipEntity(session, "blue-1").applyPlayerState(
                new PlayerStateUpdate("bot-blue", "blue", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void surfaceShipCanPassOverPeriscopeDepthSubmarineHullAwayFromPeriscope() {
        GameSession session = new GameSession(new GameSetup(
                "periscope-hull-pass-over-test",
                new WorldMap(9076, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11.04, 0, "player-red", ENGINE_FULL, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 1.2, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, -11.04), new Vector2(1.2, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, -11.04, 0, 8, 0, ENGINE_FULL, 0, 0, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 1.2, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", -5.58, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void slowSurfacedSubmarineHullRamStopsWithoutDamage() {
        GameSession session = new GameSession(new GameSetup(
                "slow-surfaced-submarine-hull-ram-test",
                new WorldMap(9085, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "player-red", ENGINE_SLOW, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, Math.PI / 2, 1.0, 0, ENGINE_SLOW, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        VehicleSnapshot submarine = findShip(snapshot, "red-1");
        VehicleSnapshot torpedoBoat = findShip(snapshot, "blue-1");
        assertEquals("active", submarine.state());
        assertEquals("active", torpedoBoat.state());
        assertEquals(0.0, submarine.speed(), 0.001);
        assertEquals(0.0, torpedoBoat.speed(), 0.001);
    }

    @Test
    void surfacedSubmarineHullRamSinksSubmarineAndLeavesTorpedoBoat() {
        GameSession session = new GameSession(new GameSetup(
                "surfaced-submarine-hull-ram-test",
                new WorldMap(9086, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "player-red", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, Math.PI / 2, 8, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("sunk", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals(0.0, findShip(snapshot, "blue-1").speed(), 0.001);
    }

    @Test
    void torpedoBoatSideRamSinksSurfacedSubmarineAndLeavesTorpedoBoat() {
        GameSession session = new GameSession(new GameSetup(
                "torpedo-boat-side-rams-surfaced-submarine-test",
                new WorldMap(9093, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "player-red", ENGINE_FULL, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, Math.PI / 2, 8, 0, ENGINE_FULL, 0, 0, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(0.0, findShip(snapshot, "red-1").speed(), 0.001);
    }

    @Test
    void torpedoBoatRamStopSurvivesStalePlayerStateAfterSinkingSubmarine() {
        GameSession session = new GameSession(new GameSetup(
                "torpedo-boat-ram-stop-survives-stale-player-state-test",
                new WorldMap(90931, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "player-red", ENGINE_FULL, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, Math.PI / 2, 8, 0, ENGINE_FULL, 0, 0, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, Math.PI / 2, 8, 0, ENGINE_FULL, 0, 0.05, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );

        GameSnapshot snapshot = session.snapshot();
        VehicleSnapshot torpedoBoat = findShip(snapshot, "red-1");
        assertEquals("active", torpedoBoat.state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(0.0, torpedoBoat.speed(), 0.001);
        assertEquals(ENGINE_STOP, torpedoBoat.engineOrder());
    }

    @Test
    void surfacedSubmarineAndTorpedoBoatCanScrapePastWithoutDamage() {
        GameSession session = new GameSession(new GameSetup(
                "surfaced-submarine-torpedo-boat-scrape-test",
                new WorldMap(9094, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 12.0, 0, Math.PI / 2, "player-red", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(12.0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 12.0, 0, Math.PI / 2, 8, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void slowSurfacedSubmarinesStopWithoutDamage() {
        GameSession session = new GameSession(new GameSetup(
                "slow-surfaced-submarine-submarine-ram-test",
                new WorldMap(9087, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "player-red", ENGINE_SLOW, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, Math.PI / 2, 1.0, 0, ENGINE_SLOW, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals(0.0, findShip(snapshot, "red-1").speed(), 0.001);
        assertEquals(0.0, findShip(snapshot, "blue-1").speed(), 0.001);
    }

    @Test
    void fastSurfacedSubmarinesBothSinkOnHullRam() {
        GameSession session = new GameSession(new GameSetup(
                "fast-surfaced-submarine-submarine-ram-test",
                new WorldMap(9088, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "player-red", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, 0, Math.PI / 2, 8, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "submarine", 0, 0, null, null, null, null, "surface"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("sunk", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void botOnlySubmarineHullRamsDoNotSinkShips() {
        GameSession session = new GameSession(new GameSetup(
                "bot-only-submarine-hull-ram-test",
                new WorldMap(9089, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "bot", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0, 0, "bot", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(0, 0), new Vector2(RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE, 0))
        ));

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void surfaceShipDoesNotRamFullySubmergedSubmarine() {
        GameSession session = new GameSession(new GameSetup(
                "submerged-ram-ignore-test",
                new WorldMap(9077, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11.04, 0, "player-red", ENGINE_FULL, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 0, 0, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, -11.04), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, -11.04, 0, 8, 0, ENGINE_FULL, 0, 0, true,
                        "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", SeaBattleGameConfig.SUBMARINE_DEEP_Y, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void fullySubmergedSubmarinesCanRamEachOther() {
        GameSession session = new GameSession(new GameSetup(
                "submerged-submarine-ram-test",
                new WorldMap(9078, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11.04, 0, "player-red", ENGINE_FULL, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 0, Math.PI, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, -11.04), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, -11.04, 0, 8, 0, ENGINE_FULL, 0, 0, true,
                        "submarine", SeaBattleGameConfig.SUBMARINE_DEEP_Y, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, 0, Math.PI, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", SeaBattleGameConfig.SUBMARINE_DEEP_Y, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("sunk", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void slowFullySubmergedSubmarinesStopWithoutDamage() {
        GameSession session = new GameSession(new GameSetup(
                "slow-submerged-submarine-ram-test",
                new WorldMap(9090, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11.04, 0, "player-red", ENGINE_SLOW, 0, 99, "submarine"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 0, Math.PI, "player-blue", ENGINE_STOP, 0, 99, "submarine")))
                ),
                List.of(new Vector2(0, -11.04), new Vector2(0, 0))
        ));
        session.updatePlayerState(
                new PlayerStateUpdate("player-red", "red", 0, -11.04, 0, 1.0, 0, ENGINE_SLOW, 0, 0, true,
                        "submarine", SeaBattleGameConfig.SUBMARINE_DEEP_Y, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-blue", "blue", 0, 0, Math.PI, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", SeaBattleGameConfig.SUBMARINE_DEEP_Y, 0, null, null, null, null, "submerged"),
                navigationService,
                session.worldMap()
        );

        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals(0.0, findShip(snapshot, "red-1").speed(), 0.001);
        assertEquals(0.0, findShip(snapshot, "blue-1").speed(), 0.001);
    }

    @Test
    void diagonalSideRamSinksTargetOnly() {
        GameSession session = new GameSession(new GameSetup(
                "diagonal-ram-test",
                new WorldMap(9003, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 4, "scenario", 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 41, 41, 0, "scenario", 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(41, 41))
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "blue-1", "sunk", 30);

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(1, snapshot.destroyedShipsByTeam().get("blue"));
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
    }

    @Test
    void steepSideRamAtEightyDegreesSinksTargetOnly() {
        double attackerHeading = Math.toRadians(80);
        Vector2 targetPosition = Vector2.fromHeading(attackerHeading).scale(56);
        GameSession session = new GameSession(new GameSetup(
                "steep-side-ram-test",
                new WorldMap(9011, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, attackerHeading, "scenario", 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", targetPosition.x(), targetPosition.z(), 0, "scenario", 2, 0)))
                ),
                List.of(new Vector2(0, 0), targetPosition)
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "blue-1", "sunk", 30);

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(1, snapshot.destroyedShipsByTeam().get("blue"));
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
    }

    @Test
    void shallowAngleRamChangesCourseWithoutSinkingShips() {
        double attackerHeading = Math.toRadians(8);
        Vector2 targetPosition = Vector2.fromHeading(attackerHeading).scale(56);
        GameSession session = new GameSession(new GameSetup(
                "shallow-angle-ram-test",
                new WorldMap(9012, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, attackerHeading, "scenario", 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", targetPosition.x(), targetPosition.z(), 0, "scenario", 2, 0)))
                ),
                List.of(new Vector2(0, 0), targetPosition)
        ));

        GameSnapshot snapshot = tickUntilShipsTouch(session, 30);

        VehicleSnapshot attacker = findShip(snapshot, "red-1");
        VehicleSnapshot target = findShip(snapshot, "blue-1");
        assertEquals("active", attacker.state());
        assertEquals("active", target.state());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
        assertEquals(0, snapshot.destroyedShipsByTeam().get("blue"));
        assertTrue(Math.abs(MathSupport.normalizeAngle(attacker.heading() - attackerHeading)) > Math.toRadians(2));
        assertTrue(Math.abs(MathSupport.normalizeAngle(target.heading())) > Math.toRadians(2));
    }

    @Test
    void botGlancingRamBacksBothShipsAwaySlowly() {
        GameSession session = new GameSession(new GameSetup(
                "bot-glancing-ram-test",
                new WorldMap(9020, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, "bot", 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 3, 0, Math.PI, "bot", 5, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(3, 0))
        ));

        GameSnapshot snapshot = tickUntilShipsUseEngineOrder(session, GameRules.ENGINE_ASTERN, 1);

        VehicleSnapshot attacker = findShip(snapshot, "red-1");
        VehicleSnapshot target = findShip(snapshot, "blue-1");
        assertEquals("active", attacker.state());
        assertEquals("active", target.state());
        assertEquals(GameRules.ENGINE_ASTERN, attacker.engineOrder());
        assertEquals(GameRules.ENGINE_ASTERN, target.engineOrder());
    }

    @Test
    void botGlancingRamBackoffSteersButEndsWithoutContinuousRenewal() {
        GameSession session = new GameSession(new GameSetup(
                "bot-glancing-ram-steer-test",
                new WorldMap(9021, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, "bot", 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 3, 0, Math.PI, "bot", 5, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(3, 0))
        ));

        double initialDistance = distanceBetween(session.snapshot(), "red-1", "blue-1");
        GameSnapshot snapshot = session.snapshot();
        for (double elapsed = 0; elapsed < 2.7; elapsed += 0.05) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
        }

        VehicleSnapshot attacker = findShip(snapshot, "red-1");
        VehicleSnapshot target = findShip(snapshot, "blue-1");
        assertEquals("active", attacker.state());
        assertEquals("active", target.state());
        assertTrue(attacker.engineOrder() >= ENGINE_STOP);
        assertTrue(target.engineOrder() >= ENGINE_STOP);


        double finalDistance = distanceBetween(snapshot, "red-1", "blue-1");
        assertTrue(
                finalDistance > initialDistance,
                "expected distance to grow from " + initialDistance + " to more than " + initialDistance
                        + " but was " + finalDistance
        );
    }

    @Test
    void friendlyHeadOnBotsChooseForwardPassingCourses() {
        GameSession session = new GameSession(new GameSetup(
                "friendly-bot-deadlock-right-of-way-test",
                new WorldMap(9098, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-a", "red", 0, 0, 0, "bot", ENGINE_FULL, 0),
                                ship("red-b", "red", 0, 48, Math.PI, "bot", ENGINE_FULL, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 48))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot rightOfWay = findShip(session.snapshot(), "red-a");
        VehicleSnapshot yielding = findShip(session.snapshot(), "red-b");
        assertNotEquals(ENGINE_FULL_ASTERN, rightOfWay.engineOrder());
        assertTrue(yielding.engineOrder() >= ENGINE_STOP);
        assertTrue(rightOfWay.rudderDegrees() < 0, "Pass to port");
        assertTrue(Math.abs(yielding.rudderDegrees()) == 35);
    }

    @Test
    void friendlyCloseBotsSteerOutInsteadOfAutomaticallyShunting() {
        GameSession session = new GameSession(new GameSetup(
                "friendly-bot-deadlock-close-backoff-test",
                new WorldMap(9099, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-a", "red", 0, 0, 0, "bot", ENGINE_FULL, 0),
                                ship("red-b", "red", 0, 36, Math.PI, "bot", ENGINE_FULL, 0)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 36))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot yielding = findShip(session.snapshot(), "red-b");
        assertTrue(yielding.engineOrder() >= ENGINE_STOP);
        assertTrue(Math.abs(yielding.rudderDegrees()) == 35);
    }

    @Test
    void botRamCollisionDoesNotSinkEnemyShip() {
        GameSession session = new GameSession(new GameSetup(
                "bot-ram-no-sink-test",
                new WorldMap(9069, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "bot", ENGINE_FULL, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 56, 0, 0, "scenario", ENGINE_STOP, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(56, 0))
        ));

        GameSnapshot snapshot = tickUntilShipsTouch(session, 24);

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void playerSideRamEnemyScoresKillWithoutSinkingAttacker() {
        String playerId = "player-BP-test";
        GameSession session = new GameSession(new GameSetup(
                "player-ram-score-test",
                new WorldMap(9007, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "bot", 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 56, 0, 0, "scenario", 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(56, 0))
        ));

        GameSnapshot snapshot = tickPlayerForwardUntilShipState(
                session, playerId, "red", "blue-1", "sunk", new Vector2(0, 0), Math.PI / 2, 24
        );

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(1, snapshot.destroyedShipsByTeam().get("blue"));
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
        assertEquals(1, snapshot.killsByPlayer().get(playerId));
        assertEquals(1, snapshot.ramHits().size());
        assertEquals("red-1", snapshot.ramHits().get(0).shipId());
        assertEquals("blue-1", snapshot.ramHits().get(0).targetShipId());
    }

    @Test
    void playerSideRamFriendlyShipDoesNotSinkOrScore() {
        String playerId = "player-BP-test";
        GameSession session = new GameSession(new GameSetup(
                "player-friendly-ram-score-test",
                new WorldMap(9008, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, Math.PI / 2, "bot", 5, 0),
                                ship("red-2", "red", 56, 0, 0, "scenario", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 240, 240, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(56, 0), new Vector2(240, 240))
        ));

        GameSnapshot snapshot = tickPlayerForwardUntilShipState(session, playerId, "red", "red-2", "sunk",
                new Vector2(0, 0), Math.PI / 2, 2);

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "red-2").state());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
        assertFalse(snapshot.killsByPlayer().containsKey(playerId));
    }

    @Test
    void playerLosesThreePointsWhenSunk() {
        String playerId = "player-BP-test";
        GameSession session = new GameSession(new GameSetup(
                "player-sunk-score-test",
                new WorldMap(9014, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "scenario", 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 56, 0, 0, playerId, 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(56, 0))
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "blue-1", "sunk", 24);

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(-3, snapshot.killsByPlayer().get(playerId));
    }

    @Test
    void diagonalPlayerSideRamEnemyScoresKillWithoutSinkingAttacker() {
        String playerId = "player-BP-test";
        GameSession session = new GameSession(new GameSetup(
                "player-diagonal-ram-score-test",
                new WorldMap(9009, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 4, playerId, 5, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 41, 41, 0, 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(41, 41))
        ));

        GameSnapshot snapshot = tickPlayerForwardUntilShipState(
                session, playerId, "red", "blue-1", "sunk", new Vector2(0, 0), Math.PI / 4, 30
        );

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(1, snapshot.killsByPlayer().get(playerId));
    }

    @Test
    void releasePlayerReturnsAssignedShipToBotControl() {
        GameSession session = new GameSession(new GameSetup(
                "release-test",
                new WorldMap(9005, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, 2, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 40, 0, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(40, 0))
        ));

        session.updatePlayerState(new PlayerStateUpdate("player-BP-test", "red", 0, 0, 0, 0, 0, 2, 0, 0, false), navigationService, session.worldMap());
        assertEquals("player-BP-test", findShip(session.snapshot(), "red-1").controlledBy());

        session.releasePlayer("player-BP-test");

        assertEquals("bot", findShip(session.snapshot(), "red-1").controlledBy());
    }

    @Test
    void joiningPlayerTakesOneOfTheAvailableFleetShips() {
        GameSession session = new GameSession(new GameSetup(
                "player-start-choice-test",
                new WorldMap(9017, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", -100, 0, 0, "bot", 2, 0),
                                ship("red-2", "red", 0, 0, 0, "bot", 2, 0),
                                ship("red-3", "red", 100, 0, 0, "bot", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 400, 0, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(-100, 0), new Vector2(0, 0), new Vector2(100, 0), new Vector2(400, 0))
        ));

        session.updatePlayerState(new PlayerStateUpdate("player-BP-test", "red", 0, 0, 0, 0, 0, 2, 0, 0, false),
                navigationService, session.worldMap());

        List<String> controlledShips = session.snapshot().ships().stream()
                .filter(ship -> "player-BP-test".equals(ship.controlledBy()))
                .map(VehicleSnapshot::id)
                .toList();
        assertEquals(1, controlledShips.size());
        assertTrue(List.of("red-1", "red-2", "red-3").contains(controlledShips.get(0)));
    }

    @Test
    void joiningPlayerCreatesAdditionalShipWhenAllBoatsAreHumanControlled() {
        GameSession session = new GameSession(new GameSetup(
                "player-overflow-test",
                new WorldMap(9029, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", -100, 0, 0, "player-AA-test", 2, 0),
                                ship("red-2", "red", 0, 0, 0, "player-BB-test", 2, 0),
                                ship("red-3", "red", 100, 0, 0, "player-CC-test", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 400, 0, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(-100, 0), new Vector2(0, 0), new Vector2(100, 0), new Vector2(400, 0))
        ));

        GameSnapshot snapshot = session.updatePlayerState(new PlayerStateUpdate(
                "player-DD-test", "red", 180, 0, 0, 0, 0, 2, 0, 0, false, "torpedo-boat"
        ), navigationService, session.worldMap());

        List<VehicleSnapshot> redShips = snapshot.ships().stream()
                .filter(ship -> "red".equals(ship.teamId()))
                .toList();
        assertEquals(4, redShips.size());
        VehicleSnapshot joinedShip = redShips.stream()
                .filter(ship -> "player-DD-test".equals(ship.controlledBy()))
                .findFirst()
                .orElseThrow();
        assertEquals("torpedo-boat", joinedShip.vehicleType());
        assertEquals(180, joinedShip.x(), 0.001);
        assertEquals(0, joinedShip.z(), 0.001);
    }

    @Test
    void releasingAdditionalHumanShipRemovesItInsteadOfCreatingExtraBot() {
        GameSession session = new GameSession(new GameSetup(
                "player-overflow-release-test",
                new WorldMap(9030, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", -100, 0, 0, "player-AA-test", 2, 0),
                                ship("red-2", "red", 0, 0, 0, "player-BB-test", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 400, 0, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(-100, 0), new Vector2(0, 0), new Vector2(400, 0))
        ));
        session.updatePlayerState(new PlayerStateUpdate(
                "player-CC-test", "red", 180, 0, 0, 0, 0, 2, 0, 0, false, "torpedo-boat"
        ), navigationService, session.worldMap());

        session.releasePlayer("player-CC-test");

        List<VehicleSnapshot> redShips = session.snapshot().ships().stream()
                .filter(ship -> "red".equals(ship.teamId()))
                .toList();
        assertEquals(2, redShips.size());
        assertTrue(redShips.stream().noneMatch(ship -> "player-CC-test".equals(ship.controlledBy())));
    }

    @Test
    void sinkingAdditionalHumanShipRemovesItInsteadOfRespawningExtraBot() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "player-overflow-sink-test",
                new WorldMap(9030, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", -100, 0, 0, "player-AA-test", 2, 0),
                                ship("red-2", "red", 0, 0, 0, "player-BB-test", 2, 0)
                        )),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 400, 0, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(-100, 0), new Vector2(0, 0), new Vector2(400, 0))
        ));
        GameSnapshot joined = session.updatePlayerState(new PlayerStateUpdate(
                "player-CC-test", "red", 180, 0, 0, 0, 0, 2, 0, 0, false, "torpedo-boat"
        ), navigationService, session.worldMap());
        String extraShipId = joined.ships().stream()
                .filter(ship -> "player-CC-test".equals(ship.controlledBy()))
                .findFirst()
                .orElseThrow()
                .id();

        sinkShip(session, extraShipId);
        session.update(10, radarService, navigationService, session.worldMap());

        List<VehicleSnapshot> redShips = session.snapshot().ships().stream()
                .filter(ship -> "red".equals(ship.teamId()))
                .toList();
        assertEquals(2, redShips.size());
        assertTrue(redShips.stream().noneMatch(ship -> extraShipId.equals(ship.id())));
    }

    @Test
    void playerStateSetsPositionAndServerContinuesHumanShipMotion() {
        GameSession session = new GameSession(new GameSetup(
                "client-authority-test",
                new WorldMap(9006, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, 2, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 200, 0, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(200, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "red", 15, 25, 0.7, 9.6, 0.12, 7, 14, 123.45, false),
                navigationService,
                session.worldMap()
        );
        VehicleSnapshot afterClientUpdate = findShip(session.snapshot(), "red-1");
        assertEquals(15, afterClientUpdate.x(), 0.001);
        assertEquals(25, afterClientUpdate.z(), 0.001);
        assertEquals(0.7, afterClientUpdate.heading(), 0.001);
        assertEquals(9.6, afterClientUpdate.speed(), 0.001);
        assertEquals(0.12, afterClientUpdate.turnVelocity(), 0.001);

        session.update(0.5, new RadarService(), navigationService, session.worldMap());

        VehicleSnapshot afterServerTick = findShip(session.snapshot(), "red-1");
        assertTrue(afterServerTick.x() > afterClientUpdate.x());
        assertTrue(afterServerTick.z() > afterClientUpdate.z());
        assertTrue(afterServerTick.heading() > afterClientUpdate.heading());

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "red", 16, 26, 0.75, 9.6, 0.12, 7, 14, 124, false),
                navigationService, session.worldMap());
        VehicleSnapshot corrected = findShip(session.snapshot(), "red-1");
        assertEquals(16, corrected.x(), 0.001);
        assertEquals(26, corrected.z(), 0.001);
        assertEquals(.75, corrected.heading(), 0.001);
    }

    @Test
    void playerStateUpdatesWeaponAimForExternalBoatView() {
        GameSession session = new GameSession(new GameSetup(
                "weapon-aim-state-test",
                new WorldMap(9025, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, 2, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 200, 0, Math.PI, 2, 0)))
                ),
                List.of(new Vector2(0, 0), new Vector2(200, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate(
                        "player-BP-test",
                        "red",
                        0,
                        0,
                        0,
                        0,
                        0,
                        ENGINE_FULL,
                        0,
                        123.45,
                        false,
                        "torpedo-boat",
                        0,
                        0,
                        Math.PI,
                        0.33,
                        -0.72,
                        0.11
                ),
                navigationService,
                session.worldMap()
        );

        VehicleSnapshot snapshot = findShip(session.snapshot(), "red-1");
        assertEquals(MathSupport.round(Math.PI), snapshot.flakYaw(), 0.001);
        assertEquals(0.33, snapshot.flakPitch(), 0.001);
        assertEquals(-0.72, snapshot.cannonYaw(), 0.001);
        assertEquals(0.11, snapshot.cannonPitch(), 0.001);
    }

    @Test
    void scoutPlaneSnapshotIncludesClientAltitude() {
        GameSession session = new GameSession(new GameSetup(
                "scout-plane-altitude-test",
                new WorldMap(9035, List.of()),
                List.of(new FleetSetup("light", List.of(
                        ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                ))),
                List.of(new Vector2(0, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane", 64),
                navigationService,
                session.worldMap()
        );

        VehicleSnapshot ship = findShip(session.snapshot(), "light-1");
        assertEquals("scout-plane", ship.vehicleType());
        assertEquals(64, ship.y(), 0.001);

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane", 2),
                navigationService,
                session.worldMap()
        );
        assertEquals(5.25, findShip(session.snapshot(), "light-1").y(), 0.001);

        session.updatePlayerState(
                new PlayerStateUpdate("player-BP-test", "light", 0, 0, 0, 8, 0, 7, 0, 0, false, "scout-plane", 501),
                navigationService,
                session.worldMap()
        );
        assertEquals(350, findShip(session.snapshot(), "light-1").y(), 0.001);
    }

    @Test
    void defaultFactoryCanSelectSmallTestSetups() {
        DefaultGameSetupFactory factory = new DefaultGameSetupFactory(new WorldMapService());

        GameSetup singleIsland = factory.setup("single-island");
        assertEquals("single-island", singleIsland.id());
        assertEquals(1001, singleIsland.worldMap().version());
        assertEquals(1, singleIsland.worldMap().landmasses().size());
        assertEquals(2, singleIsland.fleets().stream().mapToInt(fleet -> fleet.ships().size()).sum());

        GameSetup ramSide = factory.setup("ram-side");
        assertEquals("ram-side", ramSide.id());
        assertEquals(1002, ramSide.worldMap().version());
        assertEquals(2, ramSide.fleets().stream().mapToInt(fleet -> fleet.ships().size()).sum());

        GameSetup explosionDemo = factory.setup("explosion-demo");
        assertEquals("explosion-demo", explosionDemo.id());
        assertEquals(30, explosionDemo.fleets().stream().mapToInt(fleet -> fleet.ships().size()).sum());

        GameSetup escortDebug = factory.setup("escort-debug");
        assertEquals("escort-debug", escortDebug.id());
        assertEquals(12, escortDebug.fleets().stream().mapToInt(fleet -> fleet.ships().size()).sum());
        assertEquals(6, countScoutPlanes(escortDebug));

        GameSetup landmarkTour = factory.setup("landmark-tour");
        assertEquals("landmark-tour", landmarkTour.id());
        assertEquals(16, landmarkTour.worldMap().version());
        assertEquals(7, landmarkTour.fleets().stream().mapToInt(fleet -> fleet.ships().size()).sum());
        assertEquals(List.of("light", "dark"), landmarkTour.fleets().stream().map(FleetSetup::teamId).toList());
        assertEquals(6, countScoutPlanes(landmarkTour));

        GameSetup denseLand = factory.setup("dense-land");
        assertEquals("dense-land", denseLand.id());
        assertEquals(16, denseLand.worldMap().version());
        assertEquals(30, denseLand.fleets().stream().mapToInt(fleet -> fleet.ships().size()).sum());
        assertEquals(List.of("dark", "light"),
                denseLand.fleets().stream().map(FleetSetup::teamId).toList());
        assertEquals(List.of(15, 15), denseLand.fleets().stream().map(fleet -> fleet.ships().size()).toList());
        assertEquals(2, countScoutPlanes(denseLand));

        GameSetup crowded = factory.setup("dense-land-crowded");
        assertEquals(2, countScoutPlanes(crowded));

        GameSetup crowdedReverse = factory.setup("dense-land-crowded-reverse");
        assertEquals(2, countScoutPlanes(crowdedReverse));

        GameSetup bombDropScenario = factory.setup("scenario-bomb-drop");
        assertEquals("scenario-bomb-drop", bombDropScenario.id());
        assertEquals(2, bombDropScenario.fleets().stream().mapToInt(fleet -> fleet.ships().size()).sum());
        assertEquals(1, countScoutPlanes(bombDropScenario));

        GameSetup twoShipDuel = factory.setup("two-ship-duel");
        assertEquals("two-ship-duel", twoShipDuel.id());
        assertEquals(16, twoShipDuel.worldMap().version());
        assertFalse(twoShipDuel.worldMap().landmasses().isEmpty());
        assertEquals(List.of("light", "dark"), twoShipDuel.fleets().stream().map(FleetSetup::teamId).toList());
        assertEquals(List.of(1, 1), twoShipDuel.fleets().stream().map(fleet -> fleet.ships().size()).toList());
        assertEquals(List.of("scenario", "scenario"), twoShipDuel.fleets().stream()
                .flatMap(fleet -> fleet.ships().stream())
                .map(VehicleSetup::controlledBy)
                .toList());
        assertEquals(0, countScoutPlanes(twoShipDuel));

        GameSetup twoShipDuelAir = factory.setup("two-ship-duel-air");
        assertEquals("two-ship-duel-air", twoShipDuelAir.id());
        assertEquals(16, twoShipDuelAir.worldMap().version());
        assertEquals(List.of("light", "dark"), twoShipDuelAir.fleets().stream().map(FleetSetup::teamId).toList());
        assertEquals(List.of(2, 2), twoShipDuelAir.fleets().stream().map(fleet -> fleet.ships().size()).toList());
        assertEquals(2, countScoutPlanes(twoShipDuelAir));
    }

    @Test
    void manualSpecialMenuSetupsExceptSideViewContainScoutPlanes() {
        DefaultGameSetupFactory factory = new DefaultGameSetupFactory(new WorldMapService());

        List<String> setupIds = List.of(
                "dense-land",
                "islands",
                "escort-debug",
                "landmark-tour",
                "dense-land-crowded",
                "dense-land-crowded-reverse",
                "two-ship-duel-air",
                "scout-plane"
        );

        for (String setupId : setupIds) {
            assertTrue(countScoutPlanes(factory.setup(setupId)) > 0, setupId);
        }
        assertEquals(0, countScoutPlanes(factory.setup("side-view-sandbox")));
        assertEquals(0, countScoutPlanes(factory.setup("two-ship-duel")));
    }

    @Test
    void denseLandAddsAdditionalPartiesOnlyForRequestedHumanTeams() {
        DefaultGameSetupFactory factory = new DefaultGameSetupFactory(new WorldMapService());

        GameSetup threeTeams = factory.setup("dense-land", List.of("green"));
        assertEquals(List.of("dark", "light", "green"),
                threeTeams.fleets().stream().map(FleetSetup::teamId).toList());
        assertEquals(List.of(10, 10, 10), threeTeams.fleets().stream().map(fleet -> fleet.ships().size()).toList());

        GameSetup fourTeams = factory.setup("dense-land", List.of("green", "sand"));
        assertEquals(List.of("dark", "light", "green", "sand"),
                fourTeams.fleets().stream().map(FleetSetup::teamId).toList());
        assertEquals(List.of(8, 8, 7, 7), fourTeams.fleets().stream().map(fleet -> fleet.ships().size()).toList());
    }

    @Test
    void defaultSetupPlacesShipsAndRespawnsInNavigableWater() {
        assertSetupPlacesShipsAndRespawnsInNavigableWater(new DefaultGameSetupFactory(new WorldMapService()).defaultSetup());
    }

    @Test
    void denseLandBotBoatsKeepMovingAndFiringAfterScaleChange() {
        GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).setup("dense-land"));

        GameSnapshot snapshot = session.snapshot();
        Map<String, Vector2> startPositions = snapshot.ships().stream()
                .filter(ship -> "bot".equals(ship.controlledBy()))
                .filter(ship -> !"scout-plane".equals(ship.vehicleType()))
                .collect(java.util.stream.Collectors.toMap(
                        VehicleSnapshot::id,
                        ship -> new Vector2(ship.x(), ship.z())
                ));

        for (int index = 0; index < 120; index += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
        }
        java.util.Set<String> observedTorpedoes = session.snapshot().torpedoes().stream()
                .map(torpedo -> torpedo.id()).collect(java.util.stream.Collectors.toSet());
        int shotsAfterWarmup = 0;

        for (int index = 0; index < 280; index += 1) {
            session.update(0.1, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
            for (var torpedo : snapshot.torpedoes()) {
                if (startPositions.containsKey(torpedo.shipId()) && observedTorpedoes.add(torpedo.id())) shotsAfterWarmup++;
            }
        }

        GameSnapshot finalSnapshot = snapshot;
        long movingBotBoats = finalSnapshot.ships().stream()
                .filter(ship -> "active".equals(ship.state()))
                .filter(ship -> "bot".equals(ship.controlledBy()))
                .filter(ship -> !"scout-plane".equals(ship.vehicleType()))
                .filter(ship -> Math.abs(ship.speed()) >= 2.0)
                .count();
        long botBoatsThatMadeWay = finalSnapshot.ships().stream()
                .filter(ship -> "bot".equals(ship.controlledBy()))
                .filter(ship -> !"scout-plane".equals(ship.vehicleType()))
                .filter(ship -> {
                    Vector2 start = startPositions.get(ship.id());
                    return start != null && start.distanceTo(new Vector2(ship.x(), ship.z())) >= 55;
                })
                .count();
        assertTrue(movingBotBoats >= 6);
        assertTrue(botBoatsThatMadeWay >= 6);
        assertTrue(shotsAfterWarmup > 0, "Boats must launch new torpedoes after warmup; live projectile count also depends on hits and expiry");
    }

    @Test
    void explosionDemoPlacesShipsAndRespawnsInNavigableWater() {
        assertSetupPlacesShipsAndRespawnsInNavigableWater(new DefaultGameSetupFactory(new WorldMapService()).setup("explosion-demo"));
    }

    @Test
    void denseLandPlacesShipsAndRespawnsInNavigableWater() {
        assertSetupPlacesShipsAndRespawnsInNavigableWater(new DefaultGameSetupFactory(new WorldMapService()).setup("dense-land"));
    }

    @Test
    void escortDebugPlacesShipsAndRespawnsInNavigableWater() {
        assertSetupPlacesShipsAndRespawnsInNavigableWater(new DefaultGameSetupFactory(new WorldMapService()).setup("escort-debug"));
    }

    @Test
    void denseLandKeepsActiveShipsInNavigableWaterDuringSimulation() {
        GameSetup setup = new DefaultGameSetupFactory(new WorldMapService()).setup("dense-land");
        GameSession session = new GameSession(setup);

        for (int tick = 0; tick < 400; tick += 1) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            assertActiveShipsNavigable("tick " + tick, session.snapshot(), session.worldMap());
        }
    }

    @Test
    void denseLandHasCalculatedBeachBandThatBlocksNavigationOnly() {
        WorldMap worldMap = new DefaultGameSetupFactory(new WorldMapService()).setup("dense-land").worldMap();
        List<String> navigationMismatches = new java.util.ArrayList<>();

        for (Landmass landmass : worldMap.landmasses()) {
            sampleBoundaryPoints(landmass).stream()
                    .forEach(point -> {
                        double distance = LandGeometry.shapeDistance(point, landmass);
                        boolean landWater = LandGeometry.isInLandWater(point, landmass);
                        boolean navigationBlocked = LandGeometry.isBlockedByLandmass(point, landmass);
                        boolean expectedNavigation = distance < LandGeometry.navigationBlockDistance(landmass) && !landWater;
                        if (navigationBlocked != expectedNavigation) {
                            navigationMismatches.add(landmass.name() + " has wrong navigation boundary at " + point
                                    + " distance=" + distance + " expected=" + expectedNavigation
                                    + " actual=" + navigationBlocked);
                        }
                    });
        }

        assertTrue(navigationMismatches.isEmpty(), String.join("\n", navigationMismatches.stream().limit(40).toList()));

        Landmass coastline = worldMap.landmasses().stream()
                .filter(landmass -> "coastline".equals(landmass.kind()))
                .findFirst()
                .orElseThrow();
        double beachBandDistance = LandGeometry.navigationBlockDistance(coastline) - 0.02;
        Vector2 beachBandPoint = new Vector2(coastline.x() + coastline.rx() * beachBandDistance, coastline.z());
        assertTrue(LandGeometry.isBlockedByLandmass(beachBandPoint, coastline));
    }

    @Test
    void denseLandVolcanoCenterIsNotNavigableWater() {
        WorldMap worldMap = new DefaultGameSetupFactory(new WorldMapService()).setup("dense-land").worldMap();

        assertTrue(navigationService.isShipBlocked(new Vector2(310, -201), 2.55, worldMap));
    }

    @Test
    void botUsesControlledPowerInsteadOfCrawlingWhenLandBlocksCourseAhead() {
        GameSession session = new GameSession(new GameSetup(
                "bot-blocked-course-power-test",
                new WorldMap(9051, List.of(testIsland("tight-channel-rock", 0, 54, 15, 15))),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", 2, 0)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot bot = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_ONE_THIRD, bot.engineOrder());
        assertTrue(bot.rudderDegrees() != 0);
    }

    @Test
    void botBacksOutInsteadOfStoppingWhenAlreadyBowBlockedByLand() {
        GameSession session = new GameSession(new GameSetup(
                "bot-bow-blocked-escape-test",
                new WorldMap(9067, List.of(testIsland("bow-rock", 0, 15.6, 7.5, 7.5))),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", ENGINE_FULL, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        assertTrue(navigationService.isShipBlocked(new Vector2(0, 0), 0, session.worldMap()));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot bot = findShip(session.snapshot(), "red-1");
        assertEquals(GameRules.ENGINE_ASTERN, bot.engineOrder());
        assertNotEquals(0, bot.rudderDegrees(), "Reverse escape must also turn toward a different course");
    }

    @Test
    void botMovesForwardWhenOnlyAsternSideIsBlockedAtShore() {
        GameSession session = new GameSession(new GameSetup(
                "bot-parallel-shore-forward-escape-test",
                new WorldMap(9069, List.of(testIsland("astern-side-bank", 1.86, -1, 2.0, 2.0))),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-1", "red", 0, 0, 0, "bot", ENGINE_FULL, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0))
        ));

        assertTrue(navigationService.isShipBlocked(new Vector2(0, 0), 0, session.worldMap()));
        assertFalse(navigationService.isShipMovementBlocked(new Vector2(0, 0), 0, EngineOrders.speedFor(ENGINE_SLOW), session.worldMap()));
        assertTrue(navigationService.isShipMovementBlocked(new Vector2(0, 0), 0, EngineOrders.speedFor(ENGINE_FULL_ASTERN), session.worldMap()));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot bot = findShip(session.snapshot(), "red-1");
        assertEquals(ENGINE_SLOW, bot.engineOrder());
    }

    @Test
    void groundedBotTurnsAndLeavesInsteadOfRepeatedlyDrivingBackIntoTheSameRock() {
        GameSession session = new GameSession(new GameSetup(
                "escape-progress", new WorldMap(9067, List.of(testIsland("bow-rock", 0, 15.6, 7.5, 7.5))),
                List.of(new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, "bot", ENGINE_FULL, 0, 99)))),
                List.of(new Vector2(0, 0))));
        var trace = new java.util.ArrayList<String>();
        for (int i = 0; i < 300; i++) {
            session.update(.1, radarService, navigationService, session.worldMap());
            if (i % 50 == 0) {
                var s = findShip(session.snapshot(), "red-1");
                trace.add(s.x() + "," + s.z() + " heading=" + s.heading() + " engine=" + s.engineOrder() + " rudder=" + s.rudderDegrees());
            }
        }
        VehicleSnapshot bot = findShip(session.snapshot(), "red-1");
        assertTrue(Math.hypot(bot.x(), bot.z()) > 20, "Bot must make sustained progress away from the obstruction: " + trace);
        assertTrue(Math.abs(bot.heading()) > .3, "Escape must change course");
    }

    @Test
    void patrolHasNoSleepOrEscortWaitingPhase() {
        GameSession session = new GameSession(new GameSetup("no-sleep", new WorldMap(1, List.of()),
                List.of(new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 99)))),
                List.of(new Vector2(0, 0))));
        for (int tick = 0; tick < 160; tick++) {
            session.update(.1, radarService, navigationService, session.worldMap());
            assertTrue(findShip(session.snapshot(), "red-1").engineOrder() >= (tick < 10 ? ENGINE_ONE_THIRD : ENGINE_HALF));
        }
    }

    @Test
    void coastalBotsMakeSustainedProgressFromLiveShorePositions() {
        WorldMap world = new DefaultGameSetupFactory(new WorldMapService()).defaultSetup().worldMap();
        for (double[] start : List.of(new double[]{383.232, 937.424, 2.385},
                new double[]{321.176, 993.974, 2.273}, new double[]{-354.006, 1136.656, 1.186})) {
            GameSession session = new GameSession(new GameSetup("coastal-progress", world,
                    List.of(new FleetSetup("light", List.of(ship("light-S13", "light", start[0], start[1],
                            start[2], "bot", ENGINE_FULL, 0, 999)))), List.of(new Vector2(start[0], start[1]))));
            double furthest = 0;
            var trace = new java.util.ArrayList<String>();
            for (int tick = 0; tick < 1800; tick++) {
                session.update(.1, radarService, navigationService, world);
                VehicleSnapshot bot = findShip(session.snapshot(), "light-S13");
                furthest = Math.max(furthest, Math.hypot(bot.x() - start[0], bot.z() - start[1]));
                if (tick % 200 == 0) trace.add(bot.x() + "," + bot.z() + " h=" + bot.heading()
                        + " e=" + bot.engineOrder() + " r=" + bot.rudderDegrees());
            }
            assertTrue(furthest > 80, "Bot must leave shore rather than oscillate: " + trace);
        }
    }

    @Test
    void groundedBotDoesNotResumeChasingThroughTheSameCoast() {
        for (double offset : new double[]{-30, 0, 30}) {
            WorldMap world = new WorldMap(9067, List.of(testIsland("long-bank", 0, 45, 90, 40)));
            GameSession session = new GameSession(new GameSetup("shore-chase", world,
                    List.of(new FleetSetup("light", List.of(ship("light-S13", "light", offset, 0, 0, "bot", ENGINE_FULL, 0, 999))),
                            new FleetSetup("dark", List.of(ship("target", "dark", offset, 110, 0, "human", ENGINE_STOP, 0, 999)))),
                    List.of(new Vector2(offset, 0))));
            double furthest = 0;
            var trace = new java.util.ArrayList<String>();
            for (int tick = 0; tick < 1800; tick++) {
                session.update(.1, radarService, navigationService, world);
                VehicleSnapshot bot = findShip(session.snapshot(), "light-S13");
                furthest = Math.max(furthest, Math.hypot(bot.x() - offset, bot.z()));
                if (tick % 200 == 0) trace.add(bot.x() + "," + bot.z() + " h=" + bot.heading() + " e=" + bot.engineOrder());
            }
            assertTrue(furthest > 90, "Must escape the coastal pocket: " + trace);
        }
    }

    @Test
    void friendlyShipsDoNotSinkEachOtherByRamCollision() {
        GameSession session = new GameSession(new GameSetup(
                "friendly-ram-ignore-test",
                new WorldMap(9068, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-1", "red", 0, -10, 0, "bot", ENGINE_FULL, 0, 99),
                        ship("red-2", "red", 0, 10, Math.PI, "bot", ENGINE_FULL, 0, 99)
                ))),
                List.of(new Vector2(0, -10), new Vector2(0, 10))
        ));

        for (int index = 0; index < 30; index += 1) {
            session.update(0.05, radarService, navigationService, session.worldMap());
        }

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "red-2").state());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
        assertTrue(findShip(snapshot, "red-1").engineOrder() >= ENGINE_STOP);
        assertTrue(findShip(snapshot, "red-2").engineOrder() >= ENGINE_STOP);
    }

    @Test
    void botAvoidsFriendlyHumanShipAhead() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "friendly-human-blocking-course-test",
                new WorldMap(9070, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-bot", "red", 0, -55, 0, "bot", ENGINE_FULL, 0, 99),
                                ship("red-human", "red", 0, 0, 0, "player-BP-test", ENGINE_STOP, 0, 99)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-target", "blue", 0, 260, Math.PI, "scenario", ENGINE_STOP, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, -55), new Vector2(0, 0), new Vector2(0, 260))
        ));

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot bot = findShip(session.snapshot(), "red-bot");
        assertEquals("active", bot.state());
        assertTrue(Math.abs(bot.rudderDegrees()) > 0);
        assertNotNull(shipEntity(session, "red-bot").surface().botNavigation.encounter);
    }

    @Test
    void botDoesNotSelectFriendlyPeriscopeDepthSubmarineAsTarget() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "friendly-periscope-no-target-test",
                new WorldMap(9100, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-bot", "red", 0, -42, 0, "bot", ENGINE_FULL, 0, 99),
                        ship("red-sub", "red", 0, 0, 0, "player-BP-test", ENGINE_STOP, 0, 99, "submarine")
                ))),
                List.of(new Vector2(0, -42), new Vector2(0, 0))
        ));
        shipEntity(session, "red-sub").applyPlayerState(
                new PlayerStateUpdate("player-BP-test", "red", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        assertTrue(selectBotTargetId(session, "red-bot").isEmpty(),
                "Ein eigener Bot darf das Sehrohr eines freundlichen U-Boots nicht als Angriffsziel wählen.");
    }

    @Test
    void botDoesNotEscortFriendlyPeriscopeDepthHumanSubmarine() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "friendly-periscope-no-escort-test",
                new WorldMap(9101, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-bot", "red", 82, 0, 0, "bot", ENGINE_STOP, 0, 99),
                        ship("red-sub", "red", 0, 0, 0, "player-BP-test", ENGINE_STOP, 0, 99, "submarine")
                ))),
                List.of(new Vector2(82, 0), new Vector2(0, 0))
        ));
        shipEntity(session, "red-sub").applyPlayerState(
                new PlayerStateUpdate("player-BP-test", "red", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot bot = findShip(session.snapshot(), "red-bot");
        assertTrue(bot.engineOrder() >= ENGINE_HALF,
                "Ein eigener Bot soll ein U-Boot auf Sehrohrtiefe nicht wie einen aufgetauchten Flottenführer eskortieren.");
    }

    @Test
    void botAvoidsFriendlyPeriscopeDepthHumanSubmarineAhead() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "friendly-periscope-blocking-course-test",
                new WorldMap(9102, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-bot", "red", 0, -55, 0, "bot", ENGINE_FULL, 0, 99),
                                ship("red-sub", "red", 0, 0, 0, "player-BP-test", ENGINE_STOP, 0, 99, "submarine")
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-target", "blue", 0, 260, Math.PI, "scenario", ENGINE_STOP, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, -55), new Vector2(0, 0), new Vector2(0, 260))
        ));
        shipEntity(session, "red-sub").applyPlayerState(
                new PlayerStateUpdate("player-BP-test", "red", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0, true,
                        "submarine", 0, 0, null, null, null, null, "periscope"),
                navigationService,
                session.worldMap()
        );

        session.update(0.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot bot = findShip(session.snapshot(), "red-bot");
        assertEquals("active", bot.state());
        assertTrue(Math.abs(bot.rudderDegrees()) > 0,
                "Ein eigener Bot muss weiterhin ausweichen, wenn das freundliche Sehrohr direkt voraus liegt.");
        assertNotNull(shipEntity(session, "red-bot").surface().botNavigation.encounter);
    }

    @Test
    void playerCanDamageHumanFleetMateByRamCollision() {
        GameSession session = new GameSession(new GameSetup(
                "player-fleet-mate-ram-damage-test",
                new WorldMap(9071, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-1", "red", 0, 11, 0, "bot", ENGINE_STOP, 0, 99),
                        ship("red-2", "red", 0, -11, 0, "bot", ENGINE_STOP, 0, 99)
                ))),
                List.of(new Vector2(0, 11), new Vector2(0, -11))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-red-front", "red", 0, 11, 0, 5, 0, ENGINE_HALF, 0, 0, false),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-red-rear", "red", 0, -11, 0, 10.3, 0, ENGINE_FULL, 0, 0, false),
                navigationService,
                session.worldMap()
        );
        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals(2, snapshot.destroyedShipsByTeam().get("red"));
    }

    @Test
    void slowRamCollisionDoesNotSinkShips() {
        GameSession session = new GameSession(new GameSetup(
                "slow-ram-no-damage-test",
                new WorldMap(9072, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "scenario", ENGINE_SLOW, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 18, 0, 0, "scenario", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(0, 0), new Vector2(18, 0))
        ));

        for (int index = 0; index < 50; index += 1) {
            session.update(0.05, radarService, navigationService, session.worldMap());
        }

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
        assertEquals(0, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void rearEndRamCollisionSinksBothShips() {
        String playerId = "player-BP-test";
        GameSession session = new GameSession(new GameSetup(
                "rear-end-ram-test",
                new WorldMap(9072, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -40, 0, playerId, ENGINE_FULL, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, -8, 0, "scenario", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(0, -40), new Vector2(0, -8))
        ));

        GameSnapshot snapshot = tickPlayerForwardUntilShipState(
                session, playerId, "red", "red-1", "sunk", new Vector2(0, -40), 0, 4
        );

        assertEquals("sunk", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(1, snapshot.destroyedShipsByTeam().get("red"));
        assertEquals(1, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void rearEndRamCollisionUsesRelativeImpactSpeedForDamage() {
        GameSession session = playerRearEndRamSession("rear-end-relative-impact-damage-test");

        setPlayerShipState(session, "player-red", "red", 0, -11, 0, 10.3);
        setPlayerShipState(session, "player-blue", "blue", 0, 11, 0, 5.0);
        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("sunk", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
    }

    @Test
    void rearEndRamCollisionBelowFiveKnotsRelativeImpactDoesNotSinkShips() {
        GameSession session = playerRearEndRamSession("rear-end-relative-impact-no-damage-test");

        setPlayerShipState(session, "player-red", "red", 0, -11, 0, 10.0);
        setPlayerShipState(session, "player-blue", "blue", 0, 11, 0, 5.2);
        session.update(0, radarService, navigationService, session.worldMap());

        GameSnapshot snapshot = session.snapshot();
        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void cleanHeadOnRamCollisionSinksBothShips() {
        GameSession session = new GameSession(new GameSetup(
                "clean-head-on-ram-test",
                new WorldMap(9073, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -40, 0, "scenario", ENGINE_FULL, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 40, Math.PI, "scenario", ENGINE_FULL, 0, 99)))
                ),
                List.of(new Vector2(0, -40), new Vector2(0, 40))
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "red-1", "sunk", 6);

        assertEquals("sunk", findShip(snapshot, "red-1").state());
        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals(1, snapshot.destroyedShipsByTeam().get("red"));
        assertEquals(1, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void destroyerWinsHeadOnRamAgainstTorpedoBoat() {
        GameSession session = new GameSession(new GameSetup(
                "destroyer-head-on-ram-test",
                new WorldMap(9073, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -50, 0, "scenario", ENGINE_FULL, 0, 99, "destroyer"))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 50, Math.PI, "scenario", ENGINE_FULL, 0, 99)))
                ),
                List.of(new Vector2(0, -50), new Vector2(0, 50))
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "blue-1", "sunk", 8);

        assertEquals("sunk", findShip(snapshot, "blue-1").state());
        assertEquals("active", findShip(snapshot, "red-1").state(), "A destroyer always beats a torpedo boat");
    }

    @Test
    void fasterTorpedoBoatStillLosesSideRamAgainstDestroyer() {
        GameSession session = new GameSession(new GameSetup(
                "destroyer-side-ram-test",
                new WorldMap(9002, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, 0, Math.PI / 2, "scenario", ENGINE_FLANK, 0))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 56, 0, 0, "scenario", 2, 0, 99, "destroyer")))
                ),
                List.of(new Vector2(0, 0), new Vector2(56, 0))
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "red-1", "sunk", 24);

        assertEquals("sunk", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
    }

    @Test
    void offsetHeadOnRamCollisionGlancesWithoutSinkingShips() {
        GameSession session = new GameSession(new GameSetup(
                "offset-head-on-ram-test",
                new WorldMap(9074, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", -4.2, -12, 0, "scenario", ENGINE_FULL, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 4.2, 12, Math.PI, "scenario", ENGINE_FULL, 0, 99)))
                ),
                List.of(new Vector2(-4.2, -12), new Vector2(4.2, 12))
        ));

        GameSnapshot snapshot = tickUntilShipsTouch(session, 4);

        assertEquals("active", findShip(snapshot, "red-1").state());
        assertEquals("active", findShip(snapshot, "blue-1").state());
        assertEquals(0, snapshot.destroyedShipsByTeam().get("red"));
        assertEquals(0, snapshot.destroyedShipsByTeam().get("blue"));
    }

    @Test
    void asternMovementCanLeaveBowGroundingWhenSternIsClear() {
        WorldMap worldMap = new WorldMap(9003, List.of(testIsland("bow-rock", 0, 15.6, 7.5, 7.5)));
        Vehicle ship = new TorpedoBoat("red-1", "red", new Vector2(0, 0), 0, "player-test");

        assertTrue(navigationService.isShipBlocked(ship.position(), ship.heading(), worldMap));
        assertFalse(navigationService.isShipMovementBlocked(ship.position(), ship.heading(), -1, worldMap));

        ship.applyCommand(0, 0);
        for (int i = 0; i < 40; i += 1) {
            ship.update(0.05, navigationService, worldMap);
        }

        assertTrue(ship.position().z() < -0.3);
    }

    @Test
    void asternMovementStaysBlockedWhenSternIsGrounded() {
        WorldMap worldMap = new WorldMap(9004, List.of(testIsland("stern-rock", 0, -1.05, 1.9, 1.9)));
        Vehicle ship = new TorpedoBoat("red-1", "red", new Vector2(0, 0), 0, "player-test");

        assertTrue(navigationService.isShipBlocked(ship.position(), ship.heading(), worldMap));
        assertTrue(navigationService.isShipMovementBlocked(ship.position(), ship.heading(), -1, worldMap));
    }

    @Test
    void playerReversePositionIsAcceptedWhileBowStillTouchesLand() {
        WorldMap map = new WorldMap(9003, List.of(testIsland("bow-rock", 0, 15.6, 7.5, 7.5)));
        Vehicle ship = new TorpedoBoat("red-1", "red", new Vector2(0, 0), 0, "player-test");
        Vector2 requested = new Vector2(0, -0.2);
        assertTrue(navigationService.isShipBlocked(requested, 0, map));
        assertFalse(navigationService.isShipMovementBlocked(requested, 0, -1, map));
        ship.applyPlayerState(new PlayerStateUpdate("player-test", "red", 0, -0.2, 0, -1,
                0, 0, 0, 1, false, "torpedo-boat"), navigationService, map);
        assertEquals(requested, ship.position());
        assertEquals(-1, ship.speed());
        ship.update(0.1, navigationService, map);
        assertTrue(ship.position().z() < requested.z(), "Unmanned bridge must continue reversing from the accepted position");
    }

    @Test
    void playerReversePositionStillRejectsGroundedSternAndLargeJumps() {
        WorldMap map = new WorldMap(9004, List.of(testIsland("stern-rock", 0, -1.05, 1.9, 1.9)));
        Vehicle ship = new TorpedoBoat("red-1", "red", new Vector2(0, 0), 0, "player-test");
        ship.applyPlayerState(new PlayerStateUpdate("player-test", "red", 0, -0.2, 0, -1,
                0, 0, 0, 1, false, "torpedo-boat"), navigationService, map);
        assertEquals(new Vector2(0, 0), ship.position());
        ship.applyPlayerState(new PlayerStateUpdate("player-test", "red", 0, -10000, 0, -1,
                0, 0, 0, 2, false, "torpedo-boat"), navigationService, map);
        assertEquals(new Vector2(0, 0), ship.position());
    }

    @Test
    void respawnSelectionUsesCandidatesAsRoundRobin() {
        List<Vector2> candidates = List.of(
                new Vector2(-200, 0),
                new Vector2(0, 0),
                new Vector2(200, 0)
        );
        GameSession session = new GameSession(new GameSetup(
                "respawn-round-robin-test",
                new WorldMap(9012, List.of()),
                List.of(),
                candidates
        ));
        Vehicle sunkShip = new TorpedoBoat("red-1", "red", new Vector2(0, -500), 0, "bot");

        assertEquals(candidates.get(0), session.findRespawnPosition(sunkShip, navigationService, session.worldMap(), radarService));
        assertEquals(candidates.get(1), session.findRespawnPosition(sunkShip, navigationService, session.worldMap(), radarService));
        assertEquals(candidates.get(2), session.findRespawnPosition(sunkShip, navigationService, session.worldMap(), radarService));
        assertEquals(candidates.get(0), session.findRespawnPosition(sunkShip, navigationService, session.worldMap(), radarService));
    }

    @Test
    void respawnSelectionDoesNotRepeatLastCandidateWhenAllCandidatesAreNegative() {
        List<Vector2> candidates = List.of(
                new Vector2(-500, 0),
                new Vector2(0, 0),
                new Vector2(500, 0)
        );
        GameSession session = new GameSession(new GameSetup(
                "respawn-negative-round-robin-test",
                new WorldMap(9013, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-a", "red", -500, 0, 0, 2, 0),
                        ship("red-b", "red", 0, 0, 0, 2, 0),
                        ship("red-c", "red", 500, 0, 0, 2, 0)
                ))),
                candidates
        ));
        Vehicle sunkShip = new TorpedoBoat("red-1", "red", new Vector2(0, -500), 0, "bot");

        Vector2 first = session.findRespawnPosition(sunkShip, navigationService, session.worldMap(), radarService);
        Vector2 second = session.findRespawnPosition(sunkShip, navigationService, session.worldMap(), radarService);

        assertEquals(candidates.get(0), first);
        assertEquals(candidates.get(1), second);
    }

    @Test
    void simultaneousRespawnsPreferHumanProximityOverStackingShips() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "simultaneous-respawn-spacing-test",
                new WorldMap(9071, List.of()),
                List.of(
                        new FleetSetup("red", List.of(
                                ship("red-a", "red", -20, 0, 0, "bot", ENGINE_STOP, 0, 0),
                                ship("red-b", "red", 20, 0, 0, "bot", ENGINE_STOP, 0, 0)
                        )),
                        new FleetSetup("blue", List.of(
                                ship("blue-human", "blue", 5300, 0, Math.PI, "player-BPB", ENGINE_STOP, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(5000, 0))
        ));
        sinkShip(session, "red-a");
        sinkShip(session, "red-b");

        session.updateIdle(.05, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals("active", findShip(snapshot, "red-a").state());
        assertEquals("active", findShip(snapshot, "red-b").state());
        assertTrue(distanceBetween(snapshot, "red-a", "red-b") >= 170);
        assertEquals(0, findShip(snapshot, "red-a").x(), 0.001);
        assertEquals(5000, findShip(snapshot, "red-b").x(), 0.001);
    }

    @Test
    void botReplacementIsImmediateAndWreckRetainsItsOwnIdentityAndPosition() throws Exception {
        GameSession session = new GameSession(new GameSetup("immediate-replacement",
                new WorldMap(90712, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-bot", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 0)))),
                List.of(new Vector2(1000, 0), new Vector2(-1000, 0))));
        sinkShip(session, "red-bot");
        sinkShip(session, "red-bot");
        assertEquals(1, session.snapshot().wrecks().size(), "duplicate death must not create another wreck");
        ShipWreckSnapshot firstWreck = session.snapshot().wrecks().get(0);
        session.updateIdle(.05, radarService, navigationService, session.worldMap());
        assertEquals("active", findShip(session.snapshot(), "red-bot").state());
        assertEquals(1, session.snapshot().ships().size(), "replacement reuses the fleet slot");
        assertEquals(1000, findShip(session.snapshot(), "red-bot").x(), .001);
        assertEquals(firstWreck.ship().lifeId() + 1, findShip(session.snapshot(), "red-bot").lifeId());
        assertEquals(0, firstWreck.ship().x(), .001);
        assertEquals(firstWreck, session.snapshot().wrecks().get(0));
        sinkShip(session, "red-bot");
        session.updateIdle(.05, radarService, navigationService, session.worldMap());
        assertEquals("active", findShip(session.snapshot(), "red-bot").state());
        assertEquals(2, session.snapshot().wrecks().size());
        assertNotEquals(firstWreck.id(), session.snapshot().wrecks().get(1).id());
        assertEquals(1, session.snapshot().ships().size());
        session.updateIdle(36, radarService, navigationService, session.worldMap());
        assertTrue(session.snapshot().wrecks().isEmpty());
    }

    @Test
    void humanDeathRetainsRespawnDelayAndRecordsOriginalController() throws Exception {
        GameSession session = new GameSession(new GameSetup("human-replacement-delay",
                new WorldMap(90713, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-human", "red", 0, 0, 0, "player-BPB", ENGINE_STOP, 0, 0)))),
                List.of(new Vector2(1000, 0))));
        sinkShip(session, "red-human");
        session.updateIdle(.05, radarService, navigationService, session.worldMap());
        assertEquals("sunk", findShip(session.snapshot(), "red-human").state());
        assertEquals("player-BPB", session.snapshot().wrecks().get(0).ship().controlledBy());
        session.updateIdle(8, radarService, navigationService, session.worldMap());
        assertEquals("active", findShip(session.snapshot(), "red-human").state());
    }

    @Test
    void respawnWaitsWhenEveryCandidateIsOccupied() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "occupied-respawn-waits-test",
                new WorldMap(90711, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-sunk", "red", 40, 0, 0, "bot", ENGINE_STOP, 0, 0),
                        ship("red-active", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 99)
                ))),
                List.of(new Vector2(0, 0))
        ));
        sinkShip(session, "red-sunk");

        session.update(8.1, radarService, navigationService, session.worldMap());
        GameSnapshot snapshot = session.snapshot();

        assertEquals("sunk", findShip(snapshot, "red-sunk").state());
        assertEquals("active", findShip(snapshot, "red-active").state());
    }

    @Test
    void botBoatRespawnsAsScoutPlaneWhenHumanTargetsNeedMorePlanes() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "dynamic-scout-plane-respawn-test",
                new WorldMap(9064, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane", "light", -300, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-boat", "light", 0, 0, 0, "bot", ENGINE_HALF, 0, 99, "torpedo-boat")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human", "dark", 320, 0, Math.PI, "player-BPB", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 360))
        ));

        sinkShip(session, "light-boat");
        session.update(8.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot respawned = findShip(session.snapshot(), "light-boat");
        assertEquals("active", respawned.state());
        assertEquals("scout-plane", respawned.vehicleType());
        assertTrue(respawned.y() > 0);
    }

    @Test
    void botBoatRespawnsAsBoatWhenScoutPlaneTargetCountIsAlreadyMet() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "dynamic-scout-plane-keeps-boat-respawn-test",
                new WorldMap(9065, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-plane-a", "light", -300, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-plane-b", "light", -340, 0, 0, "bot", ENGINE_FULL, 0, 99, "scout-plane"),
                                ship("light-boat", "light", 0, 0, 0, "bot", ENGINE_HALF, 0, 99, "torpedo-boat")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human", "dark", 320, 0, Math.PI, "player-BPB", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 360))
        ));

        sinkShip(session, "light-boat");
        session.update(8.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot respawned = findShip(session.snapshot(), "light-boat");
        assertEquals("active", respawned.state());
        assertEquals("torpedo-boat", respawned.vehicleType());
        assertEquals(0, respawned.y());
    }

    @Test
    void twoShipDuelDoesNotTurnRespawningBotsIntoScoutPlanes() throws Exception {
        GameSession session = new GameSession(new GameSetup(
                "two-ship-duel",
                new WorldMap(9066, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-boat", "light", 0, 0, 0, "bot", ENGINE_HALF, 0, 99, "torpedo-boat")
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-human", "dark", 320, 0, Math.PI, "player-BPB", ENGINE_HALF, 0, 99)
                        ))
                ),
                List.of(new Vector2(0, 360))
        ));

        sinkShip(session, "light-boat");
        session.update(8.05, radarService, navigationService, session.worldMap());

        VehicleSnapshot respawned = findShip(session.snapshot(), "light-boat");
        assertEquals("active", respawned.state());
        assertEquals("torpedo-boat", respawned.vehicleType());
        assertEquals(0, respawned.y());
    }

    @Test
    void respawnFallbackPrefersCandidateFarthestFromHumanShips() {
        String playerId = "player-BP-test";
        List<Vector2> candidates = List.of(
                new Vector2(120, 0),
                new Vector2(420, 0),
                new Vector2(860, 0)
        );
        GameSession session = new GameSession(new GameSetup(
                "respawn-human-distance-fallback-test",
                new WorldMap(9016, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-human", "red", 0, 0, 0, playerId, 2, 0)
                ))),
                candidates
        ));
        Vehicle sunkShip = new TorpedoBoat("blue-1", "blue", new Vector2(0, -500), 0, "bot");

        assertEquals(candidates.get(2), session.findRespawnPosition(sunkShip, navigationService, session.worldMap(), radarService));
    }

    @Test
    void defaultSetupHasEnoughRespawnCandidates() {
        GameSetup setup = new DefaultGameSetupFactory(new WorldMapService()).setup("default");

        assertTrue(setup.respawnCandidates().size() >= 10);
    }

    private void assertSetupPlacesShipsAndRespawnsInNavigableWater(GameSetup setup) {
        List<String> blockedPositions = new java.util.ArrayList<>();
        setup.fleets().stream()
                .flatMap(fleet -> fleet.ships().stream())
                .filter(ship -> navigationService.isShipBlocked(ship.position(), ship.heading(), setup.worldMap()))
                .map(ship -> ship.id() + " starts blocked at " + ship.position()
                        + " nearest " + nearestNavigable(setup.worldMap(), ship.position(), ship.heading()))
                .forEach(blockedPositions::add);

        setup.respawnCandidates().stream()
                .filter(candidate -> navigationService.isShipBlocked(candidate, 0, setup.worldMap()))
                .map(candidate -> "Respawn candidate is blocked at " + candidate
                        + " nearest " + nearestNavigable(setup.worldMap(), candidate, 0))
                .forEach(blockedPositions::add);

        assertTrue(blockedPositions.isEmpty(), String.join("\n", blockedPositions));
    }

    private void assertActiveShipsNavigable(String label, GameSnapshot snapshot, WorldMap worldMap) {
        List<String> blockedPositions = new java.util.ArrayList<>();
        snapshot.ships().stream()
                .filter(ship -> "active".equals(ship.state()))
                .filter(ship -> !"scout-plane".equals(ship.vehicleType()))
                .filter(ship -> navigationService.isShipBlocked(new Vector2(ship.x(), ship.z()), ship.heading(), worldMap))
                .map(ship -> label + " " + ship.id() + " is blocked at "
                        + new Vector2(ship.x(), ship.z()) + " nearest "
                        + nearestNavigable(worldMap, new Vector2(ship.x(), ship.z()), ship.heading()))
                .forEach(blockedPositions::add);

        assertTrue(blockedPositions.isEmpty(), String.join("\n", blockedPositions));
    }

    private List<Vector2> sampleBoundaryPoints(Landmass landmass) {
        List<Vector2> points = new java.util.ArrayList<>();
        double minX = landmass.x() - landmass.rx() * 1.18;
        double maxX = landmass.x() + landmass.rx() * 1.18;
        double minZ = landmass.z() - landmass.rz() * 1.18;
        double maxZ = landmass.z() + landmass.rz() * 1.18;
        double step = Math.max(4, Math.min(18, Math.min(landmass.rx(), landmass.rz()) / 5));

        for (double x = minX; x <= maxX; x += step) {
            for (double z = minZ; z <= maxZ; z += step) {
                points.add(new Vector2(x, z));
            }
        }
        return points;
    }

    private Vector2 nearestNavigable(WorldMap worldMap, Vector2 origin, double heading) {
        Vector2 best = origin;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int radius = 20; radius <= 360; radius += 20) {
            for (int step = 0; step < 32; step += 1) {
                double angle = step * Math.PI * 2 / 32.0;
                Vector2 candidate = origin.add(new Vector2(Math.cos(angle) * radius, Math.sin(angle) * radius));
                if (!navigationService.isShipBlocked(candidate, heading, worldMap)) {
                    double distance = origin.distanceTo(candidate);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
            if (bestDistance < Double.POSITIVE_INFINITY) {
                return best;
            }
        }
        return best;
    }

    private Landmass testIsland(String name, double x, double z, double rx, double rz) {
        return testIsland(name, x, z, rx, rz, 1);
    }

    private Landmass testIsland(String name, double x, double z, double rx, double rz, double heightScale) {
        return new Landmass(
                "island",
                name,
                x,
                z,
                rx,
                rz,
                rx,
                rz,
                rx * 1.2,
                rz * 1.2,
                null,
                heightScale,
                null,
                null,
                null,
                List.of(),
                List.of(),
                List.of()
        );
    }

    private Landmass testCoastline(String name, double x, double z, double rx, double rz, double heightScale, Double peakBoost) {
        return new Landmass(
                "coastline",
                name,
                x,
                z,
                rx,
                rz,
                rx,
                rz,
                rx,
                rz,
                null,
                heightScale,
                peakBoost,
                0.2,
                null,
                List.of(),
                List.of(),
                List.of()
        );
    }

    private GameSnapshot tickUntilShipState(GameSession session, String shipId, String state, double maxSeconds) {
        GameSnapshot snapshot = session.snapshot();
        for (double elapsed = 0; elapsed < maxSeconds; elapsed += 0.05) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
            VehicleSnapshot ship = findShip(snapshot, shipId);
            if (ship != null && state.equals(ship.state())) {
                return snapshot;
            }
        }
        return snapshot;
    }

    private GameSession cannonShipHitSession(String id) {
        GameSession session = new GameSession(new GameSetup(
                id,
                new WorldMap(9050, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, -40, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 3, 0, 0, "bot", 2, 0, 0)
                        ))
                ),
                List.of(new Vector2(0, -40), new Vector2(3, 0))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, -40, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        return session;
    }

    private GameSession planeHitSession(String id, double planeHeading, double planeTurnVelocity) {
        GameSession session = new GameSession(new GameSetup(
                id,
                new WorldMap(9051, List.of()),
                List.of(
                        new FleetSetup("light", List.of(
                                ship("light-1", "light", 0, 0, 0, "bot", 5, 0, 0)
                        )),
                        new FleetSetup("dark", List.of(
                                ship("dark-1", "dark", 0, 42, planeHeading, "bot", 7, 0, 0, "scout-plane")
                        ))
                ),
                List.of(new Vector2(0, 0), new Vector2(0, 42))
        ));

        session.updatePlayerState(
                new PlayerStateUpdate("player-gunner", "light", 0, 0, 0, 4, 0, 5, 0, 0, false, "torpedo-boat"),
                navigationService,
                session.worldMap()
        );
        session.updatePlayerState(
                new PlayerStateUpdate("player-plane", "dark", 0, 42, planeHeading, 14, planeTurnVelocity, 7, 0, 0, false, "scout-plane", 28),
                navigationService,
                session.worldMap()
        );
        return session;
    }

    private void assertProjectileHitsScoutPlaneAtHeading(double planeHeading) {
        GameSession session = planeHitSession("flak-plane-heading-" + Math.round(planeHeading * 100), planeHeading, 0);
        session.fireFlak(new FlakFireRequest(
                "player-gunner", "light", "light-1", 0, 28, 0, 0, 0, 95
        ));

        GameSnapshot snapshot = tickUntilShipState(session, "dark-1", "sunk", 1);
        assertEquals("sunk", findShip(snapshot, "dark-1").state());
        assertFalse(snapshot.flakHits().isEmpty());
        assertEquals("dark-1", snapshot.flakHits().get(0).targetShipId());
    }

    @SuppressWarnings("unchecked")
    private Optional<Object> projectileHit(GameSession session, String shipId, FlakProjectile projectile) throws Exception {
        Method allShips = GameSession.class.getDeclaredMethod("allShips");
        allShips.setAccessible(true);
        Vehicle ship = ((List<Vehicle>) allShips.invoke(session)).stream()
                .filter(candidate -> shipId.equals(candidate.id()))
                .findFirst()
                .orElseThrow();
        Method flakProjectileHitsTarget = GameSession.class.getDeclaredMethod(
                "flakProjectileHitsTarget",
                FlakProjectile.class,
                Vehicle.class
        );
        flakProjectileHitsTarget.setAccessible(true);
        return (Optional<Object>) flakProjectileHitsTarget.invoke(session, projectile, ship);
    }

    private String flakTargetHitReason(Object hit) throws Exception {
        Method reason = hit.getClass().getDeclaredMethod("reason");
        reason.setAccessible(true);
        return (String) reason.invoke(hit);
    }

    private boolean flakTargetHitSinks(Object hit) throws Exception {
        Method sinks = hit.getClass().getDeclaredMethod("sinks");
        sinks.setAccessible(true);
        return (boolean) sinks.invoke(hit);
    }

    private FlakProjectile cannonSideShotProjectile(double fromRight, double toRight, double fromY, double toY, double forward) {
        double deltaSeconds = 0.1;
        FlakProjectile projectile = new FlakProjectile(
                "cannon-side-shot-" + fromRight + "-" + toRight + "-" + fromY + "-" + forward,
                "light",
                "light-1",
                fromRight * TORPEDO_BOAT_MODEL_SCALE,
                torpedoBoatModelYToWorldY(fromY),
                forward * TORPEDO_BOAT_MODEL_SCALE,
                (toRight - fromRight) * TORPEDO_BOAT_MODEL_SCALE / deltaSeconds,
                (torpedoBoatModelYToWorldY(toY) - torpedoBoatModelYToWorldY(fromY)) / deltaSeconds + 9.0 * deltaSeconds,
                0,
                0
        );
        projectile.update(deltaSeconds);
        return projectile;
    }

    private double torpedoBoatModelYToWorldY(double modelY) {
        return (modelY + TORPEDO_BOAT_MODEL_WATERLINE_Y) * TORPEDO_BOAT_MODEL_SCALE;
    }

    @SuppressWarnings("unchecked")
    private Optional<String> scoutPlaneAttackHumanId(GameSession session, String planeId) throws Exception {
        Vehicle plane = shipEntity(session, planeId);
        Method scoutPlaneAttackHuman = BotTestAccess.class.getDeclaredMethod("scoutPlaneAttackHuman", Vehicle.class);
        scoutPlaneAttackHuman.setAccessible(true);
        return ((Optional<Vehicle>) scoutPlaneAttackHuman.invoke(new BotTestAccess(session), plane)).map(Vehicle::id);
    }

    private boolean shouldForceHumanScoutPlaneTarget(GameSession session, String planeId) throws Exception {
        Vehicle plane = shipEntity(session, planeId);
        Optional<Vehicle> attackHuman = scoutPlaneAttackHumanId(session, planeId)
                .map(humanId -> {
                    try {
                        return shipEntity(session, humanId);
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                });
        Method shouldForceHumanScoutPlaneTarget = BotTestAccess.class.getDeclaredMethod(
                "shouldForceHumanScoutPlaneTarget",
                Vehicle.class,
                Optional.class
        );
        shouldForceHumanScoutPlaneTarget.setAccessible(true);
        return (boolean) shouldForceHumanScoutPlaneTarget.invoke(new BotTestAccess(session), plane, attackHuman);
    }

    @SuppressWarnings("unchecked")
    private Vehicle shipEntity(GameSession session, String shipId) throws Exception {
        Method allShips = GameSession.class.getDeclaredMethod("allShips");
        allShips.setAccessible(true);
        return ((List<Vehicle>) allShips.invoke(session)).stream()
                .filter(candidate -> shipId.equals(candidate.id()))
                .findFirst()
                .orElseThrow();
    }

    private boolean fireTorpedoAtTargetForTest(GameSession session, String shooterId, String targetId) throws Exception {
        Method fireTorpedoAtTarget = GameSession.class.getDeclaredMethod(
                "fireTorpedoAtTarget",
                Vehicle.class,
                Vehicle.class,
                double.class,
                double.class
        );
        fireTorpedoAtTarget.setAccessible(true);
        return (boolean) fireTorpedoAtTarget.invoke(
                session,
                shipEntity(session, shooterId),
                shipEntity(session, targetId),
                2.4,
                0.0
        );
    }

    private void dropBombsFromScoutPlane(GameSession session, Vehicle plane, double cooldownSeconds) throws Exception {
        Method dropBombsFromScoutPlane = GameSession.class.getDeclaredMethod("dropBombsFromScoutPlane", Vehicle.class, double.class);
        dropBombsFromScoutPlane.setAccessible(true);
        dropBombsFromScoutPlane.invoke(session, plane, cooldownSeconds);
    }

    private GameSnapshot tickUntilShipsTouch(GameSession session, double maxSeconds) {
        GameSnapshot snapshot = session.snapshot();
        for (double elapsed = 0; elapsed < maxSeconds; elapsed += 0.05) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
            VehicleSnapshot red = findShip(snapshot, "red-1");
            VehicleSnapshot blue = findShip(snapshot, "blue-1");
            if (red != null && blue != null && new Vector2(red.x(), red.z()).distanceTo(new Vector2(blue.x(), blue.z())) < 6 * TORPEDO_BOAT_MODEL_SCALE) {
                return snapshot;
            }
        }
        return snapshot;
    }

    private GameSnapshot tickUntilShipsUseEngineOrder(GameSession session, int engineOrder, double maxSeconds) {
        GameSnapshot snapshot = session.snapshot();
        for (double elapsed = 0; elapsed < maxSeconds; elapsed += 0.05) {
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
            VehicleSnapshot red = findShip(snapshot, "red-1");
            VehicleSnapshot blue = findShip(snapshot, "blue-1");
            if (red != null && blue != null
                    && red.engineOrder() == engineOrder
                    && blue.engineOrder() == engineOrder) {
                return snapshot;
            }
        }
        return snapshot;
    }

    private GameSnapshot tickPlayerForwardUntilShipState(GameSession session, String playerId, String teamId,
                                                         String shipId, String state, Vector2 startPosition,
                                                         double heading, double maxSeconds) {
        GameSnapshot snapshot = session.snapshot();
        double speed = 9.6;
        for (double elapsed = 0; elapsed < maxSeconds; elapsed += 0.05) {
            Vector2 position = startPosition.add(Vector2.fromHeading(heading).scale(speed * elapsed));
            session.updatePlayerState(
                    new PlayerStateUpdate(playerId, teamId, position.x(), position.z(), heading, speed, 0, 7, 0, elapsed, false),
                    navigationService,
                    session.worldMap()
            );
            session.update(0.05, radarService, navigationService, session.worldMap());
            snapshot = session.snapshot();
            VehicleSnapshot ship = findShip(snapshot, shipId);
            if (ship != null && state.equals(ship.state())) {
                return snapshot;
            }
        }
        return snapshot;
    }

    private GameSession playerRearEndRamSession(String setupId) {
        return new GameSession(new GameSetup(
                setupId,
                new WorldMap(9075, List.of()),
                List.of(
                        new FleetSetup("red", List.of(ship("red-1", "red", 0, -11, 0, "player-red", ENGINE_STOP, 0, 99))),
                        new FleetSetup("blue", List.of(ship("blue-1", "blue", 0, 11, 0, "player-blue", ENGINE_STOP, 0, 99)))
                ),
                List.of(new Vector2(0, -11), new Vector2(0, 11))
        ));
    }

    private void setPlayerShipState(GameSession session, String playerId, String teamId,
                                    double x, double z, double heading, double speed) {
        session.updatePlayerState(
                new PlayerStateUpdate(playerId, teamId, x, z, heading, speed, 0, ENGINE_FULL, 0, 0, false),
                navigationService,
                session.worldMap()
        );
    }

    private VehicleSnapshot findShip(GameSnapshot snapshot, String shipId) {
        return snapshot.ships().stream()
                .filter(ship -> shipId.equals(ship.id()))
                .findFirst()
                .orElse(null);
    }

    @SuppressWarnings("unchecked")
    private void setBotScoutPlaneNonHumanAttackStreak(GameSession session, String attackingTeamId,
                                                      String humanShipId, int value) throws Exception {
        Field field = GameSession.class.getDeclaredField("botScoutPlaneNonHumanAttackStreakByHumanTarget");
        field.setAccessible(true);
        ((Map<String, Integer>) field.get(session)).put(attackingTeamId + ">" + humanShipId, value);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Integer> botScoutPlaneNonHumanAttackStreak(GameSession session) throws Exception {
        Field field = GameSession.class.getDeclaredField("botScoutPlaneNonHumanAttackStreakByHumanTarget");
        field.setAccessible(true);
        return (Map<String, Integer>) field.get(session);
    }

    private void recordBotScoutPlaneAttack(GameSession session, String planeId, String targetId) throws Exception {
        Method recordBotScoutPlaneAttack = GameSession.class.getDeclaredMethod("recordBotScoutPlaneAttack", Vehicle.class, Vehicle.class);
        recordBotScoutPlaneAttack.setAccessible(true);
        recordBotScoutPlaneAttack.invoke(session, shipEntity(session, planeId), shipEntity(session, targetId));
    }

    @SuppressWarnings("unchecked")
    private Optional<String> selectBotScoutPlaneTargetId(GameSession session, String planeId) throws Exception {
        Method allShips = GameSession.class.getDeclaredMethod("allShips");
        allShips.setAccessible(true);
        List<Vehicle> activeShips = ((List<Vehicle>) allShips.invoke(session)).stream()
                .filter(ship -> "active".equals(ship.state()))
                .toList();
        Method selectBotScoutPlaneTarget = BotTestAccess.class.getDeclaredMethod(
                "selectBotScoutPlaneTarget",
                Vehicle.class,
                List.class,
                Map.class
        );
        selectBotScoutPlaneTarget.setAccessible(true);
        return ((Optional<Vehicle>) selectBotScoutPlaneTarget.invoke(new BotTestAccess(session), shipEntity(session, planeId), activeShips, Map.of()))
                .map(Vehicle::id);
    }

    @SuppressWarnings("unchecked")
    private Optional<String> selectBotTargetId(GameSession session, String shipId) throws Exception {
        Method allShips = GameSession.class.getDeclaredMethod("allShips");
        allShips.setAccessible(true);
        List<Vehicle> activeShips = ((List<Vehicle>) allShips.invoke(session)).stream()
                .filter(ship -> "active".equals(ship.state()))
                .filter(ship -> !ship.isScoutPlane())
                .toList();
        RadarService.VisibilityCache visibilityCache = radarService.visibilityCache(session.worldMap(), activeShips);
        Method visibleTargets = GameSession.class.getDeclaredMethod(
                "visibleTargets",
                Vehicle.class,
                RadarService.VisibilityCache.class
        );
        visibleTargets.setAccessible(true);
        List<Vehicle> targets = (List<Vehicle>) visibleTargets.invoke(session, shipEntity(session, shipId), visibilityCache);
        Method chooseBotTarget = BotTestAccess.class.getDeclaredMethod("chooseBotTarget", Vehicle.class, List.class);
        chooseBotTarget.setAccessible(true);
        return ((Optional<Vehicle>) chooseBotTarget.invoke(new BotTestAccess(session), shipEntity(session, shipId), targets))
                .map(Vehicle::id);
    }

    @Test
    void periscopePursuitClosesAtTheActualSpeedDifferenceAndRamsWithinTheExpectedTime() throws Exception {
        for (int lengths : new int[]{3, 6, 12}) {
            double startGap = lengths * BotNavigation.SHIP_LENGTH - 1;
            var map = new WorldMap(9107, List.of());
            var session = new GameSession(new GameSetup("timed-periscope-pursuit", map, List.of(
                    new FleetSetup("red", List.of(ship("boat", "red", 0, 0, 0, "bot", ENGINE_FLANK, 0, 9999))),
                    new FleetSetup("blue", List.of(new VehicleSetup("sub", "blue", new Vector2(0, startGap), 0,
                            "player-sub", ENGINE_FLANK, 0, 9999, "submarine", -5.58)))), List.of()));
            double caughtAt = Double.NaN, gapAtTen = Double.NaN, gapAtTwenty = Double.NaN;
            for (int tick = 0; tick < 500; tick++) {
                double t = tick * .1;
                session.updatePlayerState(new PlayerStateUpdate("player-sub", "blue", 0, startGap + 10 * t, 0, 10, 0,
                        ENGINE_FLANK, 0, 0, true, "submarine", -5.58, 0,
                        null, null, null, null, "periscope"), navigationService, map);
                session.update(.1, radarService, navigationService, map);
                var state = session.snapshot();
                var sub = findShip(state, "sub");
                if ("sunk".equals(sub.state())) { caughtAt = t + .1; break; }
                var boat = findShip(state, "boat");
                assertEquals(ENGINE_FLANK, boat.engineOrder(), "A visible periscope must keep the ram approach at top gear");
                if (tick == 99) gapAtTen = distanceBetween(state, "boat", "sub");
                if (tick == 199) gapAtTwenty = distanceBetween(state, "boat", "sub");
            }
            // Start from rest: allow full normal acceleration plus the hull's collision geometry.
            double upperBound = Math.max(15, startGap / (17.5 - 10) + 8);
            assertTrue(Double.isFinite(caughtAt) && caughtAt <= upperBound,
                    lengths + " lengths: catch=" + caughtAt + "s, expected at most " + upperBound);
            if (lengths == 12) assertEquals(7.5, (gapAtTen - gapAtTwenty) / 10, .1,
                    "After acceleration the gap closes at 17.5 minus 10, not just the displayed engine order");
            System.out.printf(java.util.Locale.ROOT, "Periscope pursuit: start=%d lengths, submarine=10, boat=17.5, caught=%.1fs%n", lengths, caughtAt);
        }
    }

    @Test
    void surfaceBoatUsesModerateDistanceBasedSpeedsAgainstBotsIncludingPeriscopes() throws Exception {
        var session = fastSubmarinePursuitSession();
        Vehicle target = shipEntity(session, "sub");
        target.controlledBy("bot");
        for (String depth : new String[]{"surface", "periscope"}) {
            target.applyPlayerState(new PlayerStateUpdate("bot", "blue", 0, 200, 0, 0, 0,
                    ENGINE_STOP, 0, 0, true, "submarine", depth.equals("surface") ? -.78 : -5.58, 0,
                    null, null, null, null, depth), navigationService, session.worldMap());
            for (double distance : new double[]{30, 100, 200, 230, 230.1, 400, BotNavigation.RADAR_RING, BotNavigation.RADAR_RING + .1, 600, 1500}) {
                for (double bearing : new double[]{0, Math.PI / 2, Math.PI}) {
                    int expected = distance <= 230 ? ENGINE_HALF : distance <= BotNavigation.RADAR_RING ? ENGINE_TWO_THIRDS : ENGINE_FULL;
                    assertEquals(expected, botAttackEngineOrder(session, "boat", "sub", distance, bearing));
                }
            }
        }
    }

    @Test
    void targetSelectionPrefersADistantHumanExceptWhenAnEnemyBotIsVeryClose() throws Exception {
        for (double botDistance : new double[]{240, 320, 321, 600}) {
            var session = new GameSession(new GameSetup("human-choice", new WorldMap(9120, List.of()),
                    List.of(new FleetSetup("red", List.of(ship("attacker", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 99))),
                            new FleetSetup("blue", List.of(
                                    ship("human", "blue", -1500, 0, 0, "player-human", ENGINE_STOP, 0, 99),
                                    ship("enemy-bot", "blue", botDistance, 0, 0, "bot", ENGINE_STOP, 0, 99)))),
                    List.of(new Vector2(2000, 2000))));
            session.update(.1, radarService, navigationService, session.worldMap());
            assertEquals(botDistance <= 320 ? "enemy-bot" : "human",
                    shipEntity(session, "attacker").surface().botNavigation.target.id(),
                    "Human priority must affect the selected target, including beyond normal radar range");
        }
    }

    @Test
    void boatUsesTopGearFromOneRadarRingRegardlessOfTargetMotion() throws Exception {
        var session = fastSubmarinePursuitSession();
        Vehicle target = shipEntity(session, "sub");
        for (double heading : new double[]{0, Math.PI / 2, Math.PI}) {
            for (double speed : new double[]{0, 6.18, 13.5}) {
                target.applyPlayerState(new PlayerStateUpdate("player-sub", "blue", 0, 600, heading, speed, 0,
                        ENGINE_FLANK, 0, 0, true, "submarine", -.78, 0,
                        null, null, null, null, "surface"), navigationService, session.worldMap());
                for (double distance : new double[]{BotNavigation.RADAR_RING, BotNavigation.RADAR_RING + .1, 1200}) {
                    assertEquals(ENGINE_FLANK, botAttackEngineOrder(session, "boat", "sub", distance, 0));
                }
                assertEquals(ENGINE_FULL, botAttackEngineOrder(session, "boat", "sub", BotNavigation.RADAR_RING - .1, 0),
                        "Below the threshold use normal approach orders, regardless of target motion");
            }
        }
    }

    @Test
    void boatKeepsFullSpeedSubmarineWithinOneRadarRingWithScheduledNavigation() {
        var session = fastSubmarinePursuitSession();
        for (int tick = 0; tick < 600; tick++) {
            double z = 600 + tick * .1 * 13.5;
            session.updatePlayerState(new PlayerStateUpdate("player-sub", "blue", 0, z, 0, 13.5, 0,
                    ENGINE_FLANK, 0, 0, true, "submarine", -.78, 0,
                    null, null, null, null, "surface"), navigationService, session.worldMap());
            session.update(.1, radarService, navigationService, session.worldMap());
        }
        var snapshot = session.snapshot();
        var boat = findShip(snapshot, "boat");
        assertEquals("active", boat.state());
        assertTrue(boat.speed() > 12, "The pursuer uses its speed advantage rather than falling behind indefinitely");
        assertTrue(distanceBetween(snapshot, "boat", "sub") < BotNavigation.RADAR_RING + 20,
                "Keep the fleeing submarine around the threshold, allowing acceleration and the one-second course interval: "
                        + distanceBetween(snapshot, "boat", "sub"));
    }

    private GameSession fastSubmarinePursuitSession() {
        return new GameSession(new GameSetup("fast-submarine-pursuit", new WorldMap(80017, List.of()),
                List.of(new FleetSetup("red", List.of(ship("boat", "red", 0, 0, 0, "bot", ENGINE_HALF, 0, 9999))),
                        new FleetSetup("blue", List.of(ship("sub", "blue", 0, 600, 0, "player-sub", ENGINE_FLANK, 0, 9999, "submarine")))),
                List.of(new Vector2(2000, 2000))));
    }

    @Test
    void ramAttackOnSurfacedSubmarineUsesHighestGearWithoutChangingOrdinaryBoatCombat() throws Exception {
        GameSession session=new GameSession(new GameSetup("ram-top-gear",new WorldMap(80012,List.of()),
                List.of(new FleetSetup("red",List.of(ship("boat","red",0,0,0,"bot",ENGINE_HALF,0,99))),
                        new FleetSetup("blue",List.of(ship("sub","blue",0,90,Math.PI,"player-sub",ENGINE_STOP,0,99,"submarine")))),
                List.of(new Vector2(900,900))));
        assertEquals(ENGINE_FLANK,botAttackEngineOrder(session,"boat","sub",90,0));
        session.update(.1,radarService,navigationService,session.worldMap());
        assertEquals(ENGINE_FLANK,findShip(session.snapshot(),"boat").engineOrder());
    }

    @Test
    void divingFromASlowerSurfaceApproachKeepsTheLastSeenAttackForTenSeconds() throws Exception {
        GameSession session = submarineAttackContinuationSession();
        Vehicle sub = shipEntity(session, "sub"), boat = shipEntity(session, "boat");
        sub.applyPlayerState(new PlayerStateUpdate("player-sub", "blue", 0, 200, 0, 0, 0,
                ENGINE_STOP, 0, 0, true, "submarine", -.78, 0,
                null, null, null, null, "surface"), navigationService, session.worldMap());
        commandAttackBot(session, 0);
        assertNotEquals(ENGINE_FLANK, boat.snapshot().engineOrder(), "This approach did not yet use top gear");
        var lastSeen = boat.surface().botSubmarineAttackCourse;
        assertNotNull(lastSeen, "Remember a close submarine attack even before the ram sprint");
        sub.applyPlayerState(new PlayerStateUpdate("player-sub", "blue", 0, 200, 0, 0, 0,
                ENGINE_STOP, 0, 0, true, "submarine", -5.58, 0,
                null, null, null, null, "periscope"), navigationService, session.worldMap());
        for (double t : new double[]{1, 2, 4, 6, 8, 9.9}) {
            commandAttackBot(session, t);
            assertSame(lastSeen, boat.surface().botSubmarineAttackCourse, "Scheduled target searches must not abandon this attack");
            assertEquals(ENGINE_FLANK, boat.snapshot().engineOrder());
            assertEquals(0, boat.snapshot().rudderDegrees());
        }
        commandAttackBot(session, 10.1);
        assertNull(boat.surface().botSubmarineAttackCourse, "Hidden contacts do not extend the timer");
    }

    @Test
    void periscopeContactUsesActualMastHeightDuringADiveInsteadOfTheDepthOrder() throws Exception {
        GameSession session = submarineAttackContinuationSession();
        Vehicle sub = shipEntity(session, "sub"), boat = shipEntity(session, "boat");
        Method visible = GameSession.class.getDeclaredMethod("isVisiblePeriscopeRamContact", Vehicle.class, Vehicle.class);
        visible.setAccessible(true);
        for (String order : new String[]{"periscope", "submerged"}) {
            for (double y : new double[]{-5.58, -8}) {
                sub.applyPlayerState(new PlayerStateUpdate("player-sub", "blue", 0, 35, 0, 0, 0,
                        ENGINE_STOP, 0, 0, true, "submarine", y, 0,
                        null, null, null, null, order), navigationService, session.worldMap());
                assertEquals(y > -6, visible.invoke(session, boat, sub), "depth order=" + order + ", actual y=" + y);
            }
        }
    }

    @Test
    void boatContinuesLastObservedSubmarineCourseForTenSecondsWithoutTrackingHiddenTurns() throws Exception {
        GameSession session = submarineAttackContinuationSession();
        Vehicle boat = shipEntity(session, "boat");
        commandAttackBot(session, 0);
        var observed = boat.surface().botSubmarineAttackCourse;
        assertNotNull(observed);
        assertEquals(ENGINE_FLANK, boat.snapshot().engineOrder());
        hideAttackSubmarine(session, 800, -500, Math.PI);
        commandAttackBot(session, 1);
        assertSame(observed, boat.surface().botSubmarineAttackCourse);
        assertEquals(ENGINE_FLANK, boat.snapshot().engineOrder());
        assertEquals(0, boat.snapshot().rudderDegrees(), "Follow the observed northbound line, not the hidden turn");
        commandAttackBot(session, 9.99);
        assertEquals(ENGINE_FLANK, boat.snapshot().engineOrder());
        commandAttackBot(session, 10);
        assertNull(boat.surface().botSubmarineAttackCourse);
        commandAttackBot(session, 11);
        assertNotNull(boat.submarineSearch(), "After the direct attack expires search the last sighting for the rest of its minute");
        assertEquals(ENGINE_FLANK, boat.snapshot().engineOrder());
        commandAttackBot(session, 61);
        assertNull(boat.submarineSearch());
        assertTrue(boat.snapshot().rudderDegrees() > 0, "After the area search expires resume the normal course toward map centre");
    }

    @Test
    void attackContinuationJoinsObservedCourseAndReacquiresVisibleSubmarine() throws Exception {
        GameSession session = submarineAttackContinuationSession();
        Vehicle boat = shipEntity(session, "boat");
        Vehicle sub = shipEntity(session, "sub");
        sub.applyPlayerState(new PlayerStateUpdate("player-sub", "blue", 0, 70, Math.PI / 2, 8, 0,
                ENGINE_TWO_THIRDS, 0, 0, true, "submarine", -5.58, 0,
                null, null, null, null, "periscope"), navigationService, session.worldMap());
        commandAttackBot(session, 0);
        hideAttackSubmarine(session, -800, -500, Math.PI);
        commandAttackBot(session, 1);
        assertTrue(boat.snapshot().rudderDegrees() > 0, "Join the eastbound course observed before contact was lost");
        sub.applyPlayerState(new PlayerStateUpdate("player-sub", "blue", -20, 70, 0, 8, 0,
                ENGINE_TWO_THIRDS, 0, 0, true, "submarine", -5.58, 0,
                null, null, null, null, "periscope"), navigationService, session.worldMap());
        commandAttackBot(session, 2);
        assertTrue(boat.snapshot().rudderDegrees() < 0, "A fresh visible contact supersedes the remembered line");
        assertEquals(12, boat.surface().botSubmarineAttackCourse.until(), .0001);
        boat.respawn(new Vector2(0, 0), 0, 3);
        assertNull(boat.surface().botSubmarineAttackCourse, "A replacement boat must not inherit the old attack");
    }

    @Test
    void hiddenSubmarineWithoutPreviousRamApproachDoesNotStartAnAttackContinuation() throws Exception {
        GameSession session = submarineAttackContinuationSession();
        hideAttackSubmarine(session, 0, 70, 0);
        commandAttackBot(session, 0);
        Vehicle boat = shipEntity(session, "boat");
        assertNull(boat.surface().botSubmarineAttackCourse);
        assertNull(boat.surface().botNavigation.target);
    }

    @Test
    void reverseTimerWithoutLandDoesNotKeepBackingAwayFromAttackContinuation() throws Exception {
        GameSession session = submarineAttackContinuationSession();
        commandAttackBot(session, 0);
        hideAttackSubmarine(session, 0, 70, 0);
        Vehicle boat = shipEntity(session, "boat");
        var course = boat.surface().botSubmarineAttackCourse;
        boat.surface().botReverseUntil = 5;
        commandAttackBot(session, 1);
        assertTrue(boat.snapshot().engineOrder() >= ENGINE_STOP);
        assertEquals(0, boat.surface().botReverseUntil);
        assertSame(course, boat.surface().botSubmarineAttackCourse, "Safety must not extend or update the remembered attack");
    }

    @Test
    void botDropsChargesOnlyWhenTheLiveSonarSignalStartsFalling() throws Exception {
        var session = submarineAttackContinuationSession();
        for (double distance : new double[]{100, 60, 20, 20}) {
            hideAttackSubmarine(session, 0, distance, 0);
            tryDepthChargesForTest(session);
            assertTrue(session.snapshot().depthCharges().isEmpty(), "Rising/steady echo at " + distance);
        }
        hideAttackSubmarine(session, 0, 23, 0);
        tryDepthChargesForTest(session);
        assertFalse(session.snapshot().depthCharges().isEmpty(), "First decrease after passing the sonar maximum");
        int count = session.snapshot().depthCharges().size();
        hideAttackSubmarine(session, 0, 30, 0);
        tryDepthChargesForTest(session);
        assertEquals(count, session.snapshot().depthCharges().size(), "Keep the ordinary salvo and reload limits");
    }

    @Test
    void losingSonarCompletelyDoesNotTriggerABlindSalvoAndReacquisitionStartsFresh() throws Exception {
        var session = submarineAttackContinuationSession();
        commandAttackBot(session, 0); // Remembered attack must not authorize a blind drop.
        tryDepthChargesForTest(session);
        for (double distance : new double[]{200, 190, 160, 80}) {
            hideAttackSubmarine(session, 0, distance, 0);
            tryDepthChargesForTest(session);
            assertTrue(session.snapshot().depthCharges().isEmpty(), "No blind drop / no drop on first returning signal");
        }
        hideAttackSubmarine(session, 0, 90, 0);
        tryDepthChargesForTest(session);
        assertFalse(session.snapshot().depthCharges().isEmpty(), "A new decreasing live signal may trigger normally");
    }

    @Test
    void controllerChangesAndRespawnsClearThePreviousSonarSample() throws Exception {
        var session = submarineAttackContinuationSession();
        Vehicle boat = shipEntity(session, "boat");
        hideAttackSubmarine(session, 0, 70, 0);
        tryDepthChargesForTest(session);
        assertTrue(boat.surface().botNavigation.previousSubmarineEcho > 0);
        boat.controlledBy("player-crew");
        boat.controlledBy("bot");
        assertEquals(0, boat.surface().botNavigation.previousSubmarineEcho);
        tryDepthChargesForTest(session);
        boat.respawn(new Vector2(0, 0), 0, 0);
        assertEquals(0, boat.surface().botNavigation.previousSubmarineEcho);
    }

    private void tryDepthChargesForTest(GameSession session) throws Exception {
        var cache = radarService.visibilityCache(session.worldMap(),
                List.of(shipEntity(session, "boat"), shipEntity(session, "sub")));
        Method charges = GameSession.class.getDeclaredMethod("tryBotDepthCharges", Vehicle.class, RadarService.VisibilityCache.class);
        charges.setAccessible(true);
        charges.invoke(session, shipEntity(session, "boat"), cache);
    }

    @Test
    void depthChargesStillReleaseDuringTheContinuedAttack() throws Exception {
        GameSession session = submarineAttackContinuationSession();
        commandAttackBot(session, 0);
        hideAttackSubmarine(session, 0, 12, 0);
        commandAttackBot(session, 1);
        var cache = radarService.visibilityCache(session.worldMap(),
                List.of(shipEntity(session, "boat"), shipEntity(session, "sub")));
        Method charges = GameSession.class.getDeclaredMethod("tryBotDepthCharges", Vehicle.class,
                RadarService.VisibilityCache.class);
        charges.setAccessible(true);
        charges.invoke(session, shipEntity(session, "boat"), cache);
        assertTrue(session.snapshot().depthCharges().isEmpty(), "First signal does not drop prematurely");
        hideAttackSubmarine(session, 0, 8, 0);
        tryDepthChargesForTest(session);
        hideAttackSubmarine(session, 0, 12, 0);
        tryDepthChargesForTest(session);
        assertFalse(session.snapshot().depthCharges().isEmpty());
        assertEquals(ENGINE_FLANK, shipEntity(session, "boat").snapshot().engineOrder());
    }

    private GameSession submarineAttackContinuationSession() {
        return new GameSession(new GameSetup("submarine-attack-continuation", new WorldMap(80016, List.of()),
                List.of(new FleetSetup("red", List.of(ship("boat", "red", 0, 0, 0, "bot", ENGINE_STOP, 0, 99))),
                        new FleetSetup("blue", List.of(new VehicleSetup("sub", "blue", new Vector2(0, 70), 0,
                                "player-sub", ENGINE_TWO_THIRDS, 0, 99, "submarine", -5.58)))),
                List.of(new Vector2(2000, 2000))));
    }

    private void hideAttackSubmarine(GameSession session, double x, double z, double heading) throws Exception {
        shipEntity(session, "sub").applyPlayerState(new PlayerStateUpdate("player-sub", "blue", x, z, heading, 8, 0,
                ENGINE_TWO_THIRDS, 0, 0, true, "submarine", -19.26, 0,
                null, null, null, null, "submerged"), navigationService, session.worldMap());
    }

    private void commandAttackBot(GameSession session, double time) throws Exception {
        Field clock = GameSession.class.getDeclaredField("nowSeconds");
        clock.setAccessible(true);
        clock.setDouble(session, time);
        List<Vehicle> ships = List.of(shipEntity(session, "boat"), shipEntity(session, "sub"));
        var cache = radarService.visibilityCache(session.worldMap(), ships);
        Method command = BotTestAccess.class.getDeclaredMethod("commandBot", Vehicle.class,
                RadarService.VisibilityCache.class, NavigationService.class, WorldMap.class, List.class);
        command.setAccessible(true);
        command.invoke(new BotTestAccess(session), ships.get(0), cache, navigationService, session.worldMap(), ships);
    }

    @Test
    void initiallyCloseFriendlyBotsEventuallySeparateInsteadOfRemainingLockedTogether() {
        var session = new GameSession(new GameSetup("close-passing", new WorldMap(9103, List.of()),
                List.of(new FleetSetup("red", List.of(
                        ship("red-a", "red", 0, 0, 0, "bot", ENGINE_FULL, 0, 999),
                        ship("red-b", "red", 0, 36, Math.PI, "bot", ENGINE_FULL, 0, 999)))),
                List.of(new Vector2(1000, 1000))));
        for (int tick = 0; tick < 600; tick++) session.update(.1, radarService, navigationService, session.worldMap());
        var snapshot = session.snapshot();
        assertTrue(distanceBetween(snapshot, "red-a", "red-b") > BotNavigation.SHIP_LENGTH,
                "Both boats must leave their close encounter rather than shunt in place: " + snapshot.ships());
        for (var ship : snapshot.ships()) assertTrue(Math.hypot(ship.x(), ship.z()) > 150,
                "Both boats must make progress toward map centre: " + snapshot.ships());
        for (var ship : snapshot.ships()) {
            assertEquals("active", ship.state());
            assertTrue(Math.abs(ship.speed()) > 2);
        }
    }

    @Test
    void untargetedBoatReturnsToMapCenterAtHalfSpeedAtEveryDistance() throws Exception {
        var map = new WorldMap(9104, List.of(testIsland("west", -800, 0, 50, 50),
                testIsland("east", 800, 0, 50, 50)));
        var session = new GameSession(new GameSetup("center-patrol", map,
                List.of(new FleetSetup("red", List.of(ship("boat", "red", -900, -100, 0, "bot", ENGINE_STOP, 0, 999)))),
                List.of()));
        Vehicle boat = shipEntity(session, "boat");
        Method course = BotTestAccess.class.getDeclaredMethod("desiredBotCourse", Vehicle.class, Vehicle.class, WorldMap.class);
        course.setAccessible(true);
        var fallback = (BotNavigation.Course) course.invoke(new BotTestAccess(session), boat, null, map);
        assertEquals(Math.atan2(900, 100), fallback.heading(), .00001);
        assertEquals(ENGINE_HALF, fallback.engineOrder());
        boat.respawn(new Vector2(0, -100), 0, 0);
        fallback = (BotNavigation.Course) course.invoke(new BotTestAccess(session), boat, null, map);
        assertEquals(ENGINE_HALF, fallback.engineOrder());
    }

    @Test
    void repeatedPlayerSubmarineDeathsAndReentriesKeepTheFleetComposition() throws Exception {
        var boats = new ArrayList<VehicleSetup>();
        for (int i = 0; i < 6; i++) boats.add(ship("red-" + i, "red", i * 400, 0, 0, "bot", ENGINE_STOP, 0,
                9999, i < 2 ? "submarine" : "torpedo-boat"));
        var spawns = new ArrayList<Vector2>();
        for (int i = 0; i < 10; i++) spawns.add(new Vector2(i * 400, 1000));
        var session = new GameSession(new GameSetup("stable-submarine-fleet", new WorldMap(9105, List.of()),
                List.of(new FleetSetup("red", boats)), spawns));
        for (int death = 0; death < 20; death++) {
            var snapshot = session.updatePlayerState(new PlayerStateUpdate("player-sub", "red", 0, 0, 0, 0, 0,
                    ENGINE_STOP, 0, 0, true, "submarine", 0, 0,
                    null, null, null, null, "surface"), navigationService, session.worldMap());
            var own = snapshot.ships().stream().filter(ship -> "player-sub".equals(ship.controlledBy())).findFirst().orElseThrow();
            assertEquals(2, snapshot.ships().stream().filter(ship -> "submarine".equals(ship.vehicleType())).count());
            sinkShip(session, own.id());
            session.updateIdle(9, radarService, navigationService, session.worldMap());
            assertEquals(2, session.snapshot().ships().stream().filter(ship -> "submarine".equals(ship.vehicleType())).count());
            assertEquals(6, session.snapshot().ships().size());
        }
    }

    @Test
    void boatAtIslandCornerActuallyTurnsBackAndReachesEnemyAroundTheShortEnd() {
        var map = new WorldMap(9106, List.of(testIsland("long-island", 0, 0, 80, 220)));
        var session = new GameSession(new GameSetup("short-island-detour", map, List.of(
                // Clear of the coast with the whole hull (24 long), not only its centre.
                new FleetSetup("red", List.of(ship("boat", "red", -80, -150, 0, "bot", ENGINE_STOP, 0, 9999))),
                new FleetSetup("blue", List.of(ship("enemy", "blue", 80, -150, 0, "scenario", ENGINE_STOP, 0, 9999)))),
                List.of(new Vector2(-500, -500), new Vector2(500, -500))));
        boolean passedSouthernTip = false, reached = false;
        double furthestNorth = -150;
        for (int tick = 0; tick < 1200; tick++) {
            session.update(.1, radarService, navigationService, map);
            var snapshot = session.snapshot();
            var boat = findShip(snapshot, "boat");
            furthestNorth = Math.max(furthestNorth, boat.z());
            passedSouthernTip |= boat.z() < -220;
            assertFalse(navigationService.isShipBlocked(new Vector2(boat.x(), boat.z()), boat.heading(), map),
                    "The actual turn must stay navigable, not merely its destination");
            if (distanceBetween(snapshot, "boat", "enemy") < 55) { reached = true; break; }
        }
        assertTrue(passedSouthernTip, "Must go around the close southern end");
        assertTrue(furthestNorth < 100, "Must not take the long way north around the island: " + furthestNorth);
        assertTrue(reached, "Must reach the enemy rather than reverse forever beside the coast: " + session.snapshot().ships());
    }

    @Test
    void targetIsHeldBetweenScheduledSelectionsAndRecycledShipIsNotFollowed() throws Exception {
        GameSession session = submarineAttackContinuationSession();
        commandAttackBot(session, 0);
        Vehicle boat = shipEntity(session, "boat"), target = shipEntity(session, "sub");
        assertSame(target, boat.surface().botNavigation.target);
        long observedLife = boat.surface().botNavigation.targetLife;
        target.respawn(new Vector2(300, 300), 0, .1);
        commandAttackBot(session, .1);
        assertEquals(observedLife, boat.surface().botNavigation.targetLife,
                "A new fleet incarnation must not be silently adopted between target searches");
        assertNotNull(boat.surface().botSubmarineAttackCourse);
        assertEquals(new Vector2(0, 70), boat.surface().botSubmarineAttackCourse.position(),
                "Do not replace the last observed position with a recycled ship's new position");
        commandAttackBot(session, 2.1);
        assertEquals(target.lifeId(), boat.surface().botNavigation.targetLife);
    }

    @Test
    void submarineCrossingTheWreckBetweenTicksIsHitAndOnlyOnce() throws Exception {
        GameSession session=wreckCrossingSession();
        sinkShip(session,"wreck-source");
        session.updateIdle(6,radarService,navigationService,session.worldMap());
        assertEquals("active",findShip(session.snapshot(),"crossing-sub").state());
        shipEntity(session,"crossing-sub").applyPlayerState(new PlayerStateUpdate("player-sub","blue",40,0,0,0,0,
                ENGINE_STOP,0,0,true,"submarine",-6,0,null,null,null,null,"periscope"),navigationService,session.worldMap());
        session.updateIdle(.1,radarService,navigationService,session.worldMap());
        assertEquals("sunk",findShip(session.snapshot(),"crossing-sub").state());
        assertEquals(1,session.snapshot().ramHits().stream().filter(h -> "wreck-collision".equals(h.reason())).count());
        session.updateIdle(.1,radarService,navigationService,session.worldMap());
        assertEquals(1,session.snapshot().ramHits().stream().filter(h -> "wreck-collision".equals(h.reason())).count());
    }

    @Test
    void wreckPassingDownThroughSubmarineBetweenLargeTicksStillKillsIt() throws Exception {
        GameSession session=wreckCrossingSession();
        shipEntity(session,"crossing-sub").applyPlayerState(new PlayerStateUpdate("player-sub","blue",0,0,0,0,0,
                ENGINE_STOP,0,0,true,"submarine",-19.26,0,null,null,null,null,"submerged"),navigationService,session.worldMap());
        sinkShip(session,"wreck-source");
        session.updateIdle(20,radarService,navigationService,session.worldMap());
        assertEquals("sunk",findShip(session.snapshot(),"crossing-sub").state());
        assertEquals("active",findShip(session.snapshot(),"wreck-source").state(),"The fleet replacement is independent of the old sinking hull");
        assertTrue(session.snapshot().ramHits().stream().anyMatch(h -> "wreck-collision".equals(h.reason())));
    }

    private GameSession wreckCrossingSession() {
        var world=new WorldMap(80013,List.of());
        return new GameSession(new GameSetup("wreck-crossing",world,List.of(
                new FleetSetup("red",List.of(ship("wreck-source","red",0,0,0,"player-source",ENGINE_STOP,0,99),
                        ship("distant","red",1000,1000,0,"scenario",ENGINE_STOP,0,99))),
                new FleetSetup("blue",List.of(new VehicleSetup("crossing-sub","blue",new Vector2(-40,0),0,"player-sub",
                        ENGINE_STOP,0,99,"submarine",-6)))),List.of(new Vector2(1500,1500),new Vector2(-1500,-1500))));
    }

    @Test
    void explosionDangerUsesThreeQuarterHullLengthsAndActualShooterPosition() throws Exception {
        double range=(3.68+4.2)*TORPEDO_BOAT_MODEL_SCALE*.75;
        for(double side : new double[]{range-.1,range+.1}) {
            GameSession session=new GameSession(new GameSetup("blast-boundary",new WorldMap(80014,List.of()),
                    List.of(new FleetSetup("red",List.of(ship("sub","red",0,0,0,"player-sub",ENGINE_STOP,0,99,"submarine")))),
                    List.of(new Vector2(1000,1000))));
            Torpedo torpedo=new Torpedo("test-blast","red","sub",new Vector2(side+.62*TORPEDO_BOAT_MODEL_SCALE,0),0,30,0,1000);
            Method blast=GameSession.class.getDeclaredMethod("sinkPointBlankSubmarineShooter",Torpedo.class);
            blast.setAccessible(true);blast.invoke(session,torpedo);
            assertEquals(side<range?"sunk":"active",findShip(session.snapshot(),"sub").state());
        }
    }

    @Test
    void acquiredPeriscopeRemainsVisibleAtTheSideAndBehindAcrossScheduledTargetSearches() throws Exception {
        var session = submarineAttackContinuationSession();
        Vehicle boat = shipEntity(session, "boat");
        showAttackPeriscope(session, 0, 70);
        commandAttackBot(session, 0);
        assertTrue(boat.surface().botNavigation.trackingPeriscope);
        for (int step = 1; step <= 6; step++) {
            double x = step % 2 == 0 ? 0 : 120, z = step % 2 == 0 ? -70 : 0;
            showAttackPeriscope(session, x, z);
            commandAttackBot(session, step * 2.1);
            assertTrue(boat.surface().botNavigation.trackingPeriscope);
            assertEquals(new Vector2(x, z), boat.surface().botSubmarineAttackCourse.position(),
                    "Refresh from the live contact, rather than blindly following the old line");
        }
    }

    @Test
    void divingOrLeavingRangeClearsTrackingAndReturningBehindRequiresANewDirectionalSighting() throws Exception {
        for (boolean dive : new boolean[]{true, false}) {
            var session = submarineAttackContinuationSession();
            Vehicle boat = shipEntity(session, "boat");
            showAttackPeriscope(session, 0, 70);
            commandAttackBot(session, 0);
            assertTrue(boat.surface().botNavigation.trackingPeriscope);
            var lastSeen = boat.surface().botSubmarineAttackCourse;
            if (dive) hideAttackSubmarine(session, 0, 70, 0);
            else showAttackPeriscope(session, 0, 1000);
            commandAttackBot(session, .5);
            assertFalse(boat.surface().botNavigation.trackingPeriscope);
            assertSame(lastSeen, boat.surface().botSubmarineAttackCourse, "The separate short search still remembers only the old course");
            showAttackPeriscope(session, 0, -70);
            commandAttackBot(session, 2.1);
            assertFalse(boat.surface().botNavigation.trackingPeriscope, "No automatic rear reacquisition after contact was lost");
            assertSame(lastSeen, boat.surface().botSubmarineAttackCourse);
            showAttackPeriscope(session, 0, 70);
            commandAttackBot(session, 4.2);
            assertTrue(boat.surface().botNavigation.trackingPeriscope, "Normal forward detection reacquires the contact");
            assertEquals(14.2, boat.surface().botSubmarineAttackCourse.until(), .0001);
        }
    }

    @Test
    void anUnseenPeriscopeBehindTheBoatDoesNotStartRoundaboutTracking() throws Exception {
        var session = submarineAttackContinuationSession();
        showAttackPeriscope(session, 0, -70);
        commandAttackBot(session, 0);
        assertNull(shipEntity(session, "boat").surface().botNavigation.target);
        assertFalse(shipEntity(session, "boat").surface().botNavigation.trackingPeriscope);
    }

    private void showAttackPeriscope(GameSession session, double x, double z) throws Exception {
        shipEntity(session, "sub").applyPlayerState(new PlayerStateUpdate("player-sub", "blue", x, z, 0, 8, 0,
                ENGINE_TWO_THIRDS, 0, 0, true, "submarine", -5.58, 0,
                null, null, null, null, "periscope"), navigationService, session.worldMap());
    }

    @Test
    void periscopeSightRangesMatchAllActualSpeedStagesAndKeepBearingLimits() throws Exception {
        double length=(3.68+4.2)*TORPEDO_BOAT_MODEL_SCALE;
        double[] speeds={0,.9*10/13.5,2.93*10/13.5,6.18*10/13.5,10.4*10/13.5,12*10/13.5,10};
        double[] lengths={2,2,4,6,8,10,12};
        Method visible=GameSession.class.getDeclaredMethod("isVisiblePeriscopeRamContact",Vehicle.class,Vehicle.class);
        visible.setAccessible(true);
        for(int i=0;i<speeds.length;i++) {
            GameSession session=new GameSession(new GameSetup("sight-stage",new WorldMap(80015,List.of()),
                    List.of(new FleetSetup("red",List.of(ship("observer","red",0,0,0,"bot",ENGINE_STOP,0,99))),
                            new FleetSetup("blue",List.of(ship("sub","blue",0,length*lengths[i]-.1,0,"player-sub",ENGINE_STOP,0,99,"submarine")))),
                    List.of(new Vector2(2000,2000))));
            Vehicle target=shipEntity(session,"sub"),observer=shipEntity(session,"observer");
            target.applyPlayerState(new PlayerStateUpdate("player-sub","blue",0,length*lengths[i]-.1,0,speeds[i],0,
                    ENGINE_STOP,0,0,true,"submarine",-5.58,0,null,null,null,null,"periscope"),navigationService,session.worldMap());
            assertEquals(length*lengths[i],GameSession.botPeriscopeRamDetectionRange(target)*.8,.0001);
            assertEquals(true,visible.invoke(session,observer,target));
            target.applyPlayerState(new PlayerStateUpdate("player-sub","blue",0,length*lengths[i]+.1,0,speeds[i],0,
                    ENGINE_STOP,0,0,true,"submarine",-5.58,0,null,null,null,null,"periscope"),navigationService,session.worldMap());
            assertEquals(false,visible.invoke(session,observer,target));
            target.applyPlayerState(new PlayerStateUpdate("player-sub","blue",0,-5,0,speeds[i],0,
                    ENGINE_STOP,0,0,true,"submarine",-5.58,0,null,null,null,null,"periscope"),navigationService,session.worldMap());
            assertEquals(false,visible.invoke(session,observer,target));
        }
    }

    private int botAttackEngineOrder(GameSession session, String shipId, String targetId,
                                     double distance, double targetBearing) throws Exception {
        Method botAttackEngineOrder = BotTestAccess.class.getDeclaredMethod(
                "botAttackEngineOrder",
                Vehicle.class,
                Vehicle.class,
                double.class,
                double.class
        );
        botAttackEngineOrder.setAccessible(true);
        return (int) botAttackEngineOrder.invoke(new BotTestAccess(session),
                shipEntity(session, shipId),
                shipEntity(session, targetId),
                distance,
                targetBearing
        );
    }

    @SuppressWarnings("unchecked")
    private void sinkShip(GameSession session, String shipId) throws Exception {
        Method allShips = GameSession.class.getDeclaredMethod("allShips");
        allShips.setAccessible(true);
        Vehicle ship = ((List<Vehicle>) allShips.invoke(session)).stream()
                .filter(candidate -> shipId.equals(candidate.id()))
                .findFirst()
                .orElseThrow();
        Method sinkShip = GameSession.class.getDeclaredMethod("sinkShip", Vehicle.class, String.class);
        sinkShip.setAccessible(true);
        sinkShip.invoke(session, ship, null);
    }

    private double distanceBetween(GameSnapshot snapshot, String leftShipId, String rightShipId) {
        VehicleSnapshot left = findShip(snapshot, leftShipId);
        VehicleSnapshot right = findShip(snapshot, rightShipId);
        return new Vector2(left.x(), left.z()).distanceTo(new Vector2(right.x(), right.z()));
    }

    private VehicleSetup ship(String id, String teamId, double x, double z, double heading, int engineOrder, int rudderDegrees) {
        return ship(id, teamId, x, z, heading, "scenario", engineOrder, rudderDegrees);
    }

    private VehicleSetup ship(String id, String teamId, double x, double z, double heading, String controlledBy,
                           int engineOrder, int rudderDegrees) {
        return ship(id, teamId, x, z, heading, controlledBy, engineOrder, rudderDegrees, 99);
    }

    private VehicleSetup ship(String id, String teamId, double x, double z, double heading, String controlledBy,
                           int engineOrder, int rudderDegrees, double nextFireDelaySeconds) {
        return ship(id, teamId, x, z, heading, controlledBy, engineOrder, rudderDegrees, nextFireDelaySeconds, "torpedo-boat");
    }

    private VehicleSetup ship(String id, String teamId, double x, double z, double heading, String controlledBy,
                           int engineOrder, int rudderDegrees, double nextFireDelaySeconds, String vehicleType) {
        return new VehicleSetup(
                id,
                teamId,
                new Vector2(x, z),
                MathSupport.normalizeAngle(heading),
                controlledBy,
                engineOrder,
                rudderDegrees,
                nextFireDelaySeconds,
                vehicleType,
                "scout-plane".equals(vehicleType) ? SCOUT_PLANE_START_Y : 0
        );
    }

    private long countScoutPlanes(GameSetup setup) {
        return setup.fleets().stream()
                .flatMap(fleet -> fleet.ships().stream())
                .filter(ship -> "scout-plane".equals(ship.vehicleType()))
                .count();
    }
}
